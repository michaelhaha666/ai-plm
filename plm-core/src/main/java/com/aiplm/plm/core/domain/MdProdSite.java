package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 站点与产线（{@code md_prod_site}）—— 多站点 MBOM 变体的两个维度。
 *
 * <p><b>为什么自成一张表而不是塞进 md_dict</b>：站点有<b>层级</b>（产线挂在站点下），
 * 而字典是扁平的。用字典表达层级就得在编码里加点号再按前缀切，
 * 之后任何"列出某站点下的全部产线"都要 LIKE 'SH.%'，且无法防止出现孤儿产线。
 *
 * <p><b>'*' 不落库为普通行</b>：它是"未分站点 / 全产线通用"的保留值，
 * 只出现在 {@code bom_structure.site_code / line_code} 与
 * {@code process_route.site_code} 的默认值里。
 * 落一行 '*' 进主数据会让人以为可以给它改名，而改名等于改所有通用结构的身份。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_prod_site")
public class MdProdSite extends BaseAuditEntity {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long tenantId;

    private String siteCode;

    private String siteName;

    /** SITE=站点/工厂；LINE=产线 */
    private String kind;

    /** 上级站点编码；顶层为 '*' */
    private String parentCode;

    private Integer sortOrder;

    private Boolean enabled;

    private String remark;
}
