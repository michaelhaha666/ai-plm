package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 执行成组替代（UC-BOM-05 AC-3 的"一起换"）。
 *
 * <p><b>为什么执行要用"逐行映射"而不是"一个替代件换全部"</b>：
 * 成组替代是 <b>N:M</b> 的（电源模块换型：5 个原料行 → 5 个新件）。
 * 若接口只收"一个替代件 id"，则 N:M 无法表达，只能退化成 N:1，
 * 而 N:1 在真实换型里几乎不存在 —— 于是"能登记、不能执行"，
 * {@code assertAtomicComplete} 也就永远没有调用方（这正是它此前的状态）。
 *
 * <p>{@code mappings} 为空时的降级：仅当组只有<b>一个</b>替代件时自动全行映射。
 * 多于一个而调用方不给映射，拒绝而不是挑第一个 —— 猜出来的映射
 * 会安静地把 5 个件全换成同一个电容，且事后只能从 BOM 历史里看出来。
 *
 * <p><b>不提供 dryRun 开关</b>：预演与执行走同一套校验又不落库，
 * 等于有两份会漂移的校验实现。要看结果就在草稿结构上执行，看完删掉。
 *
 * @param groupId      成组替代组头 id
 * @param structureId  在哪棵 BOM 上执行（<b>必填，不猜</b>：同一父件版本下有设计/制造等多个视图，
 *                     猜错一个视图就是默默改掉了制造的投产结构）
 * @param mappings     逐行映射：哪一行换成哪个件
 * @param remark       执行说明（进审计，不进 BOM 行）
 */
public record ExecuteSubstitutionCmd(
        Long groupId,
        Long structureId,
        List<SubstituteLineMapping> mappings,
        String remark
) {

    /**
     * 一条原料行 → 一个替代件。
     *
     * @param sourceLineId     必须是该组 SOURCE 侧成员指向的 BOM 行
     * @param substitutePartId 必须是该组 SUBSTITUTE 侧成员
     */
    public record SubstituteLineMapping(Long sourceLineId, Long substitutePartId) {
    }
}
