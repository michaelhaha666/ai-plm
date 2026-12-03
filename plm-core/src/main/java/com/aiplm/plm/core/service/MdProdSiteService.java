package com.aiplm.plm.core.service;

import java.util.List;

/**
 * 站点 / 产线主数据（{@code md_prod_site}）—— 多站点 MBOM 变体的两个维度。
 *
 * <p><b>为什么必须有维护界面</b>：变体的身份是 {@code 父件版本 × 视图 × 站点 × 产线}，
 * 而站点与产线是客户现场才有的东西（V1_63 里的 SH / NJ / SH-L1 / SH-L2 只是占位种子）。
 * 只给表不给界面，等于让客户拿 SQL 去维护一个每天都在变的业务概念 ——
 * 而且一旦写错编码，已有的 MBOM 变体会直接失联（它只存编码字符串，没有外键保护，
 * 这是刻意的设计：不建物理外键，见 `docs/12`）。
 *
 * <p><b>三条硬口径</b>：
 * <ol>
 *   <li><b>编码创建后不可改</b> —— {@code bom_structure} / {@code process_route} 里存的是
 *       编码字符串。改编码等于给所有引用它的结构换身份，而没有任何一处会跟着改。
 *       要换编码，走"停用旧的 + 新建一条"。</li>
 *   <li><b>'*' 拒绝落库</b> —— 它是"通用"的保留值，落一行进去会让人以为可以给它改名
 *       （实体类注释里也写了这一条）。</li>
 *   <li><b>被引用就删不掉，只能停用</b> —— 删掉一个正在被 MBOM 变体或工艺路线引用的站点，
 *       会让那棵树指向一个不存在的维度，而展开时不会报错，只会"少了点什么"。</li>
 * </ol>
 */
public interface MdProdSiteService {

    /** 常量：两类维度与保留值。与 V1_63 的 DEFAULT '*' 保持一致 */
    String KIND_SITE = "SITE";
    String KIND_LINE = "LINE";
    String GENERIC = "*";

    /** 树形清单：站点为顶层，产线挂在其下；带 usageCount（被引用次数）供删除前判断 */
    List<SiteNode> tree(boolean onlyEnabled);

    Long create(SiteCmd cmd);

    /** 更新。<b>siteCode 不参与更新</b>（口径一） */
    void update(Long id, SiteCmd cmd);

    /** 删除。被引用或仍有子产线时抛 {@code MD_SITE_IN_USE} / {@code MD_SITE_HAS_CHILDREN} */
    void remove(Long id);

    /** 停用 / 启用。停用的维度不再出现在新建变体的下拉里，但历史结构照常可读 */
    void toggle(Long id, boolean enabled);

    /**
     * 写入命令。
     *
     * <p><b>为什么 kind 与 parentCode 分开传、不做自动推断</b>：
     * "挂在顶层的是站点、挂在站点下的是产线"看着能自动推，但一旦将来加第三层（工位），
     * 推断规则就得改成"看父是什么"—— 而那时既有数据里"父是顶层"仍会被推成站点，
     * 于是新语义和旧数据打架。显式传 kind，让"这条是什么"由录入者回答，不靠位置猜。
     */
    record SiteCmd(String siteCode, String siteName, String kind, String parentCode,
                   Integer sortOrder, String remark, Boolean enabled) {
    }

    /**
     * 树节点。
     *
     * @param usageCount 该维度当前被多少条 {@code bom_structure} / {@code process_route} 引用；
     *                   展示它，是因为"能不能删"这件事必须让用户删之前就看到，
     *                   而不是等他点了删除再弹一个错误码。
     */
    public record SiteNode(Long id, String siteCode, String siteName, String kind,
                           String parentCode, Boolean enabled, Integer sortOrder,
                   String remark, Long usageCount, List<SiteNode> children) {
    }
}
