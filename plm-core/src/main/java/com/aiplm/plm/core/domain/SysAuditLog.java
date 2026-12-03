package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseTimeEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 操作审计日志。对应 {@code sys_audit_log} 表（V1_0 建表，V1_10 补审计列，V1_15 补 AI 留痕列）。
 *
 * <p>无 {@code deleted_at}：审计行一旦写入就不该被"停用" —— 所以继承 {@link BaseTimeEntity}。
 *
 * <p><b>一条审计行回答四个问题</b>（V1_15，docs/21 AI-D8）：
 * <ul>
 *   <li>{@code operatorId} —— 以谁的身份（权限主体）。AI 不拥有独立权限，所以它永远是一个人；</li>
 *   <li>{@code actorType} —— 谁动的手：HUMAN / AI / SYSTEM；</li>
 *   <li>{@code aiMode} —— AI 怎么动的手：READ / DRAFT / EXECUTE（人做时为 null）；</li>
 *   <li>{@code confirmedBy} —— L2 起草-确认里具名确认的人。</li>
 * </ul>
 * "人工操作占比"（docs/21 §3.6）就是按 {@code actorType} 拆开数写操作，缺了这几列无从量化。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_audit_log")
public class SysAuditLog extends BaseTimeEntity {

    private Long operatorId;

    /** HUMAN / AI / SYSTEM */
    private String actorType;

    /** READ / DRAFT / EXECUTE；人做时为 null */
    private String aiMode;

    private Long confirmedBy;

    private Long apiKeyId;

    /** 插件编码/模型名，如 LLM_DEEPSEEK/deepseek-chat */
    private String modelRef;

    private String promptVersion;

    /** 执行时生效的自治级别快照 0~4 */
    private Integer autonomyLevel;

    /** 同一次提问内多步工具调用共用的会话号 */
    private String aiSessionId;

    private String operatorIp;

    private String userAgent;

    private String action;

    private String targetType;

    private Long targetId;

    private String targetName;

    private String beforeJson;

    private String afterJson;

    /** SUCCESS / FAIL */
    private String result;

    private String errorMessage;

    private Integer durationMs;
}
