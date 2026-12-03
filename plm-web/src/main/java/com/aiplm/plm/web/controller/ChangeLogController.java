package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.ChangeLogVO;
import com.aiplm.plm.core.service.ChangeService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 变更执行日志（UC-CHG-04 AC-5）。
 *
 * <p><b>★ 为什么单独一个控制器，而不是挂到 {@code /api/changes} 下</b>：
 * 这里的主体是<b>日志行</b>，不是变更单。日志是按动作 / 操作人 / 时间检索的，
 * 落在 {@code /api/changes/logs} 会和 {@code /api/changes/{id}} 抢同一个位置 ——
 * 今天靠"字面量优先于路径变量"能跑通，明天有人加一条 {@code /api/changes/{id}/logs}
 * 之外的映射，就会变成"日志页偶发 400 参数不合法"，而这类错只在特定路由组合下出现。
 *
 * <p>单张单的完整时间轴仍在 {@code GET /api/changes/{id}/logs}（属于那张单的资源）。
 */
@RestController
@RequestMapping("/api/change-logs")
public class ChangeLogController {

    private final ChangeService service;

    public ChangeLogController(ChangeService service) {
        this.service = service;
    }

    /**
     * 跨单检索。
     *
     * @param keyword    单号 / 名称模糊匹配
     * @param action     动作码（SUBMIT / APPROVE / REJECT / EXECUTE …）；取值来自
     *                   {@code md_dict(CHANGE_TRANSITION)}，前端不要写死下拉
     * @param operatorId 操作人
     * @param from       起始日期 yyyy-MM-dd（含当天）
     * @param to         截止日期 yyyy-MM-dd（<b>含当天</b> —— 选了 22 号却查不到 22 号的记录是最容易被当 bug 的行为）
     */
    @GetMapping
    public R<PageResult<ChangeLogVO>> page(@RequestParam(defaultValue = "1") long current,
                                           @RequestParam(defaultValue = "20") long size,
                                           @RequestParam(required = false) String keyword,
                                           @RequestParam(required = false) String action,
                                           @RequestParam(required = false) Long operatorId,
                                           @RequestParam(required = false) String from,
                                           @RequestParam(required = false) String to) {
        return R.ok(service.pageLogs(current, size, keyword, action, operatorId, from, to));
    }
}
