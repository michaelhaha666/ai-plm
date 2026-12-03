package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 外部系统注册（ERP / APS / MES / CAD）。对应 {@code sys_external_system} 表。
 *
 * <p>★ {@code authSecret} 是<b>唯一一处会在库里存凭证的列</b>，
 * 因此它在本项目里有一条硬性规矩，写在服务实现与 VO 上：
 *
 * <pre>
 *   1. 读出来给前端的 VO 里**绝不带** auth_secret —— 哪怕是脱敏后的
 *   2. 更新时 authSecret 传 null = 不改（不是清空）
 *   3. 审计日志里不落它的值
 * </pre>
 *
 * <p>第 1 条的后果最实际：接口一旦把密钥回给浏览器，它就会出现在
 * 前端状态、抓包记录、用户截屏、浏览器开发者工具里 ——
 * 而这些地方的泄露**没有任何一条能靠改数据库收回**。
 * 库里的密钥至少还能换。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_external_system")
public class SysExternalSystem extends BaseAuditEntity {

    /** ERP / APS / MES / CAD_SW */
    private String sysCode;

    private String name;

    private String baseUrl;

    /** API = 接口直连 / FILE = 文件级交换（接口未开放时的降级，UC-INT-01 AC-5） */
    private String exchangeType;

    /** FILE 模式交换目录；空 = {@code plm.integration.exchange-root/<sysCode>} */
    private String exchangeDir;

    /** 接收哪些下发，逗号分隔（PART_MASTER,BOM）；空 = 不接收 */
    private String outboundBizTypes;

    /** 是否定时从该系统回读成本 / 库存（UC-INT-02） */
    private Boolean inboundEnabled;

    /** NONE / BASIC / TOKEN / OAUTH2 */
    private String authType;

    private String authUsername;

    /** ★ 绝不下发给前端；详见类注释 */
    private String authSecret;

    private Boolean enabled;

    private String description;
}
