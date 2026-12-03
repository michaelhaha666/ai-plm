package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 一条生效性配置（含它挂在谁身上）。
 *
 * <p>{@code effectivityType} 四值 DATE / SERIAL / LOT / UNIT 对应四种粒度。
 * 返回体里同时给出四组起止字段（而不是按类型只给一组），因为前端要用同一张表单渲染 ——
 * 按类型裁剪字段会让"改类型"这个操作要求前端重建表单。
 *
 * <p>{@code label} 是给人看的一句话摘要（"2026-06-01 起"），
 * 树上的小图标与提示文案直接用它，避免每处客户端各写一遍拼装逻辑。
 */
public record EffectivityVO(
        Long id,
        String effectivityCode,
        String name,
        String effectivityType,
        LocalDateTime startDate,
        LocalDateTime endDate,
        String startSerial,
        String endSerial,
        String startLot,
        String endLot,
        Long configurationItemId,
        /** BOM_LINE / PART_REVISION / DOCUMENT_REVISION */
        String targetType,
        Long targetId,
        /** 1 = 排除生效（该区间内失效），用于"先按 A 做、这段时间不要 A"这类场景 */
        Boolean isExclusion,
        String remark,
        /** 人话摘要，如「2026-06-01 起」/「SN-100 之后」 */
        String label
) {
}
