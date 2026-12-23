package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.BomBaseline;
import com.aiplm.plm.core.domain.BomSnapshot;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.dto.BaselineVO;
import com.aiplm.plm.core.dto.BomDiffVO;
import com.aiplm.plm.core.dto.DiffEntry;
import com.aiplm.plm.core.dto.SaveBaselineCmd;
import com.aiplm.plm.core.mapper.BomBaselineMapper;
import com.aiplm.plm.core.mapper.BomSnapshotMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.ChangeItemMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.BaselineService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.PlmLookupService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * BOM 基线。
 *
 * <p><b>★★ 冻结时抄内容，而不是只记 snapshot_id</b>（V1_29 头注释）：
 * 快照每个结构只有一份，重发布"先删后插"会换 id、撤销发布会直接删掉。
 * 只记 id 的基线在下一次发布后就指向一行不存在的记录 —— 或者更糟，有人"顺手"按
 * structure_id 去找当前快照，拿今天的树回答"当时定的是哪一份"（坑 52 的同一种偷换）。
 *
 * <p><b>★ 基线间对比只读冻结副本</b>：比的是"两次决定之间差了什么"，不是"现在的两棵树"。
 * 当前内容是否已偏离基线另由 {@code frozen_hash} 与当前快照的指纹判断，写进 notes。
 */
@Service
@RequiredArgsConstructor
public class BaselineServiceImpl implements BaselineService {

    private static final String CAP = "BOM_BASELINE";
    private static final String S_DRAFT = "DRAFT";
    private static final String S_FROZEN = "FROZEN";
    private static final String S_RELEASED = "RELEASED";
    private static final String S_OBSOLETE = "OBSOLETE";
    private static final String VIEW_DESIGN = "DESIGN";

    private final BomBaselineMapper baselineMapper;
    private final BomStructureMapper structureMapper;
    private final BomSnapshotMapper snapshotMapper;
    private final ChangeItemMapper changeMapper;
    private final SysUserMapper userMapper;
    private final PlmLookupService lookup;
    private final CapabilityService capabilityService;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    // ==================================================================
    // 读
    // ==================================================================

    @Override
    public List<BaselineVO> list(Long partId, String state, String keyword) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
        List<BomBaseline> rows = baselineMapper.selectList(Wrappers.<BomBaseline>lambdaQuery()
                .eq(BomBaseline::getTenantId, TenantContext.get())
                .eq(BomBaseline::getDeletedAt, 0L)
                .eq(partId != null, BomBaseline::getPartId, partId)
                .eq(StringUtils.hasText(state), BomBaseline::getState, state)
                .and(StringUtils.hasText(keyword), w -> w.like(BomBaseline::getBaselineCode, keyword)
                        .or().like(BomBaseline::getName, keyword))
                .orderByDesc(BomBaseline::getId)
                .last("LIMIT 500"));
        // 列表不算"与当前是否偏离"（每行要查一次当前快照），详情里才算
        return rows.stream().map(b -> toVO(b, false)).toList();
    }

    @Override
    public BaselineVO get(Long id) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
        return toVO(load(id), true);
    }

    // ==================================================================
    // 写
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BaselineVO create(SaveBaselineCmd cmd) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CREATE);
        requireText(cmd == null ? null : cmd.baselineCode(), "基线编码不能为空");
        requireText(cmd.name(), "基线名称不能为空");
        try (var scope = auditService.scope()) {
            BomBaseline b = new BomBaseline();
            b.setTenantId(TenantContext.get());
            b.setBaselineCode(cmd.baselineCode().trim());
            b.setState(S_DRAFT);
            b.setCreatedBy(UserContext.get());
            b.setUpdatedBy(UserContext.get());
            b.setDeletedAt(0L);
            applyEditable(b, cmd);
            try {
                baselineMapper.insert(b);
            } catch (DuplicateKeyException e) {
                throw new BizException(ErrorCode.BASELINE_CODE_DUPLICATED, "基线编码已存在：" + b.getBaselineCode());
            }
            auditService.human("BASELINE_CREATE", AclTargets.BOM, b.getId(), b.getBaselineCode(),
                    kv("partRevisionId", b.getPartRevisionId(), "structureId", b.getStructureId()));
            return toVO(b, true);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BaselineVO update(Long id, SaveBaselineCmd cmd) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.UPDATE);
        try (var scope = auditService.scope()) {
            BomBaseline b = load(id);
            requireDraft(b);
            if (cmd == null) {
                throw new BizException(ErrorCode.PARAM_INVALID, "修改内容不能为空");
            }
            if (StringUtils.hasText(cmd.baselineCode()) && !cmd.baselineCode().trim().equals(b.getBaselineCode())) {
                // 编码是别处引用它的名字：草稿期也不让改 —— 要换名就作废重建
                throw new BizException(ErrorCode.PARAM_INVALID, "基线编码不可修改（别处按编码引用它）");
            }
            requireText(StringUtils.hasText(cmd.name()) ? cmd.name() : b.getName(), "基线名称不能为空");
            applyEditable(b, cmd);
            b.setUpdatedBy(UserContext.get());
            baselineMapper.updateById(b);
            auditService.human("BASELINE_UPDATE", AclTargets.BOM, b.getId(), b.getBaselineCode(),
                    kv("partRevisionId", b.getPartRevisionId(), "structureId", b.getStructureId()));
            return toVO(b, true);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BaselineVO freeze(Long id) {
        capabilityService.requireEffective(CAP);
        // 冻结与发布同级：是"把一份配置定下来"的状态变更，不是普通编辑
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CHANGE_STATE);
        try (var scope = auditService.scope()) {
            BomBaseline b = load(id);
            requireDraft(b);
            if (b.getPartRevisionId() == null) {
                throw new BizException(ErrorCode.BASELINE_REVISION_REQUIRED,
                        "基线必须锁定顶层物料的版本才能冻结");
            }
            if (b.getStructureId() == null) {
                throw new BizException(ErrorCode.BASELINE_SNAPSHOT_REQUIRED,
                        "这个版本还没有设计视图的 BOM 结构 —— 没有内容可定格");
            }
            BomSnapshot snap = currentSnapshot(b.getStructureId());
            if (snap == null || !StringUtils.hasText(snap.getSnapshotJson())) {
                throw new BizException(ErrorCode.BASELINE_SNAPSHOT_REQUIRED,
                        "结构尚未发布（没有快照）：冻结前必须先发布 BOM —— 拿不出内容的「冻结基线」是一个空承诺");
            }
            b.setSnapshotId(snap.getId());
            b.setFrozenHash(snap.getContentHash());
            b.setFrozenNodeCount(snap.getNodeCount());
            b.setFrozenJson(snap.getSnapshotJson());
            b.setState(S_FROZEN);
            b.setFrozenAt(LocalDateTime.now());
            b.setFrozenBy(UserContext.get());
            b.setUpdatedBy(UserContext.get());
            baselineMapper.updateById(b);
            auditService.human("BASELINE_FREEZE", AclTargets.BOM, b.getId(), b.getBaselineCode(),
                    kv("snapshotId", snap.getId(), "nodeCount", snap.getNodeCount(), "hash", shortHash(snap.getContentHash())));
            return toVO(b, true);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BaselineVO release(Long id) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CHANGE_STATE);
        try (var scope = auditService.scope()) {
            BomBaseline b = load(id);
            if (!S_FROZEN.equals(b.getState())) {
                throw new BizException(ErrorCode.BASELINE_NOT_FROZEN,
                        "基线当前为 " + b.getState() + "，只有已冻结的基线能发布");
            }
            b.setState(S_RELEASED);
            b.setReleasedAt(LocalDateTime.now());
            b.setUpdatedBy(UserContext.get());
            baselineMapper.updateById(b);
            auditService.human("BASELINE_RELEASE", AclTargets.BOM, b.getId(), b.getBaselineCode(), kv("from", S_FROZEN));
            return toVO(b, true);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BaselineVO obsolete(Long id, String reason) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CHANGE_STATE);
        requireText(reason, "作废必须写原因 —— 被取代的基线三个月后还会被查，要说得清为什么不用了");
        try (var scope = auditService.scope()) {
            BomBaseline b = load(id);
            if (!S_FROZEN.equals(b.getState()) && !S_RELEASED.equals(b.getState())) {
                throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED,
                        "基线当前为 " + b.getState() + "，只有已冻结 / 已发布的基线能作废（草稿直接删除）");
            }
            String from = b.getState();
            b.setState(S_OBSOLETE);
            b.setDescription(appendLine(b.getDescription(), "【作废】" + reason.trim()));
            b.setUpdatedBy(UserContext.get());
            baselineMapper.updateById(b);
            auditService.human("BASELINE_OBSOLETE", AclTargets.BOM, b.getId(), b.getBaselineCode(),
                    kv("from", from, "reason", reason.trim()));
            return toVO(b, true);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.DELETE);
        try (var scope = auditService.scope()) {
            BomBaseline b = load(id);
            if (!S_DRAFT.equals(b.getState())) {
                throw new BizException(ErrorCode.BASELINE_FROZEN,
                        "基线已冻结过（当前 " + b.getState() + "），不能删除 —— 只能作废，追溯要能查到它");
            }
            b.setDeletedAt(System.currentTimeMillis());
            b.setUpdatedBy(UserContext.get());
            baselineMapper.updateById(b);
            auditService.human("BASELINE_DELETE", AclTargets.BOM, b.getId(), b.getBaselineCode(), kv("state", S_DRAFT));
        }
    }

    // ==================================================================
    // 对比
    // ==================================================================

    @Override
    public BomDiffVO compare(Long fromId, Long toId) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
        BomBaseline from = load(fromId);
        BomBaseline to = load(toId);
        for (BomBaseline b : List.of(from, to)) {
            if (!StringUtils.hasText(b.getFrozenJson())) {
                throw new BizException(ErrorCode.BASELINE_NOT_FROZEN,
                        "基线 " + b.getBaselineCode() + " 还是草稿，没有定格内容可比");
            }
        }
        Map<String, JsonNode> a = index(from.getFrozenJson());
        Map<String, JsonNode> z = index(to.getFrozenJson());
        List<DiffEntry> added = new ArrayList<>();
        List<DiffEntry> removed = new ArrayList<>();
        List<DiffEntry> changed = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : z.entrySet()) {
            JsonNode t = e.getValue();
            JsonNode f = a.get(e.getKey());
            if (f == null) {
                added.add(entry("ADDED", e.getKey(), t, null, null, null, null, null, null));
                continue;
            }
            BigDecimal fq = qty(f);
            BigDecimal tq = qty(t);
            if (fq.compareTo(tq) != 0) {
                changed.add(entry("CHANGED", e.getKey(), t, "quantity", fq.toPlainString(), tq.toPlainString(), fq, tq, null));
            }
            for (String field : List.of("unit", "resolvedRevision", "findNumber")) {
                String fv = text(f, field);
                String tv = text(t, field);
                if (!Objects.equals(fv, tv)) {
                    changed.add(entry("CHANGED", e.getKey(), t, field, fv, tv, null, null, null));
                }
            }
        }
        for (Map.Entry<String, JsonNode> e : a.entrySet()) {
            if (!z.containsKey(e.getKey())) {
                removed.add(entry("REMOVED", e.getKey(), e.getValue(), null, null, null, null, null, null));
            }
        }
        Comparator<DiffEntry> byKey = Comparator.comparing(DiffEntry::matchKey);
        added.sort(byKey);
        removed.sort(byKey);
        changed.sort(byKey);
        List<String> notes = new ArrayList<>();
        notes.add("对比的是两条基线**冻结时**的内容副本，不是现在的 BOM（现在的 BOM 可能已继续演进）");
        if (Objects.equals(from.getFrozenHash(), to.getFrozenHash()) && from.getFrozenHash() != null) {
            notes.add("两条基线定格的内容指纹相同：内容完全一致");
        }
        // ★ 替代变更这一类恒为空，必须写出来而不是悄悄留空：
        // 基线冻结的是 BOM 行副本，不含 bom_substitute。不说明的话，用户会以为
        // "这两条基线之间没有换过替代料"，而实际是这份对比根本没有去查。
        notes.add("基线副本只冻结 BOM 行，不含替代关系 —— 本对比的「替代变更」恒为 0，"
                + "要看替代件差异请用「两棵结构对比」或「同一物料两个大版本」");
        return new BomDiffVO(from.getBaselineCode() + "（" + from.getName() + "）",
                to.getBaselineCode() + "（" + to.getName() + "）",
                from.getStructureId(), to.getStructureId(),
                added, removed, changed, List.of(),
                added.size(), removed.size(), changed.size(), 0, Boolean.FALSE, notes);
    }

    /**
     * 匹配键 = 父件编码链 + 行号 + 子件编码。
     *
     * <p>★ 不能用 lineId / path：两条基线常常来自<b>不同版本的结构</b>（A 版、B 版），
     * 变更执行时 BOM 被复制到新版本，行 id 全都换了。用 id 匹配会把"什么都没变"报成"全删全加"。
     */
    private Map<String, JsonNode> index(String json) {
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "基线冻结副本无法解析：" + e.getMessage());
        }
        Map<String, String> numberByPath = new LinkedHashMap<>();
        Map<String, JsonNode> out = new LinkedHashMap<>();
        JsonNode nodes = root.path("nodes");
        // 第一遍：path → 子件编码（父必在子前，但不依赖这个顺序）
        for (JsonNode n : nodes) {
            numberByPath.put(text(n, "path"), text(n, "partNumber"));
        }
        for (JsonNode n : nodes) {
            String path = text(n, "path");
            StringBuilder chain = new StringBuilder();
            if (path != null && path.lastIndexOf('/') > 0) {
                String parentPath = path.substring(0, path.lastIndexOf('/'));
                chain.append(parentChain(parentPath, numberByPath));
            }
            String key = chain + "/" + nvl(text(n, "lineNumber")) + ":" + nvl(text(n, "partNumber"));
            out.putIfAbsent(key, n);
        }
        return out;
    }

    private String parentChain(String path, Map<String, String> numberByPath) {
        List<String> parts = new ArrayList<>();
        String p = path;
        while (p != null && !p.isEmpty()) {
            String no = numberByPath.get(p);
            parts.add(0, no == null ? "?" : no);
            int i = p.lastIndexOf('/');
            p = i > 0 ? p.substring(0, i) : null;
        }
        return parts.isEmpty() ? "" : "/" + String.join("/", parts);
    }

    private static DiffEntry entry(String kind, String key, JsonNode n, String field, String oldV, String newV,
                                   BigDecimal oq, BigDecimal nq, String note) {
        return new DiffEntry(kind, key, text(n, "lineNumber"), text(n, "path"),
                n.hasNonNull("partId") ? n.get("partId").asLong() : null,
                text(n, "partNumber"), text(n, "partName"), field, oldV, newV,
                oq != null ? oq : (kind.equals("REMOVED") ? qty(n) : null),
                nq != null ? nq : (kind.equals("ADDED") ? qty(n) : null), note);
    }

    // ==================================================================
    // 内部
    // ==================================================================

    /** 草稿可改的字段：名称、说明、日期、锁定的版本与结构、关联变更单 */
    private void applyEditable(BomBaseline b, SaveBaselineCmd cmd) {
        if (StringUtils.hasText(cmd.name())) {
            b.setName(cmd.name().trim());
        }
        if (cmd.description() != null) {
            b.setDescription(cmd.description());
        }
        if (StringUtils.hasText(cmd.baselineDate())) {
            try {
                b.setBaselineDate(LocalDate.parse(cmd.baselineDate().trim()));
            } catch (Exception e) {
                throw new BizException(ErrorCode.PARAM_INVALID, "基线日期格式应为 yyyy-MM-dd：" + cmd.baselineDate());
            }
        }
        Long revId = parseId(cmd.partRevisionId());
        if (revId == null && b.getPartRevisionId() == null) {
            // ★ 只给物料不给版本 = 指向一个会变的东西；不替用户挑"最新版"
            throw new BizException(ErrorCode.BASELINE_REVISION_REQUIRED,
                    "必须指定顶层物料的具体版本（partRevisionId）—— 只定物料不定版本，基线指的会是一个会变的东西");
        }
        if (revId != null) {
            PartRevision rev = lookup.requireRevision(revId);
            Long partId = parseId(cmd.partId());
            if (partId != null && !partId.equals(rev.getPartId())) {
                throw new BizException(ErrorCode.PARAM_INVALID, "partId 与 partRevisionId 不属于同一物料");
            }
            b.setPartRevisionId(rev.getId());
            b.setPartId(rev.getPartId());
            // 换了版本，结构要跟着换（除非这次也显式给了结构）
            b.setStructureId(null);
        }
        Long sid = parseId(cmd.structureId());
        if (sid != null) {
            BomStructure s = structureMapper.selectById(sid);
            if (s == null || !Objects.equals(s.getTenantId(), TenantContext.get()) || s.getDeletedAt() != 0L) {
                throw new BizException(ErrorCode.PARAM_INVALID, "BOM 结构不存在：" + sid);
            }
            if (!Objects.equals(s.getParentPartRevisionId(), b.getPartRevisionId())) {
                // 结构挂在别的版本上 —— 基线就会"说的是 A 版，存的是 B 版的树"
                throw new BizException(ErrorCode.PARAM_INVALID, "该 BOM 结构不是所选版本的结构");
            }
            b.setStructureId(sid);
        } else if (b.getStructureId() == null && b.getPartRevisionId() != null) {
            BomStructure s = structureMapper.selectOne(Wrappers.<BomStructure>lambdaQuery()
                    .eq(BomStructure::getParentPartRevisionId, b.getPartRevisionId())
                    .eq(BomStructure::getViewCode, VIEW_DESIGN)
                    .eq(BomStructure::getDeletedAt, 0L)
                    .last("LIMIT 1"));
            b.setStructureId(s == null ? null : s.getId());
        }
        Long changeId = parseId(cmd.changeId());
        if (changeId != null) {
            ChangeItem c = changeMapper.selectById(changeId);
            if (c == null || !Objects.equals(c.getTenantId(), TenantContext.get())) {
                throw new BizException(ErrorCode.CHANGE_NOT_FOUND, "变更单不存在：" + changeId);
            }
            b.setChangeId(changeId);
        }
    }

    private BomSnapshot currentSnapshot(Long structureId) {
        return structureId == null ? null : snapshotMapper.selectOne(Wrappers.<BomSnapshot>lambdaQuery()
                .eq(BomSnapshot::getStructureId, structureId).last("LIMIT 1"));
    }

    /**
     * Builds the view. {@code withNotes} adds hints on what still blocks freezing; lists skip them
     * because each hint costs extra queries.
     */
    private BaselineVO toVO(BomBaseline b, boolean withNotes) {
        Part part = b.getPartId() == null ? null : lookup.partsByIds(List.of(b.getPartId())).get(b.getPartId());
        PartRevision rev = b.getPartRevisionId() == null ? null
                : lookup.revisionsByIds(List.of(b.getPartRevisionId())).get(b.getPartRevisionId());
        ChangeItem change = b.getChangeId() == null ? null : changeMapper.selectById(b.getChangeId());
        List<String> notes = new ArrayList<>();
        if (withNotes) {
            if (S_DRAFT.equals(b.getState())) {
                if (b.getStructureId() == null) {
                    notes.add("所选版本还没有设计视图 BOM：建好并发布之后才能冻结");
                } else if (currentSnapshot(b.getStructureId()) == null) {
                    notes.add("结构尚未发布：发布后才能冻结");
                }
            } else if (StringUtils.hasText(b.getFrozenHash())) {
                BomSnapshot now = currentSnapshot(b.getStructureId());
                if (now == null) {
                    notes.add("定格时的快照已被撤销 —— 基线内容不受影响（冻结时已留副本）");
                } else if (!Objects.equals(now.getContentHash(), b.getFrozenHash())) {
                    notes.add("当前发布的 BOM 已偏离这条基线（内容指纹不同）—— 基线仍是冻结时那一份");
                } else {
                    notes.add("当前发布的 BOM 与基线内容一致");
                }
            }
        }
        return new BaselineVO(
                String.valueOf(b.getId()), b.getBaselineCode(), b.getName(),
                str(b.getPartId()), part == null ? null : part.getPartNumber(),
                str(b.getPartRevisionId()), rev == null ? null : rev.getRevision(),
                str(b.getStructureId()), str(b.getSnapshotId()),
                shortHash(b.getFrozenHash()), b.getState(), b.getDescription(), b.getBaselineDate(),
                b.getFrozenAt(), userName(b.getFrozenBy()), b.getReleasedAt(),
                str(b.getChangeId()), change == null ? null : change.getChangeNo(),
                b.getFrozenNodeCount(),
                change == null ? List.of() : List.of(change.getChangeNo()),
                notes, b.getCreatedAt());
    }

    private BomBaseline load(Long id) {
        BomBaseline b = id == null ? null : baselineMapper.selectOne(Wrappers.<BomBaseline>lambdaQuery()
                .eq(BomBaseline::getId, id)
                .eq(BomBaseline::getTenantId, TenantContext.get())
                .eq(BomBaseline::getDeletedAt, 0L));
        if (b == null) {
            throw new BizException(ErrorCode.BASELINE_NOT_FOUND, "基线不存在：" + id);
        }
        return b;
    }

    private static void requireDraft(BomBaseline b) {
        if (!S_DRAFT.equals(b.getState())) {
            throw new BizException(ErrorCode.BASELINE_FROZEN,
                    "基线已是 " + b.getState() + "，不能再改 —— 冻结的意义就是不再变；要变就作废后另建");
        }
    }

    private static void requireText(String v, String msg) {
        if (!StringUtils.hasText(v)) {
            throw new BizException(ErrorCode.PARAM_INVALID, msg);
        }
    }

    private String userName(Long id) {
        if (id == null) {
            return null;
        }
        SysUser u = userMapper.selectById(id);
        return u == null ? null : (StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : u.getUsername());
    }

    private static String appendLine(String base, String line) {
        return StringUtils.hasText(base) ? base + "\n" + line : line;
    }

    private static BigDecimal qty(JsonNode n) {
        return n.hasNonNull("quantity") ? n.get("quantity").decimalValue() : BigDecimal.ONE;
    }

    private static String text(JsonNode n, String f) {
        JsonNode v = n.get(f);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }

    private static String str(Long v) {
        return v == null ? null : String.valueOf(v);
    }

    private static String shortHash(String h) {
        return h == null ? null : h.substring(0, Math.min(16, h.length()));
    }

    private static Long parseId(String v) {
        if (!StringUtils.hasText(v)) {
            return null;
        }
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "id 格式不对：" + v);
        }
    }
}
