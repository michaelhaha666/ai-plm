package com.aiplm.plm.core.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.dto.BomStructureVO;
import com.aiplm.plm.core.dto.CreateStructureCmd;

import java.util.List;

/**
 * BOM 结构头（父件大版本 × 视图）。
 *
 * <p><b>一次「打开 BOM」= 打开一棵结构头</b>。同一父件大版本下，
 * 设计 BOM 与制造 BOM 是两棵独立的结构头（{@code uk_bom_struct} 保证各自唯一）——
 * 这是验收第 2 条「设计 BOM 改行不影响制造 BOM」在结构上的保证：
 * 它们在 {@code bom_line} 里根本是两批行，不存在"改一处两边都变"的可能。
 */
public interface BomStructureService {

    BomStructure require(Long structureId);

    /**
     * 「这棵树现在能不能改」的唯一判据 —— 已发布（RELEASED）不可直接改。
     *
     * <p><b>为什么这个闸门要挂在结构服务上而不是各写一份</b>：
     * 会改 BOM 行的入口不止加行/改行：成组替代执行（#10）也要改行。
     * 每来一个新入口就抄一遍判断，迟早有一个抄漏 —— 而漏掉的表现不是报错，
     * 是"发布过的 BOM 被悄悄改了，快照与实时展开从此不一致"。
     * 所以收敛成一处：新入口调这个方法，不要自己拼 {@code stateCode} 判断。
     */
    void assertEditable(Long structureId);

    BomStructureVO get(Long structureId);

    /**
     * 打开（必要时创建）某父件大版本在某视图下的结构头。
     *
     * <p><b>幂等</b>：已存在就返回已存在的那个，不报错。
     * 因为前端"切到制造视图"会无条件调它，报"已存在"会让切换视图变成两步操作。
     */
    BomStructureVO openOrCreate(CreateStructureCmd cmd);

    /** 某父件大版本下已有哪些视图的 BOM（含各自行数），供视图切换器显示 */
    List<BomStructureVO> listByRevision(Long parentPartRevisionId);

    /**
     * 全量结构分页查询（BOM 结构列表页、差异对比的"选两棵树"都用它）。
     *
     * <p><b>为什么必须按父件关键字过滤而不是只按结构自身过滤</b>：
     * {@code bom_structure} 上只有 {@code parent_part_revision_id}，
     * 用户能输的只有"父件编码/名称"，两者隔着一张 {@code part_revision} 和一张
     * {@code part}。所以查询要走"关键字 → 物料 → 大版本 → 结构"这条路，
     * 不能直接在结构表上 LIKE。
     *
     * <p>不提供这个端点时，界面只能让用户手输结构 id —— 那个 id 只存在于
     * 编辑器地址栏里，对用户不是一个可用的入口。
     *
     * @param keyword  父件编码或名称的模糊匹配；为空 = 不过滤
     * @param viewCode 视图过滤；为空 = 全部视图
     * @param stateCode INWORK / RELEASED；为空 = 全部状态
     */
    PageResult<BomStructureVO> pageStructures(long current, long size, String keyword,
                                              String viewCode, String stateCode);

    /** 按父件 + 视图直接定位结构头。不存在返回 null（不抛异常，调用方常用它做"有没有"判断） */
    BomStructure find(Long parentPartRevisionId, String viewCode);

    /**
     * 按「父件版本 + 视图 + 站点 + 产线」定位结构头 —— 多站点变体的查找入口。
     *
     * <p>与两参版本的区别不是参数个数，而是<b>语义</b>：两参版是"这个视图有没有 BOM"，
     * 四参版是"这个上下文<b>该用哪一棵</b>"。调用方拿到的结构头可以直接进编辑器，
     * 不必自己实现优先级规则。
     */
    BomStructure findVariant(Long parentPartRevisionId, String viewCode, String siteCode, String lineCode);
}
