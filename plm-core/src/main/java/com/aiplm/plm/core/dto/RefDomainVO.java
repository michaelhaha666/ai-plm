package com.aiplm.plm.core.dto;

/**
 * 外部域注册项（跨域引用的"型"）。
 *
 * <p>{@code integrationMode} 是三方接口谈判时最有用的一个字段：
 * REFERENCE = 只在 PLM 存业务编码、数据不落地；MIRROR = 单向镜像只读；
 * SYNC = 双向同步。**指着这一列就能划清范围** ——
 * "工艺在 CAPP、PLM 只存引用"这种话，落成 REFERENCE 才不会被后来的需求磨成"再同步一份过来吧"。
 *
 * <p>{@code capabilityCode} 关联能力开关：工艺域绑 PROCESS_REF 能力，
 * 该能力未启用时前端不显示引用入口 —— 于是"工艺做不做"变成一次开关动作。
 */
public record RefDomainVO(
        Long id,
        String domainCode,
        String name,
        /** REFERENCE / MIRROR / SYNC */
        String integrationMode,
        /** PLM 是否为该域的主权方 */
        Boolean isLocalAuthority,
        String sysCode,
        /** 可被引用的对象类型清单 [{"code":"PROCESS_ROUTE","name":"工艺路线"}] */
        String refTypesJson,
        String capabilityCode,
        /** 关联能力此刻是否生效（null = 未绑能力） */
        Boolean capabilityEnabled,
        Boolean enabled,
        Boolean available,
        String disabledReason,
        String description
) {
}
