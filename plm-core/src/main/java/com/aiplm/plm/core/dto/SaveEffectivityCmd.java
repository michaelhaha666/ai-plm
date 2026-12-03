package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * 新建/修改生效性并挂到目标对象上。
 *
 * <p>{@code effectivityCode} 可空 —— 空时服务端按 {@code EFF-<目标类型缩写>-<序号>} 生成。
 * 让业务人员手填编码是不现实的，但外部系统（ERP 同步过来的生效性）可能自带编码，所以保留该字段。
 *
 * <p>四组起止字段的必填由 {@code effectivityType} 决定，在服务层校验并给出
 * "哪种类型必须填哪一组"的明确提示 —— 数据库的 CHECK 只会甩一句
 * "Check constraint 'chk_eff_payload' is violated"，业务人员看不懂。
 */
public record SaveEffectivityCmd(

        @Size(max = 50)
        String effectivityCode,

        @Size(max = 200)
        String name,

        @NotBlank(message = "生效性类型不能为空")
        @Pattern(regexp = "DATE|SERIAL|LOT|UNIT", message = "生效性类型只能是 DATE/SERIAL/LOT/UNIT")
        String effectivityType,

        LocalDateTime startDate,
        LocalDateTime endDate,
        String startSerial,
        String endSerial,
        String startLot,
        String endLot,
        Long configurationItemId,

        @NotBlank(message = "挂载目标类型不能为空")
        String targetType,

        @NotNull(message = "挂载目标 id 不能为空")
        Long targetId,

        Boolean isExclusion,

        @Size(max = 500)
        String remark
) {
}
