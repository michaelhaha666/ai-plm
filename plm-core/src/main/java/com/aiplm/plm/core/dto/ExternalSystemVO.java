package com.aiplm.plm.core.dto;

/**
 * 外部系统的<b>对外形态</b>（P1.5）。
 *
 * <p>★ 这个 VO 存在的唯一理由是**把 auth_secret 挡在接口之外**。
 * 没有它、直接把实体 {@code SysExternalSystem} 序列化出去，
 * 密钥就会跟着 GET 响应回到浏览器 —— 于是它出现在前端状态、抓包记录、
 * 用户截屏和开发者工具里，而这些地方的泄露**没有任何一条能靠改数据库收回**。
 * 库里的密钥至少还能换。
 *
 * <p>{@code secretHint} 是刻意的折中：不给的话，运维在界面上分不清
 * "这台系统配了密钥"和"这台系统忘了配密钥"，而后者正是集成失败的头号原因。
 * 所以只回"配没配"和末 4 位 —— 够分辨，不够拿去用。
 *
 * @param secretConfigured 是否已配置密钥
 * @param secretHint       末 4 位，形如 {@code ****3f7a}；未配置时为 null
 */
public record ExternalSystemVO(
        Long id,
        String sysCode,
        String name,
        String baseUrl,
        String authType,
        String authUsername,
        Boolean enabled,
        String description,
        boolean secretConfigured,
        String secretHint,
        String exchangeType,
        String exchangeDir,
        String outboundBizTypes,
        Boolean inboundEnabled
) {
}
