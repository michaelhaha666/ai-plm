package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 能力开关与成熟度登记。对应 {@code sys_capability} 表。
 *
 * <p><b>这张表承担的是"做/不做不落成代码分支"这条原则。</b>
 * 一个功能有三种态度，必须分清：
 * <ul>
 *   <li>{@code GA} —— 已实现，开关只决定"这个租户用不用"</li>
 *   <li>{@code BETA} —— 依赖外部条件（如某个插件），能启用但不保证</li>
 *   <li>{@code RESERVED} —— <b>结构在位、代码未启用</b>。这是"预留"，
 *       与"不做"有本质区别：不做（如低代码平台）根本不登记，
 *       否则就是自我安慰式预留</li>
 * </ul>
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_capability")
public class SysCapability extends BaseAuditEntity {

    private String capCode;

    private String name;

    /** EXT / DOC / STRUCT / MD / CHG / INT / AI */
    private String category;

    /** GA / BETA / RESERVED */
    private String maturity;

    private Boolean enabled;

    private String configJson;

    /** 依赖的 cap_code，逗号分隔；启用前校验存在且已启用 */
    private String dependsOn;

    /** 未启用的前置条件（人话，给运维看） */
    private String blockedBy;

    /**
     * 该能力生效所需的插件类型（{@code sys_plugin.plugin_type}）；NULL = 不依赖插件。
     *
     * <p>★ 这一列把"能力的可用性来自两个地方"这件事变成了数据：
     * <ul>
     *   <li>{@code enabled} —— 业务决定：我们要不要这个能力；</li>
     *   <li>{@code requiresPluginType} —— 环境条件：跑得起来没有。</li>
     * </ul>
     * 两者都满足才算"生效"。于是"启用了签名但没装签名插件"这种状态有了安放之处：
     * 能力<b>已启用但不生效</b>，调用方拿到一句可读原因，而不是一个异常。
     *
     * <p>不写死在代码里的理由：写死就是 {@code if (capCode.equals("DOC_SIGN") && ...)}，
     * 而下一个"启用了但跑不起来"的能力出现时又得加一个分支。
     * 填在数据里，新增能力只需 UPDATE 一列。
     */
    private String requiresPluginType;

    private String description;

    private Integer sortOrder;
}
