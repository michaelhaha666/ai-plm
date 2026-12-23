package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.MdIbaValue;
import com.aiplm.plm.core.dto.IbaValueVO;
import com.aiplm.plm.core.dto.TypeFieldVO;
import com.aiplm.plm.core.dto.VersionCompareVO;
import com.aiplm.plm.core.iba.IbaProjection;
import com.aiplm.plm.core.mapper.MdIbaValueMapper;
import com.aiplm.plm.core.service.IbaValueService;
import com.aiplm.plm.core.service.MdTypeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reads and writes attribute values. Each value is stored as JSON and in a typed column for
 * searching, always together.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IbaValueServiceImpl implements IbaValueService {

    private final MdIbaValueMapper valueMapper;
    private final MdTypeService mdTypeService;
    private final ObjectMapper objectMapper;

    /** 值最终归属的业务对象类型。PART_ITERATION 上的值恒属于某个 PART */
    private static final String OWNER_TYPE_PART = "PART";

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveForIteration(Long iterationId, Long ownerPartId, Long typeId, Map<String, Object> values) {
        if (iterationId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "迭代 id 不能为空");
        }
        // 不替调用方兜底查 owner：漏写 owner 的后果是"这批值永远搜不到"（不报错），
        // 属于最难排查的一类故障。宁可在这里明确失败。
        if (ownerPartId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "ownerPartId 不能为空 —— 属性值必须记录归属物料，否则按属性检索搜不到它");
        }
        long tenantId = TenantContext.get();
        Map<String, TypeFieldVO> fields = mdTypeService.fieldMapOf(typeId);

        Map<String, Object> incoming = values == null ? Map.of() : values;

        // 传了类型上不存在的属性就直接报错。
        // 静默忽略会让调用方以为"存进去了" —— 后面检索不到时，排查方向会完全跑偏。
        for (String code : incoming.keySet()) {
            if (!fields.containsKey(code)) {
                throw BizException.of(ErrorCode.IBA_TYPE_MISMATCH,
                        "属性 " + code + " 不属于该物料类型（该类型只有：" + fields.keySet() + "）");
            }
        }

        // 先取库里已有的属性编码，供后面的必填校验与"全量替换"共用 ——
        // 只查一次，避免每个必填字段各查一遍（N+1）。
        Set<String> previousCodes = new HashSet<>();
        for (MdIbaValue v : valueMapper.selectList(Wrappers.<MdIbaValue>lambdaQuery()
                .eq(MdIbaValue::getEntityType, ENTITY_TYPE_PART_ITERATION)
                .eq(MdIbaValue::getEntityId, iterationId))) {
            previousCodes.add(v.getIbaCode());
        }

        // 必填校验：必须是"本次提交里有值"。
        //
        // ★ 不能把"库里已有值"也算满足 —— 本方法是**全量替换**语义（见文末：本次没传、库里有的键会被删掉；
        //   前端表单只提交有值的字段，"清空某个属性"靠的正是不提交它）。原先这里按"局部更新"放行库里已有值，
        //   结果是：只提交一个非必填属性 → 校验通过 → 文末把材质等必填属性**静默删掉**，
        //   数据落入"必填为空"的非法状态且没有任何报错。前端总是整组提交，所以一直没暴露；
        //   任何只传部分键的调用方（脚本、集成、AI）都会踩中。
        //   要"只改一个属性"，调用方先取现值、整组提交 —— 与前端表单一致。
        for (TypeFieldVO f : fields.values()) {
            if (!f.required()) {
                continue;
            }
            if (isBlank(incoming.get(f.ibaCode()))) {
                boolean wouldDelete = previousCodes.contains(f.ibaCode());
                throw BizException.of(ErrorCode.IBA_REQUIRED_MISSING,
                        "必填属性未填写：" + f.name() + "（" + f.ibaCode() + "）"
                                + (wouldDelete ? "。注意：属性保存是全量替换，未提交的属性会被清空 ——"
                                + "只想改其中几项时，请连同现有值一起提交" : ""));
            }
        }

        Set<String> written = new LinkedHashSet<>();
        for (TypeFieldVO f : fields.values()) {
            Object raw = incoming.get(f.ibaCode());
            if (isBlank(raw)) {
                continue;
            }
            IbaProjection.Projection p = IbaProjection.project(
                    f.dataType(), raw, f.constraintsJson(), f.searchable(), objectMapper);
            MdIbaValue row = new MdIbaValue();
            row.setId(IdWorker.getId());
            row.setTenantId(tenantId);
            row.setEntityType(ENTITY_TYPE_PART_ITERATION);
            row.setEntityId(iterationId);
            row.setOwnerType(OWNER_TYPE_PART);
            row.setOwnerId(ownerPartId);
            row.setIbaCode(f.ibaCode());
            row.setValueJson(p.json());
            row.setValueText(p.text());
            row.setValueNum(p.num());
            valueMapper.upsert(row);
            written.add(f.ibaCode());
        }

        // 全量替换语义：本次没传、但库里有的键要删掉，否则"清空字段"是假的
        previousCodes.removeAll(written);
        if (!previousCodes.isEmpty()) {
            valueMapper.delete(Wrappers.<MdIbaValue>lambdaQuery()
                    .eq(MdIbaValue::getEntityType, ENTITY_TYPE_PART_ITERATION)
                    .eq(MdIbaValue::getEntityId, iterationId)
                    .in(MdIbaValue::getIbaCode, previousCodes));
            log.debug("迭代 {} 移除了属性 {}", iterationId, previousCodes);
        }
    }

    private boolean isBlank(Object v) {
        return v == null || (v instanceof String s && s.isBlank());
    }

    @Override
    public List<IbaValueVO> loadForIteration(Long iterationId, Long typeId) {
        Map<Long, List<IbaValueVO>> m = loadForIterations(List.of(iterationId), typeId);
        return m.getOrDefault(iterationId, List.of());
    }

    @Override
    public Map<Long, List<IbaValueVO>> loadForIterations(List<Long> iterationIds, Long typeId) {
        Map<Long, List<IbaValueVO>> result = new LinkedHashMap<>();
        if (iterationIds == null || iterationIds.isEmpty()) {
            return result;
        }
        // 一次取回，避免逐条查：详情页有 N 个历史小版本就是 N 次查询
        List<MdIbaValue> rows = valueMapper.selectList(Wrappers.<MdIbaValue>lambdaQuery()
                .eq(MdIbaValue::getTenantId, TenantContext.get())
                .eq(MdIbaValue::getEntityType, ENTITY_TYPE_PART_ITERATION)
                .in(MdIbaValue::getEntityId, iterationIds));

        List<TypeFieldVO> fields = mdTypeService.fieldsOf(typeId);
        Map<String, TypeFieldVO> byCode = new LinkedHashMap<>();
        for (TypeFieldVO f : fields) {
            byCode.put(f.ibaCode(), f);
        }

        Map<Long, Map<String, MdIbaValue>> grouped = new LinkedHashMap<>();
        for (MdIbaValue r : rows) {
            grouped.computeIfAbsent(r.getEntityId(), k -> new LinkedHashMap<>()).put(r.getIbaCode(), r);
        }

        for (Long iterId : iterationIds) {
            Map<String, MdIbaValue> own = grouped.getOrDefault(iterId, Map.of());
            List<IbaValueVO> list = new ArrayList<>();
            // 按类型字段定义顺序输出，且即使该迭代没有值也补一条空值 ——
            // 这样前端"版本对比"表格的行永远对齐，不会因为某版本缺属性而错位
            for (TypeFieldVO f : fields) {
                MdIbaValue row = own.get(f.ibaCode());
                list.add(toVO(f, row));
            }
            result.put(iterId, list);
        }
        return result;
    }

    /**
     * Combines a field definition with its stored value. An unreadable value is shown raw instead of
     * failing the page.
     */
    private IbaValueVO toVO(TypeFieldVO f, MdIbaValue row) {
        if (row == null || row.getValueJson() == null) {
            return new IbaValueVO(f.ibaCode(), f.name(), f.dataType(), null, null);
        }
        Object parsed = null;
        JsonNode node;
        try {
            node = objectMapper.readTree(row.getValueJson());
        } catch (Exception e) {
            // 值坏了也要给出可见结果，而不是整个详情页 500
            log.warn("IBA 值 JSON 解析失败：entity={} code={} json={}",
                    row.getEntityId(), row.getIbaCode(), row.getValueJson());
            return new IbaValueVO(f.ibaCode(), f.name(), f.dataType(), null, row.getValueJson());
        }
        if (node.isNumber()) {
            parsed = node.decimalValue();
        } else if (node.isBoolean()) {
            parsed = node.booleanValue();
        } else if (node.isNull()) {
            parsed = null;
        } else {
            parsed = node.asText();
        }
        return new IbaValueVO(f.ibaCode(), f.name(), f.dataType(), parsed, display(f.dataType(), parsed));
    }

    /** 展示用文本。给人看的一律是原值，不是检索投影（定宽补零的值不能给用户看） */
    private String display(String dataType, Object value) {
        if (value == null) {
            return null;
        }
        if ("BOOLEAN".equalsIgnoreCase(dataType)) {
            return Boolean.TRUE.equals(value) ? "是" : "否";
        }
        if (value instanceof java.math.BigDecimal bd) {
            return bd.stripTrailingZeros().toPlainString();
        }
        return String.valueOf(value);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void copyIterationValues(Long fromIterationId, Long toIterationId, Long ownerPartId) {
        if (ownerPartId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "ownerPartId 不能为空 —— 复制属性值必须记录归属物料，否则副本上的值搜不到");
        }
        long tenantId = TenantContext.get();
        List<MdIbaValue> src = valueMapper.selectList(Wrappers.<MdIbaValue>lambdaQuery()
                .eq(MdIbaValue::getEntityType, ENTITY_TYPE_PART_ITERATION)
                .eq(MdIbaValue::getEntityId, fromIterationId));
        for (MdIbaValue s : src) {
            MdIbaValue row = new MdIbaValue();
            row.setId(IdWorker.getId());
            row.setTenantId(tenantId);
            row.setEntityType(ENTITY_TYPE_PART_ITERATION);
            row.setEntityId(toIterationId);
            // 归属对象与源值相同：复制的是"同一个物料的另一个小版本"
            row.setOwnerType(OWNER_TYPE_PART);
            row.setOwnerId(ownerPartId);
            row.setIbaCode(s.getIbaCode());
            row.setValueJson(s.getValueJson());
            row.setValueText(s.getValueText());
            row.setValueNum(s.getValueNum());
            valueMapper.upsert(row);
        }
        if (!src.isEmpty()) {
            log.debug("迭代 {} → {} 复制了 {} 个属性值（归属物料 {}）",
                    fromIterationId, toIterationId, src.size(), ownerPartId);
        }
    }

    @Override
    public VersionCompareVO compare(Long leftIterationId, Long rightIterationId, Long typeId) {
        List<IbaValueVO> left = loadForIteration(leftIterationId, typeId);
        List<IbaValueVO> right = loadForIteration(rightIterationId, typeId);

        Map<String, IbaValueVO> rightByCode = new LinkedHashMap<>();
        for (IbaValueVO v : right) {
            rightByCode.put(v.ibaCode(), v);
        }

        List<VersionCompareVO.AttributeDiffVO> diffs = new ArrayList<>();
        int changed = 0;
        for (IbaValueVO l : left) {
            IbaValueVO r = rightByCode.get(l.ibaCode());
            String lv = l.display();
            String rv = r == null ? null : r.display();

            boolean leftEmpty = lv == null || lv.isBlank();
            boolean rightEmpty = rv == null || rv.isBlank();
            String presence = leftEmpty && rightEmpty ? "NONE"
                    : leftEmpty ? "RIGHT_ONLY"
                    : rightEmpty ? "LEFT_ONLY" : "BOTH";

            // 数值语义比较：1 与 1.0 视为相同。直接比字符串会把它们判成不同，
            // 于是"只改了个小数位写法"也会被报成变更项 —— 用户会不再相信这个对比结果。
            boolean same;
            if (leftEmpty && rightEmpty) {
                same = true;
            } else if ("INTEGER".equalsIgnoreCase(l.dataType()) || "DECIMAL".equalsIgnoreCase(l.dataType())) {
                same = bothNumericEqual(l.value(), r == null ? null : r.value());
            } else {
                same = Objects.equals(lv, rv);
            }
            boolean isChanged = !same;
            if (isChanged) {
                changed++;
            }
            diffs.add(new VersionCompareVO.AttributeDiffVO(
                    l.ibaCode(), l.name(), l.dataType(), lv, rv, isChanged, presence));
        }
        diffs.sort(Comparator.comparing(VersionCompareVO.AttributeDiffVO::ibaCode));
        return new VersionCompareVO(null, null, diffs, changed);
    }

    private boolean bothNumericEqual(Object a, Object b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        try {
            return new java.math.BigDecimal(String.valueOf(a))
                    .compareTo(new java.math.BigDecimal(String.valueOf(b))) == 0;
        } catch (NumberFormatException e) {
            return Objects.equals(String.valueOf(a), String.valueOf(b));
        }
    }
}
