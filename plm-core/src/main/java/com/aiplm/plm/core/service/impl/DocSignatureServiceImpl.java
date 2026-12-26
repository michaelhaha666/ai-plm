package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.DocIteration;
import com.aiplm.plm.core.domain.DocRevision;
import com.aiplm.plm.core.domain.DocSignature;
import com.aiplm.plm.core.domain.DocSignSlotRole;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.domain.MdLifecycleState;
import com.aiplm.plm.core.domain.SysPlugin;
import com.aiplm.plm.core.domain.SysRole;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.mapper.DocIterationMapper;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.DocRevisionMapper;
import com.aiplm.plm.core.mapper.DocSignatureMapper;
import com.aiplm.plm.core.mapper.DocSignSlotRoleMapper;
import com.aiplm.plm.core.mapper.MdDictMapper;
import com.aiplm.plm.core.mapper.MdLifecycleStateMapper;
import com.aiplm.plm.core.mapper.SysPluginMapper;
import com.aiplm.plm.core.mapper.SysRoleMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.mapper.SysUserRoleMapper;
import com.aiplm.plm.core.plugin.PluginRegistry;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.DocSignatureService;
import com.aiplm.plm.core.service.VaultFileService;
import com.aiplm.plm.core.spi.SignatureSpi;
import com.aiplm.plm.core.spi.TimestampSpi;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * 电子签章实现。说明见接口注释；实现上的几个"为什么"：
 *
 * <ol>
 *   <li><b>摘要从文件字节现算</b>，不信 {@code vault_file.content_hash}：后者是上传时算的去重键，
 *       blob 在磁盘上被改了它不会变 —— 签章要防的恰恰是这种篡改。</li>
 *   <li><b>能力开关看"开没开"而不是"生效没有"</b>：DOC_SIGN 依赖签名插件，没插件时"不生效"。
 *       若发布闸门只在"生效"时才拦，那么插件一坏，所有图纸就能不签而发 —— 闸门因为环境故障而静默打开。
 *       所以：开着就拦；没有提供者时签不了也发不了，并明确说原因（AC-1）。</li>
 *   <li><b>不加 {@code @Transactional}</b>：签署只写一行；发布闸门在 DocService 的事务里被调用，
 *       抛异常本来就要让发布回滚。</li>
 * </ol>
 */
@Slf4j
@Service
public class DocSignatureServiceImpl implements DocSignatureService {

    private static final String CAP = "DOC_SIGN";
    private static final String DICT = "SIGN_SLOT";
    private static final String V_VALID = "VALID";
    private static final String V_INVALID = "INVALID";
    private static final String V_REVOKED = "REVOKED";
    private static final String V_UNVERIFIED = "UNVERIFIED";

    private final DocMapper docMapper;
    private final DocRevisionMapper revisionMapper;
    private final DocIterationMapper iterationMapper;
    private final DocSignatureMapper signatureMapper;
    private final DocSignSlotRoleMapper slotRoleMapper;
    private final SysRoleMapper roleMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final MdDictMapper dictMapper;
    private final MdLifecycleStateMapper stateMapper;
    private final SysPluginMapper pluginMapper;
    private final SysUserMapper userMapper;
    private final PluginRegistry pluginRegistry;
    private final CapabilityService capabilityService;
    private final VaultFileService vaultFileService;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationContext appContext;

    public DocSignatureServiceImpl(DocMapper docMapper, DocRevisionMapper revisionMapper,
                                   DocIterationMapper iterationMapper, DocSignatureMapper signatureMapper,
                                   DocSignSlotRoleMapper slotRoleMapper, SysRoleMapper roleMapper,
                                   SysUserRoleMapper userRoleMapper,
                                   MdDictMapper dictMapper, MdLifecycleStateMapper stateMapper,
                                   SysPluginMapper pluginMapper, SysUserMapper userMapper,
                                   PluginRegistry pluginRegistry, CapabilityService capabilityService,
                                   VaultFileService vaultFileService, AclService aclService,
                                   AuditService auditService, ObjectMapper objectMapper) {
        this.docMapper = docMapper;
        this.revisionMapper = revisionMapper;
        this.iterationMapper = iterationMapper;
        this.signatureMapper = signatureMapper;
        this.slotRoleMapper = slotRoleMapper;
        this.roleMapper = roleMapper;
        this.userRoleMapper = userRoleMapper;
        this.dictMapper = dictMapper;
        this.stateMapper = stateMapper;
        this.pluginMapper = pluginMapper;
        this.userMapper = userMapper;
        this.pluginRegistry = pluginRegistry;
        this.capabilityService = capabilityService;
        this.vaultFileService = vaultFileService;
        this.aclService = aclService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    // ==================================================================

    @Override
    public SignPanelVO panel(Long docId) {
        aclService.require(UserContext.get(), AclTargets.DOC, docId, PermBits.READ);
        Doc doc = requireDoc(docId);
        DocRevision rev = currentRevision(doc);
        DocIteration it = latestIteration(rev);
        String digest = it.getPrimaryFileId() == null ? null : digestOf(it.getPrimaryFileId());
        Optional<PluginRegistry.Resolved<SignatureSpi>> signer = pluginRegistry.resolve("SIGNATURE", "sign", SignatureSpi.class);
        String problem = signer.isEmpty() ? "请先在插件配置中启用一个签名提供者"
                : signer.get().impl().ready(config(signer.get().pluginCode())) ? null
                : signer.get().impl().notReadyReason(config(signer.get().pluginCode()));
        List<SlotVO> slots = slots(rev, digest);
        return new SignPanelVO(capEnabled(), signer.map(PluginRegistry.Resolved::pluginCode).orElse(null), problem,
                pluginRegistry.resolve("SIGNATURE", "tsa", TimestampSpi.class).isPresent(), digest, slots,
                missing(slots));
    }

    @Override
    public SignatureVO sign(Long docId, String slotCode, String positionJson) {
        long userId = UserContext.get();
        aclService.require(userId, AclTargets.DOC, docId, PermBits.READ);
        if (!capEnabled()) {
            throw BizException.of(ErrorCode.CAPABILITY_DISABLED, "电子签章能力（DOC_SIGN）未启用");
        }
        // ★ AC-1：没有提供者是"环境没就绪"，给可读提示，不是 NullPointer
        PluginRegistry.Resolved<SignatureSpi> signer = pluginRegistry.resolve("SIGNATURE", "sign", SignatureSpi.class)
                .orElseThrow(() -> BizException.of(ErrorCode.PLUGIN_NOT_FOUND, "请先在插件配置中启用一个签名提供者"));
        JsonNode cfg = config(signer.pluginCode());
        if (!signer.impl().ready(cfg)) {
            throw BizException.of(ErrorCode.PLUGIN_NOT_FOUND,
                    "签名提供者 " + signer.pluginCode() + " 未就绪：" + signer.impl().notReadyReason(cfg));
        }
        MdDict slot = slotDict().get(slotCode == null ? "" : slotCode.trim().toUpperCase());
        if (slot == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "未知签署位：" + slotCode + "（字典 SIGN_SLOT）");
        }
        // ★ 权限闸门：签署位必须由绑定角色的人来签。
        //   放在"文档状态"检查之前 —— 签不了这一位的人，不该先看到"已发布不能签"这种误导性提示。
        checkSlotRole(slot, userId);
        Doc doc = requireDoc(docId);
        DocRevision rev = currentRevision(doc);
        if (isReleasedState(rev)) {
            throw BizException.of(ErrorCode.DOC_FROZEN, "已发布版本不能再签署（要改须走变更单升版）");
        }
        DocIteration it = latestIteration(rev);
        if (Boolean.TRUE.equals(it.getCheckedOut())) {
            throw BizException.of(ErrorCode.DOC_FROZEN, "文档正被检出，签了也会随检入失效 —— 请先检入再签");
        }
        if (it.getPrimaryFileId() == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "当前小版本没有文件，无可签内容");
        }
        String digest = digestOf(it.getPrimaryFileId());
        DocSignature live = liveSignature(rev.getId(), slot.getDictCode(), digest);
        if (live != null) {
            throw BizException.of(ErrorCode.CONFLICT, "「" + slot.getDictLabel() + "」位已对当前文件签过（"
                    + live.getSignerName() + "），要重签请先撤销");
        }
        if (StringUtils.hasText(positionJson)) {
            try {
                objectMapper.readTree(positionJson);
            } catch (Exception e) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "签章位置不是合法 JSON：" + positionJson);
            }
        }
        // 毫秒截断到库的精度（datetime(3)）：签名里含时间，校验时读回的值必须与签的时候一字不差
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
        String signerName = displayName(userId);
        SignatureSpi.SignResult r;
        try {
            r = signer.impl().sign(new SignatureSpi.SignRequest(digest, slot.getDictCode(), userId, signerName, now, cfg));
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PLUGIN_RESOLVE_FAILED, "签名提供者 " + signer.pluginCode() + " 签署失败：" + e.getMessage());
        }
        String token = null;
        Optional<PluginRegistry.Resolved<TimestampSpi>> tsa = pluginRegistry.resolve("SIGNATURE", "tsa", TimestampSpi.class);
        if (tsa.isPresent()) {
            // ★ 启用了时间戳就必须拿到（AC-7）；拿不到拒签，不悄悄签一个没有时间戳的
            JsonNode tcfg = config(tsa.get().pluginCode());
            if (!tsa.get().impl().ready(tcfg)) {
                throw BizException.of(ErrorCode.PLUGIN_NOT_FOUND, "已启用可信时间戳但未配置 tsaUrl");
            }
            try {
                token = tsa.get().impl().stamp(digest, tcfg);
            } catch (Exception e) {
                throw BizException.of(ErrorCode.PLUGIN_RESOLVE_FAILED, "可信时间戳申请失败：" + e.getMessage());
            }
        }
        DocSignature s = new DocSignature();
        s.setTenantId(TenantContext.get());
        s.setDocRevisionId(rev.getId());
        s.setDocIterationId(it.getId());
        s.setFileId(it.getPrimaryFileId());
        s.setSlotCode(slot.getDictCode());
        s.setSignerId(userId);
        s.setSignerName(signerName);
        s.setPluginCode(signer.pluginCode());
        s.setAlgoCode(r.algoCode());
        s.setCertSerial(r.certSerial());
        s.setSignatureValue(r.signatureValue());
        s.setContentDigest(digest);
        s.setPositionJson(StringUtils.hasText(positionJson) ? positionJson : null);
        s.setSignedAt(now);
        s.setTimestampToken(token);
        s.setVerifyState(V_VALID);
        s.setVerifiedAt(now);
        s.setDeletedAt(0L);
        s.setCreatedBy(userId);
        s.setUpdatedBy(userId);
        signatureMapper.insert(s);
        try (var scope = auditService.scope()) {
            auditService.human("DOC_SIGN", AclTargets.DOC, doc.getId(), doc.getDocNumber(),
                    kv("slot", slot.getDictCode(), "revision", rev.getRevision(), "plugin", signer.pluginCode(),
                            "digest", digest, "timestamp", token != null));
        }
        return toVO(s, digest);
    }

    @Override
    public List<SignatureVO> verify(Long docId) {
        aclService.require(UserContext.get(), AclTargets.DOC, docId, PermBits.READ);
        DocRevision rev = currentRevision(requireDoc(docId));
        DocIteration it = latestIteration(rev);
        String digest = it.getPrimaryFileId() == null ? null : digestOf(it.getPrimaryFileId());
        List<SignatureVO> out = new ArrayList<>();
        for (DocSignature s : signaturesOf(rev.getId())) {
            if (!V_REVOKED.equals(s.getVerifyState())) {
                String state = judge(s, digest);
                LocalDateTime now = LocalDateTime.now();
                signatureMapper.update(null, Wrappers.<DocSignature>lambdaUpdate()
                        .eq(DocSignature::getId, s.getId())
                        .set(DocSignature::getVerifyState, state)
                        .set(DocSignature::getVerifiedAt, now));
                s.setVerifyState(state);
                s.setVerifiedAt(now);
            }
            out.add(toVO(s, digest));
        }
        return out;
    }

    /**
     * 判定一个签章：
     * ① 被签文件的摘要必须等于"当前文件"的摘要 —— 文件换了（AC-3）或磁盘上的字节被改了，都对不上；
     * ② 签名值交给签它的那个提供者验 —— 签名值 / 签署人 / 时间被改了验不过。
     * 提供者已停用或不在了：①过了也只能判 UNVERIFIED（说不清真假，不说它真）。
     */
    private String judge(DocSignature s, String currentDigest) {
        if (currentDigest == null || !currentDigest.equals(s.getContentDigest())
                || !currentDigest.equals(digestOf(s.getFileId()))) {
            return V_INVALID;
        }
        SysPlugin p = pluginRow(s.getPluginCode());
        Object bean = p == null ? null : beanOf(p);
        if (!(bean instanceof SignatureSpi spi)) {
            return V_UNVERIFIED;
        }
        try {
            boolean ok = spi.verify(new SignatureSpi.VerifyRequest(s.getContentDigest(), s.getSlotCode(), s.getSignerId(),
                    s.getSignedAt(), s.getSignatureValue(), s.getCertSerial(), parse(p.getConfigJson())));
            return ok ? V_VALID : V_INVALID;
        } catch (Exception e) {
            log.warn("签章 {} 校验时提供者 {} 出错", s.getId(), s.getPluginCode(), e);
            return V_UNVERIFIED;
        }
    }

    @Override
    public SignatureVO revoke(Long signatureId) {
        long userId = UserContext.get();
        DocSignature s = signatureMapper.selectOne(Wrappers.<DocSignature>lambdaQuery()
                .eq(DocSignature::getId, signatureId)
                .eq(DocSignature::getTenantId, TenantContext.get())
                .eq(DocSignature::getDeletedAt, 0L));
        if (s == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "签章不存在：" + signatureId);
        }
        if (!java.util.Objects.equals(s.getSignerId(), userId)) {
            throw BizException.of(ErrorCode.FORBIDDEN, "只能撤销本人的签章");
        }
        DocRevision rev = revisionMapper.selectById(s.getDocRevisionId());
        if (rev != null && isReleasedState(rev)) {
            throw BizException.of(ErrorCode.DOC_FROZEN, "已发布版本的签章不可撤销（它是发布依据）");
        }
        signatureMapper.update(null, Wrappers.<DocSignature>lambdaUpdate()
                .eq(DocSignature::getId, signatureId)
                .set(DocSignature::getVerifyState, V_REVOKED)
                .set(DocSignature::getUpdatedBy, userId));
        s.setVerifyState(V_REVOKED);
        try (var scope = auditService.scope()) {
            auditService.human("DOC_SIGN_REVOKE", AclTargets.DOC, rev == null ? null : rev.getDocId(), s.getSlotCode(),
                    kv("signatureId", signatureId));
        }
        return toVO(s, null);
    }

    @Override
    public void requireSignedForRelease(Long docRevisionId) {
        if (!capEnabled()) {
            return;
        }
        DocRevision rev = revisionMapper.selectById(docRevisionId);
        DocIteration it = latestIteration(rev);
        String digest = it.getPrimaryFileId() == null ? null : digestOf(it.getPrimaryFileId());
        List<String> miss = missing(slots(rev, digest));
        if (!miss.isEmpty()) {
            throw BizException.of(ErrorCode.LIFECYCLE_TRANSITION_DENIED,
                    "电子签章未完成，不能发布：缺 " + String.join("、", miss) + " 位对当前文件的有效签章");
        }
    }

    // ==================================================================

    /** 签署位 → 角色 id（一次查全，避免每个位一次 SQL） */
    private Map<String, List<Long>> slotRoleIds() {
        return slotRoleMapper.selectList(Wrappers.<DocSignSlotRole>lambdaQuery()
                        .eq(DocSignSlotRole::getTenantId, TenantContext.get())
                        .eq(DocSignSlotRole::getDeletedAt, 0L))
                .stream().collect(Collectors.groupingBy(DocSignSlotRole::getSlotCode,
                        java.util.LinkedHashMap::new,
                        Collectors.mapping(DocSignSlotRole::getRoleId, Collectors.toList())));
    }

    /** 角色 id → 显示名；查不到就回 id，不要回空串（空串会让错误提示变成"只能由  签"） */
    private List<String> roleNamesOf(Collection<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return List.of();
        }
        Map<Long, String> names = roleMapper.selectBatchIds(roleIds).stream()
                .collect(Collectors.toMap(SysRole::getId, r -> StringUtils.hasText(r.getName()) ? r.getName() : r.getRoleCode()));
        return roleIds.stream().map(id -> names.getOrDefault(id, String.valueOf(id))).toList();
    }

    /**
     * 签署位的角色闸门。
     *
     * <p>三条判定，顺序不能换：
     * <ol>
     *   <li><b>位没有任何绑定 ⇒ 谁都不能签</b>（默认拒绝）。这条最容易被当成"太严"而放行，
     *       但放行的直接后果是回到改之前的状态：任何有读权限的人都能签批准位；</li>
     *   <li>用户角色与绑定角色取交集，空即拒 —— 一人多角色是并集（S4 口径），不取"最高角色"；</li>
     *   <li>ADMIN 不特殊处理。签章是业务行为，管理员能代签就等于绑定不存在；要签就给他挂角色，
     *       那是一次显式授权、留痕，而不是一个隐藏例外。</li>
     * </ol>
     *
     * <p>错误信息里带上"允许的角色"和"我的角色"：客户现场最常见的两个问题是
     * "我为什么签不了"和"该找谁签"，一句话能同时回答掉。
     */
    private void checkSlotRole(MdDict slot, long userId) {
        List<Long> allowed = slotRoleIds().getOrDefault(slot.getDictCode(), List.of());
        if (allowed.isEmpty()) {
            throw BizException.of(ErrorCode.DOC_SIGN_SLOT_FORBIDDEN,
                    "「" + slot.getDictLabel() + "」位还没有配置签署角色，现在谁也签不了；请管理员在签署位配置里绑定角色");
        }
        List<Long> mine = userRoleMapper.findRoleIdsByUserId(userId);
        if (mine == null || mine.stream().noneMatch(allowed::contains)) {
            throw BizException.of(ErrorCode.DOC_SIGN_SLOT_FORBIDDEN,
                    "「" + slot.getDictLabel() + "」位只能由 " + String.join("、", roleNamesOf(allowed))
                            + " 签；你当前的角色是 " + (mine == null || mine.isEmpty() ? "（无）" : String.join("、", roleNamesOf(mine))));
        }
    }

    @Override
    public List<SlotRuleVO> slotRules() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        Map<String, List<Long>> bound = slotRoleIds();
        List<SlotRuleVO> out = new ArrayList<>();
        for (MdDict d : slotDict().values()) {
            List<Long> ids = bound.getOrDefault(d.getDictCode(), List.of());
            JsonNode ext = parse(d.getExtJson());
            out.add(new SlotRuleVO(d.getDictCode(), d.getDictLabel(), ext.path("order").asInt(d.getSortOrder()),
                    ids, roleNamesOf(ids), ext.path("requiredForRelease").asBoolean(false)));
        }
        return out;
    }

    @Override
    public SlotRuleVO saveSlotRule(String slotCode, List<Long> roleIds) {
        long userId = UserContext.get();
        aclService.requireDomainPerm(userId, AclTargets.SYS, PermBits.MANAGE_PERM);
        String code = slotCode == null ? "" : slotCode.trim().toUpperCase();
        MdDict slot = slotDict().get(code);
        if (slot == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "未知签署位：" + slotCode + "（字典 SIGN_SLOT）");
        }
        List<Long> ids = roleIds == null ? List.of()
                : roleIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (!ids.isEmpty()) {
            // 角色必须真实存在：传错的 id 若被静默落库，表现是"配了却没人能签"，很难查
            Map<Long, SysRole> found = roleMapper.selectBatchIds(ids).stream()
                    .filter(r -> r.getDeletedAt() == null || r.getDeletedAt() == 0L)
                    .collect(Collectors.toMap(SysRole::getId, r -> r));
            List<Long> bad = ids.stream().filter(id -> !found.containsKey(id)).toList();
            if (!bad.isEmpty()) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "角色不存在或已删除：" + bad);
            }
        }
        // 整份替换：先软删旧绑定，再插新绑定。
        // 用 deleted_at = 当前毫秒而不是 DELETE —— 授权变更要能回答"以前谁签过这位"。
        long now = System.currentTimeMillis();
        slotRoleMapper.update(null, Wrappers.<DocSignSlotRole>lambdaUpdate()
                .eq(DocSignSlotRole::getTenantId, TenantContext.get())
                .eq(DocSignSlotRole::getSlotCode, code)
                .eq(DocSignSlotRole::getDeletedAt, 0L)
                .set(DocSignSlotRole::getDeletedAt, now)
                .set(DocSignSlotRole::getUpdatedBy, userId));
        for (Long roleId : ids) {
            DocSignSlotRole row = new DocSignSlotRole();
            row.setTenantId(TenantContext.get());
            row.setSlotCode(code);
            row.setRoleId(roleId);
            row.setDeletedAt(0L);
            row.setCreatedBy(userId);
            row.setUpdatedBy(userId);
            slotRoleMapper.insert(row);
        }
        try (var scope = auditService.scope()) {
            // target_id 是 NOT NULL：SYS 域没有具体对象，用 0（与 ACL 的 CONTAINER/0 同义），
            // 被改的是哪个签署位写在 target_name 里
            auditService.human("DOC_SIGN_SLOT_ROLE", AclTargets.SYS, 0L, code,
                    kv("slot", code, "roles", roleNamesOf(ids), "roleIds", ids));
        }
        JsonNode ext = parse(slot.getExtJson());
        return new SlotRuleVO(code, slot.getDictLabel(), ext.path("order").asInt(slot.getSortOrder()),
                ids, roleNamesOf(ids), ext.path("requiredForRelease").asBoolean(false));
    }

    // ==================================================================

    /**
     * State of every signature slot, including whether the current user may sign and whether an
     * earlier signature still matches the file digest.
     */
    private List<SlotVO> slots(DocRevision rev, String digest) {
        Map<String, List<Long>> bound = slotRoleIds();
        List<Long> myRoles = userRoleMapper.findRoleIdsByUserId(UserContext.get());
        if (myRoles == null) {
            myRoles = List.of();
        }
        List<DocSignature> sigs = signaturesOf(rev.getId());
        List<SlotVO> out = new ArrayList<>();
        for (MdDict d : slotDict().values()) {
            JsonNode ext = parse(d.getExtJson());
            // 每位取最新一条：撤销 / 失效的也展示（让人知道为什么要重签）
            DocSignature last = sigs.stream().filter(s -> d.getDictCode().equals(s.getSlotCode()))
                    .reduce((a, b) -> b).orElse(null);
            SignatureVO vo = null;
            if (last != null) {
                if (!V_REVOKED.equals(last.getVerifyState()) && (digest == null || !digest.equals(last.getContentDigest()))) {
                    last.setVerifyState(V_INVALID);   // 展示即判：文件已换，旧章作废
                }
                vo = toVO(last, digest);
            }
            List<Long> slotRoles = bound.getOrDefault(d.getDictCode(), List.of());
            out.add(new SlotVO(d.getDictCode(), d.getDictLabel(), ext.path("order").asInt(d.getSortOrder()),
                    ext.path("requiredForRelease").asBoolean(false), vo, roleNamesOf(slotRoles),
                    // 面板要能直接回答"我能不能签"：让人点了按钮才被拒，是最差的一种提示
                    !slotRoles.isEmpty() && slotRoles.stream().anyMatch(myRoles::contains)));
        }
        return out;
    }

    private static List<String> missing(List<SlotVO> slots) {
        return slots.stream()
                .filter(SlotVO::requiredForRelease)
                .filter(s -> s.signature() == null || !s.signature().currentFile()
                        || V_INVALID.equals(s.signature().verifyState()) || V_REVOKED.equals(s.signature().verifyState()))
                .map(SlotVO::slotName)
                .toList();
    }

    private DocSignature liveSignature(Long revId, String slot, String digest) {
        return signaturesOf(revId).stream()
                .filter(s -> slot.equals(s.getSlotCode()) && digest.equals(s.getContentDigest())
                        && !V_REVOKED.equals(s.getVerifyState()) && !V_INVALID.equals(s.getVerifyState()))
                .findFirst().orElse(null);
    }

    private List<DocSignature> signaturesOf(Long revId) {
        return signatureMapper.selectList(Wrappers.<DocSignature>lambdaQuery()
                .eq(DocSignature::getDocRevisionId, revId)
                .eq(DocSignature::getDeletedAt, 0L)
                .orderByAsc(DocSignature::getId));
    }

    private Map<String, MdDict> slotDict() {
        return dictMapper.selectList(Wrappers.<MdDict>lambdaQuery()
                        .eq(MdDict::getTenantId, TenantContext.get())
                        .eq(MdDict::getDictType, DICT)
                        .eq(MdDict::getEnabled, Boolean.TRUE)
                        .eq(MdDict::getDeletedAt, 0L)
                        .orderByAsc(MdDict::getSortOrder))
                .stream().collect(Collectors.toMap(MdDict::getDictCode, Function.identity(), (a, b) -> a,
                        java.util.LinkedHashMap::new));
    }

    private boolean capEnabled() {
        try {
            var c = capabilityService.get(CAP);
            return c != null && Boolean.TRUE.equals(c.enabled());
        } catch (BizException e) {
            return false;
        }
    }

    private boolean isReleasedState(DocRevision rev) {
        MdLifecycleState st = stateMapper.selectOne(Wrappers.<MdLifecycleState>lambdaQuery()
                .eq(MdLifecycleState::getTemplateId, rev.getLifecycleTemplateId())
                .eq(MdLifecycleState::getStateCode, rev.getStateCode())
                .last("LIMIT 1"));
        return st != null && Boolean.TRUE.equals(st.getIsReleased());
    }

    /** 文件字节现算 SHA-256（理由见类注释第 1 条） */
    private String digestOf(Long fileId) {
        if (fileId == null) {
            return null;
        }
        try (InputStream in = vaultFileService.openStream(fileId)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            throw BizException.of(ErrorCode.NOT_FOUND, "读取被签文件失败（文件 " + fileId + "）：" + e.getMessage());
        }
    }

    private SysPlugin pluginRow(String code) {
        return pluginMapper.selectOne(Wrappers.<SysPlugin>lambdaQuery()
                .eq(SysPlugin::getTenantId, TenantContext.get())
                .eq(SysPlugin::getPluginCode, code)
                .eq(SysPlugin::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    private JsonNode config(String pluginCode) {
        SysPlugin p = pluginRow(pluginCode);
        return p == null ? objectMapper.createObjectNode() : parse(p.getConfigJson());
    }

    /** 校验用：按登记行取实现，即使插件已停用（停用的提供者签过的章仍要能验） */
    private Object beanOf(SysPlugin p) {
        try {
            return StringUtils.hasText(p.getImplRef()) ? appContext.getBean(p.getImplRef().trim()) : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private JsonNode parse(String json) {
        try {
            return StringUtils.hasText(json) ? objectMapper.readTree(json) : objectMapper.createObjectNode();
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    private String displayName(long userId) {
        SysUser u = userMapper.selectById(userId);
        return u == null ? String.valueOf(userId) : StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : u.getUsername();
    }

    private Doc requireDoc(Long docId) {
        Doc doc = docMapper.selectOne(Wrappers.<Doc>lambdaQuery()
                .eq(Doc::getId, docId).eq(Doc::getTenantId, TenantContext.get()).eq(Doc::getDeletedAt, 0L));
        if (doc == null) {
            throw BizException.of(ErrorCode.DOC_NOT_FOUND, "文档不存在：" + docId);
        }
        return doc;
    }

    private DocRevision currentRevision(Doc doc) {
        DocRevision rev = revisionMapper.selectOne(Wrappers.<DocRevision>lambdaQuery()
                .eq(DocRevision::getDocId, doc.getId()).eq(DocRevision::getLatest, Boolean.TRUE)
                .eq(DocRevision::getDeletedAt, 0L));
        if (rev == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "文档 " + doc.getDocNumber() + " 没有当前大版本");
        }
        return rev;
    }

    private DocIteration latestIteration(DocRevision rev) {
        DocIteration it = iterationMapper.selectOne(Wrappers.<DocIteration>lambdaQuery()
                .eq(DocIteration::getDocRevisionId, rev.getId()).eq(DocIteration::getLatest, Boolean.TRUE)
                .eq(DocIteration::getDeletedAt, 0L));
        if (it == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "大版本 " + rev.getRevision() + " 下没有当前小版本");
        }
        return it;
    }

    private static SignatureVO toVO(DocSignature s, String currentDigest) {
        return new SignatureVO(s.getId(), s.getSlotCode(), s.getSignerId(), s.getSignerName(), s.getPluginCode(),
                s.getAlgoCode(), s.getCertSerial(), s.getContentDigest(), s.getPositionJson(), s.getSignedAt(),
                s.getTimestampToken(), s.getVerifyState(), s.getVerifiedAt(),
                currentDigest != null && currentDigest.equals(s.getContentDigest()));
    }
}
