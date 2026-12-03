package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 插件注册表：所有 SPI 扩展点的统一入口。对应 {@code sys_plugin} 表。
 *
 * <p>用<b>一张表覆盖 6 类扩展点</b>（CONVERTER / SIGNATURE / NOTIFY_CHANNEL /
 * WATERMARK / IMPORT_VALIDATOR / MD_PROVIDER），而不是每类一张注册表 ——
 * 扩展点的共性（编码/实现引用/参数/优先级/开关）远大于差异。
 *
 * <p>{@code supportedKeys} 既是<b>路由依据</b>也是<b>能力地图</b>：
 * 想知道"系统能不能处理 dwg"，查这一列即可，不用看代码。
 *
 * <p>{@code secretRef} 只存密文引用，禁止明文 —— 与
 * {@code sys_external_system.auth_secret} 同款纪律。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_plugin")
public class SysPlugin extends BaseAuditEntity {

    private String pluginCode;

    /** CONVERTER / SIGNATURE / NOTIFY_CHANNEL / WATERMARK / IMPORT_VALIDATOR / MD_PROVIDER */
    private String pluginType;

    private String name;

    /** Spring Bean 名或全限定类名；由插件工厂解析，不改代码换实现 */
    private String implRef;

    private String configJson;

    /** 密钥/证书的密文引用；禁止明文 */
    private String secretRef;

    /** 支持的能力键，逗号分隔（如 pdf,dwg,step） */
    private String supportedKeys;

    /**
     * 能产出的目标格式，逗号分隔、小写（如 glb,jt）；NULL / 空 = 不限制。
     *
     * <p>{@code supportedKeys} 回答"能读什么"，这一列回答"能写出什么"。
     * 缺了它，同源多目标（STEP→glTF 与 STEP→JT）的两个插件只能按 priority 取一个，
     * 客户装了两个转换器却永远只能用一个。
     */
    private String supportedTargets;

    /** 同类型多实现时路由优先级，小者优先 */
    private Integer priority;

    private Boolean builtin;

    private Boolean enabled;

    private String description;
}
