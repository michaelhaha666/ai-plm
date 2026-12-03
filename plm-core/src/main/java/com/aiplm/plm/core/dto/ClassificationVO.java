package com.aiplm.plm.core.dto;

/**
 * 分类树节点。
 *
 * <p>★ <b>{@code partCount} 是"本分类自身挂的物料数"，不含子孙</b>；
 * {@code partCountWithChildren} 才是含整棵子树的合计 —— 两个都必须给：
 * 看树的人要的是"这一类一共有多少"，而调整归属的人要知道"直接挂在这一层的有几个"。
 * 只给一个，另一件事就得靠前端遍历子树自己算；
 * 而"哪些分类算子树"依赖 {@code cls_path}，等于把存储结构复制进 UI 里。
 *
 * <p>{@code depth} 由后端算：它是 {@code cls_path} 里斜杠数的函数，
 * 前端自己数也能数对，但一旦路径格式调整就会全部错位，而这种错位<b>不报错</b>。
 */
public record ClassificationVO(
        String id,
        String parentId,
        String clsCode,
        String name,
        String clsPath,
        String identifier,
        Integer sortOrder,
        /** 直接挂在本分类下的物料数 */
        Integer partCount,
        /** 含全部子孙的物料数 */
        Integer partCountWithChildren,
        Integer childCount,
        Integer depth
) {
}
