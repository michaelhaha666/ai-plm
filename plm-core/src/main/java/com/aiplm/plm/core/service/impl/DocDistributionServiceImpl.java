package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.DocDistribution;
import com.aiplm.plm.core.domain.DocDistributionTarget;
import com.aiplm.plm.core.domain.DocRevision;
import com.aiplm.plm.core.domain.MdAccessPolicy;
import com.aiplm.plm.core.domain.SysRole;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.domain.SysUserRole;
import com.aiplm.plm.core.dto.DistributionVO;
import com.aiplm.plm.core.dto.DistTargetVO;
import com.aiplm.plm.core.dto.PolicyDecisionVO;
import com.aiplm.plm.core.dto.PolicyEvalCmd;
import com.aiplm.plm.core.dto.SaveDistributionCmd;
import com.aiplm.plm.core.mapper.DocDistributionMapper;
import com.aiplm.plm.core.mapper.DocDistributionTargetMapper;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.DocRevisionMapper;
import com.aiplm.plm.core.mapper.MdAccessPolicyMapper;
import com.aiplm.plm.core.mapper.SysRoleMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.mapper.SysUserRoleMapper;
import com.aiplm.plm.core.plugin.PluginRegistry;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AccessPolicyService;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.DocDistributionService;
import com.aiplm.plm.core.service.DocSecurityService;
import com.aiplm.plm.core.service.NumberGeneratorService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * @see DocDistributionService 的三条纪律：锁版本 / 密级快照 / 回收必须填理由。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocDistributionServiceImpl implements DocDistributionService {

    private static final String CAP = "DOC_DISTRIBUTION";

    static final String S_DRAFT = "DRAFT";
    static final String S_ISSUED = "ISSUED";
    static final String S_PARTIAL = "PARTIAL";
    static final String S_CLOSED = "CLOSED";
    static final String S_CANCELLED = "CANCELLED";

    static final String A_PENDING = "PENDING";
    static final String A_DELIVERED = "DELIVERED";
    static final String A_ACKED = "ACKED";
    static final String A_RECALLED = "RECALLED";

    private final DocDistributionMapper distMapper;
    private final DocDistributionTargetMapper targetMapper;
    private final DocRevisionMapper revisionMapper;
    private final DocMapper docMapper;
    private final MdAccessPolicyMapper policyMapper;
    private final SysRoleMapper roleMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysUserMapper userMapper;
    private final NumberGeneratorService numbers;
    private final DocSecurityService securityService;
    private final AccessPolicyService policyService;
    private final CapabilityService capabilityService;
    private final AclService aclService;
    private final AuditService auditService;
    private final PluginRegistry pluginRegistry;

    // ---------------- 写 ----------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DistributionVO create(SaveDistributionCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.UPDATE);
        capabilityService.requireEffective(CAP);

        long tenantId = TenantContext.get();
        DocDistribution e = new DocDistribution();
        e.setTenantId(tenantId);
        e.setDistNo(numbers.generate("DIST_NUMBER"));
        String channel = nvl(cmd.channelCode(), "SYSTEM").toUpperCase();
        // ★ 通知通道的依赖在这里校验，而不是挂在能力上（V1_26 的说明）：
        //   SYSTEM（站内签收）与 PRINT（纸质、线下）都不需要外部通道，
        //   只有 EMAIL / OA 是真的要往外推 —— 那时没有可用实现就必须明确失败，
        //   绝不能记一行"已发放"了事（那等于造一份假的干净台账）。
        requireChannel(channel);
        e.setTriggerType(nvl(cmd.triggerType(), "MANUAL").toUpperCase());
        e.setChannelCode(channel);
        e.setChangeId(parseId(cmd.changeId()));
        e.setRemark(cmd.remark());
        e.setState(S_DRAFT);
        e.setDeletedAt(0L);
        e.setCreatedBy(UserContext.get());
        // ★ 密级快照取自"版本 → 文档"的判定结果，不是直接抄 doc 的列：
        //   判定要考虑版本级覆盖与策略推导，抄列会漏掉这两层。
        e.setSecurityLevelCode(snapshotLevel(cmd.targets()));
        distMapper.insert(e);

        int seq = 0;
        for (SaveDistributionCmd.Target t : cmd.targets()) {
            Long revId = parseId(t.docRevisionId());
            requireRevision(revId);
            requireGrantee(t);
            DocDistributionTarget g = new DocDistributionTarget();
            g.setTenantId(tenantId);
            g.setDistributionId(e.getId());
            g.setDocRevisionId(revId);
            g.setCopyNo(StringUtils.hasText(t.copyNo()) ? t.copyNo() : (e.getDistNo() + "-" + (++seq)));
            g.setGranteeType(t.granteeType().toUpperCase());
            g.setGranteeId(parseId(t.granteeId()));
            g.setGranteeName(t.granteeName());
            g.setAckState(A_PENDING);
            targetMapper.insert(g);
        }

        try (var scope = auditService.scope()) {
            auditService.human("CREATE_DISTRIBUTION", AclTargets.DOC, e.getId(), e.getDistNo(),
                    kv("targets", cmd.targets().size(), "channel", e.getChannelCode()));
        }
        return get(e.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DistributionVO issue(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.UPDATE);
        capabilityService.requireEffective(CAP);
        DocDistribution e = requireDist(id);
        if (!S_DRAFT.equals(e.getState())) {
            throw BizException.of(ErrorCode.DIST_STATE_INVALID,
                    "只有草稿态的发放单可以发放，当前状态：" + e.getState());
        }
        // 密级不够的人不该能把副本发出去 —— 分发通道是密级管控最容易漏的一个出口
        for (DocDistributionTarget t : targetsOf(id)) {
            DocRevision rev = revisionMapper.selectById(t.getDocRevisionId());
            if (rev != null) {
                securityService.requireReadable(rev.getDocId());
            }
        }
        LocalDateTime now = LocalDateTime.now();
        distMapper.update(null, Wrappers.<DocDistribution>lambdaUpdate()
                .eq(DocDistribution::getId, id)
                .set(DocDistribution::getState, S_ISSUED)
                .set(DocDistribution::getIssuedAt, now)
                .set(DocDistribution::getIssuedBy, UserContext.get()));
        targetMapper.update(null, Wrappers.<DocDistributionTarget>lambdaUpdate()
                .eq(DocDistributionTarget::getDistributionId, id)
                .eq(DocDistributionTarget::getAckState, A_PENDING)
                .isNull(DocDistributionTarget::getRecallAt)
                .set(DocDistributionTarget::getAckState, A_DELIVERED));

        try (var scope = auditService.scope()) {
            auditService.human("ISSUE_DISTRIBUTION", AclTargets.DOC, id, e.getDistNo(),
                    kv("issuedAt", now));
        }
        // ★ 发完之后立刻按"有没有人没签收"回写一次状态：
        //   刚发出去的单子一份都没签收，按 UC-DOC-05 AC-5 就是 PARTIAL。
        //   不回写的话它会显示成 ISSUED（"全都办妥了"），
        //   而事实是"还没人签收" —— 这正是这一列要告诉文档管理员的事。
        refreshState(id);
        return get(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DistTargetVO ack(Long targetId) {
        DocDistributionTarget t = requireTarget(targetId);
        if (A_RECALLED.equals(t.getAckState())) {
            throw BizException.of(ErrorCode.DIST_STATE_INVALID, "该副本已被回收，不能签收");
        }
        if (A_ACKED.equals(t.getAckState())) {
            throw BizException.of(ErrorCode.DIST_STATE_INVALID, "该副本已签收，不要重复签收");
        }
        // ★ 未发放（PENDING）不能签收：副本此刻还没离开发放人手里，
        //   允许签收会让台账出现"已签收但根本没发过"的记录 —— 而签收是要拿去对账的。
        if (!A_DELIVERED.equals(t.getAckState())) {
            throw BizException.of(ErrorCode.DIST_ACK_BEFORE_ISSUE,
                    "该副本当前状态为 " + t.getAckState() + "，只有已送达（DELIVERED）的副本可以签收");
        }
        if (!isMyTarget(t)) {
            throw BizException.of(ErrorCode.FORBIDDEN,
                    "这份副本不是发给你的（发给：" + describeGrantee(t) + "）");
        }
        LocalDateTime now = LocalDateTime.now();
        targetMapper.update(null, Wrappers.<DocDistributionTarget>lambdaUpdate()
                .eq(DocDistributionTarget::getId, targetId)
                .set(DocDistributionTarget::getAckState, A_ACKED)
                .set(DocDistributionTarget::getAckAt, now)
                .set(DocDistributionTarget::getAckBy, UserContext.get()));

        try (var scope = auditService.scope()) {
            auditService.human("ACK_DISTRIBUTION", AclTargets.DOC, t.getDistributionId(), t.getCopyNo(),
                    kv("targetId", targetId));
        }
        refreshState(t.getDistributionId());
        return toTargetVO(requireTarget(targetId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DistTargetVO recall(Long targetId, String reason) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.UPDATE);
        if (!StringUtils.hasText(reason)) {
            throw BizException.of(ErrorCode.DIST_RECALL_REASON_REQUIRED,
                    "回收必须填写理由：回收是要拿去对账的动作，没理由的回收在台账上无法解释");
        }
        DocDistributionTarget t = requireTarget(targetId);
        if (A_RECALLED.equals(t.getAckState())) {
            throw BizException.of(ErrorCode.DIST_STATE_INVALID, "该副本已被回收");
        }
        LocalDateTime now = LocalDateTime.now();
        targetMapper.update(null, Wrappers.<DocDistributionTarget>lambdaUpdate()
                .eq(DocDistributionTarget::getId, targetId)
                .set(DocDistributionTarget::getAckState, A_RECALLED)
                .set(DocDistributionTarget::getRecallAt, now)
                .set(DocDistributionTarget::getRecallReason, reason));

        try (var scope = auditService.scope()) {
            auditService.human("RECALL_DISTRIBUTION", AclTargets.DOC, t.getDistributionId(), t.getCopyNo(),
                    kv("reason", reason));
        }
        refreshState(t.getDistributionId());
        return toTargetVO(requireTarget(targetId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<DistTargetVO> markSupersededForRecall(Long oldDocRevisionId, String reason) {
        List<DocDistributionTarget> rows = targetMapper.selectList(Wrappers.<DocDistributionTarget>lambdaQuery()
                .eq(DocDistributionTarget::getTenantId, TenantContext.get())
                .eq(DocDistributionTarget::getDocRevisionId, oldDocRevisionId)
                .isNull(DocDistributionTarget::getRecallAt)
                // 还没发出（PENDING）的副本在发放人手里，谈不上回收；已回收的不重复标
                .in(DocDistributionTarget::getAckState, A_DELIVERED, A_ACKED));
        LocalDateTime now = LocalDateTime.now();
        List<DistTargetVO> out = new ArrayList<>();
        for (DocDistributionTarget t : rows) {
            int n = targetMapper.update(null, Wrappers.<DocDistributionTarget>lambdaUpdate()
                    .eq(DocDistributionTarget::getId, t.getId())
                    .isNull(DocDistributionTarget::getRecallAt)
                    .set(DocDistributionTarget::getRecallAt, now)
                    .set(DocDistributionTarget::getRecallReason, reason));
            if (n == 1) {
                out.add(toTargetVO(requireTarget(t.getId())));
            }
        }
        if (!out.isEmpty()) {
            try (var scope = auditService.scope()) {
                auditService.human("MARK_RECALL_SUPERSEDED", AclTargets.DOC, oldDocRevisionId, null,
                        kv("copies", out.size(), "reason", reason));
            }
        }
        return out;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DistributionVO close(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.UPDATE);
        DocDistribution e = requireDist(id);
        if (!S_ISSUED.equals(e.getState()) && !S_PARTIAL.equals(e.getState())) {
            throw BizException.of(ErrorCode.DIST_STATE_INVALID,
                    "只有已发放（或部分签收）的发放单可以结案，当前状态：" + e.getState());
        }
        distMapper.update(null, Wrappers.<DocDistribution>lambdaUpdate()
                .eq(DocDistribution::getId, id)
                .set(DocDistribution::getState, S_CLOSED)
                .set(DocDistribution::getClosedAt, LocalDateTime.now()));
        try (var scope = auditService.scope()) {
            auditService.human("CLOSE_DISTRIBUTION", AclTargets.DOC, id, e.getDistNo(), null);
        }
        return get(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DistributionVO cancel(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.UPDATE);
        DocDistribution e = requireDist(id);
        if (S_CLOSED.equals(e.getState())) {
            throw BizException.of(ErrorCode.DIST_STATE_INVALID, "已结案的发放单不能作废");
        }
        // ★ 已签收且未回收的副本存在时拒绝整单作废：那些副本此刻正躺在别人桌上，
        //   整单作废会让它们在台账上凭空消失 —— 这是外审一定能挑出来的问题。
        long live = targetMapper.selectCount(Wrappers.<DocDistributionTarget>lambdaQuery()
                .eq(DocDistributionTarget::getDistributionId, id)
                .eq(DocDistributionTarget::getAckState, A_ACKED)
                .isNull(DocDistributionTarget::getRecallAt));
        if (live > 0) {
            throw BizException.of(ErrorCode.DIST_STATE_INVALID,
                    "还有 " + live + " 份副本已签收且未回收，请先逐份回收再作废整单");
        }
        distMapper.update(null, Wrappers.<DocDistribution>lambdaUpdate()
                .eq(DocDistribution::getId, id)
                .set(DocDistribution::getState, S_CANCELLED));
        try (var scope = auditService.scope()) {
            auditService.human("CANCEL_DISTRIBUTION", AclTargets.DOC, id, e.getDistNo(), null);
        }
        return get(id);
    }

    // ---------------- 读 ----------------

    @Override
    public DistributionVO get(Long id) {
        DocDistribution e = requireDist(id);
        List<DocDistributionTarget> targets = targetsOf(id);
        int acked = 0;
        int recalled = 0;
        for (DocDistributionTarget t : targets) {
            if (A_ACKED.equals(t.getAckState())) {
                acked++;
            }
            if (A_RECALLED.equals(t.getAckState())) {
                recalled++;
            }
        }
        // 分母 = 未回收的副本数：已回收的不再计入待签收基数
        int pending = (int) targets.size() - recalled;
        String policyCode = e.getPolicyId() == null ? null : policyCodeOf(e.getPolicyId());
        return new DistributionVO(
                str(e.getId()), e.getDistNo(), str(e.getPolicyId()), policyCode,
                e.getTriggerType(), e.getState(), e.getChannelCode(), e.getSecurityLevelCode(),
                str(e.getChangeId()), e.getIssuedAt(), str(e.getIssuedBy()), e.getClosedAt(),
                e.getRemark(), targets.size(), acked, recalled, pending,
                targets.stream().map(this::toTargetVO).toList(), e.getCreatedAt());
    }

    @Override
    public List<DistTargetVO> unacked(Long distributionId) {
        requireDist(distributionId);
        return targetsOf(distributionId).stream()
                // ★ 只列"已发出、还没签收、也还没被收回"的：
                //   已回收的副本催签没有意义（实物已经不在收件人手上），
                //   而把它算进"未签收"会让清单永远清不空
                .filter(t -> A_PENDING.equals(t.getAckState()) || A_DELIVERED.equals(t.getAckState()))
                .map(this::toTargetVO)
                .toList();
    }

    @Override
    public List<DistributionVO> list(String state, Long docRevisionId, Long changeId) {
        long tenantId = TenantContext.get();
        List<Long> distIds = null;
        if (docRevisionId != null) {
            distIds = targetMapper.selectList(Wrappers.<DocDistributionTarget>lambdaQuery()
                    .eq(DocDistributionTarget::getTenantId, tenantId)
                    .eq(DocDistributionTarget::getDocRevisionId, docRevisionId))
                    .stream().map(DocDistributionTarget::getDistributionId).distinct().toList();
            if (distIds.isEmpty()) {
                return List.of();
            }
        }
        var q = Wrappers.<DocDistribution>lambdaQuery()
                .eq(DocDistribution::getTenantId, tenantId)
                .eq(DocDistribution::getDeletedAt, 0L)
                .eq(StringUtils.hasText(state), DocDistribution::getState, state)
                .eq(changeId != null, DocDistribution::getChangeId, changeId)
                .in(distIds != null, DocDistribution::getId, distIds)
                .orderByDesc(DocDistribution::getId);
        return distMapper.selectList(q).stream().map(d -> get(d.getId())).toList();
    }

    @Override
    public List<DistTargetVO> myPending() {
        long tenantId = TenantContext.get();
        long me = UserContext.get();
        List<Long> roleIds = userRoleMapper.selectList(Wrappers.<SysUserRole>lambdaQuery()
                .eq(SysUserRole::getTenantId, tenantId)
                .eq(SysUserRole::getUserId, me)).stream().map(SysUserRole::getRoleId).toList();

        // ★ 拆成两条独立查询而不是一条带 OR 的：
        //   LambdaQueryWrapper 里 OR 与 IN 的括号位置写错**不报错**，
        //   只会静默变成"要么查不到、要么查到全部" —— 后者意味着任何人都能签收别人的副本。
        //   两条简单查询 + 内存过滤，读得懂也审得出来。
        List<DocDistributionTarget> rows = new ArrayList<>();
        rows.addAll(targetMapper.selectList(Wrappers.<DocDistributionTarget>lambdaQuery()
                .eq(DocDistributionTarget::getTenantId, tenantId)
                .eq(DocDistributionTarget::getAckState, A_DELIVERED)
                // ★ 只列"已送达待签收"：未发放（PENDING）的副本此刻还在发放人手里，
                //   出现在"我的待签收"里会诱导人去签收一份根本没发出的副本。
                .isNull(DocDistributionTarget::getRecallAt)
                .eq(DocDistributionTarget::getGranteeType, "USER")
                .eq(DocDistributionTarget::getGranteeId, me)));
        if (!roleIds.isEmpty()) {
            rows.addAll(targetMapper.selectList(Wrappers.<DocDistributionTarget>lambdaQuery()
                    .eq(DocDistributionTarget::getTenantId, tenantId)
                    .eq(DocDistributionTarget::getAckState, A_DELIVERED)
                // ★ 只列"已送达待签收"：未发放（PENDING）的副本此刻还在发放人手里，
                //   出现在"我的待签收"里会诱导人去签收一份根本没发出的副本。
                    .isNull(DocDistributionTarget::getRecallAt)
                    .eq(DocDistributionTarget::getGranteeType, "ROLE")
                    .in(DocDistributionTarget::getGranteeId, roleIds)));
        }
        Set<Long> mine = Set.copyOf(roleIds);
        rows.sort(java.util.Comparator.comparing(DocDistributionTarget::getId));
        return rows.stream().filter(t -> isMyTarget(t, me, mine)).map(this::toTargetVO).toList();
    }

    // ---------------- 自动发放 ----------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DistributionVO autoDistribute(Long docRevisionId, Long changeId) {
        capabilityService.requireEffective(CAP);
        DocRevision rev = requireRevision(docRevisionId);
        Doc doc = docMapper.selectById(rev.getDocId());
        if (doc == null) {
            throw BizException.of(ErrorCode.DOC_NOT_FOUND, "文档不存在：" + rev.getDocId());
        }
        String levelCode = securityService.get(doc.getId()).levelCode();
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("docCategory", doc.getDocCategory());
        ctx.put("state", rev.getStateCode());
        ctx.put("securityLevel", levelCode);

        PolicyDecisionVO d = policyService.evaluate(
                new PolicyEvalCmd("DISTRIBUTION", "DOCUMENT", ctx));
        if (d.hits().isEmpty()) {
            log.info("[DIST] 文档 {} 未命中任何发放策略，不自动发放（policy 共 {} 条启用）",
                    doc.getDocNumber(), d.enabledPolicyCount());
            return null;
        }
        List<SaveDistributionCmd.Target> targets = new ArrayList<>();
        for (PolicyDecisionVO.Hit hit : d.hits()) {
            Object to = hit.action() == null ? null : hit.action().get("distributeTo");
            if (to instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> m) {
                        String type = String.valueOf(m.get("granteeType"));
                        String code = String.valueOf(m.get("granteeCode"));
                        Long gid = "ROLE".equalsIgnoreCase(type) ? roleIdByCode(code) : parseId(code);
                        if (gid == null) {
                            // 角色编码在库里不存在时跳过而不是整单失败：
                            // 策略是数据，客户改名/删角色不该让发布流程挂掉。
                            log.warn("[DIST] 发放策略 {} 的发放对象 {}#{} 无法解析，跳过",
                                    hit.policyCode(), type, code);
                            continue;
                        }
                        targets.add(new SaveDistributionCmd.Target(
                                String.valueOf(docRevisionId), type.toUpperCase(),
                                String.valueOf(gid), null, null));
                    }
                }
            }
        }
        if (targets.isEmpty()) {
            return null;
        }
        Object channel = d.mergedAction() == null ? null : d.mergedAction().get("channel");
        DistributionVO vo = create(new SaveDistributionCmd("AUTO",
                channel == null ? "SYSTEM" : String.valueOf(channel),
                changeId == null ? null : String.valueOf(changeId),
                "策略自动发放：" + d.hits().get(0).policyCode(), targets));
        return issue(vo.id() == null ? null : Long.valueOf(vo.id()));
    }

    // ---------------- 内部 ----------------

    /**
     * 按签收/回收进度回写发放单状态。
     *
     * <p>为什么状态要由系统算而不是人工点：发放单的状态是"这批副本现在什么样"的<b>事实</b>，
     * 让人去维护它，结果一定是状态与副本实际状态不一致 ——
     * 而外审查的就是这两者是否对得上。
     */
    private void refreshState(Long distId) {
        DocDistribution e = requireDist(distId);
        if (S_CANCELLED.equals(e.getState()) || S_CLOSED.equals(e.getState())) {
            return;
        }
        List<DocDistributionTarget> ts = targetsOf(distId);
        // ★ PARTIAL 的判据是「有人还没签收」，不是「有人被回收了」。
        //   PRD UC-DOC-05 AC-5 写的就是"收件人未签收 → state=PARTIAL"。
        //   改用"部分回收"当判据，会把两种完全不同的状态混成一个词：
        //     ① 发出去了、还有人没签（要催签）—— PARTIAL
        //     ② 全都签完了、其中几份被收回（正常收尾）—— 这不该叫"部分"
        //   而②按旧实现也会被判成 PARTIAL，结果是发放单永远回不到"正常"，
        //   文档管理员看列表时无法区分"还没办完"和"办完了收过一批"。
        boolean allSettled = ts.stream().allMatch(t -> A_ACKED.equals(t.getAckState())
                || A_RECALLED.equals(t.getAckState()));
        // ★ 系统**不自动结案**：全部签收完就置 CLOSED 看起来很省事，
        //   但它会堵住之后合法的回收与作废 —— 而"发错了版本、要整批收回"恰恰是
        //   全部签收之后才会发现的事。结案是一个业务判断（"这批的事办完了"），
        //   只能由人来做（close()），系统只负责维护"进行中 / 部分签收"这个事实。
        String next;
        if (S_DRAFT.equals(e.getState())) {
            next = S_DRAFT;
        } else if (!allSettled) {
            next = S_PARTIAL;
        } else {
            next = S_ISSUED;
        }
        if (!next.equals(e.getState())) {
            distMapper.update(null, Wrappers.<DocDistribution>lambdaUpdate()
                    .eq(DocDistribution::getId, distId)
                    .set(DocDistribution::getState, next)
                    .set(S_CLOSED.equals(next), DocDistribution::getClosedAt, LocalDateTime.now()));
        }
    }

    /**
     * 需要真正外推的渠道（EMAIL / OA）必须有可用的通道实现。
     *
     * <p>判定用 {@code PluginRegistry#availablePluginTypes} 而不是"查有没有插件行"：
     * 行里有、但 {@code impl_ref} 解析不出实现，同样发不出去 ——
     * 只查行会让"配了但配错"表现为"已发放"，这是最难发现的一类故障。
     */
    private void requireChannel(String channelCode) {
        if (!"EMAIL".equals(channelCode) && !"OA".equals(channelCode)) {
            return;
        }
        if (!pluginRegistry.availablePluginTypes().contains("NOTIFY_CHANNEL")) {
            throw BizException.of(ErrorCode.DIST_CHANNEL_UNAVAILABLE,
                    "发放渠道 " + channelCode + " 需要通知通道，但 sys_plugin 里没有可解析的 "
                            + "NOTIFY_CHANNEL 实现 —— 换成 SYSTEM（站内签收）或 PRINT（纸质发放），"
                            + "或先登记一条通道插件");
        }
    }

    private boolean isMyTarget(DocDistributionTarget t) {
        long tenantId = TenantContext.get();
        List<Long> roleIds = userRoleMapper.selectList(Wrappers.<SysUserRole>lambdaQuery()
                .eq(SysUserRole::getTenantId, tenantId)
                .eq(SysUserRole::getUserId, UserContext.get()))
                .stream().map(SysUserRole::getRoleId).toList();
        return isMyTarget(t, UserContext.get(), Set.copyOf(roleIds));
    }

    private boolean isMyTarget(DocDistributionTarget t, long me, Set<Long> roleIds) {
        String type = t.getGranteeType();
        if ("USER".equalsIgnoreCase(type)) {
            return t.getGranteeId() != null && t.getGranteeId() == me;
        }
        if ("ROLE".equalsIgnoreCase(type)) {
            return t.getGranteeId() != null && roleIds.contains(t.getGranteeId());
        }
        // EXTERNAL / ORG 没有系统账号与之对应，"是不是我的"只能由发放人判断 ——
        // 这里不猜：外部副本的签收走线下，系统只负责登记。
        return false;
    }

    private String describeGrantee(DocDistributionTarget t) {
        if (StringUtils.hasText(t.getGranteeName())) {
            return t.getGranteeName();
        }
        if (t.getGranteeId() == null) {
            return t.getGranteeType();
        }
        if ("USER".equalsIgnoreCase(t.getGranteeType())) {
            SysUser u = userMapper.selectById(t.getGranteeId());
            return u == null ? ("用户#" + t.getGranteeId()) : nvl(u.getDisplayName(), u.getUsername());
        }
        SysRole r = roleMapper.selectById(t.getGranteeId());
        return r == null ? (t.getGranteeType() + "#" + t.getGranteeId()) : r.getName();
    }

    private Long roleIdByCode(String roleCode) {
        if (!StringUtils.hasText(roleCode)) {
            return null;
        }
        SysRole r = roleMapper.selectOne(Wrappers.<SysRole>lambdaQuery()
                .eq(SysRole::getTenantId, TenantContext.get())
                .eq(SysRole::getRoleCode, roleCode)
                .eq(SysRole::getDeletedAt, 0L)
                .last("LIMIT 1"));
        return r == null ? null : r.getId();
    }

    /** 密级快照取所有发放目标里最高的那一档（发放单是整批发放，定级必须按最高的算） */
    private String snapshotLevel(List<SaveDistributionCmd.Target> targets) {
        String highest = null;
        int highestRank = -1;
        Map<String, Integer> rank = new HashMap<>();
        for (var lv : securityService.levels()) {
            rank.put(lv.levelCode(), lv.rank());
        }
        for (SaveDistributionCmd.Target t : targets) {
            Long revId = parseId(t.docRevisionId());
            DocRevision rev = revId == null ? null : revisionMapper.selectById(revId);
            if (rev == null) {
                continue;
            }
            String code = securityService.get(rev.getDocId()).levelCode();
            if (code == null) {
                continue;
            }
            int r = rank.getOrDefault(code, 0);
            if (r > highestRank) {
                highestRank = r;
                highest = code;
            }
        }
        return highest;
    }

    private DocRevision requireRevision(Long id) {
        if (id == null) {
            throw BizException.of(ErrorCode.DOC_NOT_FOUND, "必须指定具体的文档版本");
        }
        DocRevision r = revisionMapper.selectById(id);
        if (r == null || !r.getDeletedAt().equals(0L)) {
            throw BizException.of(ErrorCode.DOC_NOT_FOUND, "文档版本不存在：" + id);
        }
        return r;
    }

    /** Validates a recipient. External recipients need a name because there is no account to look up. */
    private void requireGrantee(SaveDistributionCmd.Target t) {
        if (t == null || !StringUtils.hasText(t.granteeType())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "发放对象必须指定 granteeType");
        }
        String type = t.granteeType().toUpperCase();
        if (!Set.of("USER", "ROLE", "ORG", "EXTERNAL").contains(type)) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "granteeType 只能是 USER/ROLE/ORG/EXTERNAL，收到：" + type);
        }
        if ("EXTERNAL".equals(type)) {
            if (!StringUtils.hasText(t.granteeName())) {
                throw BizException.of(ErrorCode.PARAM_INVALID,
                        "发放给外部单位时必须填写 granteeName —— 与其得到一个假的干净台账，不如如实记录发给谁");
            }
        } else if (parseId(t.granteeId()) == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "发放对象 " + type + " 必须指定 granteeId");
        }
    }

    private DocDistribution requireDist(Long id) {
        if (id == null) {
            throw BizException.of(ErrorCode.DIST_NOT_FOUND, "发放单 id 不能为空");
        }
        DocDistribution e = distMapper.selectById(id);
        if (e == null || !Objects.equals(e.getTenantId(), TenantContext.get())
                || !Objects.equals(e.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.DIST_NOT_FOUND, "发放单不存在：" + id);
        }
        return e;
    }

    private DocDistributionTarget requireTarget(Long id) {
        if (id == null) {
            throw BizException.of(ErrorCode.DIST_TARGET_NOT_FOUND, "副本 id 不能为空");
        }
        DocDistributionTarget t = targetMapper.selectById(id);
        if (t == null || !Objects.equals(t.getTenantId(), TenantContext.get())) {
            throw BizException.of(ErrorCode.DIST_TARGET_NOT_FOUND, "受控副本不存在：" + id);
        }
        return t;
    }

    private List<DocDistributionTarget> targetsOf(Long distId) {
        return targetMapper.selectList(Wrappers.<DocDistributionTarget>lambdaQuery()
                .eq(DocDistributionTarget::getTenantId, TenantContext.get())
                .eq(DocDistributionTarget::getDistributionId, distId)
                .orderByAsc(DocDistributionTarget::getId));
    }

    private String policyCodeOf(Long policyId) {
        MdAccessPolicy p = policyMapper.selectById(policyId);
        return p == null ? null : p.getPolicyCode();
    }

    private DistTargetVO toTargetVO(DocDistributionTarget t) {
        DocRevision rev = t.getDocRevisionId() == null ? null : revisionMapper.selectById(t.getDocRevisionId());
        Doc doc = rev == null ? null : docMapper.selectById(rev.getDocId());
        return new DistTargetVO(
                str(t.getId()), str(t.getDistributionId()), str(t.getDocRevisionId()), t.getCopyNo(),
                t.getGranteeType(), str(t.getGranteeId()),
                StringUtils.hasText(t.getGranteeName()) ? t.getGranteeName() : describeGrantee(t),
                t.getAckState(), t.getAckAt(), str(t.getAckBy()), str(t.getAckSignatureId()),
                t.getRecallAt(), t.getRecallReason(),
                doc == null ? null : doc.getDocNumber(),
                doc == null ? null : doc.getName(),
                rev == null ? null : rev.getRevision(),
                t.getCreatedAt());
    }

    private static String nvl(String v, String def) {
        return StringUtils.hasText(v) ? v : def;
    }

    private static Long parseId(String v) {
        return StringUtils.hasText(v) ? Long.valueOf(v.trim()) : null;
    }

    private static String str(Long v) {
        return v == null ? null : String.valueOf(v);
    }
}
