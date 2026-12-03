package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.BaselineVO;
import com.aiplm.plm.core.dto.BomDiffVO;
import com.aiplm.plm.core.dto.SaveBaselineCmd;

import java.util.List;

/**
 * BOM 基线：把"某时点的正式配置"命名并冻结（V1_28 表 + V1_29 冻结副本）。
 *
 * <p><b>★ 基线与快照不是一回事</b>：快照是每次发布的展开结果（重发布会被覆盖、撤销会被删除），
 * 基线是"我决定把这一版定下来"。所以冻结那一刻把快照<b>内容</b>抄进基线自己 ——
 * 之后快照怎么变，基线都还能回答"当时定的是哪一份"。
 *
 * <p>状态：DRAFT（可改）→ FROZEN（内容定格）→ RELEASED（对外引用过）→ OBSOLETE（被取代，<b>不删</b>）。
 */
public interface BaselineService {

    List<BaselineVO> list(Long partId, String state, String keyword);

    BaselineVO get(Long id);

    /** 建草稿。必须锁顶层物料的<b>具体版本</b>；结构不给时取该版本的设计视图结构 */
    BaselineVO create(SaveBaselineCmd cmd);

    /** 只有草稿能改 */
    BaselineVO update(Long id, SaveBaselineCmd cmd);

    /** 冻结：结构必须已发布（有快照）；把快照 id、指纹、节点数、整棵树抄进基线 */
    BaselineVO freeze(Long id);

    /** FROZEN → RELEASED */
    BaselineVO release(Long id);

    /** FROZEN / RELEASED → OBSOLETE；作废不删除，追溯要能查到旧基线 */
    BaselineVO obsolete(Long id, String reason);

    /** 删除只允许草稿（还没定格任何东西）；冻结过的只能作废 */
    void delete(Long id);

    /** 两条已冻结基线的差异 —— 只读两边的冻结副本，不看当前 BOM */
    BomDiffVO compare(Long fromId, Long toId);
}
