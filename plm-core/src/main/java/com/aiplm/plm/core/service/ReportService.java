package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.DashboardVO;
import com.aiplm.plm.core.dto.ReportVO;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 企业报表与看板：**只读**，不建表，全部从既有域现算。
 *
 * <p>期间口径：[from, to] 两端都含当天（与生效区间同一口径，见 docs/09 答复记录）。
 * 组织口径：物料 / 文档按创建人所属组织；变更优先取归口组织，没填才按发起人组织。
 * 组织筛选一律含下级组织。
 */
public interface ReportService {

    /** 报表种类：PART / DOC / BOM / CHANGE */
    ReportVO report(String kind, Query q);

    byte[] export(String kind, Query q);

    DashboardVO dashboard(Query q);

    /** 组织筛选项（id / 名称 / 层级）。报表的读者多半不是系统管理员，不能复用 /admin/orgs */
    List<Map<String, Object>> orgOptions();

    /**
     * from / to 为空时默认最近 30 天（含今天）。
     *
     * <p>{@code view} 只对变更报表有效，让看板指标卡下钻到"它数的那批单"：
     * CREATED（默认，期间内创建）/ BACKLOG（当前积压，与期间无关）/ ECO_CLOSED（期间内关闭的 ECO）。
     */
    record Query(LocalDate from, LocalDate to, Long orgId, String view) {
        public Query(LocalDate from, LocalDate to, Long orgId) {
            this(from, to, orgId, null);
        }
    }
}
