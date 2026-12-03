package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 加密存放的密钥（{@code sys_secret}）。
 *
 * <p>存的是<b>密文</b>：AES-256-GCM，每条独立 IV。主密钥来自进程环境变量
 * {@code PLM_SECRET_KEY}，<b>不在这张表里</b> —— 所以拿到数据库备份也解不开。
 *
 * <p><b>为什么单独一张表</b>：{@code sys_plugin.config_json} 会被整块读出并原样回给前端，
 * 密钥混进去等于明文外泄；备份导出插件配置时也不该把密钥带走。
 *
 * <p><b>为什么带 {@code keyVersion}</b>：主密钥换了以后旧密文解不开。有版本号才能
 * 分辨"这枚密钥就是错的"和"这台机器的主密钥跟写它的时候不是同一把"——
 * 这两种情况给人的处置完全不同，而报错信息往往一模一样。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_secret")
public class SysSecret extends BaseAuditEntity {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long tenantId;

    /** 逻辑名，如 LLM_DEEPSEEK；secret_ref 写 db:LLM_DEEPSEEK */
    private String secretKey;

    /** Base64 的 AES-GCM 密文；禁止明文 */
    private String cipherText;

    /** Base64 的 12 字节 IV；每次写入重新生成 */
    private String iv;

    /** 主密钥版本 */
    private String keyVersion;

    private String note;
}
