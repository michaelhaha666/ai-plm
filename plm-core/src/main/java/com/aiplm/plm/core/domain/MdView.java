package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 视图定义。对应 {@code md_view} 表。
 *
 * <p><b>"视图集合"是机制不是枚举。</b>业务可能加入
 * "装箱视图""备件视图"。把集合写死成代码里的 enum，就是给自己埋雷 ——
 * 所以"哪些视图存在"完全由本表的数据决定，前端的选择器读的就是这张表。
 *
 * <p>V1.9 起本表比 V1.0 多了 5 个语义列（view_role / is_primary /
 * capability_code / code_prefix / config_json），见 V1_2 迁移 F1 段。
 */
@Getter
@Setter
@ToString
@TableName("md_view")
public class MdView {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String viewCode;

    private String name;

    private String description;

    private Integer sortOrder;

    private Boolean enabled;

    /** NATIVE 可独立建结构 / TRANSFORM 转换而来 / REFERENCE 只读参考 */
    private String viewRole;

    /** 哪个视图是发布基准（全租户应恰有 1 个） */
    private Boolean isPrimary;

    /** 该视图受哪个能力开关控制 */
    private String capabilityCode;

    private String codePrefix;

    /** 视图参数（列集合、是否允许替代料、默认生效性粒度…） */
    private String configJson;

    private Long deletedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
