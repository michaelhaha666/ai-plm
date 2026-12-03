package com.aiplm.plm.core.dto;

/**
 * 多站点 MBOM 变体的写操作入参（docs/03 未完成清单 B-2）。
 *
 * <p><b>为什么 siteCode / lineCode 允许为空</b>：它们有明确的默认语义 ——
 * 空 ⇒ {@code '*'} ⇒ 通用。强制填会让"我们只有一个厂"的客户每次多填两格，
 * 而这两格填什么他们没有概念。
 */
public final class MbomVariantCmd {

    private MbomVariantCmd() {
    }

    /**
     * 派生一个站点 / 产线变体。
     *
     * @param sourceStructureId 源结构（通常是 DESIGN 视图那棵 EBOM）
     * @param viewCode          目标视图，默认 MANUFACTURE
     * @param siteCode          站点，空 = '*'（通用）
     * @param lineCode          产线，空 = '*'（该站点全产线通用）
     */
    public record Derive(
            Long partRevisionId,
            Long sourceStructureId,
            String viewCode,
            String siteCode,
            String lineCode,
            String sourceRef
    ) {
    }
}
