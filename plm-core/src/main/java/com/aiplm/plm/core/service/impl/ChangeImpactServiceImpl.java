package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.AffectedItemVO;
import com.aiplm.plm.core.dto.AffectedSuggestVO;
import com.aiplm.plm.core.dto.ChangeDetailVO;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.ChangeImpactService;
import com.aiplm.plm.core.service.ChangeService;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Impact table of a change and its Excel export. */
@Service
public class ChangeImpactServiceImpl implements ChangeImpactService {

    private static final String T_PART = "PART_REVISION";
    private static final String T_DOC = "DOC_REVISION";
    private static final Map<String, String> STRATEGY = Map.of(
            "REVISE", "升版", "OBSOLETE", "失效", "RENUMBER", "变号", "NO_CHANGE", "不影响");
    private static final Map<String, String> TYPE = Map.of(T_PART, "物料", T_DOC, "文档");

    private final ChangeService changeService;
    private final PartRevisionMapper partRevisionMapper;
    private final PartMapper partMapper;
    private final AclService aclService;

    public ChangeImpactServiceImpl(ChangeService changeService, PartRevisionMapper partRevisionMapper,
                                   PartMapper partMapper, AclService aclService) {
        this.changeService = changeService;
        this.partRevisionMapper = partRevisionMapper;
        this.partMapper = partMapper;
        this.aclService = aclService;
    }

    @Override
    public Analysis analyze(Long changeId, List<Long> seedPartIds) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.READ);
        ChangeDetailVO d = changeService.detail(changeId);

        List<Long> seeds = seedPartIds == null ? List.of()
                : seedPartIds.stream().filter(Objects::nonNull).distinct().toList();
        if (seeds.isEmpty()) {
            List<Long> revIds = d.affected().stream()
                    .filter(a -> T_PART.equals(a.targetType()) && a.targetId() != null)
                    .map(AffectedItemVO::targetId).distinct().toList();
            seeds = revIds.isEmpty() ? List.of() : partRevisionMapper.selectBatchIds(revIds).stream()
                    .map(PartRevision::getPartId).filter(Objects::nonNull).distinct().toList();
        }
        List<AffectedSuggestVO> cands = seeds.isEmpty() ? List.of() : changeService.suggestAffected(changeId, seeds);
        List<String> seedCodes = seeds.isEmpty() ? List.of() : partMapper.selectBatchIds(seeds).stream()
                .map(Part::getPartNumber).toList();

        List<Row> rows = new ArrayList<>();
        for (AffectedItemVO a : d.affected()) {
            rows.add(new Row(GROUP_EVALUATED, a.targetType(), a.targetId(), a.targetCode(), a.targetName(),
                    a.targetRevision(), null, a.impactType(), a.released(), a.locked(),
                    StringUtils.hasText(a.impactReason()) ? a.impactReason() : "人工添加（未写原因）",
                    ChangeImpactService.risks(GROUP_EVALUATED, a.targetType(), null, a.released(), a.locked(), a.impactType())));
        }
        // 同一对象（类型 + 编码）已经在影响项里的，不再算"未评估候选" —— 不论版本：
        // ECO 执行后影响项记的是旧版 A，反查按最新版走到的是本单自己升出来的 B，
        // 不去掉的话本单的产物会被当成"还没人看过的影响面"（2026-10-21 在 ECO000008 上看到）
        java.util.Set<String> evaluatedKeys = d.affected().stream()
                .map(a -> a.targetType() + "|" + a.targetCode()).collect(Collectors.toSet());
        for (AffectedSuggestVO c : cands) {
            if (evaluatedKeys.contains(c.targetType() + "|" + c.targetCode())) {
                continue;
            }
            rows.add(new Row(GROUP_CANDIDATE, c.targetType(), c.targetId(), c.targetCode(), c.targetName(),
                    c.targetRevision(), c.depth(), null, c.released(), null, c.reason(),
                    ChangeImpactService.risks(GROUP_CANDIDATE, c.targetType(), c.depth(), c.released(), null, null)));
        }
        Map<String, Integer> riskCounts = new LinkedHashMap<>();
        rows.forEach(r -> r.risks().forEach(k -> riskCounts.merge(k.kind(), 1, Integer::sum)));
        int evaluated = d.affected().size();
        int candidates = rows.size() - d.affected().size();
        return new Analysis(String.valueOf(d.header().id()), d.header().changeNo(), d.header().name(),
                d.header().stateCode(), seedCodes, rows, evaluated, candidates, riskCounts,
                summary(rows, evaluated, candidates, riskCounts));
    }

    /** One-paragraph summary of the impact table. */
    static String summary(List<Row> rows, int evaluated, int candidates, Map<String, Integer> riskCounts) {
        if (rows.isEmpty()) {
            return "本单还没有影响项，也没有可反查的物料（先加入至少一个物料类影响项，或选反查种子件）。";
        }
        StringBuilder sb = new StringBuilder("共 ").append(rows.size()).append(" 项：已评估 ").append(evaluated)
                .append("，反查出来还没评估的候选 ").append(candidates).append("。");
        if (candidates > 0) {
            sb.append("候选项需逐一决定纳入或排除，不能留空。");
        }
        int rel = riskCounts.getOrDefault("RELEASED_PARENT", 0) + riskCounts.getOrDefault("RELEASED_DOC", 0);
        if (rel > 0) {
            sb.append("其中 ").append(rel).append(" 项上级或文档已发布，若一起改须升版。");
        }
        if (riskCounts.getOrDefault("UNRELEASED", 0) > 0) {
            sb.append(riskCounts.get("UNRELEASED")).append(" 项尚未发布。");
        }
        return sb.toString();
    }

    @Override
    public byte[] export(Long changeId, List<Long> seedPartIds) {
        Analysis a = analyze(changeId, seedPartIds);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            String scope = a.changeNo() + " " + a.changeName() + " · 影响分析（" + a.summary() + "）反查种子："
                    + (a.seedCodes().isEmpty() ? "无" : String.join("、", a.seedCodes()));
            // 两个 sheet 而不是一张表加一列"分组"：转出去的 Excel 常被筛选、删列，分组列一丢，
            // "人勾过"和"没看过"就混成一张了（见 ImpactAnalysisVO 的说明）
            sheet(wb, head, "已评估", scope, a.rows().stream().filter(r -> GROUP_EVALUATED.equals(r.group())).toList(), true);
            sheet(wb, head, "未评估候选", scope + "。★ 本页是反查算出、尚未评估的对象，不代表确认不受影响",
                    a.rows().stream().filter(r -> GROUP_CANDIDATE.equals(r.group())).toList(), false);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "影响分析导出失败：" + e.getMessage(), e);
        }
    }

    /** Writes one sheet of the export: scope line, header, then rows. */
    private static void sheet(XSSFWorkbook wb, CellStyle head, String name, String scope, List<Row> rows, boolean evaluated) {
        Sheet sh = wb.createSheet(name);
        sh.createRow(0).createCell(0).setCellValue(scope);
        List<String> cols = new ArrayList<>(List.of("类型", "编码", "名称", "版本"));
        cols.add(evaluated ? "处置" : "反查层数");
        cols.addAll(List.of("是否已发布", "反查路径 / 原因", "风险"));
        org.apache.poi.ss.usermodel.Row h = sh.createRow(1);
        for (int i = 0; i < cols.size(); i++) {
            var c = h.createCell(i);
            c.setCellValue(cols.get(i));
            c.setCellStyle(head);
        }
        int rn = 2;
        // 注意：本类里裸写的 Row 是继承来的 ChangeImpactService.Row，POI 的行要写全名
        for (Row r : rows) {
            org.apache.poi.ss.usermodel.Row x = sh.createRow(rn++);
            x.createCell(0).setCellValue(TYPE.getOrDefault(r.targetType(), r.targetType()));
            x.createCell(1).setCellValue(nz(r.targetCode()));
            x.createCell(2).setCellValue(nz(r.targetName()));
            x.createCell(3).setCellValue(nz(r.targetRevision()));
            if (evaluated) {
                x.createCell(4).setCellValue(STRATEGY.getOrDefault(r.impactType(), nz(r.impactType())));
            } else if (r.depth() != null) {
                x.createCell(4).setCellValue(r.depth());
            }
            x.createCell(5).setCellValue(r.released() == null ? "" : (r.released() ? "已发布" : "未发布"));
            x.createCell(6).setCellValue(nz(r.path()));
            x.createCell(7).setCellValue(r.risks().stream().map(Risk::message).collect(Collectors.joining("；")));
        }
        int[] widths = {8, 18, 28, 8, 10, 10, 50, 60};
        for (int i = 0; i < widths.length; i++) {
            sh.setColumnWidth(i, widths[i] * 256);
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
