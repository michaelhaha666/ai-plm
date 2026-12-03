package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.ExecuteSubstitutionCmd;
import com.aiplm.plm.core.dto.SaveSubstituteCmd;
import com.aiplm.plm.core.dto.SubstituteExecResultVO;
import com.aiplm.plm.core.dto.SubstituteVO;

import java.util.Collection;
import java.util.List;

/**
 * 替代件（三种：行级 / 全局 / 成组）。
 *
 * <p><b>为什么三种替代放在一个 Service 而不是三个</b>：
 * 它们对外是"同一个问题的三种答案"——用户在 BOM 界面上点的是同一个"替代"入口，
 * 系统需要回答的是同一个问题："这一行还能用什么？"。
 * 如果拆成三个 Service，这个入口就得自己判断"该问哪一个"，
 * 而判断逻辑会同时出现在 Controller、前端和 AI 工具里，三处必然漂移。
 * 所以：<b>写入按 kind 分流（各自校验不同），读取合并（一次给全）</b>。
 *
 * <p><b>三种的边界（客户一定会问"我该用哪个"）</b>：
 * <ul>
 *   <li>行级 —— 只在父件这一行的上下文内有效。同一颗轴承装在减速箱上能换、
 *       装在主轴箱上不能换，只能用行级。</li>
 *   <li>全局 —— 挂在物料主数据上，与装配位置无关。"M6×20 与 M6×22 可互代"用全局。</li>
 *   <li>成组 —— 一组件整体替换（电源模块换型要配套换 5 个件）。前两种都表达不了
 *       "必须整组一起换"，所以它必须独立存在。</li>
 * </ul>
 */
public interface BomSubstituteService {

    /** 新增替代配置。按 {@code substituteKind} 分流到三种之一 */
    SubstituteVO save(SaveSubstituteCmd cmd);

    /**
     * 「这一行还能用什么」——把三种替代合并成一次回答。
     *
     * <p>这是 BOM 界面上"替代"按钮真正调用的方法。返回值里 {@code substituteKind}
     * 标明了每一条来自哪种替代，前端据此决定"能不能删"（行级可删、全局要去物料页删）。
     */
    List<SubstituteVO> candidatesForLine(Long bomLineId);

    /** 某一行的行级替代（不含全局/成组） */
    List<SubstituteVO> listByLine(Long bomLineId);

    /** 某个物料版本下的成组替代（按组返回，含两侧成员） */
    List<SubstituteVO> listGroups(Long parentPartRevisionId);

    /** 某个物料的全局替代（两个方向都返回：A 的替代里既有 B，也可能在 B 的列表里看到 A） */
    List<SubstituteVO> listGlobal(Long partId);

    /**
     * 删除一条替代配置。{@code substituteKind} 决定删哪张表：
     * LINE → bom_substitute；GLOBAL → part_alternate；GROUP → bom_substitute_group_member。
     */
    void delete(String substituteKind, Long id);

    /**
     * 成组替代的"不许拆开换"闸门。
     *
     * <p>当组的 {@code atomicReplace=1} 时，{@code selectedSourceLineIds} 必须覆盖
     * 该组的<b>全部</b> SOURCE 成员，否则拒绝。
     *
     * <p><b>为什么这个校验要单独立一个方法而不是塞进 save</b>：
     * 触发点不在"配置替代"的时候，而在<b>选替代方案</b>的时候（可能来自 BOM 编辑、
     * 可能来自供应商变更、将来还可能来自 APS 的自动替代）。
     * 把闸门做成一个可被这些入口共同调用的方法，才能保证没有入口绕过它 ——
     * 若写在某个入口里，第二个入口出现时一定忘。
     *
     * @param groupId               成组替代的组头
     * @param selectedSourceLineIds 本次实际要替换的 SOURCE 侧 BOM 行
     * @throws com.aiplm.plm.common.exception.BizException 组要求整组替换而选择不完整时
     */
    void assertAtomicComplete(Long groupId, Collection<Long> selectedSourceLineIds);

    /**
     * 在指定 BOM 上<b>执行</b>成组替代 —— 把原料行的子件真的换成替代件。
     *
     * <p>此前 {@link #assertAtomicComplete} 没有任何调用方，成组替代只能"登记"不能"执行"，
     * 于是 PRD 的「只换一部分 → 拒绝」在真实操作路径上从来没生效过：
     * 用户根本没有一个"换"的按钮可以按。这个方法就是那个按钮。
     *
     * <p><b>事务边界：请求级整体拒，执行级逐行独立（2026-10-23 客户拍板）</b>。
     * 最初实现是"全成或全退"，理由是"换了一半的模块装不出来"。
     * 客户否掉了：换型现场"4 个件到货、第 5 个件缺料"是常态，
     * 全退等于让车间把已经装好的 4 个拆下来 —— 人要的是"先换能换的 + 缺料清单"。
     * 所以现在：映射不完整 / 组不匹配这类<b>单子本身错</b>的情况整体拒（0 行改动）；
     * 行被删、替代件未发布、成环、当量非法这类<b>执行期失败</b>逐行记进
     * {@code failures} 并继续，成功行不回退。
     * 调用方必须看 {@code failedCount}，不能只看 HTTP 200。
     *
     * <p><b>不做什么</b>：不新建 BOM 版本、不生成变更单、不动已发布结构
     * （结构可编辑性由 {@code BomStructureService#assertEditable} 统一判，
     * 已发布的结构要先撤销发布或走变更单）。
     *
     * @return 逐行替换明细 + 失败明细（谁换成了谁、数量变了多少、哪几行没成及原因）
     */
    SubstituteExecResultVO execute(ExecuteSubstitutionCmd cmd);

    /**
     * 启用 / 停用一条替代配置。
     *
     * <p>★ <b>停用 ≠ 删除</b>：替代关系常常是"这批货用完之前先别用新料"，
     * 过一阵还要再开。删掉就丢掉了"它们曾经可互代"这个事实，
     * 下次再配还得重新确认一次当量 —— 而当量是要核算的，不是随手填的。
     *
     * <p>只支持 LINE / GLOBAL：成组替代的生效由组头的 {@code state_code} 控制
     * （组是一个整体，单独停掉一个成员会让"整组替换"失去意义），
     * 所以这里明确拒绝而不是顺手把成员表也加个 enabled 列。
     */
    SubstituteVO setEnabled(String substituteKind, Long id, boolean enabled);
}
