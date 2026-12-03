package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 工步。对应 {@code process_step} 表。工艺路线的第三层。
 *
 * <p><b>工艺参数为什么走 {@code param_json} 而不建列</b>：
 * 车间的参数集因工艺而异 —— 车削看转速/进给/切深，热处理看温度/保温时间/冷却介质，
 * 焊接看电流/电压/保护气流量。建列的话每来一种新工艺就要改表，
 * 而"改表"在这个项目里意味着一次迁移 + 一次全量回归。
 * 键值化之后，新增参数只是多一个 JSON 键。
 *
 * <p><b>工装只存编码、不校验存在性</b>：工装库在 MES（口径 8）。
 * 在这里查 PLM 的物料表会得出"工装不存在"的错误结论，
 * 然后有人会真的去建一份工装物料 —— 于是同一把刀在两处各有一个编码。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("process_step")
public class ProcessStep extends BaseAuditEntity {

    private Long operationId;

    private String stepNo;

    private String stepText;

    /** 工艺参数键值对（转速/进给/切深/扭矩…）；新增参数不改表结构 */
    private String paramJson;

    /** 刀具/工装编码，只引用不校验（工装库在 MES） */
    private String toolCode;

    /** 量具编码，同上 */
    private String gaugeCode;
}
