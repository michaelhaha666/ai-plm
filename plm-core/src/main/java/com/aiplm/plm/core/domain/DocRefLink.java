package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 文档引用文档（{@code doc_ref_link}）—— 图纸之间的引用关系。
 *
 * <p><b>它和 {@link DocPartLink} 是两种东西</b>：那条是"文档描述哪个物料"，
 * 这条是"这份图纸用到了哪份图纸"（装配图引用零件图、借用件引用原图）。
 * 混成一张表的话，"这张图纸关联了什么"就会同时出现物料和文档两种 target，
 * 而它们的可追溯语义完全不同 —— 物料要跟随版本，文档引用要能指到具体某一版。
 *
 * <p>★ 引用挂在<b>文档版本</b>（{@code referencedByDocRevisionId}）上，不是挂在文档上：
 * A 版引用了 B 图，A 升到 B 版时改了引用，A 版的引用关系不能跟着变 ——
 * 否则"当年的装配图引用了哪份零件图"这个问题就永远答不上来。
 *
 * <p>{@code referencesRevisionId} 为 NULL 表示"跟随被引用文档的最新版本"；
 * 有值则表示钉死在某一版（借用件就该钉死，原图升版不该悄悄改掉借用方的内容）。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("doc_ref_link")
public class DocRefLink extends BaseEntity {

    /** 谁在引用（文档版本 id） */
    private Long referencedByDocRevisionId;

    /** 被引用的是哪份文档 */
    private Long referencesDocId;

    /** 钉死在被引用文档的哪一版；NULL = 跟随最新版 */
    private Long referencesRevisionId;

    /** DEPENDENCY / XREF / DERIVED ... 取值来自字典 DOC_REF_TYPE，加取值不改代码 */
    private String referenceType;

    /** 引用在源文件里的原始名（CAD 外部参照用文件名定位，改名就断链，得留着） */
    private String asStoredName;
}
