package com.aiplm.plm.core.service;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.CreatePartCmd;
import com.aiplm.plm.core.dto.PartDetailVO;
import com.aiplm.plm.core.dto.PartVO;
import com.aiplm.plm.core.dto.VersionCompareVO;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 物料主数据 —— 三层版本模型（part / part_revision / part_iteration）的读写入口。
 */
public interface PartService {

    /**
     * 分页查询。keyword 同时匹配编码与名称。
     *
     * @param ibaCode  按属性检索时的属性编码，如 {@code MATERIAL}
     * @param ibaValue 属性值（精确匹配，走 idx_iba_search）
     */
    PageResult<PartVO> page(long current, long size, String keyword, Long typeId,
                            String ibaCode, String ibaValue);

    PartDetailVO detail(Long partId);

    /**
     * 维护可用性（AVAILABLE / SHORTAGE / BLOCKED）。
     *
     * <p>这是<b>采购的结论</b>，不是库存数量（那归 ERP）。它决定缺料时
     * 替代件按什么顺序被推荐（UC-BOM-05 AC-4），所以要能独立于"改属性"被维护 ——
     * 属性要走检出/检入，而"这批料买不到了"必须当下就生效。
     *
     * <p>取值限定在三个之内：多一个取值就多一种"这是什么意思"的解释，
     * 而这种字段一旦被解释出第四种意思，排序规则就失效了。
     */
    PartDetailVO setAvailability(Long partId, String value);

    /** 新建物料：取号 → 建主数据 → 建 A 版 → 建 A.1 迭代（+ 写属性），全在一个事务里 */
    PartDetailVO create(CreatePartCmd cmd);

    /**
     * 导入通道专用：编码由调用方给定（来自 Excel 的 14 位编码），不自动取号。
     *
     * <p>{@code explicitPartNumber} 为 null 时行为与 {@link #create} 完全一致
     * （空编码行自动发号）。编码冲突仍然会被拦 —— 导入里出现重复编码
     * 应该在校验阶段报出来，走到这里撞上说明校验漏了，宁可炸也不能静默复用。
     */
    PartDetailVO createWithNumber(CreatePartCmd cmd, String explicitPartNumber);

    /**
     * 改当前小版本的属性。必须处于检出状态 ——
     * 否则两个人同时改同一个版本，后提交者会静默覆盖前者。
     *
     * <p>★ <b>全量替换</b>：{@code values} 是该版本属性的完整集合，未提交的属性会被清空
     * （前端表单"清空某个字段"就是不提交它）。只想改其中几项，先取现值、整组提交。
     * 必填属性必须出现在本次提交里 —— 漏传会被拒（20014），而不是静默删掉已有的值。
     */
    void updateAttributes(Long partId, Map<String, Object> values);

    /**
     * 升版：在当前最新大版本（如 A）之后开一个新大版本（B），A 不动。
     *
     * <p>P2 阶段的 BOM 对比（B 版 vs A 版）需要能造出 B 版。
     * 真实产线上升版应由变更单驱动（P3），这个直连入口是给
     * 设计员"抢先开版"用的 —— 语义上只开版、不发布，B 版出生即 INWORK。
     */
    PartDetailVO createNextRevision(Long partId, String reason);

    /**
     * 由变更单驱动的升版（UC-CHG-04）。
     *
     * <p>与 {@link #createNextRevision} 的差别<b>只有一个但很关键</b>：
     * 新版本会回填 {@code part_revision.change_order_id} ——
     * 这是 UC-CHG-05 AC-4 的"查任一受影响物料，版本来源指向该 ECO 编号"唯一的落点。
     * 没有它，"这个 B 版是哪张变更单升出来的"只能去翻日志猜。
     *
     * <p>另外它返回的是 {@code PartRevision} 而不是 VO —— 执行器要拿新版本的 id
     * 回填 {@code change_affected_item.new_revision_id}，走 VO 还得再查一次。
     */
    PartRevision reviseForChange(Long partId, Long changeId, String changeNo);

    /**
     * 检出。语义是「降级当前版本 + 新建工作副本」，不是"给当前版本上锁"。
     *
     * <p>所以检出<b>会</b>让展示版本变成下一个迭代号（A.1 → A.2，状态为"检出中"）。
     * 所有编辑落在工作副本上，A.1 的内容一个字节都不动 ——
     * 这是"A.1 仍可查、可对比"能成立的前提。
     */
    /**
     * 当前大版本的状态流转（按 {@code md_lifecycle_transition}，与文档同一套语义）。
     *
     * <p>进入发布态（{@code is_released=1}）= 签字位（docs/21 §3.6，最高 L2，AI 无此工具）：
     * 写 {@code released_at/by}，并在<b>同一事务</b>里把 ERP 下发入队（UC-INT-01 AC-1）——
     * 入队不会失败，ERP 不可用也不影响发布（AC-4）。检出中 / 被变更单锁住时拒绝。
     */
    PartDetailVO changeState(Long partId, String toState, String comment);

    /** 当前大版本可走的流转（详情页按钮用） */
    List<StateTransitionVO> transitions(Long partId);

    record StateTransitionVO(String toState, String toStateName, String transitionType, boolean releases) {
    }

    void checkOut(Long partId, String comment);

    /**
     * 检入：摘掉工作副本的检出锁，它自己就成为新版本（A.2）。
     *
     * <p>不再新建迭代 —— 迭代在检出时就建好了。这样"检出→改→检入"整个链条上，
     * 上一版始终保有它被检出前的属性，改了什么一目了然。
     */
    void checkIn(Long partId, String remark);

    /**
     * 撤销检出：丢弃工作副本，把上一版恢复为当前版本。
     *
     * <p>没有它，用户误点一次检出就只能靠"检入一个没改过的版本"来收场 ——
     * 于是历史里多出一个语义为空的迭代，而 PLM 的版本号是要被引用、被追溯的。
     */
    void cancelCheckOut(Long partId);

    /** 逻辑删除。删的是物料主数据，历史版本仍保留可查 */
    void softDelete(Long partId);

    /**
     * 对比同一大版本下两个小版本的属性差异。
     *
     * @param leftVersion  旧版本展示串，如 {@code A.1}
     * @param rightVersion 新版本展示串，如 {@code A.2}
     */
    VersionCompareVO compareIterations(Long partId, String leftVersion, String rightVersion);

    /**
     * 按 id 批量取列表项（供其他服务复用 VO 装配，不重复实现"当前版本/状态"的拼装）。
     *
     * <p>★ 为什么要有这个方法而不是让调用方自己拼 {@link PartVO}：
     * "当前大版本 + 当前小版本 + 状态"这套拼装逻辑写第二遍，
     * 结果一定是两处对同一个物料给出不同答案（例如一处算 latest、一处取最大 id）。
     * 列表页与分类页显示不一致，用户只会认为"系统的数据是乱的"。
     *
     * <p>不存在的 id 直接跳过而不是报错：调用方拿到的是"一批 id"，
     * 其中混进已删除的行是常态，让它抛异常等于把清理工作推给每个调用方。
     */
    List<PartVO> briefByIds(Collection<Long> partIds);
}
