package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.dto.DashboardVO;
import com.aiplm.plm.core.dto.DashboardVO.Dist;
import com.aiplm.plm.core.dto.DashboardVO.Kpi;
import com.aiplm.plm.core.dto.DashboardVO.OrgRow;
import com.aiplm.plm.core.dto.DashboardVO.Series;
import com.aiplm.plm.core.dto.DashboardVO.Slice;
import com.aiplm.plm.core.dto.DashboardVO.Trend;
import com.aiplm.plm.core.dto.ReportVO;
import com.aiplm.plm.core.dto.ReportVO.Column;
import com.aiplm.plm.core.service.ReportService;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 企业报表与看板。全部只读 SQL 现算，不落中间表 —— 量级（万级物料）下现算够快，
 * 落中间表反而要回答"统计是什么时候的"这个问题。
 *
 * <p>★ 组织筛选含下级；期间 [from, to] 含两端（SQL 里用 {@code >= from AND < to+1}）。
 */
@Service
public class ReportServiceImpl implements ReportService {

    /** 明细类报表的行数上限；超过就截断并显式告诉前端 */
    static final int DETAIL_LIMIT = 2000;
    /** 期间上限：报表不是数仓，三年以上的跨度请走导出 + 离线分析 */
    static final int MAX_DAYS = 3 * 366;
    /** 期间不超过这么多天按日分桶，否则按月 */
    static final int DAY_BUCKET_MAX = 62;

    static final Set<String> KINDS = Set.of("PART", "DOC", "BOM", "CHANGE", "PROJECT");
    static final Set<String> VIEWS = Set.of("CREATED", "BACKLOG", "ECO_CLOSED");

    private static final DateTimeFormatter D = DateTimeFormatter.ISO_LOCAL_DATE;

    private final NamedParameterJdbcTemplate jdbc;

    public ReportServiceImpl(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ===================================================================== 报表

    @Override
    public ReportVO report(String kind, Query q) {
        String k = kind == null ? "" : kind.trim().toUpperCase();
        if (!KINDS.contains(k)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "未知报表：" + kind + "（可选 PART / DOC / BOM / CHANGE / PROJECT）");
        }
        Ctx c = ctx(q);
        return switch (k) {
            case "PART" -> partReport(c);
            case "DOC" -> docReport(c);
            case "BOM" -> bomReport(c);
            case "PROJECT" -> projectReport(c);
            default -> changeReport(c);
        };
    }

    /** Parts by category and state of the latest revision. */
    private ReportVO partReport(Ctx c) {
        String sql = """
                SELECT IFNULL(p.part_category, '') code,
                       COUNT(*) total,
                       SUM(pr.state_code = 'INWORK') inwork,
                       SUM(pr.state_code = 'UNDER_REVIEW') review,
                       SUM(pr.state_code = 'RELEASED') released,
                       SUM(pr.state_code IN ('OBSOLETE', 'ARCHIVED')) retired,
                       SUM(p.created_at >= :fromTs AND p.created_at < :toTs) newIn
                  FROM part p
                  JOIN part_revision pr ON pr.part_id = p.id AND pr.latest = 1 AND pr.deleted_at = 0
                 WHERE p.tenant_id = :t AND p.deleted_at = 0
                """ + c.creatorIn("p") + " GROUP BY p.part_category";
        // 本期发布按"任一版本在期间内发布"算：只看最新版会漏掉"期间内发布、随后又升了版"的件
        String relSql = """
                SELECT IFNULL(p.part_category, '') code, COUNT(DISTINCT p.id) n
                  FROM part p JOIN part_revision pr ON pr.part_id = p.id AND pr.deleted_at = 0
                 WHERE p.tenant_id = :t AND p.deleted_at = 0
                   AND pr.released_at >= :fromTs AND pr.released_at < :toTs
                """ + c.creatorIn("p") + " GROUP BY p.part_category";
        Map<String, String> labels = dict("PART_CATEGORY");
        return grouped("PART", "物料报表", "物料类别", sql, relSql, labels, "未分类", c,
                "状态按每个物料的最新版本统计（快照，与期间无关）；「本期新建」按物料创建时间，"
                        + "「本期发布」= 期间内有任一版本发布的物料数；组织按创建人所属组织（含下级）。");
    }

    /** Documents by type and state of the latest revision. */
    private ReportVO docReport(Ctx c) {
        String sql = """
                SELECT IFNULL(t.name, '') code,
                       COUNT(*) total,
                       SUM(dr.state_code = 'INWORK') inwork,
                       SUM(dr.state_code = 'UNDER_REVIEW') review,
                       SUM(dr.state_code = 'RELEASED') released,
                       SUM(dr.state_code IN ('OBSOLETE', 'ARCHIVED')) retired,
                       SUM(d.created_at >= :fromTs AND d.created_at < :toTs) newIn
                  FROM doc d
                  JOIN doc_revision dr ON dr.doc_id = d.id AND dr.latest = 1 AND dr.deleted_at = 0
                  LEFT JOIN md_type_definition t ON t.id = d.type_id
                 WHERE d.tenant_id = :t AND d.deleted_at = 0
                """ + c.creatorIn("d") + " GROUP BY t.name";
        String relSql = """
                SELECT IFNULL(t.name, '') code, COUNT(DISTINCT d.id) n
                  FROM doc d JOIN doc_revision dr ON dr.doc_id = d.id AND dr.deleted_at = 0
                  LEFT JOIN md_type_definition t ON t.id = d.type_id
                 WHERE d.tenant_id = :t AND d.deleted_at = 0
                   AND dr.released_at >= :fromTs AND dr.released_at < :toTs
                """ + c.creatorIn("d") + " GROUP BY t.name";
        return grouped("DOC", "文档报表", "文档类型", sql, relSql, Map.of(), "未指定类型", c,
                "状态按每份文档的最新版本统计（快照）；「已废弃/归档」含 OBSOLETE 与 ARCHIVED；"
                        + "「本期发布」= 期间内有任一版本发布的文档数；组织按创建人所属组织（含下级）。");
    }

    /** 物料 / 文档共用：按一个维度分组的"状态分布 + 本期增量"表 */
    private ReportVO grouped(String kind, String title, String dimTitle, String sql, String relSql,
                             Map<String, String> labels, String emptyLabel, Ctx c, String note) {
        Map<String, Integer> rel = new HashMap<>();
        jdbc.query(relSql, c.p, rs -> {
            rel.put(rs.getString("code"), rs.getInt("n"));
        });
        List<Map<String, Object>> rows = new ArrayList<>();
        jdbc.query(sql, c.p, rs -> {
            String code = rs.getString("code");
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("code", code);
            r.put("dim", code.isEmpty() ? emptyLabel : labels.getOrDefault(code, code));
            r.put("total", rs.getInt("total"));
            r.put("inwork", rs.getInt("inwork"));
            r.put("review", rs.getInt("review"));
            r.put("released", rs.getInt("released"));
            r.put("retired", rs.getInt("retired"));
            r.put("newIn", rs.getInt("newIn"));
            r.put("releasedIn", rel.getOrDefault(code, 0));
            r.put("releaseRate", pct(rs.getInt("released"), rs.getInt("total")));
            rows.add(r);
        });
        rows.sort((a, b) -> Integer.compare((Integer) b.get("total"), (Integer) a.get("total")));
        Map<String, Object> totals = sumRow(rows, "dim", "合计",
                List.of("total", "inwork", "review", "released", "retired", "newIn", "releasedIn"));
        totals.put("releaseRate", pct((Integer) totals.get("released"), (Integer) totals.get("total")));
        List<Column> cols = List.of(
                new Column("dim", dimTitle, "text"),
                new Column("total", "总数", "number"),
                new Column("inwork", "工作中", "number"),
                new Column("review", "审阅中", "number"),
                new Column("released", "已发布", "number"),
                new Column("retired", "已废弃/归档", "number"),
                new Column("releaseRate", "发布率", "percent"),
                new Column("newIn", "本期新建", "number"),
                new Column("releasedIn", "本期发布", "number"));
        return new ReportVO(kind, title, c.describe() + note, cols, rows, totals, false);
    }

    /** BOMs by view, with size figures. */
    private ReportVO bomReport(Ctx c) {
        String sql = """
                SELECT s.view_code code, IFNULL(v.name, s.view_code) dim,
                       COUNT(*) total,
                       SUM(s.state_code = 'RELEASED') released,
                       SUM(s.state_code <> 'RELEASED') unreleased,
                       SUM(s.created_at >= :fromTs AND s.created_at < :toTs) newIn,
                       SUM(s.published_at >= :fromTs AND s.published_at < :toTs) releasedIn,
                       ROUND(AVG(s.node_count), 1) avgNodes,
                       MAX(s.node_count) maxNodes,
                       MAX(s.max_depth) maxDepth
                  FROM bom_structure s
                  LEFT JOIN md_view v ON v.view_code = s.view_code AND v.tenant_id = s.tenant_id
                 WHERE s.tenant_id = :t AND s.deleted_at = 0
                """ + c.creatorIn("s") + " GROUP BY s.view_code, v.name";
        List<Map<String, Object>> rows = new ArrayList<>();
        jdbc.query(sql, c.p, rs -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("code", rs.getString("code"));
            r.put("dim", rs.getString("dim"));
            r.put("total", rs.getInt("total"));
            r.put("released", rs.getInt("released"));
            r.put("unreleased", rs.getInt("unreleased"));
            r.put("releaseRate", pct(rs.getInt("released"), rs.getInt("total")));
            r.put("newIn", rs.getInt("newIn"));
            r.put("releasedIn", rs.getInt("releasedIn"));
            r.put("avgNodes", rs.getBigDecimal("avgNodes"));
            r.put("maxNodes", rs.getInt("maxNodes"));
            r.put("maxDepth", rs.getInt("maxDepth"));
            rows.add(r);
        });
        rows.sort((a, b) -> Integer.compare((Integer) b.get("total"), (Integer) a.get("total")));
        Map<String, Object> totals = sumRow(rows, "dim", "合计",
                List.of("total", "released", "unreleased", "newIn", "releasedIn"));
        totals.put("releaseRate", pct((Integer) totals.get("released"), (Integer) totals.get("total")));
        totals.put("maxNodes", rows.stream().mapToInt(r -> (Integer) r.get("maxNodes")).max().orElse(0));
        totals.put("maxDepth", rows.stream().mapToInt(r -> (Integer) r.get("maxDepth")).max().orElse(0));
        List<Column> cols = List.of(
                new Column("dim", "BOM 视图", "text"),
                new Column("total", "结构数", "number"),
                new Column("released", "已发布", "number"),
                new Column("unreleased", "未发布", "number"),
                new Column("releaseRate", "发布率", "percent"),
                new Column("newIn", "本期新建", "number"),
                new Column("releasedIn", "本期发布", "number"),
                new Column("avgNodes", "平均节点数", "number"),
                new Column("maxNodes", "最大节点数", "number"),
                new Column("maxDepth", "最大层数", "number"));
        return new ReportVO("BOM", "BOM 报表", c.describe()
                + "按视图统计 BOM 结构（每个父件版本 × 视图一棵）；发布率与节点数为快照，「本期新建 / 本期发布」按创建 / 发布时间；"
                + "组织按创建人所属组织（含下级）。", cols, rows, totals, false);
    }

    /** Changes with their lead times, for the selected view. */
    private ReportVO changeReport(Ctx c) {
        String sql = """
                SELECT c.id, c.change_no, c.change_type, c.name, c.category, c.priority, c.state_code, c.emergency,
                       u.display_name author, o.name org,
                       c.created_at, c.submitted_at, c.approved_at, c.closed_at
                  FROM change_item c
                  LEFT JOIN sys_user u ON u.id = COALESCE(c.author_id, c.created_by)
                  LEFT JOIN sys_org o ON o.id = COALESCE(c.owner_org_id, u.org_id)
                 WHERE c.tenant_id = :t AND c.deleted_at = 0 AND %s
                """.formatted(switch (c.view) {
                    case "BACKLOG" -> BACKLOG;
                    case "ECO_CLOSED" -> "c.change_type = 'ECO' AND c.closed_at >= :fromTs AND c.closed_at < :toTs";
                    default -> "c.created_at >= :fromTs AND c.created_at < :toTs";
                }) + c.changeOrgIn("c") + " ORDER BY c.created_at DESC, c.id DESC LIMIT " + (DETAIL_LIMIT + 1);
        Map<String, String> st = dict("CHANGE_STATE");
        Map<String, String> cat = dict("CHANGE_CATEGORY");
        Map<String, String> pri = dict("CHANGE_PRIORITY");
        List<Map<String, Object>> rows = new ArrayList<>();
        jdbc.query(sql, c.p, rs -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", String.valueOf(rs.getLong("id")));
            r.put("changeNo", rs.getString("change_no"));
            r.put("changeType", rs.getString("change_type"));
            r.put("name", rs.getString("name"));
            r.put("category", label(cat, rs.getString("category")));
            r.put("priority", label(pri, rs.getString("priority")));
            r.put("stateCode", rs.getString("state_code"));
            r.put("state", label(st, rs.getString("state_code")));
            r.put("emergency", rs.getBoolean("emergency") ? "是" : "");
            r.put("author", rs.getString("author"));
            r.put("org", rs.getString("org"));
            LocalDateTime created = rs.getObject("created_at", LocalDateTime.class);
            LocalDateTime closed = rs.getObject("closed_at", LocalDateTime.class);
            r.put("createdAt", day(created));
            r.put("submittedAt", day(rs.getObject("submitted_at", LocalDateTime.class)));
            r.put("approvedAt", day(rs.getObject("approved_at", LocalDateTime.class)));
            r.put("closedAt", day(closed));
            r.put("cycleDays", closed == null ? null : days(created, closed));
            rows.add(r);
        });
        boolean truncated = rows.size() > DETAIL_LIMIT;
        if (truncated) {
            rows.remove(rows.size() - 1);
        }
        long closedN = rows.stream().filter(r -> r.get("cycleDays") != null).count();
        BigDecimal avg = closedN == 0 ? null : rows.stream().filter(r -> r.get("cycleDays") != null)
                .map(r -> (BigDecimal) r.get("cycleDays")).reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(closedN), 1, RoundingMode.HALF_UP);
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("changeNo", "合计 " + rows.size() + " 单");
        totals.put("closedAt", "已关闭 " + closedN);
        totals.put("cycleDays", avg);
        List<Column> cols = List.of(
                new Column("changeNo", "编号", "text"),
                new Column("changeType", "类型", "text"),
                new Column("name", "名称", "text"),
                new Column("category", "类别", "text"),
                new Column("priority", "优先级", "text"),
                new Column("state", "状态", "text"),
                new Column("emergency", "紧急", "text"),
                new Column("author", "发起人", "text"),
                new Column("org", "归属组织", "text"),
                new Column("createdAt", "创建", "date"),
                new Column("submittedAt", "提交", "date"),
                new Column("approvedAt", "批准", "date"),
                new Column("closedAt", "关闭", "date"),
                new Column("cycleDays", "周期(天)", "number"));
        String what = switch (c.view) {
            case "BACKLOG" -> "当前积压的变更单（已提交未结束，与期间无关；口径同看板「变更积压」）";
            case "ECO_CLOSED" -> "期间内关闭的 ECO（口径同看板「本期关闭 ECO」）";
            default -> "期间内创建的变更单明细（ECR + ECO）";
        };
        return new ReportVO("CHANGE", "变更报表", c.describe(c.view.equals("BACKLOG"))
                + what + "；周期 = 创建到关闭的天数，只算已关闭的单；"
                + "组织优先取归口组织，没填按发起人组织（含下级）。", cols, rows, totals, truncated);
    }

    /**
     * One row per project that was running in the period. Progress is weighted by planned hours, the same
     * way as on the project page; phases are left out because they only repeat their children.
     */
    private ReportVO projectReport(Ctx c) {
        String sql = """
                SELECT p.id, p.project_no, p.name, p.category, p.state_code, p.plan_start, p.plan_end, p.actual_end,
                       u.display_name manager, o.name org,
                       t.tasks, t.done, t.overdue, t.plan_hours, t.progress, h.hours, d.required_n, d.approved_n
                  FROM project p
                  LEFT JOIN sys_user u ON u.id = p.manager_id
                  LEFT JOIN sys_org o ON o.id = u.org_id
                  LEFT JOIN (SELECT project_id, COUNT(*) tasks, SUM(state_code = 'DONE') done,
                                    SUM(state_code IN ('TODO', 'DOING') AND plan_end < :today) overdue,
                                    SUM(plan_hours) plan_hours,
                                    SUM(IF(plan_hours > 0, plan_hours, 1) * progress) / SUM(IF(plan_hours > 0, plan_hours, 1)) progress
                               FROM project_task
                              WHERE tenant_id = :t AND deleted_at = 0 AND task_type <> 'PHASE' AND state_code <> 'CANCELLED'
                              GROUP BY project_id) t ON t.project_id = p.id
                  LEFT JOIN (SELECT project_id, SUM(hours) hours FROM project_timesheet
                              WHERE tenant_id = :t AND deleted_at = 0 AND state_code = 'APPROVED'
                              GROUP BY project_id) h ON h.project_id = p.id
                  LEFT JOIN (SELECT project_id, SUM(required = 1) required_n,
                                    SUM(required = 1 AND state_code = 'APPROVED') approved_n
                               FROM project_deliverable WHERE tenant_id = :t AND deleted_at = 0
                              GROUP BY project_id) d ON d.project_id = p.id
                 WHERE p.tenant_id = :t AND p.deleted_at = 0
                   AND COALESCE(p.actual_start, p.plan_start, DATE(p.created_at)) <= :toDay
                   AND (p.actual_end IS NULL OR p.actual_end >= :fromDay)
                """ + (c.orgId == null ? "" : " AND u.org_id IN (:orgIds)") + " ORDER BY p.id DESC LIMIT " + (DETAIL_LIMIT + 1);
        c.p.addValue("today", LocalDate.now()).addValue("fromDay", c.from).addValue("toDay", c.to);
        Map<String, String> cat = dict("PROJECT_CATEGORY");
        Map<String, String> states = Map.of("DRAFT", "草稿", "ACTIVE", "进行中", "ON_HOLD", "已暂停", "CLOSED", "已结项", "CANCELLED", "已取消");
        List<Map<String, Object>> rows = new ArrayList<>();
        jdbc.query(sql, c.p, rs -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", String.valueOf(rs.getLong("id")));
            r.put("projectNo", rs.getString("project_no"));
            r.put("name", rs.getString("name"));
            r.put("category", label(cat, rs.getString("category")));
            r.put("state", label(states, rs.getString("state_code")));
            r.put("manager", rs.getString("manager"));
            r.put("org", rs.getString("org"));
            r.put("planStart", rs.getString("plan_start"));
            r.put("planEnd", rs.getString("plan_end"));
            r.put("actualEnd", rs.getString("actual_end"));
            r.put("progress", rs.getBigDecimal("progress") == null ? null : rs.getBigDecimal("progress").setScale(1, RoundingMode.HALF_UP));
            r.put("tasks", rs.getInt("tasks"));
            r.put("done", rs.getInt("done"));
            r.put("overdue", rs.getInt("overdue"));
            r.put("deliverables", rs.getInt("approved_n") + " / " + rs.getInt("required_n"));
            r.put("planHours", hours(rs.getBigDecimal("plan_hours")));
            r.put("hours", hours(rs.getBigDecimal("hours")));
            rows.add(r);
        });
        boolean truncated = rows.size() > DETAIL_LIMIT;
        if (truncated) {
            rows.remove(rows.size() - 1);
        }
        Map<String, Object> totals = sumRow(rows, "projectNo", "合计 " + rows.size() + " 个", List.of("tasks", "done", "overdue"));
        for (String k : List.of("planHours", "hours")) {
            totals.put(k, rows.stream().map(r -> (BigDecimal) r.get(k)).reduce(BigDecimal.ZERO, BigDecimal::add));
        }
        List<Column> cols = List.of(
                new Column("projectNo", "项目编号", "text"),
                new Column("name", "名称", "text"),
                new Column("category", "类别", "text"),
                new Column("state", "状态", "text"),
                new Column("manager", "项目经理", "text"),
                new Column("org", "经理所属组织", "text"),
                new Column("planStart", "计划开始", "date"),
                new Column("planEnd", "计划结束", "date"),
                new Column("actualEnd", "实际结束", "date"),
                new Column("progress", "进度", "percent"),
                new Column("tasks", "任务", "number"),
                new Column("done", "已完成", "number"),
                new Column("overdue", "逾期", "number"),
                new Column("deliverables", "必交输出物（通过/应交）", "text"),
                new Column("planHours", "计划工时", "number"),
                new Column("hours", "已批工时", "number"));
        return new ReportVO("PROJECT", "项目报表", c.describe() + "期间内进行过的项目；任务数、进度和工时是当前值，与期间无关。"
                + "进度按计划工时加权，已取消的任务不算；工时只算审批通过的；组织按项目经理所属组织（含下级）。", cols, rows, totals, truncated);
    }

    private static BigDecimal hours(BigDecimal h) {
        return h == null ? BigDecimal.ZERO : h.setScale(1, RoundingMode.HALF_UP);
    }

    // ===================================================================== 导出

    @Override
    public byte[] export(String kind, Query q) {
        ReportVO r = report(kind, q);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet(r.title());
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            CellStyle pctStyle = wb.createCellStyle();
            pctStyle.setDataFormat(wb.createDataFormat().getFormat("0.0\"%\""));
            CellStyle boldRow = wb.createCellStyle();
            boldRow.setFont(bold);

            int rn = 0;
            // 第一行写口径：Excel 被转发出去以后，口径是唯一能跟着数字走的说明
            sh.createRow(rn++).createCell(0).setCellValue(r.title() + " · " + r.scopeNote());
            if (r.truncated()) {
                sh.createRow(rn++).createCell(0).setCellValue("★ 明细超过 " + DETAIL_LIMIT + " 行已截断，请缩小期间或组织范围");
            }
            Row h = sh.createRow(rn++);
            for (int i = 0; i < r.columns().size(); i++) {
                Cell cell = h.createCell(i);
                cell.setCellValue(r.columns().get(i).title());
                cell.setCellStyle(head);
            }
            for (Map<String, Object> row : r.rows()) {
                write(sh.createRow(rn++), r.columns(), row, pctStyle, null);
            }
            if (r.totals() != null && !r.totals().isEmpty()) {
                write(sh.createRow(rn), r.columns(), r.totals(), pctStyle, boldRow);
            }
            for (int i = 0; i < r.columns().size(); i++) {
                sh.setColumnWidth(i, "name".equals(r.columns().get(i).key()) ? 40 * 256 : 14 * 256);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "报表导出失败：" + e.getMessage(), e);
        }
    }

    /** Writes one row; numbers stay numeric so that Excel can calculate with them. */
    private static void write(Row x, List<Column> cols, Map<String, Object> row, CellStyle pct, CellStyle style) {
        for (int i = 0; i < cols.size(); i++) {
            Column col = cols.get(i);
            Object v = row.get(col.key());
            Cell cell = x.createCell(i);
            if (v instanceof Number n && !"text".equals(col.type())) {
                cell.setCellValue(n.doubleValue());
                if ("percent".equals(col.type())) {
                    cell.setCellStyle(pct);
                }
            } else if (v != null) {
                cell.setCellValue(String.valueOf(v));
            }
            if (style != null && !"percent".equals(col.type())) {
                cell.setCellStyle(style);
            }
        }
    }

    // ===================================================================== 看板

    @Override
    public DashboardVO dashboard(Query q) {
        Ctx c = ctx(q);
        Map<String, Object> s = jdbc.queryForMap("""
                SELECT
                  (SELECT COUNT(*) FROM part p JOIN part_revision pr ON pr.part_id = p.id AND pr.latest = 1 AND pr.deleted_at = 0
                    WHERE p.tenant_id = :t AND p.deleted_at = 0 %1$s) partTotal,
                  (SELECT COUNT(*) FROM part p JOIN part_revision pr ON pr.part_id = p.id AND pr.latest = 1 AND pr.deleted_at = 0
                    WHERE p.tenant_id = :t AND p.deleted_at = 0 AND pr.state_code = 'RELEASED' %1$s) partReleased,
                  (SELECT COUNT(*) FROM part p WHERE p.tenant_id = :t AND p.deleted_at = 0
                     AND p.created_at >= :fromTs AND p.created_at < :toTs %1$s) partNew,
                  (SELECT COUNT(*) FROM bom_structure s WHERE s.tenant_id = :t AND s.deleted_at = 0 %2$s) bomTotal,
                  (SELECT COUNT(*) FROM bom_structure s WHERE s.tenant_id = :t AND s.deleted_at = 0
                     AND s.state_code = 'RELEASED' %2$s) bomReleased,
                  (SELECT COUNT(*) FROM doc d JOIN doc_revision dr ON dr.doc_id = d.id AND dr.latest = 1 AND dr.deleted_at = 0
                    WHERE d.tenant_id = :t AND d.deleted_at = 0 %3$s) docTotal,
                  (SELECT COUNT(*) FROM doc d JOIN doc_revision dr ON dr.doc_id = d.id AND dr.latest = 1 AND dr.deleted_at = 0
                    WHERE d.tenant_id = :t AND d.deleted_at = 0 AND dr.state_code = 'RELEASED' %3$s) docReleased,
                  (SELECT COUNT(*) FROM change_item c WHERE c.tenant_id = :t AND c.deleted_at = 0 AND %4$s %5$s) backlog,
                  (SELECT COUNT(*) FROM change_item c WHERE c.tenant_id = :t AND c.deleted_at = 0 AND %4$s
                     AND c.created_at < :overdueTs %5$s) backlogOld,
                  (SELECT COUNT(*) FROM change_item c WHERE c.tenant_id = :t AND c.deleted_at = 0 AND c.change_type = 'ECO'
                     AND c.closed_at >= :fromTs AND c.closed_at < :toTs %5$s) ecoClosed,
                  (SELECT ROUND(AVG(TIMESTAMPDIFF(MINUTE, c.created_at, c.closed_at)) / 1440, 1) FROM change_item c
                    WHERE c.tenant_id = :t AND c.deleted_at = 0 AND c.change_type = 'ECO'
                      AND c.closed_at >= :fromTs AND c.closed_at < :toTs %5$s) ecoCycle,
                  (SELECT COUNT(*) FROM doc_distribution x WHERE x.tenant_id = :t AND x.deleted_at = 0
                     AND x.state NOT IN ('DRAFT', 'CLOSED', 'CANCELLED') %6$s) distOpen
                """.formatted(c.creatorIn("p"), c.creatorIn("s"), c.creatorIn("d"), BACKLOG, c.changeOrgIn("c"),
                c.creatorIn("x")), c.p);

        int partTotal = n(s, "partTotal"), bomTotal = n(s, "bomTotal"), docTotal = n(s, "docTotal");
        List<Kpi> kpis = List.of(
                new Kpi("partTotal", "物料总数", partTotal, "个",
                        "已发布 " + n(s, "partReleased") + "（" + pctText(n(s, "partReleased"), partTotal) + "）",
                        "未删除的物料，状态取最新版本", "PART"),
                new Kpi("partNew", "本期新建物料", n(s, "partNew"), "个", null, "按物料创建时间落在期间内", "PART"),
                new Kpi("bomRate", "BOM 发布率", pct(n(s, "bomReleased"), bomTotal), "%",
                        n(s, "bomReleased") + " / " + bomTotal, "已发布结构 / 全部结构（父件版本 × 视图）", "BOM"),
                new Kpi("docRate", "文档发布率", pct(n(s, "docReleased"), docTotal), "%",
                        n(s, "docReleased") + " / " + docTotal, "最新版本已发布的文档 / 全部文档", "DOC"),
                new Kpi("backlog", "变更积压", n(s, "backlog"), "单",
                        "其中超 30 天 " + n(s, "backlogOld") + " 单",
                        "已提交未结束的变更：ECR 待评审 / 已批准未转 ECO，ECO 未关闭（不含草稿）", "CHANGE:BACKLOG"),
                new Kpi("ecoClosed", "本期关闭 ECO", n(s, "ecoClosed"), "单",
                        s.get("ecoCycle") == null ? "无已关闭单" : "平均周期 " + s.get("ecoCycle") + " 天",
                        "关闭时间落在期间内；周期 = 创建到关闭", "CHANGE:ECO_CLOSED"),
                new Kpi("distOpen", "发放未结案", n(s, "distOpen"), "单", null,
                        "已发放、尚未全部签收结案的受控发放单", null));

        return new DashboardVO(c.from.format(D), c.to.format(D), c.orgId == null ? null : String.valueOf(c.orgId),
                c.orgName, kpis, trend(c), dists(c), byOrg(c));
    }

    /**
     * 变更积压：已提交未结束。DRAFT 不算（还没交出来）；终态取字典 CHANGE_STATE 的 terminal 标记；
     * ECR 已批准且已转出 ECO 的，工作已经在 ECO 上了，不重复算。
     */
    static final String BACKLOG = """
            c.state_code <> 'DRAFT'
            AND c.state_code NOT IN (SELECT dict_code FROM md_dict WHERE tenant_id = :t AND dict_type = 'CHANGE_STATE'
                                      AND deleted_at = 0 AND JSON_EXTRACT(ext_json, '$.terminal') = TRUE)
            AND NOT (c.change_type = 'ECR' AND c.state_code = 'APPROVED'
                     AND EXISTS (SELECT 1 FROM change_order_request r WHERE r.ecr_id = c.id))""";

    /** New objects over time: daily buckets for short periods, monthly otherwise. */
    private Trend trend(Ctx c) {
        boolean byDay = ChronoUnit.DAYS.between(c.from, c.to) < DAY_BUCKET_MAX;
        String fmt = byDay ? "%Y-%m-%d" : "%Y-%m";
        List<String> labels = new ArrayList<>();
        for (LocalDate d = c.from; !d.isAfter(c.to); d = byDay ? d.plusDays(1) : d.plusMonths(1).withDayOfMonth(1)) {
            labels.add(byDay ? d.format(D) : d.format(DateTimeFormatter.ofPattern("yyyy-MM")));
        }
        List<Series> series = new ArrayList<>();
        series.add(series("partNew", "新建物料", labels, """
                SELECT DATE_FORMAT(p.created_at, '%s') b, COUNT(*) n FROM part p
                 WHERE p.tenant_id = :t AND p.deleted_at = 0 AND p.created_at >= :fromTs AND p.created_at < :toTs %s GROUP BY b
                """.formatted(fmt, c.creatorIn("p")), c));
        series.add(series("partReleased", "发布物料版本", labels, """
                SELECT DATE_FORMAT(pr.released_at, '%s') b, COUNT(*) n FROM part_revision pr JOIN part p ON p.id = pr.part_id
                 WHERE pr.tenant_id = :t AND pr.deleted_at = 0 AND p.deleted_at = 0
                   AND pr.released_at >= :fromTs AND pr.released_at < :toTs %s GROUP BY b
                """.formatted(fmt, c.creatorIn("p")), c));
        series.add(series("ecrNew", "新提 ECR", labels, """
                SELECT DATE_FORMAT(c.created_at, '%s') b, COUNT(*) n FROM change_item c
                 WHERE c.tenant_id = :t AND c.deleted_at = 0 AND c.change_type = 'ECR'
                   AND c.created_at >= :fromTs AND c.created_at < :toTs %s GROUP BY b
                """.formatted(fmt, c.changeOrgIn("c")), c));
        series.add(series("ecoClosed", "关闭 ECO", labels, """
                SELECT DATE_FORMAT(c.closed_at, '%s') b, COUNT(*) n FROM change_item c
                 WHERE c.tenant_id = :t AND c.deleted_at = 0 AND c.change_type = 'ECO'
                   AND c.closed_at >= :fromTs AND c.closed_at < :toTs %s GROUP BY b
                """.formatted(fmt, c.changeOrgIn("c")), c));
        return new Trend(byDay ? "DAY" : "MONTH", labels, series);
    }

    private Series series(String key, String name, List<String> labels, String sql, Ctx c) {
        Map<String, Integer> m = new HashMap<>();
        jdbc.query(sql, c.p, rs -> {
            m.put(rs.getString("b"), rs.getInt("n"));
        });
        return new Series(key, name, labels.stream().map(l -> m.getOrDefault(l, 0)).toList());
    }

    /** Distributions shown as charts on the dashboard. */
    private List<Dist> dists(Ctx c) {
        Map<String, String> partSt = new HashMap<>(Map.of("INWORK", "工作中", "UNDER_REVIEW", "审阅中",
                "RELEASED", "已发布", "OBSOLETE", "已废弃", "ARCHIVED", "已归档"));
        List<Dist> out = new ArrayList<>();
        out.add(dist("partState", "物料状态（最新版本）", """
                SELECT pr.state_code code, COUNT(*) n FROM part p
                  JOIN part_revision pr ON pr.part_id = p.id AND pr.latest = 1 AND pr.deleted_at = 0
                 WHERE p.tenant_id = :t AND p.deleted_at = 0 %s GROUP BY pr.state_code
                """.formatted(c.creatorIn("p")), partSt, c));
        out.add(dist("partCategory", "物料类别", """
                SELECT IFNULL(p.part_category, '') code, COUNT(*) n FROM part p
                 WHERE p.tenant_id = :t AND p.deleted_at = 0 %s GROUP BY p.part_category
                """.formatted(c.creatorIn("p")), dict("PART_CATEGORY"), c));
        out.add(dist("backlogState", "积压变更按状态", """
                SELECT CONCAT(c.change_type, ' ', c.state_code) code, COUNT(*) n FROM change_item c
                 WHERE c.tenant_id = :t AND c.deleted_at = 0 AND %s %s GROUP BY c.change_type, c.state_code
                """.formatted(BACKLOG, c.changeOrgIn("c")), changeStateLabels(), c));
        out.add(dist("backlogCategory", "积压变更按类别", """
                SELECT IFNULL(c.category, '') code, COUNT(*) n FROM change_item c
                 WHERE c.tenant_id = :t AND c.deleted_at = 0 AND %s %s GROUP BY c.category
                """.formatted(BACKLOG, c.changeOrgIn("c")), dict("CHANGE_CATEGORY"), c));
        return out;
    }

    private Map<String, String> changeStateLabels() {
        Map<String, String> st = dict("CHANGE_STATE");
        Map<String, String> m = new HashMap<>();
        for (String t : List.of("ECR", "ECO")) {
            st.forEach((k, v) -> m.put(t + " " + k, t + " " + v));
        }
        return m;
    }

    private Dist dist(String key, String title, String sql, Map<String, String> labels, Ctx c) {
        List<Slice> slices = new ArrayList<>();
        jdbc.query(sql, c.p, rs -> {
            String code = rs.getString("code");
            slices.add(new Slice(code, code.isEmpty() ? "未填" : labels.getOrDefault(code, code), rs.getLong("n")));
        });
        slices.sort((a, b) -> Long.compare(b.count(), a.count()));
        return new Dist(key, title, slices);
    }

    /**
     * 按组织下钻。先按"直属组织"计数，再在 Java 里沿 org_path 往上卷 ——
     * 每个组织的数 = 自己 + 全部下级，和筛选口径（含下级）一致。
     * 有筛选组织时只列它和它的下级。
     */
    private List<OrgRow> byOrg(Ctx c) {
        record Org(long id, String name, String path) {
        }
        List<Org> orgs = new ArrayList<>();
        jdbc.query("""
                SELECT id, name, org_path FROM sys_org WHERE tenant_id = :t AND deleted_at = 0 AND enabled = 1
                 ORDER BY org_path
                """, c.p, rs -> {
            orgs.add(new Org(rs.getLong("id"), rs.getString("name"), rs.getString("org_path")));
        });
        Map<Long, long[]> direct = new HashMap<>();
        countByOrg(direct, 0, """
                SELECT u.org_id o, COUNT(*) n FROM part p JOIN sys_user u ON u.id = p.created_by
                 WHERE p.tenant_id = :t AND p.deleted_at = 0 AND p.created_at >= :fromTs AND p.created_at < :toTs
                 GROUP BY u.org_id""", c);
        countByOrg(direct, 1, """
                SELECT u.org_id o, COUNT(*) n FROM doc d JOIN sys_user u ON u.id = d.created_by
                 WHERE d.tenant_id = :t AND d.deleted_at = 0 AND d.created_at >= :fromTs AND d.created_at < :toTs
                 GROUP BY u.org_id""", c);
        String changeOrg = """
                SELECT COALESCE(c.owner_org_id, u.org_id) o, COUNT(*) n FROM change_item c
                  LEFT JOIN sys_user u ON u.id = COALESCE(c.author_id, c.created_by)
                 WHERE c.tenant_id = :t AND c.deleted_at = 0 AND %s GROUP BY o""";
        countByOrg(direct, 2, changeOrg.formatted(BACKLOG), c);
        countByOrg(direct, 3, changeOrg.formatted("c.closed_at >= :fromTs AND c.closed_at < :toTs"), c);

        Map<Long, String> pathOf = new HashMap<>();
        orgs.forEach(o -> pathOf.put(o.id(), o.path()));
        String scope = c.orgId == null ? null : pathOf.get(c.orgId);
        int baseDepth = scope == null ? 0 : depth(scope);
        List<OrgRow> rows = new ArrayList<>();
        for (Org o : orgs) {
            if (scope != null && !o.path().startsWith(scope)) {
                continue;
            }
            long[] sum = new long[4];
            direct.forEach((oid, v) -> {
                String p = pathOf.get(oid);
                if (p != null && p.startsWith(o.path())) {
                    for (int i = 0; i < 4; i++) {
                        sum[i] += v[i];
                    }
                }
            });
            rows.add(new OrgRow(String.valueOf(o.id()), o.name(), depth(o.path()) - baseDepth,
                    sum[0], sum[1], sum[2], sum[3]));
        }
        return rows;
    }

    @Override
    public List<Map<String, Object>> orgOptions() {
        List<Map<String, Object>> out = new ArrayList<>();
        jdbc.query("""
                SELECT id, name, org_path FROM sys_org WHERE tenant_id = :t AND deleted_at = 0 AND enabled = 1
                 ORDER BY org_path
                """, new MapSqlParameterSource("t", TenantContext.get()), rs -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", String.valueOf(rs.getLong("id")));
            m.put("name", rs.getString("name"));
            m.put("depth", depth(rs.getString("org_path")));
            out.add(m);
        });
        return out;
    }

    private void countByOrg(Map<Long, long[]> into, int slot, String sql, Ctx c) {
        jdbc.query(sql, c.p, rs -> {
            long o = rs.getLong("o");
            if (!rs.wasNull()) {
                into.computeIfAbsent(o, k -> new long[4])[slot] += rs.getLong("n");
            }
        });
    }

    private static int depth(String path) {
        return (int) path.chars().filter(ch -> ch == '/').count() - 2;
    }

    // ===================================================================== 公共

    /** 一次请求的上下文：期间、组织子树、SQL 参数 */
    private final class Ctx {
        final LocalDate from;
        final LocalDate to;
        final Long orgId;
        final String orgName;
        final String view;
        final MapSqlParameterSource p = new MapSqlParameterSource();

        Ctx(LocalDate from, LocalDate to, Long orgId, String orgName, List<Long> orgIds, String view) {
            this.view = view;
            this.from = from;
            this.to = to;
            this.orgId = orgId;
            this.orgName = orgName;
            p.addValue("t", TenantContext.get());
            // 用 LocalDateTime 而不是 Timestamp：后者会按"JVM 时区 → serverTimezone"换算，
            // 服务器不在东八区时整个期间会偏移几小时，今天建的件被算进昨天
            p.addValue("fromTs", from.atStartOfDay());
            // 含当天：上界取次日零点、用 <
            p.addValue("toTs", to.plusDays(1).atStartOfDay());
            p.addValue("overdueTs", LocalDateTime.now().minusDays(30));
            p.addValue("orgIds", orgIds);
        }

        /** 按创建人所属组织（含下级）过滤；不筛组织时为空串 */
        String creatorIn(String alias) {
            return orgId == null ? "" : " AND " + alias + ".created_by IN (SELECT id FROM sys_user WHERE org_id IN (:orgIds))";
        }

        /** 变更：归口组织优先，没填才按发起人组织 */
        String changeOrgIn(String a) {
            return orgId == null ? "" : " AND (" + a + ".owner_org_id IN (:orgIds) OR (" + a + ".owner_org_id IS NULL AND COALESCE("
                    + a + ".author_id, " + a + ".created_by) IN (SELECT id FROM sys_user WHERE org_id IN (:orgIds))))";
        }

        String describe() {
            return describe(false);
        }

        /** snapshot=true：这张表与期间无关，不写期间，免得读者以为筛了 */
        String describe(boolean snapshot) {
            return (snapshot ? "当前快照" : "期间 " + from.format(D) + " ~ " + to.format(D) + "（含两端）")
                    + (orgName == null ? "；全部组织。" : "；组织：" + orgName + "（含下级）。");
        }
    }

    /**
     * Resolves period and organisation. The default is the last 30 days, and lower-level
     * organisations are included.
     */
    private Ctx ctx(Query q) {
        LocalDate to = q == null || q.to() == null ? LocalDate.now() : q.to();
        LocalDate from = q == null || q.from() == null ? to.minusDays(29) : q.from();
        if (from.isAfter(to)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "开始日期不能晚于结束日期");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_DAYS) {
            throw new BizException(ErrorCode.PARAM_INVALID, "期间不能超过 3 年");
        }
        Long orgId = q == null ? null : q.orgId();
        String orgName = null;
        List<Long> ids = List.of(-1L);
        if (orgId != null) {
            MapSqlParameterSource p = new MapSqlParameterSource("t", TenantContext.get()).addValue("id", orgId);
            List<Map<String, Object>> o = jdbc.queryForList(
                    "SELECT name, org_path FROM sys_org WHERE tenant_id = :t AND id = :id AND deleted_at = 0", p);
            if (o.isEmpty()) {
                throw new BizException(ErrorCode.NOT_FOUND, "组织不存在：" + orgId);
            }
            orgName = (String) o.get(0).get("name");
            p.addValue("path", o.get(0).get("org_path") + "%");
            ids = jdbc.queryForList("SELECT id FROM sys_org WHERE tenant_id = :t AND deleted_at = 0 AND org_path LIKE :path",
                    p, Long.class);
        }
        String view = q == null || q.view() == null || q.view().isBlank() ? "CREATED" : q.view().trim().toUpperCase();
        if (!VIEWS.contains(view)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "未知视图：" + q.view() + "（可选 CREATED / BACKLOG / ECO_CLOSED）");
        }
        return new Ctx(from, to, orgId, orgName, ids, view);
    }

    private Map<String, String> dict(String type) {
        Map<String, String> m = new HashMap<>();
        jdbc.query("SELECT dict_code, dict_label FROM md_dict WHERE tenant_id = :t AND dict_type = :type AND deleted_at = 0",
                new MapSqlParameterSource("t", TenantContext.get()).addValue("type", type),
                rs -> {
                    m.put(rs.getString(1), rs.getString(2));
                });
        return m;
    }

    private static String label(Map<String, String> m, String code) {
        return code == null ? null : m.getOrDefault(code, code);
    }

    private static Map<String, Object> sumRow(List<Map<String, Object>> rows, String labelKey, String label,
                                              List<String> keys) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put(labelKey, label);
        for (String k : keys) {
            t.put(k, rows.stream().mapToInt(r -> (Integer) r.get(k)).sum());
        }
        return t;
    }

    /** 百分比保留 1 位；分母为 0 返回 null（不适用），不能返回 0 —— 0% 是"全没发布"，意思完全不同 */
    static BigDecimal pct(long a, long b) {
        return b == 0 ? null : BigDecimal.valueOf(a * 100.0 / b).setScale(1, RoundingMode.HALF_UP);
    }

    private static String pctText(long a, long b) {
        BigDecimal p = pct(a, b);
        return p == null ? "—" : p + "%";
    }

    /** 计数一律 int：装箱 Long 会被全局 JacksonConfig 序列化成字符串（防雪花 ID 丢精度，坑 1/11） */
    private static int n(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? 0 : ((Number) v).intValue();
    }

    private static String day(LocalDateTime ts) {
        return ts == null ? null : ts.toLocalDate().format(D);
    }

    private static BigDecimal days(LocalDateTime a, LocalDateTime b) {
        long min = ChronoUnit.MINUTES.between(a, b);
        return BigDecimal.valueOf(min / 1440.0).setScale(1, RoundingMode.HALF_UP);
    }
}
