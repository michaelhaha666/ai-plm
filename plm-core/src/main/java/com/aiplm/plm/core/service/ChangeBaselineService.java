package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.BomBaseline;
import com.aiplm.plm.core.domain.ChangeBaselineRef;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.dto.BaselineVO;
import com.aiplm.plm.core.dto.BomDiffVO;
import com.aiplm.plm.core.dto.DiffEntry;
import com.aiplm.plm.core.mapper.BomBaselineMapper;
import com.aiplm.plm.core.mapper.ChangeBaselineRefMapper;
import com.aiplm.plm.core.mapper.ChangeItemMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.util.Xlsx;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Links between changes and BOM baselines: which configuration a change starts from, and which one it
 * leads to. Also exports the difference of two baselines.
 */
@Service
@RequiredArgsConstructor
public class ChangeBaselineService {

    private static final Set<String> ROLES = Set.of("BEFORE", "AFTER", "RELATED");
    /** Only these have fixed content; a reference to a draft would say nothing. */
    private static final Set<String> REFERABLE = Set.of("FROZEN", "RELEASED");
    private static final Set<String> CLOSED = Set.of("CLOSED", "CANCELLED", "REJECTED");
    private static final Map<String, String> KIND = Map.of("ADDED", "新增", "REMOVED", "删除", "CHANGED", "修改");
    private static final Map<String, String> FIELD = Map.of("quantity", "用量", "unit", "单位",
            "resolvedRevision", "版本", "findNumber", "位号");

    private final ChangeBaselineRefMapper refMapper;
    private final ChangeItemMapper changeMapper;
    private final BomBaselineMapper baselineMapper;
    private final ChangeService changeService;
    private final BaselineService baselineService;
    private final AclService aclService;
    private final AuditService auditService;

    public record RefVO(Long id, Long changeId, String changeNo, String changeName, String changeState,
                        Long baselineId, String baselineCode, String baselineName, String baselineState,
                        String refRole, String remark) {
    }

    /** Baselines a change refers to. The change must be visible to the user. */
    public List<RefVO> ofChange(Long changeId) {
        changeService.detail(changeId);
        return toVOs(refMapper.selectList(alive().eq(ChangeBaselineRef::getChangeId, changeId)
                .orderByAsc(ChangeBaselineRef::getId)));
    }

    /** Changes that refer to a baseline, for the baseline page. */
    public List<RefVO> ofBaseline(Long baselineId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
        return toVOs(refMapper.selectList(alive().eq(ChangeBaselineRef::getBaselineId, baselineId)
                .orderByDesc(ChangeBaselineRef::getId)));
    }

    @Transactional(rollbackFor = Exception.class)
    public List<RefVO> add(Long changeId, Long baselineId, String role, String remark) {
        ChangeItem c = requireEditable(changeId);
        String r = StringUtils.hasText(role) ? role.trim() : "RELATED";
        if (!ROLES.contains(r)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "引用角色只能是 变更前 / 变更后 / 相关");
        }
        BomBaseline b = baselineId == null ? null : baselineMapper.selectById(baselineId);
        if (b == null || !Objects.equals(b.getTenantId(), TenantContext.get()) || !Objects.equals(b.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.BASELINE_NOT_FOUND, "基线不存在：" + baselineId);
        }
        if (!REFERABLE.contains(b.getState())) {
            throw BizException.of(ErrorCode.BASELINE_NOT_FROZEN,
                    "基线 " + b.getBaselineCode() + " 当前为 " + b.getState() + "，只有已冻结或已发布的基线能被变更单引用");
        }
        ChangeBaselineRef ref = new ChangeBaselineRef();
        ref.setTenantId(TenantContext.get());
        ref.setChangeId(changeId);
        ref.setBaselineId(baselineId);
        ref.setRefRole(r);
        ref.setRemark(StringUtils.hasText(remark) ? remark.trim() : null);
        ref.setDeletedAt(0L);
        ref.setCreatedBy(UserContext.get());
        try (var scope = auditService.scope()) {
            refMapper.insert(ref);
            auditService.human("CHANGE_BASELINE_ADD", AclTargets.CHANGE, changeId, c.getChangeNo(),
                    kv("baseline", b.getBaselineCode(), "role", r));
        } catch (DuplicateKeyException e) {
            throw BizException.of(ErrorCode.CONFLICT, "这张变更单已经引用了基线 " + b.getBaselineCode());
        }
        return ofChange(changeId);
    }

    @Transactional(rollbackFor = Exception.class)
    public List<RefVO> remove(Long changeId, Long refId) {
        ChangeItem c = requireEditable(changeId);
        try (var scope = auditService.scope()) {
            int n = refMapper.update(null, Wrappers.<ChangeBaselineRef>lambdaUpdate()
                    .set(ChangeBaselineRef::getDeletedAt, System.currentTimeMillis())
                    .set(ChangeBaselineRef::getUpdatedBy, UserContext.get())
                    .eq(ChangeBaselineRef::getId, refId).eq(ChangeBaselineRef::getChangeId, changeId)
                    .eq(ChangeBaselineRef::getDeletedAt, 0L));
            if (n == 0) {
                throw BizException.of(ErrorCode.NOT_FOUND, "这条基线引用不存在或已移除");
            }
            auditService.human("CHANGE_BASELINE_REMOVE", AclTargets.CHANGE, changeId, c.getChangeNo(), kv("refId", refId));
        }
        return ofChange(changeId);
    }

    /** Difference of two frozen baselines as a workbook: a summary sheet and one row per difference. */
    public byte[] exportDiff(Long fromId, Long toId) {
        BomDiffVO d = baselineService.compare(fromId, toId);
        BaselineVO from = baselineService.get(fromId);
        BaselineVO to = baselineService.get(toId);
        List<List<?>> summary = new ArrayList<>();
        summary.add(row("旧基线", d.fromLabel()));
        summary.add(row("新基线", d.toLabel()));
        summary.add(row("旧基线冻结时间", from.frozenAt()));
        summary.add(row("新基线冻结时间", to.frozenAt()));
        summary.add(row("新增", d.addedCount()));
        summary.add(row("删除", d.removedCount()));
        summary.add(row("修改", d.changedCount()));
        d.notes().forEach(n -> summary.add(row("说明", n)));
        List<List<?>> lines = new ArrayList<>();
        for (List<DiffEntry> part : List.of(d.added(), d.removed(), d.changed())) {
            for (DiffEntry e : part) {
                lines.add(row(KIND.getOrDefault(e.changeKind(), e.changeKind()), e.matchKey(), e.lineNumber(),
                        e.partNumber(), e.partName(), e.field() == null ? null : FIELD.getOrDefault(e.field(), e.field()),
                        e.oldValue(), e.newValue()));
            }
        }
        return new Xlsx()
                .sheet("概要", null, List.of("项目", "内容"), summary)
                .sheet("差异明细", d.fromLabel() + " → " + d.toLabel(),
                        List.of("类型", "位置", "行号", "子件编码", "子件名称", "变化字段", "旧值", "新值"), lines)
                .toBytes();
    }

    /** Unlike {@code List.of} this accepts nulls, which become empty cells. */
    private static List<?> row(Object... cells) {
        return Arrays.asList(cells);
    }

    private ChangeItem requireEditable(Long changeId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.UPDATE);
        changeService.detail(changeId);
        ChangeItem c = changeMapper.selectById(changeId);
        if (CLOSED.contains(c.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "变更单 " + c.getChangeNo() + " 已结束，不能再改基线引用");
        }
        return c;
    }

    private static com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ChangeBaselineRef> alive() {
        return Wrappers.<ChangeBaselineRef>lambdaQuery().eq(ChangeBaselineRef::getTenantId, TenantContext.get())
                .eq(ChangeBaselineRef::getDeletedAt, 0L);
    }

    private List<RefVO> toVOs(List<ChangeBaselineRef> refs) {
        if (refs.isEmpty()) {
            return List.of();
        }
        Map<Long, ChangeItem> changes = new HashMap<>();
        changeMapper.selectBatchIds(refs.stream().map(ChangeBaselineRef::getChangeId).distinct().toList())
                .forEach(c -> changes.put(c.getId(), c));
        Map<Long, BomBaseline> baselines = new HashMap<>();
        baselineMapper.selectBatchIds(refs.stream().map(ChangeBaselineRef::getBaselineId).distinct().toList())
                .forEach(b -> baselines.put(b.getId(), b));
        List<RefVO> out = new ArrayList<>();
        for (ChangeBaselineRef r : refs) {
            ChangeItem c = changes.get(r.getChangeId());
            BomBaseline b = baselines.get(r.getBaselineId());
            if (c != null && b != null) {
                out.add(new RefVO(r.getId(), c.getId(), c.getChangeNo(), c.getName(), c.getStateCode(), b.getId(),
                        b.getBaselineCode(), b.getName(), b.getState(), r.getRefRole(), r.getRemark()));
            }
        }
        return out;
    }
}
