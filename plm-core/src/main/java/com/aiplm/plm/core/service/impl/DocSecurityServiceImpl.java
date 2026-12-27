package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.DocIteration;
import com.aiplm.plm.core.domain.DocRevision;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.dto.DocSecurityVO;
import com.aiplm.plm.core.dto.PolicyDecisionVO;
import com.aiplm.plm.core.dto.PolicyEvalCmd;
import com.aiplm.plm.core.dto.SecurityLevelVO;
import com.aiplm.plm.core.mapper.ChangeAffectedItemMapper;
import com.aiplm.plm.core.mapper.ChangeItemMapper;
import com.aiplm.plm.core.mapper.DocIterationMapper;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.DocRevisionMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.security.SecurityProperties;
import com.aiplm.plm.core.service.AccessPolicyService;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.DocSecurityService;
import com.aiplm.plm.core.service.MdDictService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 密级判定（P1.5）。
 *
 * <p>★ 全类最重要的一段是 {@link #get(Long)} 里的<b>四级取值</b>，以及它为什么
 * 必须把 {@code source} 回出去：用户会在界面上看到"我没设过这个密级啊"，
 * 没有 source，他只能怀疑系统有 bug；有 source，他一眼看得出是策略推导的。
 *
 * <p>★ 另一个容易写错的点：{@code needClearance=false} 的密级**不做校验但照样**
 * 可能要加水印（INTERNAL 就是这种）。写成"要不要校验"一个开关管两件事，
 * 结果是内部文档要么人人无水印、要么连门都进不去。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocSecurityServiceImpl implements DocSecurityService {

    private static final String DICT_SECURITY_LEVEL = "SECURITY_LEVEL";
    private static final String CAP_DOC_WATERMARK = "DOC_WATERMARK";
    private static final DateTimeFormatter YYYYMMDD = DateTimeFormatter.ofPattern("yyyyMMdd");

    /**
     * 允许降低密级的变更单状态。
     *
     * <p>共同点是"这张单子已经被批准过"。还没批的单（SUBMITTED）不能当降密依据 ——
     * 那等于让提交人自己给自己批。REJECTED / CANCELLED 更是明确的"没成"。
     */
    private static final Set<String> DOWNGRADE_ALLOWED_STATES =
            Set.of("APPROVED", "IMPLEMENTING", "VERIFYING", "CLOSED");

    /** {@code doc.security_level_source} 的两个取值（见 Doc#securityLevelSource 的注释）。 */
    private static final String SRC_POLICY = "POLICY";
    private static final String SRC_MANUAL = "MANUAL";

    private final DocMapper docMapper;
    private final DocRevisionMapper revisionMapper;
    private final DocIterationMapper iterationMapper;
    private final SysUserMapper userMapper;
    private final MdDictService dictService;
    private final AccessPolicyService policyService;
    private final CapabilityService capabilityService;
    private final ObjectMapper objectMapper;
    private final ChangeItemMapper changeItemMapper;
    private final ChangeAffectedItemMapper affectedItemMapper;
    private final AuditService auditService;
    private final AclService aclService;
    private final SecurityProperties security;

    @Override
    public List<SecurityLevelVO> levels() {
        return dictService.listAllByType(DICT_SECURITY_LEVEL).stream()
                .map(this::toLevel)
                .sorted(Comparator.comparingInt(SecurityLevelVO::rank))
                .toList();
    }

    @Override
    public DocSecurityVO get(Long docId) {
        Doc doc = requireDoc(docId);
        SecurityLevelVO caller = myClearance();
        String levelCode = null;
        String source = "DEFAULT";

        DocRevision latestRevision = latestRevision(docId);
        if (latestRevision != null && org.springframework.util.StringUtils.hasText(
                latestRevision.getSecurityLevelCode())) {
            levelCode = latestRevision.getSecurityLevelCode();
            source = "REVISION";
        } else if (org.springframework.util.StringUtils.hasText(doc.getSecurityLevelCode())) {
            levelCode = doc.getSecurityLevelCode();
            // ★ 落了库也要说清是哪来的：自动定级（POLICY）与人工设定（MANUAL）
            // 在库里是同一个字段的两个值，界面上却必须能区分 —— 否则用户问
            // "我什么时候设过这个密级"，我们只能回答"你没记错的话就是没设过"。
            source = SRC_POLICY.equals(doc.getSecurityLevelSource()) ? "POLICY_AUTO" : "DOC";
        } else {
            String derived = deriveFromPolicy(doc, latestRevision);
            if (derived != null) {
                levelCode = derived;
                source = "POLICY";
            } else {
                levelCode = lowestLevelCode();
            }
        }

        SecurityLevelVO level = findLevel(levelCode);
        boolean permitted = !level.needClearance() || caller.rank() >= level.rank();
        return new DocSecurityVO(docId, doc.getDocNumber(), doc.getName(),
                level.levelCode(), level.name(), level.rank(), source,
                caller.levelCode(), caller.rank(), permitted,
                level.watermark(), decidePrintApproval(doc, latestRevision, level));
    }

    @Override
    @Transactional
    public DocSecurityVO setLevel(Long docId, String levelCode, String reason) {
        Doc doc = requireDoc(docId);
        SecurityLevelVO target = findLevel(levelCode);
        SecurityLevelVO current = findLevelOrNull(effectiveLevelCode(docId));

        // ★ 降密不再"填个理由就能改"，必须走变更单（docs/07 UC-DOC-04 AC-4）。
        //   理由是一句自由文本，回答不了三件事：谁批的、什么时候起生效、
        //   影响面（谁能因为这次下降而多看到哪些文件）有没有评估过。
        //   而密级下降是单向的 —— 放出去的内容收不回来。所以签字位落在变更流程上，
        //   而不是落在一个输入框上。升密不受限：收紧永远是安全的，不需要谈判。
        if (current != null && current.needClearance() && target.rank() < current.rank()) {
            throw new BizException(ErrorCode.DOC_DOWNGRADE_NEEDS_CHANGE,
                    "降低密级必须走变更单：" + current.levelCode() + "（rank " + current.rank() + "） → "
                            + target.levelCode() + "（rank " + target.rank() + "）。"
                            + "请创建一张变更单、把这份文档列入受影响对象，然后调用 downgrade；"
                            + "理由字段不能替代审批 —— 它记不下谁批的");
        }

        Doc patch = new Doc();
        patch.setId(docId);
        patch.setSecurityLevelCode(target.levelCode());
        // 人工设定的密级必须把来源改成 MANUAL：否则这份文档的密级会一直显示成
        // "策略推导"，而下一次有人改策略时，谁也说不清它到底该不该跟着变
        patch.setSecurityLevelSource(SRC_MANUAL);
        docMapper.updateById(patch);

        log.info("密级变更 docId={} {} → {} by={} reason={}",
                docId, current == null ? "(空)" : current.levelCode(), target.levelCode(),
                UserContext.get(), reason);
        return get(docId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String assignOnCreate(Long docId, String manualLevelCode) {
        Doc doc = requireDoc(docId);
        if (org.springframework.util.StringUtils.hasText(doc.getSecurityLevelCode())) {
            // 已经落过密级就不动：自动定级是"替没做选择的人填一个默认值"，不是"纠正已有的结论"
            return doc.getSecurityLevelCode();
        }
        String level;
        String source;
        if (org.springframework.util.StringUtils.hasText(manualLevelCode)) {
            level = findLevel(manualLevelCode.trim()).levelCode();
            source = SRC_MANUAL;
        } else {
            String derived = deriveFromPolicy(doc, latestRevision(docId));
            if (derived == null) {
                // 策略没命中就不写：留空 + 读取时走兜底，与"策略推导出最低密级"
                // 是两种不同的状态，不能都记成同一个值
                return null;
            }
            level = security.isPublicDemo() ? readableByCaller(derived) : derived;
            source = SRC_POLICY;
        }
        Doc patch = new Doc();
        patch.setId(docId);
        patch.setSecurityLevelCode(level);
        patch.setSecurityLevelSource(source);
        docMapper.updateById(patch);
        log.info("文档密级落库 docId={} level={} source={}", docId, level, source);
        return level;
    }

    @Override
    @Transactional
    public DocSecurityVO downgrade(Long docId, String levelCode, String changeNo) {
        Doc doc = requireDoc(docId);
        SecurityLevelVO target = findLevel(levelCode);
        SecurityLevelVO current = findLevelOrNull(effectiveLevelCode(docId));
        if (current == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "该文档当前没有生效的密级，无从降密：" + docId);
        }
        if (target.rank() >= current.rank()) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "目标密级 " + target.levelCode() + "（rank " + target.rank() + "）不低于当前密级 "
                            + current.levelCode() + "（rank " + current.rank()
                            + "）。这个入口只做降密；升密直接用设置密级，不需要变更单");
        }

        // 版本级密级会盖住文档级（UC-DOC-04 AC-5）。此时改文档级是"改了等于没改"，
        // 而这比报错更糟：操作人看到返回成功，以为降完了。
        DocRevision latest = latestRevision(docId);
        if (latest != null && org.springframework.util.StringUtils.hasText(latest.getSecurityLevelCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "该文档最新版本带有版本级密级 " + latest.getSecurityLevelCode()
                            + "，它会覆盖文档级密级。请先处理版本级密级，"
                            + "否则本次降密不会体现在任何一次取值里");
        }

        ChangeItem order = requireApprovedChange(changeNo);
        requireChangeCoversDoc(order, docId);

        Doc patch = new Doc();
        patch.setId(docId);
        patch.setSecurityLevelCode(target.levelCode());
        patch.setSecurityLevelSource(SRC_MANUAL);
        docMapper.updateById(patch);

        // ★ 降密进审计，且审计里带上变更单号。
        //   半年后問"这份图纸为什么从机密变成内部"，唯一能回答的就是这一行 ——
        //   变更单本身不会记录它改了什么字段。
        try (var scope = auditService.scope()) {
            auditService.human("DOWNGRADE_SECURITY", AclTargets.DOC, docId, doc.getDocNumber(),
                    AuditService.kv("from", current.levelCode(), "to", target.levelCode(),
                            "changeNo", order.getChangeNo(), "changeId", order.getId()));
        }
        log.info("文档密级下调 docId={} {} → {} changeNo={} by={}",
                docId, current.levelCode(), target.levelCode(), changeNo, UserContext.get());
        return get(docId);
    }

    /** 真正生效的密级编码（版本级 → 文档级 → 策略推导 → 兜底），与 {@link #get} 同一套取值顺序。 */
    private String effectiveLevelCode(Long docId) {
        return get(docId).levelCode();
    }

    /** Lowering a security level needs an approved change order; this finds and checks it. */
    private ChangeItem requireApprovedChange(String changeNo) {
        if (!org.springframework.util.StringUtils.hasText(changeNo)) {
            throw BizException.of(ErrorCode.DOC_DOWNGRADE_NEEDS_CHANGE,
                    "降密必须指定变更单号 —— 不指定等于允许任何人直接改字段");
        }
        ChangeItem item = changeItemMapper.selectOne(Wrappers.<ChangeItem>lambdaQuery()
                .eq(ChangeItem::getTenantId, TenantContext.get())
                .eq(ChangeItem::getChangeNo, changeNo.trim())
                .eq(ChangeItem::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (item == null) {
            throw BizException.of(ErrorCode.DOC_DOWNGRADE_NEEDS_CHANGE,
                    "变更单不存在：" + changeNo + "（降密必须挂在一张真实存在的变更单上）");
        }
        String state = item.getStateCode() == null ? "" : item.getStateCode().toUpperCase();
        if (!DOWNGRADE_ALLOWED_STATES.contains(state)) {
            throw BizException.of(ErrorCode.DOC_DOWNGRADE_NEEDS_CHANGE,
                    "变更单 " + changeNo + " 当前状态 " + item.getStateCode() + "，不能作为降密依据。"
                            + "允许的状态：" + DOWNGRADE_ALLOWED_STATES
                            + " —— 尚未批准的单子不代表任何人的意见");
        }
        return item;
    }

    /**
     * 校验这份文档（或它的某个版本）在这张变更单的影响项里。
     *
     * <p>为什么不能"单子存在就行"：那允许拿一张做别的事的变更单给任意文档降密，
     * 变更流程会退化成一个随手可得的通行条。要求"在影响项里"，
     * 才让"影响面评估过"这件事有据可查 —— 影响项正是评估的产物。
     */
    private void requireChangeCoversDoc(ChangeItem order, Long docId) {
        List<Long> candidates = new ArrayList<>();
        candidates.add(docId);
        for (DocRevision r : revisionMapper.selectList(Wrappers.<DocRevision>lambdaQuery()
                .select(DocRevision::getId)
                .eq(DocRevision::getDocId, docId)
                .eq(DocRevision::getDeletedAt, 0L))) {
            candidates.add(r.getId());
        }
        // 注意：change_affected_item 没有 deleted_at 列（V1_0 建表时就如此），
        // 这里也就没有"未删除"这个条件 —— 影响项随变更单整体撤，不做行级软删。
        long hit = affectedItemMapper.selectCount(Wrappers.<ChangeAffectedItem>lambdaQuery()
                .eq(ChangeAffectedItem::getChangeId, order.getId())
                .in(ChangeAffectedItem::getTargetType, List.of("DOC", "DOC_REVISION"))
                .in(ChangeAffectedItem::getTargetId, candidates));
        if (hit == 0) {
            throw BizException.of(ErrorCode.DOC_DOWNGRADE_NEEDS_CHANGE,
                    "文档 " + docId + " 不在变更单 " + order.getChangeNo() + " 的受影响对象里。"
                            + "请先把这份文档加入该单的影响项（影响面要在执行前被评估过）");
        }
    }

    @Override
    public SecurityLevelVO myClearance() {
        Long userId = UserContext.get();
        if (userId == null) {
            return SecurityLevelVO.unknown("PUBLIC", "未登录");
        }
        SysUser user = userMapper.selectById(userId);
        String code = user == null ? null : user.getClearanceLevel();
        if (!org.springframework.util.StringUtils.hasText(code)) {
            // 没配密级的人按最低算 —— 默认开放还是默认收紧？
            // 取"最低"：配了 pertenece 的人会被"上限"挡住，但没配过的人不至于连公开文档都打不开。
            // 反过来（默认最高）的故障形态是"所有人突然看不了任何文档"，那更难排查。
            return SecurityLevelVO.unknown("PUBLIC", "未配密级");
        }
        SecurityLevelVO lv = findLevelOrNull(code);
        return lv == null ? SecurityLevelVO.unknown(code, code) : lv;
    }

    @Override
    public void requireReadable(Long docId) {
        DocSecurityVO vo = get(docId);
        if (!vo.permitted()) {
            throw new BizException(ErrorCode.DOC_SECURITY_DENIED,
                    "文档密级 " + vo.levelName() + "（rank " + vo.rank() + "）高于你的密级上限 "
                            + vo.callerLevelCode() + "（rank " + vo.callerRank() + "）");
        }
    }

    @Override
    public void requireReadableByFile(Long fileId) {
        if (fileId == null) {
            return;
        }
        // 一份物理文件可能被多个文档引用（vault_file 有 ref_count，内容寻址去重）。
        // 只要它属于其中任何一个文档，就必须满足那个文档的密级 ——
        // 取"全部都要通过"而不是"通过任意一个即可"，因为放行一次就等于放行了内容。
        for (Long docId : docIdsOwningFile(fileId)) {
            requireReadable(docId);
        }
    }

    @Override
    public void requireFilePermission(Long fileId) {
        long userId = UserContext.get();
        if (aclService.can(userId, AclTargets.FILE, 0L, PermBits.READ)) {
            return;
        }
        List<Long> docIds = docIdsOwningFile(fileId);
        boolean readable = !docIds.isEmpty() && aclService.resolvePermBitsBatch(userId, AclTargets.DOC, docIds)
                .values().stream().allMatch(bits -> PermBits.has(bits, PermBits.READ));
        if (!readable) {
            aclService.requireDomainPerm(userId, AclTargets.FILE, PermBits.READ);
        }
    }

    /** 以该文件为主文件的文档 id 集合（去重）。 */
    private List<Long> docIdsOwningFile(Long fileId) {
        List<Long> revIds = iterationMapper.selectList(Wrappers.<DocIteration>lambdaQuery()
                        .select(DocIteration::getDocRevisionId)
                        .eq(DocIteration::getPrimaryFileId, fileId)
                        .eq(DocIteration::getDeletedAt, 0L))
                .stream().map(DocIteration::getDocRevisionId).distinct().toList();
        if (revIds.isEmpty()) {
            return List.of();
        }
        return revisionMapper.selectList(Wrappers.<DocRevision>lambdaQuery()
                        .select(DocRevision::getDocId)
                        .in(DocRevision::getId, revIds)
                        .eq(DocRevision::getDeletedAt, 0L))
                .stream().map(DocRevision::getDocId).distinct().toList();
    }

    @Override
    public String watermarkText(Long docId) {
        // ★ 能力开关是**总闸**，必须先判。放在"策略命中之后"判断是错的：
        //   策略没命中时还有一条"密级自带 watermark 标记"的兜底分支，
        //   那条分支会绕过开关 —— 于是"关掉水印能力"的实际效果是
        //   "水印文案模板没了、但水印还在"，客户看到的是半个关掉的开关。
        //   关能力必须等于"什么都不加"。
        if (!capabilityService.isEffective(CAP_DOC_WATERMARK)) {
            return null;
        }
        Doc doc = requireDoc(docId);
        DocSecurityVO sec = get(docId);
        DocRevision rev = latestRevision(docId);

        Map<String, Object> ctx = new HashMap<>();
        ctx.put("docCategory", doc.getDocCategory());
        ctx.put("securityLevel", sec.levelCode());
        ctx.put("state", rev == null ? null : rev.getStateCode());

        PolicyDecisionVO decision = policyService.evaluate(
                new PolicyEvalCmd("WATERMARK", "DOCUMENT", ctx));
        String template = null;
        if (decision != null && decision.mergedAction() != null) {
            Object t = decision.mergedAction().get("template");
            if (t != null) {
                template = t.toString();
            }
        }
        // 密级自带的 watermark 标记也要算：策略没命中不代表可以不加水印，
        // 这两句话的关系是"任一满足"，不是"策略优先"。
        if (template == null) {
            SecurityLevelVO level = findLevelOrNull(sec.levelCode());
            if (level != null && level.watermark()) {
                template = sec.levelName() + " ${userName} ${yyyyMMdd}";
            }
        }
        return template == null ? null : renderTemplate(template);
    }

    @Override
    public boolean printNeedsApproval(Long docId) {
        Doc doc = requireDoc(docId);
        DocRevision rev = latestRevision(docId);
        return decidePrintApproval(doc, rev, findLevelOrNull(get(docId).levelCode()));
    }

    // ------------------------------------------------------------------
    // 内部：取值与判定
    // ------------------------------------------------------------------

    /** Whether printing needs approval: by the level itself, otherwise by policy. */
    private boolean decidePrintApproval(Doc doc, DocRevision rev, SecurityLevelVO level) {
        boolean byLevel = level != null && level.printApproval();
        if (byLevel) {
            return true;
        }
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("docCategory", doc.getDocCategory());
        ctx.put("securityLevel", level == null ? null : level.levelCode());
        ctx.put("state", rev == null ? null : rev.getStateCode());
        PolicyDecisionVO decision = policyService.evaluate(
                new PolicyEvalCmd("PRINT", "DOCUMENT", ctx));
        if (decision != null && Boolean.TRUE.equals(decision.requireApproval())) {
            return true;
        }
        return decision != null && decision.mergedAction() != null
                && Boolean.parseBoolean(String.valueOf(decision.mergedAction().get("requireApproval")));
    }

    /**
     * The visitors of the public demo share one account, so a level above its clearance would lock them
     * out of the document they have just uploaded. Such a level is lowered to the clearance.
     */
    private String readableByCaller(String levelCode) {
        SecurityLevelVO level = findLevel(levelCode);
        SecurityLevelVO clearance = myClearance();
        return level.needClearance() && level.rank() > clearance.rank() ? clearance.levelCode() : levelCode;
    }

    /** 策略推导的密级（没有返回 null —— null 与"推导成最低"是两回事，调用方要能区分）。 */
    private String deriveFromPolicy(Doc doc, DocRevision rev) {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("docCategory", doc.getDocCategory());
        ctx.put("state", rev == null ? null : rev.getStateCode());
        PolicyDecisionVO decision = policyService.evaluate(
                new PolicyEvalCmd("SECURITY", "DOCUMENT", ctx));
        if (decision == null || decision.mergedAction() == null) {
            return null;
        }
        Object v = decision.mergedAction().get("defaultLevel");
        return v == null ? null : v.toString();
    }

    private String renderTemplate(String template) {
        Long userId = UserContext.get();
        String userName = "anonymous";
        if (userId != null) {
            SysUser u = userMapper.selectById(userId);
            if (u != null) {
                userName = org.springframework.util.StringUtils.hasText(u.getDisplayName())
                        ? u.getDisplayName() : u.getUsername();
            }
        }
        return template
                .replace("${userName}", userName)
                .replace("${userId}", String.valueOf(userId))
                .replace("${yyyyMMdd}", LocalDateTime.now().format(YYYYMMDD));
    }

    private SecurityLevelVO findLevel(String levelCode) {
        SecurityLevelVO lv = findLevelOrNull(levelCode);
        return lv == null ? SecurityLevelVO.unknown(levelCode, levelCode) : lv;
    }

    private SecurityLevelVO findLevelOrNull(String levelCode) {
        if (!org.springframework.util.StringUtils.hasText(levelCode)) {
            return null;
        }
        return levels().stream()
                .filter(l -> Objects.equals(l.levelCode(), levelCode))
                .findFirst().orElse(null);
    }

    private String lowestLevelCode() {
        List<SecurityLevelVO> all = levels();
        if (all.isEmpty()) {
            return "PUBLIC";
        }
        return all.get(0).levelCode();
    }

    private DocRevision latestRevision(Long docId) {
        return revisionMapper.selectOne(Wrappers.<DocRevision>lambdaQuery()
                .eq(DocRevision::getDocId, docId)
                .eq(DocRevision::getLatest, true)
                .last("LIMIT 1"));
    }

    private Doc requireDoc(Long docId) {
        Doc doc = docMapper.selectOne(Wrappers.<Doc>lambdaQuery()
                .eq(Doc::getId, docId)
                .eq(Doc::getDeletedAt, 0L));
        if (doc == null) {
            throw new BizException(ErrorCode.DOC_NOT_FOUND, "文档不存在：" + docId);
        }
        return doc;
    }

    /**
     * Reads a level from its dictionary entry. Broken JSON is logged and treated as having no
     * restrictions flags.
     */
    private SecurityLevelVO toLevel(MdDict d) {
        JsonNode ext;
        try {
            ext = objectMapper.readTree(
                    org.springframework.util.StringUtils.hasText(d.getExtJson()) ? d.getExtJson() : "{}");
        } catch (Exception e) {
            // ext_json 写坏的字典不能让整个密级清单挂掉 —— 但也**不能静默当成没有语义**：
            // watermark/needClearance 取 false 意味着这条密级会被当"公开"处理，
            // 所以必须打日志，让脏数据在下一个巡检周期里露出来。
            log.warn("SECURITY_LEVEL 字典 ext_json 不是合法 JSON，按无语义处理：{} / {}",
                    d.getDictCode(), d.getExtJson());
            ext = objectMapper.createObjectNode();
        }
        return new SecurityLevelVO(
                d.getDictCode(),
                d.getDictLabel(),
                ext.path("rank").asInt(SecurityLevelVO.UNKNOWN_RANK),
                ext.path("watermark").asBoolean(false),
                ext.path("needClearance").asBoolean(false),
                ext.path("printApproval").asBoolean(false),
                !Boolean.FALSE.equals(d.getEnabled()));
    }
}
