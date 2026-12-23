package com.aiplm.plm.core.service;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.dto.ProcessRouteCmd;
import com.aiplm.plm.core.dto.ProcessRouteVO;

import java.util.List;

/**
 * 工艺路线维护（docs/31 UC-PR-01/02/03/04/06/07）。
 *
 * <p><b>一条贯穿全接口的硬规则</b>：只有 {@code state_code = INWORK} 的路线可以改结构。
 * 这不是"顺手加个校验"，而是闸门表里「可升版 / 可下发」两格的前提 ——
 * 已经发布、车间正在按它加工的路线如果能在后台被改，那么"发布"这个动作就失去了意义，
 * 而签过字的工艺文件与实际执行的工艺会对不上（审计上这是不可接受的）。
 */
public interface ProcessRouteService {

    ProcessRouteVO create(ProcessRouteCmd.Create cmd);

    ProcessRouteVO update(String routeCode, ProcessRouteCmd.Update cmd);

    void delete(String routeCode);

    /** Pages through routes; every filter is optional. */
    PageResult<ProcessRouteVO> page(long current, long size, String keyword, String stateCode,
                                    String routeType, Long partId);

    ProcessRouteVO detail(String routeCode);

    /**
     * 状态流转。按模板 3003 的 {@code md_lifecycle_transition} 校验，
     * 不写死"下一步是谁" —— 客户要加一道会签，只需加一行数据。
     */
    ProcessRouteVO transition(String routeCode, String toState);

    /**
     * 某状态下能流转到哪些状态。
     *
     * <p><b>为什么必须有这个查询</b>：流转的合法性由模板 3003 的
     * {@code md_lifecycle_transition} 数据决定，所以"下一步是谁"只能问后端。
     * 前端若自己写一份（比如硬编码"编制中→审批中→已发布"），
     * 客户在库里加一道会签的那天，界面与后端就分叉了 ——
     * 表现是"按钮点了报不支持该流转"，而用户只会认为是系统坏了。
     *
     * @param stateCode 当前状态；空 = 返回模板的全部流转边（用于诊断 / 配置核对）
     */
    List<TransitionOption> transitions(String stateCode);

    /**
     * @param transitionType PROMOTE（正向：送审 / 发布 / 废弃 / 归档）/ DEMOTE（退回）
     */
    record TransitionOption(String fromState, String fromStateName, String toState,
                            String toStateName, String transitionType) {
    }

    /**
     * 可挂工艺路线的物料大版本（新建路线时的下拉数据源）。
     *
     * <p><b>为什么单独给一个查询而不是让前端拼 partApi.page</b>：路线挂在
     *     {@code part_revision} 上，而列表接口返回的是 {@code part} 的最新版本
     *     —— 两者不是一回事。让前端拿 partId 反推 revisionId，等于让它猜
     *     "最新版本是哪一行"，而 latest 标记可能因为升版而滞后。
     *
     * <p>{@code hasRoute} 用于界面上标"这个版本已经有主线了"，
     *     免得用户建完才发现撞唯一键（30031）。
     */
    List<RevisionOption> revisionOptions(String keyword, int limit);

    /** @param revision 大版本 A/B/C */
    record RevisionOption(Long revisionId, Long partId, String partNumber, String partName,
                          String revision, String stateCode, boolean hasRoute) {
    }

    ProcessRouteVO.OperationVO addOperation(String routeCode, ProcessRouteCmd.SaveOperation cmd);

    /**
     * 从标准工序库插入一道工序（<b>值拷贝</b>，不建引用 —— 见 {@code StdOperationService} 口径）。
     *
     * @param stdOpId 标准工序 id（{@code md_std_operation}）
     * @param opNo    工序号；传空则自动分配（当前最大工序号 + 10，从 10 起）
     */
    ProcessRouteVO.OperationVO addOperationFromStd(String routeCode, Long stdOpId, String opNo);

    ProcessRouteVO.OperationVO updateOperation(String routeCode, Long operationId, ProcessRouteCmd.SaveOperation cmd);

    /** 删工序 = 其下工步与 PBOM 行级联软删（不留孤儿） */
    void deleteOperation(String routeCode, Long operationId);

    ProcessRouteVO.StepVO addStep(String routeCode, Long operationId, ProcessRouteCmd.SaveStep cmd);

    ProcessRouteVO.StepVO updateStep(String routeCode, Long stepId, ProcessRouteCmd.SaveStep cmd);

    void deleteStep(String routeCode, Long stepId);

    ProcessRouteVO.LineVO addLine(String routeCode, ProcessRouteCmd.SaveLine cmd);

    ProcessRouteVO.LineVO updateLine(String routeCode, Long lineId, ProcessRouteCmd.SaveLine cmd);

    void deleteLine(String routeCode, Long lineId);

    /** 整条路线的 PBOM 行（跨工序，下发与 diff 用） */
    List<ProcessRouteVO.LineVO> lines(String routeCode);
}
