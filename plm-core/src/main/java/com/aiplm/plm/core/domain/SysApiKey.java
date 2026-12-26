package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * API Key（PLM-MCP / 集成）。对应 {@code sys_api_key} 表（V1_1 建表，V1_10 补 updated_by）。
 *
 * <p><b>Key 不是身份，是"以谁的身份运行"</b>（docs/03 §3.4）：{@code userId} 决定一切可见性与可调用性，
 * PLM 的权限规则自动生效，Key 永远越不过签发对象本人的权限。
 * 明文不落库，只存 {@code SHA-256(token)}（高熵随机串的查询键，不是口令，不做密钥拉伸）。
 */
@Getter
@Setter
@ToString(callSuper = true, exclude = "tokenDigest")
@TableName("sys_api_key")
public class SysApiKey extends BaseAuditEntity {

    private String keyName;

    /** 以谁的身份运行（NOT NULL，UC-AI-02 AC-3） */
    private Long userId;

    /** 明文前缀，仅用于界面展示与检索 */
    private String tokenPrefix;

    /** SHA-256(明文 token) 十六进制 */
    private String tokenDigest;

    /** 工具白名单（逗号分隔）；NULL = 不额外裁剪，完全按 userId 的权限 */
    private String scopes;

    /** MCP_AGENT / ERP_SYNC / CI_JOB */
    private String purpose;

    /** Requests allowed per minute; null = no limit */
    private Integer ratePerMinute;

    /** Requests allowed per calendar day; null = no limit */
    private Integer dailyQuota;

    private LocalDateTime expiresAt;

    /** 非空即失效（保留行以便审计追溯） */
    private LocalDateTime revokedAt;

    private LocalDateTime lastUsedAt;

    private String lastUsedIp;

    private Long callCount;
}
