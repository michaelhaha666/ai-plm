package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.MdClassification;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartUsageStat;
import com.aiplm.plm.core.dto.PartUsageStatVO;
import com.aiplm.plm.core.dto.PartVO;
import com.aiplm.plm.core.dto.RebuildUsageCmd;
import com.aiplm.plm.core.dto.UsageRebuildResultVO;
import com.aiplm.plm.core.mapper.MdClassificationMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartUsageStatMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.PartService;
import com.aiplm.plm.core.service.PartUsageStatService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * @see PartUsageStatService 的两条硬纪律：通用件按<b>跨机型数</b>判定；
 * 统计必须显式回答"还算不算数"。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PartUsageStatServiceImpl implements PartUsageStatService {

    private static final String CAP = "MD_USAGE_STAT";

    /** 能力开关没配、调用方也没传时的兜底阈值（跨机型数下限） */
    private static final int DEFAULT_THRESHOLD = 3;

    /**
     * 向上遍历 BOM 找"顶层父件"的递归深度上限。
     *
     * <p>★ BOM 里不该有环（防环在写入侧），但统计是<b>读</b> ——
     * 读侧撞上环时若不设上限就是 {@code StackOverflowError}，
     * 那是 {@code Error} 不是 {@code Exception}，会绕过所有 {@code rollbackFor}，
     * 表现为"点一下统计，应用就没反应了"。宁可明确失败。
     */
    private static final int MAX_DEPTH = 200;

    private static final int BATCH = 500;

    private final PartUsageStatMapper statMapper;
    private final PartMapper partMapper;
    private final MdClassificationMapper clsMapper;
    private final AclService aclService;
    private final CapabilityService capabilityService;
    private final AuditService auditService;
    private final PartService partService;
    private final ObjectMapper json = new ObjectMapper();

    // ---------------- 读 ----------------

    @Override
    public PartUsageStatVO stat(Long partId) {
        long tenantId = TenantContext.get();
        PartUsageStat row = statMapper.selectOne(Wrappers.<PartUsageStat>lambdaQuery()
                .eq(PartUsageStat::getTenantId, tenantId)
                .eq(PartUsageStat::getPartId, partId));
        int threshold = threshold();
        if (row == null) {
            // ★ "没有统计行"必须如实表达为"没统计过"，不能显示成 0 引用的物料 ——
            // 后者会让用户以为"这东西没人用，可以删了"。
            Part p = partMapper.selectById(partId);
            return new PartUsageStatVO(String.valueOf(partId),
                    p == null ? null : p.getPartNumber(), p == null ? null : p.getName(),
                    0, 0, null, false, threshold, "尚未统计（请先执行重建）", null, true);
        }
        return toVO(row, threshold, tenantId);
    }

    @Override
    public List<PartUsageStatVO> top(int limit, boolean onlyGeneral) {
        long tenantId = TenantContext.get();
        int size = Math.min(Math.max(limit, 1), 200);
        var q = Wrappers.<PartUsageStat>lambdaQuery()
                .eq(PartUsageStat::getTenantId, tenantId)
                .eq(onlyGeneral, PartUsageStat::getIsGeneralPart, Boolean.TRUE)
                .orderByDesc(PartUsageStat::getModelCount)
                .orderByDesc(PartUsageStat::getUsageCount)
                .last("LIMIT " + size);
        List<PartUsageStat> rows = statMapper.selectList(q);
        int threshold = threshold();
        List<PartUsageStatVO> out = new ArrayList<>(rows.size());
        for (PartUsageStat r : rows) {
            PartUsageStatVO vo = toVO(r, threshold, tenantId);
            out.add(new PartUsageStatVO(vo.partId(), vo.partNumber(), vo.partName(),
                    vo.modelCount(), vo.usageCount(), vo.lastUsedAt(), vo.generalPart(),
                    vo.generalThreshold(), vo.generalReason(), vo.refreshedAt(), vo.stale()));
        }
        return out;
    }

    @Override
    public int threshold() {
        return resolveThreshold(null).value();
    }

    // ---------------- 重建 ----------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UsageRebuildResultVO rebuild(RebuildUsageCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        capabilityService.requireEffective(CAP);

        long tenantId = TenantContext.get();
        long t0 = System.currentTimeMillis();
        Threshold th = resolveThreshold(cmd == null ? null : cmd.generalPartMinModels());

        // 1) 引用次数与最后引用时间（一条 SQL 拿全）
        Map<Long, Agg> agg = new HashMap<>();
        for (Map<String, Object> r : statMapper.aggregateUsage(tenantId)) {
            Object pid = r.get("part_id");
            if (pid == null) {
                continue;
            }
            agg.put(((Number) pid).longValue(), new Agg(
                    intOf(r.get("usage_count")),
                    timeOf(r.get("last_used_at")),
                    timeOf(r.get("last_changed_at"))));
        }

        // 2) BOM 图（子件 → 父件），一次装载
        Map<Long, Set<Long>> parents = new HashMap<>();
        for (Map<String, Object> r : statMapper.parentEdges(tenantId)) {
            Object c = r.get("child_part_id");
            Object p = r.get("parent_part_id");
            if (c == null || p == null) {
                continue;
            }
            parents.computeIfAbsent(((Number) c).longValue(), k -> new LinkedHashSet<>())
                    .add(((Number) p).longValue());
        }

        // 3) 待统计的物料范围
        List<Long> scope = resolveScope(tenantId, cmd);

        // 4) 逐物料求"顶层父件集合" —— 记忆化，每个物料只算一次
        Map<Long, Set<Long>> memo = new HashMap<>();
        List<PartUsageStat> rows = new ArrayList<>(scope.size());
        LocalDateTime now = LocalDateTime.now();
        int generalCount = 0;

        for (Long partId : scope) {
            Agg a = agg.get(partId);
            int usageCount = a == null ? 0 : a.usageCount();
            int modelCount = rootsOf(partId, parents, memo, new HashSet<>(), 0).size();
            boolean general = modelCount >= th.value();
            if (general) {
                generalCount++;
            }
            PartUsageStat row = new PartUsageStat();
            row.setId(IdWorker.getId());
            row.setTenantId(tenantId);
            row.setPartId(partId);
            row.setModelCount(modelCount);
            row.setUsageCount(usageCount);
            row.setLastUsedAt(a == null ? null : a.lastUsedAt());
            row.setIsGeneralPart(general);
            row.setRefreshedAt(now);
            rows.add(row);
        }

        // 5) 分批 upsert
        for (int i = 0; i < rows.size(); i += BATCH) {
            statMapper.batchUpsert(rows.subList(i, Math.min(i + BATCH, rows.size())));
        }

        int elapsed = (int) (System.currentTimeMillis() - t0);
        try (var scope2 = auditService.scope()) {
            auditService.human("REBUILD_USAGE_STAT", AclTargets.MD, null, null,
                    kv("partCount", rows.size(), "generalCount", generalCount,
                            "threshold", th.value(), "thresholdSource", th.source(),
                            "elapsedMs", elapsed));
        }
        return new UsageRebuildResultVO(rows.size(), generalCount, th.value(), elapsed, th.source());
    }

    // ---------------- 内部 ----------------

    /**
     * 某个物料被哪些<b>顶层父件</b>（不再被任何 BOM 引用的物料）覆盖到。
     *
     * <p>★ 这就是"被多少个产品型号使用"的可计算定义：
     * 顶层父件就是产品/机型的根。它不依赖 {@code part.container_type} 是否被正确填写 ——
     * 依赖那个字段的话，客户没维护归属时所有物料的机型数都会是 0，
     * 于是"通用件"永远识别不出来，而这个失败是<b>静默的</b>（数字看着很正常）。
     */
    private Set<Long> rootsOf(Long partId, Map<Long, Set<Long>> parents,
                              Map<Long, Set<Long>> memo, Set<Long> path, int depth) {
        Set<Long> cached = memo.get(partId);
        if (cached != null) {
            return cached;
        }
        if (depth > MAX_DEPTH) {
            throw BizException.of(ErrorCode.BOM_CYCLE_DETECTED,
                    "BOM 层级超过 " + MAX_DEPTH + " 层（或存在环），无法计算使用统计：物料 " + partId);
        }
        if (!path.add(partId)) {
            // 环：沿着它走下去永远到不了根。这里截断而不是抛异常，
            // 因为统计是读路径 —— 一个环不该让整批统计失败。
            log.warn("[USAGE] BOM 存在环，物料 {} 的顶层父件集合在此截断", partId);
            return Set.of();
        }
        Set<Long> ps = parents.get(partId);
        Set<Long> result;
        if (ps == null || ps.isEmpty()) {
            result = new HashSet<>();
            result.add(partId);
        } else {
            result = new HashSet<>();
            for (Long p : ps) {
                result.addAll(rootsOf(p, parents, memo, path, depth + 1));
            }
        }
        path.remove(partId);
        memo.put(partId, result);
        return result;
    }

    /** Parts to recalculate: the given ids, a classification subtree, or all. */
    private List<Long> resolveScope(long tenantId, RebuildUsageCmd cmd) {
        if (cmd != null && cmd.partIds() != null && !cmd.partIds().isEmpty()) {
            List<Long> ids = new ArrayList<>();
            for (String s : cmd.partIds()) {
                if (StringUtils.hasText(s)) {
                    ids.add(Long.valueOf(s.trim()));
                }
            }
            return ids;
        }
        if (cmd != null && StringUtils.hasText(cmd.classificationId())) {
            Long clsId = Long.valueOf(cmd.classificationId().trim());
            MdClassification c = clsMapper.selectById(clsId);
            if (c == null || c.getClsPath() == null) {
                throw BizException.of(ErrorCode.CLS_NOT_FOUND, "分类不存在：" + clsId);
            }
            List<MdClassification> subtree = clsMapper.selectList(Wrappers.<MdClassification>lambdaQuery()
                    .eq(MdClassification::getTenantId, tenantId)
                    .eq(MdClassification::getDeletedAt, 0L)
                    .likeRight(MdClassification::getClsPath, c.getClsPath()));
            List<Long> clsIds = subtree.stream().map(MdClassification::getId).toList();
            return partMapper.selectList(Wrappers.<Part>lambdaQuery()
                    .eq(Part::getTenantId, tenantId)
                    .eq(Part::getDeletedAt, 0L)
                    .in(Part::getClassificationId, clsIds)
                    .orderByAsc(Part::getId)).stream().map(Part::getId).toList();
        }
        // 全量：所有存活物料。零引用的也要写行 ——
        // "没有统计行"与"统计结果是 0"必须是两种可区分的状态。
        return partMapper.selectList(Wrappers.<Part>lambdaQuery()
                .eq(Part::getTenantId, tenantId)
                .eq(Part::getDeletedAt, 0L)
                .orderByAsc(Part::getId)).stream().map(Part::getId).toList();
    }

    /**
     * 阈值的三层来源：调用方参数 → 能力开关配置 → 兜底常量。
     *
     * <p>为什么三层而不是两层：能力开关里没配 与 本次调用没传 是两种缺失，
     * 但真正重要的第三层是"客户从来没管过这件事" —— 那也必须有一个答案，
     * 否则接口会因为没有默认值而无法上线。把这个兜底写在常量里并注明，
     * 比让它悄悄变成 0（那样所有物料都是通用件）要好。
     */
    private Threshold resolveThreshold(Integer requested) {
        if (requested != null && requested > 0) {
            return new Threshold(requested, "REQUEST");
        }
        try {
            String cfg = capabilityService.get(CAP).configJson();
            if (StringUtils.hasText(cfg)) {
                JsonNode n = json.readTree(cfg);
                JsonNode v = n.get("generalPartMinModels");
                if (v != null && v.isNumber() && v.asInt() > 0) {
                    return new Threshold(v.asInt(), "CAPABILITY");
                }
            }
        } catch (Exception e) {
            log.warn("[USAGE] 读取能力开关 {} 的 config_json 失败，改用兜底阈值：{}", CAP, e.getMessage());
        }
        return new Threshold(DEFAULT_THRESHOLD, "DEFAULT");
    }

    /** Adds whether the figures are outdated and why the part counts as general or not. */
    private PartUsageStatVO toVO(PartUsageStat row, int threshold, long tenantId) {
        int modelCount = row.getModelCount() == null ? 0 : row.getModelCount();
        boolean general = Boolean.TRUE.equals(row.getIsGeneralPart());
        LocalDateTime changed = statMapper.lastChangedAtOf(tenantId, row.getPartId());
        boolean stale = row.getRefreshedAt() == null
                || (changed != null && row.getRefreshedAt().isBefore(changed));
        String reason = general
                ? "被 " + modelCount + " 个顶层机型使用，达到阈值 " + threshold
                : "仅被 " + modelCount + " 个顶层机型使用，未达阈值 " + threshold;
        Part p = partMapper.selectById(row.getPartId());
        return new PartUsageStatVO(
                String.valueOf(row.getPartId()),
                p == null ? null : p.getPartNumber(),
                p == null ? null : p.getName(),
                modelCount, row.getUsageCount(), row.getLastUsedAt(),
                general, threshold, reason, row.getRefreshedAt(), stale);
    }

    private record Threshold(int value, String source) {
    }

    private record Agg(int usageCount, LocalDateTime lastUsedAt, LocalDateTime lastChangedAt) {
    }

    private static Integer intOf(Object v) {
        return v == null ? 0 : ((Number) v).intValue();
    }

    private static LocalDateTime timeOf(Object v) {
        return v instanceof LocalDateTime t ? t : null;
    }
}
