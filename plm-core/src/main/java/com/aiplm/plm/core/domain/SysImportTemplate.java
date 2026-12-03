package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 导入模板：列映射与校验规则全数据化。对应 {@code sys_import_template} 表。
 *
 * <p>导入规则随模板配置。
 * 在这里是 {@code columns_json} + {@code rules_json}。客户改规则 = 改数据，不发版。
 *
 * <p>{@code defaultsJson} 是 V1.9 补的：模板原本只说"列怎么读、规则怎么判"，
 * 没说"读出来的东西建到哪去"。补上它之后，"换一个目标软类型"= 改一行 JSON。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_import_template")
public class SysImportTemplate extends BaseAuditEntity {

    private String tplCode;

    private String name;

    /** DESIGN_BOM / PROCESS_BOM / PART_MASTER / DOC_LIST / PART_APPLICATION */
    private String bizType;

    private String fileKind;

    private Integer headerRow;

    private Integer dataStartRow;

    private Integer sheetIndex;

    /** [{"col":"A","field":"clsCode","label":"物料分类","required":1,"rule":"NOT_BLANK"}] */
    private String columnsJson;

    /** 跨字段规则：[{"code":"R-21","when":{...},"assert":"...","error":"..."}] */
    private String rulesJson;

    /** 判重键字段名列表 */
    private String keyFieldsJson;

    /** 字段 → 字典绑定 */
    private String dictBindJson;

    /** 落库默认值：{"typeCode":...,"viewCode":...,"ibaMap":{...},"refMap":{...}} */
    private String defaultsJson;

    private Boolean enabled;

    private Integer versionNo;

    private String description;
}
