package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 企业看板（registry dashboard-enterprise）。
 *
 * <p>每张指标卡都带 {@code basis}（口径）与 {@code drillKind}（点进去看哪张报表）——
 * 看板上的数字要能追到明细，否则只是装饰。
 */
public record DashboardVO(
        String from,
        String to,
        String orgId,
        String orgName,
        List<Kpi> kpis,
        Trend trend,
        List<Dist> dists,
        List<OrgRow> byOrg
) {

    /** value 为 null 表示"分母为 0，不适用"，不是 0；drillKind 形如 CHANGE 或 CHANGE:BACKLOG（报表种类:视图） */
    public record Kpi(String key, String title, Number value, String unit, String sub, String basis, String drillKind) {
    }

    /** bucket：DAY / MONTH；labels 已补齐空档（没数据的日子也占一格，否则趋势会被"压扁"） */
    public record Trend(String bucket, List<String> labels, List<Series> series) {
    }

    public record Series(String key, String name, List<Integer> values) {
    }

    public record Dist(String key, String title, List<Slice> slices) {
    }

    public record Slice(String code, String label, long count) {
    }

    /** 按组织下钻：含下级组织的汇总；depth 用于前端缩进 */
    public record OrgRow(String orgId, String orgName, int depth, long newParts, long newDocs,
                         long openChanges, long closedChanges) {
    }
}
