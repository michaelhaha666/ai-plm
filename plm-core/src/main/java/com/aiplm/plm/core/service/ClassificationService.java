package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.ClassificationVO;
import com.aiplm.plm.core.dto.PartVO;
import com.aiplm.plm.core.dto.SaveClassificationCmd;

import java.util.List;

/**
 * 产品与物料分类树。
 *
 * <p><b>为什么分类要有独立的服务，而不是一张字典表的 CRUD</b>：
 * 分类树上有三件事是字典表不会遇到的，而每一件都会以"静默错误"的形式暴露 ——
 * <ol>
 *   <li><b>移动会造环</b>。把父节点挂到自己的子孙下，此后整棵子树的
 *       {@code cls_path} 永远走不到根，所有子树查询返回空而<b>不报错</b>。
 *       这类故障的表象是"数据还在、界面空白"，是所有树形结构里最难查的一种；</li>
 *   <li><b>移动必须重写整棵子树的路径</b>。漏掉一个节点，那个节点下的物料
 *       就从所有"本分类及子分类"的查询里消失；</li>
 *   <li><b>删除要分两种"非空"</b>。有子分类不能删、有物料不能删，
 *       但这两件事的处理方式不同（前者要先移走子树，后者要重新归属），
 *       合成一句"该分类非空"会让用户不知道下一步该做什么。</li>
 * </ol>
 * 这三件都必须在<b>同一个写入口</b>里做，否则任何绕过它的调用都会重新制造问题。
 *
 * <p>★ <b>防环必须实时、必须在写侧</b>。读侧检测环的后果是：
 * 遍历一个已经成环的树会递归到栈溢出，用户看到的是 500，
 * 而真正的原因（三个月前那次移动）早已无从追查。
 */
public interface ClassificationService {

    /** 全树（扁平列表，含 parentId / depth；前端自行组装） */
    List<ClassificationVO> tree();

    ClassificationVO get(Long id);

    /**
     * 新增或修改（含移动 —— 改 {@code parentId} 就是移动，会触发防环与子树路径重写）。
     */
    ClassificationVO save(SaveClassificationCmd cmd);

    /**
     * 删除。有子分类或有物料时拒绝，并把"是哪一种"说清楚
     * （{@code CLS_HAS_CHILDREN} / {@code CLS_IN_USE}）。
     */
    void delete(Long id);

    /**
     * 物料归属调整：把一批物料归到某分类下。
     *
     * <p>★ 这是<b>覆盖</b>语义而不是追加：一个物料只属于一个分类。
     * 允许多个分类会带来"这个件到底算紧固件还是标准件"的二义，
     * 而按分类切片的规则（查重口径、编码规则）一旦有二义就无法执行。
     */
    int assign(Long clsId, List<Long> partIds);

    /** 某分类（含全部子孙）下的物料 */
    List<PartVO> partsUnder(Long clsId);
}
