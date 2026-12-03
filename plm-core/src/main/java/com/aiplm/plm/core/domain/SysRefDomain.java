package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 跨域引用的"域"定义（引用位化的一半）。对应 {@code sys_ref_domain} 表。
 *
 * <p>这张表回答的是「PLM 允许被谁引用、引用到什么程度」。
 * {@code refTypesJson} 列出的对象类型清单同时也是能力地图：
 * 前端"挂工艺路线"的入口就是拿这个 JSON 渲染的，加一个可引用类型 = 改一行数据。
 *
 * <p>★ <b>{@code integrationMode} 是接口谈判时划边界用的</b>，不是描述性字段：
 * <ul>
 *   <li>{@code REFERENCE} —— 只存引用，数据不落地（工艺路线就是这种）</li>
 *   <li>{@code MIRROR} —— 镜像只读（对方是主权方）</li>
 *   <li>{@code SYNC} —— 双向同步（代价最高，要谈冲突解决）</li>
 * </ul>
 * 客户或对接方提"顺便把 XX 数据也同步过来"时，指着这一列说：
 * 这个域目前是 REFERENCE，范围到引用为止 —— 比口头争论有效。
 *
 * <p>{@code capabilityCode} 关联能力开关：能力未启用时前端不展示该域的引用入口。
 * 于是"暂不支持工艺"这件事只需要关一个能力，不用改代码也不用删数据。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_ref_domain")
public class SysRefDomain extends BaseAuditEntity {

    /** CAPP/PROJECT/MES/QMS/ERP/APS/ECM…（NOT NULL） */
    private String domainCode;

    /** 对应列 name（NOT NULL） */
    private String name;

    /** REFERENCE=仅存引用(数据不落地) / MIRROR=镜像只读 / SYNC=双向同步（NOT NULL） */
    private String integrationMode;

    /** PLM 是否为该域的主权方（NOT NULL） */
    private Boolean isLocalAuthority;

    /** 对应 sys_external_system.sys_code；无系统的线下域留空 */
    private String sysCode;

    /** 可被引用的对象类型清单 [("code":"PROCESS_ROUTE","name":"工艺路线")] */
    private String refTypesJson;

    /** 关联能力开关；未启用时前端不展示引用入口 */
    private String capabilityCode;

    /** 对应列 enabled（NOT NULL） */
    private Boolean enabled;

    /** 对应列 description */
    private String description;
}
