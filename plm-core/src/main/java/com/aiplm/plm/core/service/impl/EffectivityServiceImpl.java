package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.Effectivity;
import com.aiplm.plm.core.domain.EffectivityRef;
import com.aiplm.plm.core.dto.EffectivityQuery;
import com.aiplm.plm.core.dto.EffectivityVO;
import com.aiplm.plm.core.dto.SaveEffectivityCmd;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.effectivity.EffectivityRules;
import com.aiplm.plm.core.mapper.EffectivityMapper;
import com.aiplm.plm.core.mapper.EffectivityRefMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.EffectivityService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Effectivity by date, serial number, lot or unit, and filtering of objects by it. */
@Slf4j
@Service
@RequiredArgsConstructor
public class EffectivityServiceImpl implements EffectivityService {

    /**
     * 生效性可以挂的目标类型。BOM 行是主角；PART_REVISION / DOCUMENT_REVISION 挂在版本上；
     * BOM_SUBSTITUTE 挂在行级替代件上（UC-EFF-02 AC-2：两个替代件分别在不同日期生效）。
     * 展开时 BOM_LINE / PART_REVISION / BOM_SUBSTITUTE 三者参与裁剪，见 EffectivityTreePruner。
     */
    private static final Set<String> TARGET_TYPES =
            Set.of("BOM_LINE", "PART_REVISION", "DOCUMENT_REVISION", "BOM_SUBSTITUTE");

    private final EffectivityMapper effectivityMapper;
    private final EffectivityRefMapper refMapper;
    private final AclService aclService;
    private final CapabilityService capabilityService;

    /**
     * UNIT 型生效性是否必须挂载配置项（UC-EFF-01 AC-1）。
     *
     * <p>★ 为什么做成开关而不是硬写 branch：这条口径的要害在<b>存量数据</b>。
     * 客户库里可能已经有一批"UNIT 但没填配置项"的行，它们到底是
     * "当时就没想限定"还是"漏填了"，只有客户知道。开关的存在是为了让
     * 「先体检 → 客户逐条确认 → 再强制」这条路径走得通，而不是让代码替客户决定。
     */
    private static final String CAP_UNIT_REQUIRE_CONFIG_ITEM = "EFF_UNIT_REQUIRE_CONFIG_ITEM";

    /**
     * 生效性写权限查<b>生效性自己的域</b>（{@link AclTargets#EFFECTIVITY}），不查它所挂对象的域。
     *
     * <p>为什么这样：生效性回答的是"这一行从哪天/哪个序列号起生效"，是<b>制造口径</b>，
     * 与"BOM 结构长什么样""物料叫什么名字"是两个责任。S4 给计划员（PLANNER）的授权是
     * 「只读制造视图 + 可写生效性」——若这里查 BOM 域的 UPDATE 位，PLANNER 拿到写生效性的
     * 同时就拿到了改 BOM 结构的权力（{@code addLine} 查的正是 BOM/UPDATE），
     * 那句"只读"立刻作废。独立成域之后，同一条 ACL 才可能同时表达
     * 「能改生效性」与「不能改 BOM 行」这两件事。
     */
    private void requireWrite() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.EFFECTIVITY, PermBits.UPDATE);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EffectivityVO save(SaveEffectivityCmd cmd) {
        long tenantId = TenantContext.get();
        String targetType = normalizeTarget(cmd.targetType());
        requireWrite();
        if (cmd.targetId() == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "生效性必须挂在某个目标对象上，targetId 不能为空");
        }
        validatePayload(cmd);

        Effectivity e = new Effectivity();
        e.setTenantId(tenantId);
        e.setEffectivityCode(StringUtils.hasText(cmd.effectivityCode())
                ? cmd.effectivityCode() : generateCode(targetType));
        e.setName(StringUtils.hasText(cmd.name()) ? cmd.name() : defaultName(cmd));
        e.setEffectivityType(cmd.effectivityType().toUpperCase());
        e.setConfigurationItemId(cmd.configurationItemId());
        e.setStartDate(cmd.startDate());
        e.setEndDate(cmd.endDate());
        e.setStartSerial(cmd.startSerial());
        e.setEndSerial(cmd.endSerial());
        e.setStartLot(cmd.startLot());
        e.setEndLot(cmd.endLot());
        e.setRemark(cmd.remark());
        e.setDeletedAt(0L);
        e.setCreatedBy(UserContext.get());
        e.setUpdatedBy(UserContext.get());

        // 编码在同一租户内唯一（uk_eff_code）。撞了就说明业务上想重用同一个编码 ——
        // 那应该去 update 那条，而不是再插一条同码的
        Effectivity dup = effectivityMapper.selectOne(Wrappers.<Effectivity>lambdaQuery()
                .eq(Effectivity::getTenantId, tenantId)
                .eq(Effectivity::getEffectivityCode, e.getEffectivityCode())
                .eq(Effectivity::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (dup != null) {
            throw BizException.of(ErrorCode.CONFLICT,
                    "生效性编码已存在：" + e.getEffectivityCode() + "。若要修改请调用更新接口");
        }
        effectivityMapper.insert(e);

        bind(tenantId, e.getId(), targetType, cmd.targetId(),
                Boolean.TRUE.equals(cmd.isExclusion()));
        return toVO(e, targetType, cmd.targetId(), Boolean.TRUE.equals(cmd.isExclusion()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EffectivityVO update(Long effectivityId, SaveEffectivityCmd cmd) {
        long tenantId = TenantContext.get();
        Effectivity e = requireEffectivity(effectivityId, tenantId);
        requireWrite();
        validatePayload(cmd);
        if (e.getEffectivityType() != null
                && !e.getEffectivityType().equalsIgnoreCase(cmd.effectivityType())) {
            // 换类型等于换了一套语义（DATE 换成 LOT 后原来的日期字段就没意义了）。
            // 允许改会让数据库里留下"类型是 LOT 但填的是日期"的行。
            throw BizException.of(ErrorCode.EFFECTIVITY_TYPE_MISMATCH,
                    "不能修改生效性类型（原 " + e.getEffectivityType() + " → 新 " + cmd.effectivityType()
                            + "）。请删除后重新创建，否则原来类型的字段会残留成无意义的脏数据");
        }
        e.setName(StringUtils.hasText(cmd.name()) ? cmd.name() : e.getName());
        e.setConfigurationItemId(cmd.configurationItemId());
        e.setStartDate(cmd.startDate());
        e.setEndDate(cmd.endDate());
        e.setStartSerial(cmd.startSerial());
        e.setEndSerial(cmd.endSerial());
        e.setStartLot(cmd.startLot());
        e.setEndLot(cmd.endLot());
        e.setRemark(cmd.remark());
        e.setUpdatedBy(UserContext.get());
        effectivityMapper.updateById(e);

        String targetType = normalizeTarget(cmd.targetType());
        EffectivityRef ref = findRef(tenantId, effectivityId, targetType, cmd.targetId());
        return toVO(e, targetType, cmd.targetId(),
                ref != null && Boolean.TRUE.equals(ref.getIsExclusion()));
    }

    @Override
    public List<EffectivityVO> listByTarget(String targetType, Long targetId) {
        long tenantId = TenantContext.get();
        String tt = normalizeTarget(targetType);
        Map<Long, List<EffectivityVO>> m = mapByTargets(tt, List.of(targetId));
        return m.getOrDefault(targetId, List.of());
    }

    @Override
    public Map<Long, List<EffectivityVO>> mapByTargets(String targetType, Collection<Long> targetIds) {
        Map<Long, List<EffectivityVO>> out = new LinkedHashMap<>();
        if (targetIds == null || targetIds.isEmpty()) {
            return out;
        }
        long tenantId = TenantContext.get();
        String tt = normalizeTarget(targetType);
        List<Long> ids = targetIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return out;
        }
        List<EffectivityRef> refs = refMapper.selectList(Wrappers.<EffectivityRef>lambdaQuery()
                .eq(EffectivityRef::getTenantId, tenantId)
                .eq(EffectivityRef::getTargetType, tt)
                .in(EffectivityRef::getTargetId, ids));
        if (refs.isEmpty()) {
            return out;
        }
        List<Effectivity> defs = effectivityMapper.selectList(Wrappers.<Effectivity>lambdaQuery()
                .eq(Effectivity::getTenantId, tenantId)
                .eq(Effectivity::getDeletedAt, 0L)
                .in(Effectivity::getId, refs.stream().map(EffectivityRef::getEffectivityId).distinct().toList()));
        Map<Long, Effectivity> defById = new LinkedHashMap<>();
        for (Effectivity d : defs) {
            defById.put(d.getId(), d);
        }
        for (EffectivityRef r : refs) {
            Effectivity d = defById.get(r.getEffectivityId());
            if (d == null) {
                continue; // 定义已删，挂载是孤儿 —— 不显示，也不在这里清（清理是维护任务）
            }
            out.computeIfAbsent(r.getTargetId(), k -> new ArrayList<>())
                    .add(toVO(d, tt, r.getTargetId(), Boolean.TRUE.equals(r.getIsExclusion())));
        }
        return out;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unbind(String targetType, Long targetId, Long effectivityId) {
        long tenantId = TenantContext.get();
        EffectivityRef ref = findRef(tenantId, effectivityId, normalizeTarget(targetType), targetId);
        if (ref == null) {
            throw BizException.of(ErrorCode.EFFECTIVITY_NOT_FOUND,
                    "该目标上没有这条生效性挂载：effectivity=" + effectivityId + " target=" + targetId);
        }
        refMapper.deleteById(ref.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long effectivityId) {
        long tenantId = TenantContext.get();
        Effectivity e = requireEffectivity(effectivityId, tenantId);
        requireWrite();
        // 先删挂载再软删定义：留下挂载指向已删定义，会让 mapByTargets 里出现
        // "有引用但解析不到定义"的孤儿，界面上表现为"这一行有个生效性但点不开"
        refMapper.delete(Wrappers.<EffectivityRef>lambdaQuery()
                .eq(EffectivityRef::getTenantId, tenantId)
                .eq(EffectivityRef::getEffectivityId, effectivityId));
        Effectivity patch = new Effectivity();
        patch.setId(e.getId());
        patch.setDeletedAt(System.currentTimeMillis());
        patch.setUpdatedBy(UserContext.get());
        effectivityMapper.updateById(patch);
    }

    @Override
    public Set<Long> filterVisible(String targetType, Collection<Long> targetIds, EffectivityQuery query) {
        Set<Long> out = new LinkedHashSet<>();
        if (targetIds == null || targetIds.isEmpty()) {
            return out;
        }
        List<Long> ids = targetIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return out;
        }
        // 没有查询维度的**不能直接全放行**——虽然结果一样（全是 UNKNOWN → 保留），
        // 但那样就绕过了"这条目标有没有生效性约束"的判定。
        // 这里保持同一套逻辑，只把 map 查出来即可；少一次判断分支。
        Map<Long, List<EffectivityVO>> byTarget = mapByTargets(targetType, ids);

        long tenantId = TenantContext.get();
        // VO 上已经有起止字段，但判定要用实体（VO 的 label 是展示用）。
        // 这里一次性把实体取回来，按 (effectivityId, isExclusion) 建索引。
        Map<Long, Effectivity> defById = new LinkedHashMap<>();
        if (!byTarget.isEmpty()) {
            List<Long> effIds = new ArrayList<>();
            for (List<EffectivityVO> vs : byTarget.values()) {
                for (EffectivityVO v : vs) {
                    effIds.add(v.id());
                }
            }
            if (!effIds.isEmpty()) {
                for (Effectivity d : effectivityMapper.selectList(Wrappers.<Effectivity>lambdaQuery()
                        .eq(Effectivity::getTenantId, tenantId)
                        .eq(Effectivity::getDeletedAt, 0L)
                        .in(Effectivity::getId, effIds.stream().distinct().toList()))) {
                    defById.put(d.getId(), d);
                }
            }
        }

        for (Long id : ids) {
            List<EffectivityVO> constraints = byTarget.get(id);
            if (constraints == null || constraints.isEmpty()) {
                out.add(id); // 没有约束 = 始终有效
                continue;
            }
            boolean hasInclude = false;
            boolean hasExclude = false;
            for (EffectivityVO v : constraints) {
                Effectivity d = defById.get(v.id());
                if (d == null) {
                    continue;
                }
                EffectivityRules.Match m = EffectivityRules.matches(d, query);
                if (m == EffectivityRules.Match.NO) {
                    continue;
                }
                if (Boolean.TRUE.equals(v.isExclusion())) {
                    if (m == EffectivityRules.Match.YES) {
                        hasExclude = true;
                    }
                } else if (m == EffectivityRules.Match.YES) {
                    hasInclude = true;
                } else {
                    // UNKNOWN：保留。把"判定不了"当"生效"处理是有意的
                    hasInclude = true;
                }
            }
            if (hasInclude && !hasExclude) {
                out.add(id);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------

    /**
     * Attaches an effectivity to a target; an existing binding is reported before the unique index
     * would fail.
     */
    private void bind(long tenantId, Long effectivityId, String targetType, Long targetId, boolean exclusion) {
        EffectivityRef ref = new EffectivityRef();
        ref.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
        ref.setTenantId(tenantId);
        ref.setEffectivityId(effectivityId);
        ref.setTargetType(targetType);
        ref.setTargetId(targetId);
        ref.setIsExclusion(exclusion);
        // uk_eff_ref 会兜底，但先查一次能给出可读提示（而不是 1062）
        EffectivityRef dup = findRef(tenantId, effectivityId, targetType, targetId);
        if (dup != null) {
            throw BizException.of(ErrorCode.CONFLICT,
                    "同一条生效性不能重复挂到同一目标（会导致生效区间出现两条自相矛盾的记录）");
        }
        refMapper.insert(ref);
    }

    private EffectivityRef findRef(long tenantId, Long effectivityId, String targetType, Long targetId) {
        if (effectivityId == null || targetId == null) {
            return null;
        }
        return refMapper.selectOne(Wrappers.<EffectivityRef>lambdaQuery()
                .eq(EffectivityRef::getTenantId, tenantId)
                .eq(EffectivityRef::getEffectivityId, effectivityId)
                .eq(EffectivityRef::getTargetType, targetType)
                .eq(EffectivityRef::getTargetId, targetId)
                .last("LIMIT 1"));
    }

    private Effectivity requireEffectivity(Long id, long tenantId) {
        if (id == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "生效性 id 不能为空");
        }
        Effectivity e = effectivityMapper.selectOne(Wrappers.<Effectivity>lambdaQuery()
                .eq(Effectivity::getId, id)
                .eq(Effectivity::getTenantId, tenantId)
                .eq(Effectivity::getDeletedAt, 0L));
        if (e == null) {
            throw BizException.of(ErrorCode.EFFECTIVITY_NOT_FOUND, "生效性不存在：" + id);
        }
        return e;
    }

    private String normalizeTarget(String targetType) {
        if (!StringUtils.hasText(targetType)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "生效性目标类型不能为空");
        }
        String t = targetType.trim().toUpperCase();
        if (!TARGET_TYPES.contains(t)) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "生效性目标类型只能是 " + TARGET_TYPES + "，收到：" + targetType);
        }
        return t;
    }

    /**
     * 校验"四种粒度各自必须有哪一组字段"。
     *
     * <p>数据库有 {@code chk_eff_payload} 兜着，但它只会甩一句
     * "Check constraint 'chk_eff_payload' is violated"，业务人员看不懂。
     * 这里明确说"DATE 型必须填生效起始日期"。
     */
    private void validatePayload(SaveEffectivityCmd cmd) {
        String t = cmd.effectivityType() == null ? "" : cmd.effectivityType().toUpperCase();
        switch (t) {
            case "DATE" -> {
                if (cmd.startDate() == null) {
                    throw BizException.of(ErrorCode.EFFECTIVITY_TYPE_MISMATCH,
                            "DATE 型生效性必须填「生效起始日期」（startDate）");
                }
                if (cmd.endDate() != null && cmd.endDate().isBefore(cmd.startDate())) {
                    throw BizException.of(ErrorCode.EFFECTIVITY_TYPE_MISMATCH,
                            "生效结束日期不能早于起始日期");
                }
            }
            case "SERIAL" -> {
                if (!StringUtils.hasText(cmd.startSerial())) {
                    throw BizException.of(ErrorCode.EFFECTIVITY_TYPE_MISMATCH,
                            "SERIAL 型生效性必须填「起始序列号」（startSerial）");
                }
            }
            case "LOT" -> {
                if (!StringUtils.hasText(cmd.startLot())) {
                    throw BizException.of(ErrorCode.EFFECTIVITY_TYPE_MISMATCH,
                            "LOT 型生效性必须填「起始批次号」（startLot）");
                }
            }
            case "UNIT" -> {
                // UNIT 型的全部意义是"只对某一台/某个配置生效"。
                // 不给配置项时 EffectivityRules#matches 返回 UNKNOWN（既不 YES 也不 NO），
                // 界面上这条生效性看着"限定住了"，实际对任何配置都没有限定 ——
                // 唯一的实际效果，是让看的人以为它被限定住了。这是比不做更坏的结果。
                //
                // 只在写侧拦，读侧语义不变：存量数据不会因为这次改动改变判定结果。
                if (capabilityService.isEffective(CAP_UNIT_REQUIRE_CONFIG_ITEM)
                        && cmd.configurationItemId() == null) {
                    throw BizException.of(ErrorCode.EFFECTIVITY_TYPE_MISMATCH,
                            "UNIT 型生效性必须指定「配置项」（configurationItemId）："
                                    + "它是按单台/单配置判定的，不给配置项就对任何产品都不生效，"
                                    + "只会让人误以为已被限定。若要表达「对全部配置生效」，"
                                    + "请改用 DATE/SERIAL/LOT 型 —— 那才是「从什么时候起」的语义");
                }
            }
            default -> throw BizException.of(ErrorCode.EFFECTIVITY_TYPE_MISMATCH,
                    "生效性类型只能是 DATE/SERIAL/LOT/UNIT，收到：" + cmd.effectivityType());
        }
    }

    @Override
    public EffectivityAuditVO unitAudit(int limit) {
        requireWrite();
        long tenantId = TenantContext.get();
        List<Effectivity> all = effectivityMapper.selectList(Wrappers.<Effectivity>lambdaQuery()
                .eq(Effectivity::getTenantId, tenantId)
                .eq(Effectivity::getEffectivityType, "UNIT")
                .eq(Effectivity::getDeletedAt, 0L));
        List<Effectivity> bad = all.stream().filter(e -> e.getConfigurationItemId() == null).toList();

        List<AuditRow> samples = new ArrayList<>();
        int cap = limit <= 0 ? 20 : Math.min(limit, 200);
        for (Effectivity e : bad.stream().limit(cap).toList()) {
            EffectivityRef ref = firstRefOf(e.getId());
            samples.add(new AuditRow(e.getId(), e.getEffectivityCode(), e.getName(),
                    ref == null ? null : ref.getTargetType(), ref == null ? null : ref.getTargetId()));
        }
        String advice = bad.isEmpty()
                ? "存量 UNIT 型生效性都带了配置项，可以直接保持写侧强制"
                : "存量有 " + bad.size() + " 条 UNIT 型没有配置项。这些行现在是「对任何产品都不限定」——"
                        + "逐条确认是漏填还是本就不想限定：漏填的补上配置项，"
                        + "本就不想限定的改成 DATE/SERIAL/LOT 型。**本接口不改任何数据**，改由人工确认后进行。";
        return new EffectivityAuditVO(capabilityService.isEffective(CAP_UNIT_REQUIRE_CONFIG_ITEM),
                all.size(), bad.size(), samples, advice);
    }

    /** 取一条挂载（体检只回第一行，够定位；它不是给机器用的清单） */
    private EffectivityRef firstRefOf(Long effectivityId) {
        long tenantId = TenantContext.get();
        List<EffectivityRef> refs = refMapper.selectList(Wrappers.<EffectivityRef>lambdaQuery()
                .eq(EffectivityRef::getTenantId, tenantId)
                .eq(EffectivityRef::getEffectivityId, effectivityId)
                .last("LIMIT 1"));
        return refs.isEmpty() ? null : refs.get(0);
    }

    private String defaultName(SaveEffectivityCmd cmd) {
        Effectivity tmp = new Effectivity();
        tmp.setEffectivityType(cmd.effectivityType());
        tmp.setStartDate(cmd.startDate());
        tmp.setEndDate(cmd.endDate());
        tmp.setStartSerial(cmd.startSerial());
        tmp.setEndSerial(cmd.endSerial());
        tmp.setStartLot(cmd.startLot());
        tmp.setEndLot(cmd.endLot());
        tmp.setConfigurationItemId(cmd.configurationItemId());
        return EffectivityRules.label(tmp, Boolean.TRUE.equals(cmd.isExclusion()));
    }

    private String generateCode(String targetType) {
        String prefix = switch (targetType) {
            case "BOM_LINE" -> "EFF-BL";
            case "PART_REVISION" -> "EFF-PR";
            case "DOCUMENT_REVISION" -> "EFF-DR";
            default -> "EFF";
        };
        // 用毫秒时间戳后缀而不是"查最大号 +1"：并发下后者会撞唯一索引，
        // 而这里不需要连续编号（编码只是给人一个引用名）
        return prefix + "-" + System.currentTimeMillis();
    }

    private EffectivityVO toVO(Effectivity e, String targetType, Long targetId, boolean exclusion) {
        return new EffectivityVO(
                e.getId(), e.getEffectivityCode(), e.getName(), e.getEffectivityType(),
                e.getStartDate(), e.getEndDate(), e.getStartSerial(), e.getEndSerial(),
                e.getStartLot(), e.getEndLot(), e.getConfigurationItemId(),
                targetType, targetId, exclusion, e.getRemark(),
                EffectivityRules.label(e, exclusion));
    }
}
