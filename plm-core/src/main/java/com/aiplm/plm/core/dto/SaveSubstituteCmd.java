package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;

/**
 * 新增替代件。
 *
 * <p>{@code substituteKind} 三值：LINE / GLOBAL / GROUP。
 * 不同 kind 必填字段不同，在服务层校验：
 * <ul>
 *   <li>LINE  → 需要 {@code bomLineId}（被替代方由该行的 child_part 推出，不用传）</li>
 *   <li>GLOBAL → 需要 {@code sourcePartId} 与 {@code substitutePartId}；
 *       服务端会把两者中 id 小的存进 {@code part_low_id}，保证 (A,B) 与 (B,A) 只存一条</li>
 *   <li>GROUP  → 需要 {@code groupId} 与 {@code memberSide}（SOURCE 侧传 bomLineId，SUBSTITUTE 侧传 substitutePartId）</li>
 * </ul>
 */
public record SaveSubstituteCmd(

        @NotBlank(message = "替代类型不能为空")
        @Pattern(regexp = "LINE|GLOBAL|GROUP", message = "替代类型只能是 LINE/GLOBAL/GROUP")
        String substituteKind,

        /** LINE 用：挂载的 BOM 行 */
        Long bomLineId,

        /** GLOBAL 用：被替代方 */
        Long sourcePartId,

        /** GLOBAL / LINE / GROUP(SUBSTITUTE 侧) 用：替代件 */
        Long substitutePartId,

        /** GROUP 用：组头 */
        Long groupId,
        String groupCode,
        String groupName,
        String memberSide,

        /**
         * EQUIVALENT=等同（双向） / SUBSTITUTE=单向替代 / UPGRADE=升级替代 /
         * PARTIAL=部分替代 / COMPLETE=完全替代。取值口径见字典 {@code ALTERNATE_TYPE}。
         *
         * <p>★ UPGRADE 是后加的：它有"旧料用完不再采购"的附加语义，
         * 采购要按它做断点计划。混进 SUBSTITUTE 会丢掉这个信号。
         */
        @Pattern(regexp = "EQUIVALENT|PARTIAL|COMPLETE|SUBSTITUTE|UPGRADE", message = "替代方式取值不合法")
        String substituteType,

        BigDecimal quantity,
        String unit,
        Integer priority,
        String remark,

        /** 成组替代：是否必须整组替换 */
        Boolean atomicReplace
) {
}
