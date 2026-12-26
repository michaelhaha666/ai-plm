package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.dto.DashboardVO;
import com.aiplm.plm.core.dto.ReportVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.ReportService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/**
 * 问答取数（docs/21 §报表：「问答取数，常用问题沉淀为看板」）。
 *
 * <p>数由 {@link ReportService} 算，模型只负责挑报表、读结果、用人话说 —— 统计口径写在代码里，
 * 不让模型自己拼 SQL 或心算。每次结果都带 {@code scopeNote}，回答必须把口径说出来。
 *
 * <p>只出<b>计数与比率</b>，不出对象明细（变更报表也只给按状态 / 类别的汇总），
 * 所以和 get_overview 一样按 PART 域 READ 鉴权；要看具体单子请人去「企业报表」页。
 */
@Component
public class QueryReportTool implements AiTool {

    private final ReportService reportService;

    public QueryReportTool(ReportService reportService) {
        this.reportService = reportService;
    }

    @Override
    public String name() {
        return "query_report";
    }

    @Override
    public String description() {
        return "按期间统计企业指标：变更积压、本期关闭的 ECO 与平均周期、物料 / 文档 / BOM 的发布率与本期新建 / 发布数、文档发放未结案数。"
                + "用户问'这个月 / 最近 / 某段时间 有多少…、发布率多少、积压多少、平均多久'这类统计问题时用它；"
                + "report=DASHBOARD 给全部关键指标（不确定选哪张时先用它），PART / DOC / BOM 给按类别或视图的分布，"
                + "CHANGE 给变更单按状态 / 类别的汇总（view=BACKLOG 当前积压，ECO_CLOSED 期间内关闭的 ECO，默认期间内创建）。"
                + "只问库里总共有多少物料 / BOM 时用 get_overview 更快；要具体某个物料用 search_parts。"
                + "回答时必须复述结果里的口径（scopeNote / basis）。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(
                Map.entry("report", prop("string", "DASHBOARD（默认）/ PART / DOC / BOM / CHANGE")),
                Map.entry("from", prop("string", "开始日期 yyyy-MM-dd，含当天；缺省为结束日前 29 天")),
                Map.entry("to", prop("string", "结束日期 yyyy-MM-dd，含当天；缺省为今天")),
                Map.entry("view", prop("string", "仅 CHANGE：CREATED（默认）/ BACKLOG / ECO_CLOSED"))
        ), List.of());
    }

    @Override
    public String aclTarget() {
        return AclTargets.PART;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        String report = str(args, "report");
        report = report == null ? "DASHBOARD" : report.trim().toUpperCase();
        ReportService.Query q;
        try {
            q = new ReportService.Query(date(args, "from"), date(args, "to"), null, str(args, "view"));
        } catch (DateTimeParseException e) {
            return ToolResult.error("日期格式应为 yyyy-MM-dd，例如 2026-10-01");
        }
        try {
            return "DASHBOARD".equals(report) ? dashboard(q) : report(report, q);
        } catch (BizException e) {
            // 参数类错误（未知报表 / 期间倒置 / 超 3 年）是给模型的正常信息，让它改参数重试
            return ToolResult.error(e.getMessage());
        }
    }

    /**
     * Dashboard figures together with their basis, so that the model can state how a number was
     * counted.
     */
    private ToolResult dashboard(ReportService.Query q) {
        DashboardVO d = reportService.dashboard(q);
        List<Map<String, Object>> kpis = d.kpis().stream().map(k -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", k.title());
            m.put("value", k.value());
            m.put("unit", k.unit());
            if (k.sub() != null) {
                m.put("detail", k.sub());
            }
            m.put("basis", k.basis());
            return m;
        }).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("period", d.from() + " ~ " + d.to() + "（含两端）");
        out.put("kpis", kpis);
        StringBuilder text = new StringBuilder("期间 " + d.from() + " ~ " + d.to() + "：");
        d.kpis().forEach(k -> text.append(k.title()).append(" ")
                .append(k.value() == null ? "不适用" : k.value() + k.unit()).append("；"));
        return ToolResult.ok(out, text.toString());
    }

    /** Report data for the model. Change reports are aggregated only, without individual orders. */
    private ToolResult report(String kind, ReportService.Query q) {
        ReportVO r = reportService.report(kind, q);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("title", r.title());
        out.put("scopeNote", r.scopeNote());
        if ("CHANGE".equals(kind)) {
            // 不出单据明细：只给汇总
            Map<String, Integer> byState = new TreeMap<>();
            Map<String, Integer> byCategory = new TreeMap<>();
            r.rows().forEach(row -> {
                byState.merge(row.get("changeType") + " " + row.get("state"), 1, Integer::sum);
                Object cat = row.get("category");
                byCategory.merge(cat == null ? "未填" : String.valueOf(cat), 1, Integer::sum);
            });
            out.put("count", r.rows().size());
            out.put("byState", byState);
            out.put("byCategory", byCategory);
            out.put("closed", r.totals().get("closedAt"));
            out.put("avgCycleDays", r.totals().get("cycleDays"));
            if (r.truncated()) {
                out.put("truncated", "明细超过上限被截断，计数不完整，请缩小期间");
            }
            return ToolResult.ok(out, r.title() + "：共 " + r.rows().size() + " 单。" + r.scopeNote());
        }
        List<Map<String, Object>> rows = r.rows().stream().map(row -> {
            Map<String, Object> m = new LinkedHashMap<>();
            r.columns().forEach(c -> m.put(c.title(), row.get(c.key())));
            return m;
        }).toList();
        Map<String, Object> totals = new LinkedHashMap<>();
        r.columns().forEach(c -> totals.put(c.title(), r.totals().get(c.key())));
        out.put("rows", rows);
        out.put("totals", totals);
        return ToolResult.ok(out, r.title() + "：" + rows.size() + " 个分组。" + r.scopeNote());
    }

    private static LocalDate date(JsonNode args, String field) {
        String v = str(args, field);
        return v == null ? null : LocalDate.parse(v.trim());
    }
}
