package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.BomSnapshotVO;
import com.aiplm.plm.core.dto.BomStructureVO;
import com.aiplm.plm.core.dto.BomTreeNodeVO;
import com.aiplm.plm.core.dto.PublishResultVO;

/**
 * BOM 发布、快照与撤销发布。
 *
 * <p>★ <b>为什么发布要预展开成快照</b>（P2 验收第 5 条）：
 * 一台设备 3000+ 行，每次打开都递归 CTE 现算要几秒。
 * 发布时把整棵树落成 JSON，运行时一行读取、零递归。
 * 代价是"发布"变成一个有实际工作量的动作（要遍历 + 算 hash + 重建闭包），
 * 但这笔账很划算：发布一次，之后被读成千上万次。
 *
 * <p><b>读路径分成两条，由 {@code hasSnapshot} 决定</b>：
 * 有快照 → 读快照（不递归）；没有 → 实时递归（编辑态）。
 * 两条路都必须存在 —— 只留快照的话草稿 BOM 打不开，只留递归的话已发布的树很慢。
 */
public interface BomSnapshotService {

    /**
     * 发布：重建闭包 + 生成快照 + 置状态为 RELEASED。
     *
     * <p>三步必须在<b>同一事务</b>内。只做了前两步而状态没改，会出现
     * "有快照但状态是草稿" 的中间态，而下游按状态判断要不要用时序就会错。
     */
    PublishResultVO publish(Long structureId);

    /**
     * 撤销发布：状态退回 INWORK，并丢弃快照。
     *
     * <p>P2 还没有变更单流程（P3 才有），若不提供撤销，"发现发布错了"就没有出路，
     * 只能直接改库。丢弃快照是必须的：留着它会让读取继续走旧内容，
     * 于是"改了但界面没变"。
     */
    BomStructureVO revoke(Long structureId);

    BomSnapshotVO snapshotInfo(Long structureId);

    /**
     * 从快照读树（无递归，验收第 5 条的读路径）。
     *
     * @throws com.aiplm.plm.common.exception.BizException 该结构还没有快照时抛 BOM_SNAPSHOT_MISSING
     */
    BomTreeNodeVO readSnapshotTree(Long structureId);

    /**
     * 统一读入口：有快照走快照，没有走实时递归。
     *
     * <p>业务代码（界面、导出、AI 助手）应当调这个，而不是自己判断该走哪条 ——
     * 判断散在各处，迟早会有人在"已发布"的树上写成实时递归，
     * 然后性能问题在数据量涨到几千行时突然出现。
     */
    BomTreeNodeVO readTree(Long structureId, int maxDepth, com.aiplm.plm.core.dto.EffectivityQuery effectivity);

    /**
     * 同上，并在根节点写生效性摘要（口径 + 隐藏了几行 / 几个替代件，UC-EFF-02 AC-4）。
     * 带生效性上下文也走快照快路径：快照给全量树，再按实时生效性裁剪。
     */
    BomTreeNodeVO readTree(Long structureId, int maxDepth, com.aiplm.plm.core.dto.EffectivityQuery effectivity,
                           String effectivityMode, String effectivityNote);

    /**
     * ECO 关闭后刷新快照（UC-CHG-04「执行后自动重建 BOM 快照」）。
     *
     * <p>★ <b>这不是重新发布</b>：发布是签字位（AGENTS §1，最高 L2），这里只重算派生数据 ——
     * 快照 JSON、内容指纹、节点数 / 层数；状态、发布时间、发布人一个字段都不动，也不重建闭包
     * （docs/12 决策 8：闭包只在发布时重建）。"当时发布的是什么"的证据在基线（bom_baseline 冻结副本），不在快照。
     *
     * <p>只刷"已发布 + 指纹为 NULL（升版时被失效）"的结构；有环的跳过（留在实时展开，答案仍正确）；
     * 每棵一个独立事务，某一棵失败不影响别的、更不影响已经提交的 ECO 关闭。
     *
     * @param partIds 本单执行过的物料（升版 / 失效 / 变号的对象）
     * @param limit   最多刷几棵（再多的留在实时展开：慢，但不错）
     */
    RefreshResult refreshAfterChange(java.util.Collection<Long> partIds, int limit);

    /** candidates：受影响且需要刷新的结构数；refreshedIds：本次刷新成功的结构 */
    record RefreshResult(int candidates, int refreshed, int skippedCycle, int skippedOverLimit, int failed,
                         java.util.List<Long> refreshedIds) {
    }
}
