package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 管控策略（密级 / 水印 / 发放 / 打印 / 下载），共用一张表。对应 {@code md_access_policy} 表。
 *
 * <p>★ <b>为什么这五种管控共用一张表</b>：
 * 它们的形状是同一个 —— {@code condition → action}。
 * 密级是"这份文档按条件该是什么密级"，水印是"按条件该不该打水印"，
 * 发放是"按条件该发给谁"。既然形状一样，就用一张表 + {@code policyType} 判别列。
 * 于是新增一种管控（例如"下载管控"）只需要加一个 {@code policyType} 取值 + 一条数据，
 * <b>不改表结构、不发版</b>。这就是"策略表化"。
 *
 * <p>若分成五张表，第五种管控出现时就会开始复制粘贴 ——
 * 而复制粘贴出来的第五张表总有一处漏改，且没人会去核对前四张。
 *
 * <p>{@code stopOnHit}=1 表示命中即停止继续匹配。默认 1 是刻意的：
 * 管控策略要的是"确定的结论"，让低优先级策略覆盖高优先级策略的结论，
 * 在安全场景下是危险行为。需要叠加时（例如水印 + 密级同时生效）显式设为 0。
 *
 * <p>{@code requireApproval}=1 表示该策略命中后要人工审批才放行 ——
 * 注意这是"策略要求审批"，与"谁能审批"（{@code sys_acl_entry}）是两件不同的事，
 * 不要混在一张表里。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_access_policy")
public class MdAccessPolicy extends BaseAuditEntity {

    /** 对应列 policy_code（NOT NULL） */
    private String policyCode;

    /** 对应列 name（NOT NULL） */
    private String name;

    /** SECURITY=密级默认 / DISTRIBUTION=发放 / PRINT=打印 / WATERMARK=水印 / DOWNLOAD=下载管控（NOT NULL） */
    private String policyType;

    /**
     * 该策略依赖的能力开关（{@code sys_capability.cap_code}）；NULL = 不受能力开关控制。
     *
     * <p>★ 能力关闭时策略<b>不生效但配置保留</b>。这条语义是刻意选的：
     * 水印策略里有大量参数（模板、透明度、位置、是否含用户名），
     * 客户"临时关掉看看效果"是常规操作 —— 关掉就清配置等于没人敢按这个开关，
     * 而没人敢按的开关等于没有。
     *
     * <p>做成列而不是"在代码里按 policyType 硬映射"，是为了让新增策略类型
     * （例如"下载管控"）只改数据、不发版。与 {@code sys_ref_domain.capabilityCode}
     * 是同一形状的约定。
     *
     * <p>为什么不塞进 {@code conditionJson}：条件是"匹配什么对象"，
     * 能力是"这条规则算不算数"。混在一起会让"不生效"与"匹配不上"表现相同（都返回空），
     * 而两者要用户做的事完全不同 —— 前者去开开关，后者去改条件。
     */
    private String capabilityCode;

    /** DOCUMENT/PART/BOM（NOT NULL） */
    private String targetScope;

    /** 匹配条件 ("docCategory":["DRAWING"],"securityLevel":["SECRET"],"state":["RELEASED"]) */
    private String conditionJson;

    /** 动作 ("defaultLevel":"INTERNAL") 或 ("distributeTo":[("granteeType":"ROLE","granteeCode":"BUYER")])（NOT NULL） */
    private String actionJson;

    /** 多策略命中时的优先级，小者先（NOT NULL） */
    private Integer priority;

    /** 对应列 require_approval（NOT NULL） */
    private Boolean requireApproval;

    /** 命中后是否停止继续匹配（NOT NULL） */
    private Boolean stopOnHit;

    /** 对应列 enabled（NOT NULL） */
    private Boolean enabled;

    /** 对应列 description */
    private String description;
}
