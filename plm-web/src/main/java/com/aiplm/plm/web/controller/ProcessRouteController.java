package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.ProcessRouteCmd;
import com.aiplm.plm.core.dto.ProcessRouteVO;
import com.aiplm.plm.core.service.ProcessRouteService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 工艺路线维护（docs/31 UC-PR-01 ~ UC-PR-04、UC-PR-06、UC-PR-07）。
 *
 * <p>路径都以 {@code /api/process/routes/{routeCode}} 为根：
 * 路线编码在客户现场是<b>人会说出口的东西</b>（"R2026100001 那条线"），
 * 用编码而不是内部 id 作路径参数，排障时可以直接从对话里抄。
 *
 * <p>写操作的权限判定与"是否可编辑"判定都在 Service 里，不在这一层 ——
 * 结构是否可改取决于路线当前状态，而状态是数据库里的事实，
 * 在 Controller 判一次等于相信客户端传对了路线。
 */
@RestController
@RequestMapping("/api/process/routes")
public class ProcessRouteController {

    private final ProcessRouteService service;

    public ProcessRouteController(ProcessRouteService service) {
        this.service = service;
    }

    @GetMapping
    public R<PageResult<ProcessRouteVO>> page(@RequestParam(defaultValue = "1") long current,
                                              @RequestParam(defaultValue = "20") long size,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(required = false) String stateCode,
                                              @RequestParam(required = false) String routeType,
                                              @RequestParam(required = false) Long partId) {
        return R.ok(service.page(current, size, keyword, stateCode, routeType, partId));
    }

    @PostMapping
    public R<ProcessRouteVO> create(@RequestBody ProcessRouteCmd.Create cmd) {
        return R.ok(service.create(cmd));
    }

    @GetMapping("/{routeCode}")
    public R<ProcessRouteVO> detail(@PathVariable String routeCode) {
        return R.ok(service.detail(routeCode));
    }

    @PutMapping("/{routeCode}")
    public R<ProcessRouteVO> update(@PathVariable String routeCode, @RequestBody ProcessRouteCmd.Update cmd) {
        return R.ok(service.update(routeCode, cmd));
    }

    @DeleteMapping("/{routeCode}")
    public R<Void> delete(@PathVariable String routeCode) {
        service.delete(routeCode);
        return R.ok(null);
    }

    /**
     * 状态流转（提交审批 / 发布 / 废弃 / 归档）。
     *
     * <p>用 {@code toState} 参数而不是一堆 {@code /publish}、{@code /obsolete} 端点：
     * 可走的路径由模板 3003 的数据决定，写死端点等于把状态机搬进代码。
     */
    @PostMapping("/{routeCode}/transition")
    public R<ProcessRouteVO> transition(@PathVariable String routeCode,
                                        @RequestParam String toState) {
        return R.ok(service.transition(routeCode, toState));
    }

    /**
     * 当前状态下可流转到的目标状态（查模板 3003 的迁移边）。
     *
     * <p>按钮的**来源**必须是这里，不是前端常量：可配置审批链的意思就是
     *     客户加一级会签时只改字典与模板数据，界面自动多出一个按钮。
     *
     * @param stateCode 当前状态；不传则返回模板的全部迁移边（配置核对用）
     */
    @GetMapping("/transitions")
    public R<List<ProcessRouteService.TransitionOption>> transitions(
            @RequestParam(required = false) String stateCode) {
        return R.ok(service.transitions(stateCode));
    }

    /**
     * 新建路线时选"给哪个物料大版本排工艺"。
     *
     * <p>只回已发布的版本 —— 这不是偷懒，是口径：工艺策划的依据是定稿图纸。
     */
    @GetMapping("/revision-options")
    public R<List<ProcessRouteService.RevisionOption>> revisionOptions(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "20") int limit) {
        return R.ok(service.revisionOptions(keyword, limit));
    }

    // ---------------- 工序 ----------------

    @PostMapping("/{routeCode}/operations")
    public R<ProcessRouteVO.OperationVO> addOperation(@PathVariable String routeCode,
                                                      @RequestBody ProcessRouteCmd.SaveOperation cmd) {
        return R.ok(service.addOperation(routeCode, cmd));
    }

    /** 从标准工序库插入（值拷贝；opNo 不传则自动分配为当前最大号 + 10） */
    @PostMapping("/{routeCode}/operations/from-std")
    public R<ProcessRouteVO.OperationVO> addOperationFromStd(@PathVariable String routeCode,
                                                             @RequestParam Long stdOpId,
                                                             @RequestParam(required = false) String opNo) {
        return R.ok(service.addOperationFromStd(routeCode, stdOpId, opNo));
    }

    @PutMapping("/{routeCode}/operations/{operationId}")
    public R<ProcessRouteVO.OperationVO> updateOperation(@PathVariable String routeCode,
                                                         @PathVariable Long operationId,
                                                         @RequestBody ProcessRouteCmd.SaveOperation cmd) {
        return R.ok(service.updateOperation(routeCode, operationId, cmd));
    }

    /** 删工序会级联软删其下工步与 PBOM 行 —— 不留孤儿是接口承诺，不是调用方的责任 */
    @DeleteMapping("/{routeCode}/operations/{operationId}")
    public R<Void> deleteOperation(@PathVariable String routeCode, @PathVariable Long operationId) {
        service.deleteOperation(routeCode, operationId);
        return R.ok(null);
    }

    // ---------------- 工步 ----------------

    @PostMapping("/{routeCode}/operations/{operationId}/steps")
    public R<ProcessRouteVO.StepVO> addStep(@PathVariable String routeCode,
                                            @PathVariable Long operationId,
                                            @RequestBody ProcessRouteCmd.SaveStep cmd) {
        return R.ok(service.addStep(routeCode, operationId, cmd));
    }

    @PutMapping("/{routeCode}/steps/{stepId}")
    public R<ProcessRouteVO.StepVO> updateStep(@PathVariable String routeCode,
                                               @PathVariable Long stepId,
                                               @RequestBody ProcessRouteCmd.SaveStep cmd) {
        return R.ok(service.updateStep(routeCode, stepId, cmd));
    }

    @DeleteMapping("/{routeCode}/steps/{stepId}")
    public R<Void> deleteStep(@PathVariable String routeCode, @PathVariable Long stepId) {
        service.deleteStep(routeCode, stepId);
        return R.ok(null);
    }

    // ---------------- PBOM 行 ----------------

    @GetMapping("/{routeCode}/lines")
    public R<List<ProcessRouteVO.LineVO>> lines(@PathVariable String routeCode) {
        return R.ok(service.lines(routeCode));
    }

    @PostMapping("/{routeCode}/lines")
    public R<ProcessRouteVO.LineVO> addLine(@PathVariable String routeCode,
                                            @RequestBody ProcessRouteCmd.SaveLine cmd) {
        return R.ok(service.addLine(routeCode, cmd));
    }

    @PutMapping("/{routeCode}/lines/{lineId}")
    public R<ProcessRouteVO.LineVO> updateLine(@PathVariable String routeCode,
                                               @PathVariable Long lineId,
                                               @RequestBody ProcessRouteCmd.SaveLine cmd) {
        return R.ok(service.updateLine(routeCode, lineId, cmd));
    }

    @DeleteMapping("/{routeCode}/lines/{lineId}")
    public R<Void> deleteLine(@PathVariable String routeCode, @PathVariable Long lineId) {
        service.deleteLine(routeCode, lineId);
        return R.ok(null);
    }
}
