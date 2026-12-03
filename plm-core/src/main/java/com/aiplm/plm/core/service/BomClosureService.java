package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.WhereUsedResultVO;

import java.util.List;

/**
 * BOM 闭包表（祖先-后代物化）。
 *
 * <p><b>重建策略：整体重算，不做增量维护</b>。
 * 增量的写法看着省（改一行就改几条闭包行），但它要求"每个能改 BOM 的入口都记得同步闭包"——
 * 删行、改子件、视图转换、导入、撤销发布……漏掉任何一个，症状是
 * <b>反查少一批父件，且不报错只答错</b>。整体重算只有一个入口（发布），漏不了。
 * 代价是发布时多一次全树遍历 —— 3000 节点的树实测还在毫秒级，完全值得。
 */
public interface BomClosureService {

    /** 重建某结构的闭包。返回写入的闭包行数。发布流程会调用它 */
    int rebuild(Long structureId);

    /** 全量重建（维护用）。闭包表是派生数据，任何时候都可以整体重来 */
    int rebuildAll();

    /** 反查：这个零件被哪些父件用到（跨所有树） */
    WhereUsedResultVO whereUsed(Long partId, int limit);

    /** 检测环，返回人话描述。空列表 = 无环 */
    List<String> detectCycles(Long structureId);

    /**
     * 加行前的前置校验：把 {@code childPartId} 挂到 {@code parentPartId} 之下会不会成环。
     *
     * <p>成环的条件是"父件已经是子件的后代"（含父件就是子件自己）。
     * 必须在下钻展开之前拦住 —— 环一旦落库，界面展开要么死循环要么报错，
     * 而用户看到的是"整棵 BOM 打不开"，找不到是哪一行造成的。
     */
    void assertNoCycle(String viewCode, Long parentPartId, Long childPartId);
}
