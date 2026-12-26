package com.aiplm.plm.core.ai.importmap;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.draft.DraftService;
import com.aiplm.plm.core.imports.ExcelReader;
import com.aiplm.plm.core.imports.ImportTemplate;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.BomImportService;
import com.aiplm.plm.core.service.CapabilityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 导入模板起草（docs/21 §3.4「导入模板与规则：AI 根据样例文件起草导入模板与规则，管理员确认」）。L2。
 *
 * <p>分工：
 * <ul>
 *   <li><b>代码</b>：找样例文件的表头行（前 10 行里第一行"至少 3 个非空、且多数不是纯数字"的）；
 *       字段全集、校验规则、字典绑定、主键字段全部取自<b>同业务类型的基础模板</b> ——
 *       规则是业务约定，不该让模型从一份样例里"归纳"出来；</li>
 *   <li><b>AI</b>：只判断「样例的每一列对应哪个字段」（复用导入列映射的同一套判断，{@link AiImportMapService#mapColumns}）。</li>
 * </ul>
 * 基础模板的必填字段在样例里找不到对应列时<b>不出草稿</b>：那样建出来的模板一导入就全报"不能为空"，
 * 不如直接告诉管理员"样例缺哪几列"。
 */
@Service
public class AiImportTemplateService {

    public static final String CAP = "AI_IMPORT_TEMPLATE";
    public static final String PV = "ai-import-template@1";
    private static final int HEADER_SCAN_ROWS = 10;

    private final CapabilityService capabilityService;
    private final AclService aclService;
    private final BomImportService importService;
    private final AiImportMapService mapService;
    private final DraftService draftService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public AiImportTemplateService(CapabilityService capabilityService, AclService aclService,
                                   BomImportService importService, AiImportMapService mapService,
                                   DraftService draftService, AuditService auditService, ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.aclService = aclService;
        this.importService = importService;
        this.mapService = mapService;
        this.draftService = draftService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    public record Result(String sessionId, boolean degraded, String degradeReason, int headerRow,
                         List<AiImportMapService.ColumnMap> columns, List<String> missingRequired,
                         List<String> blocked, DraftService.DraftVO draft, String modelRef, String promptVersion) {
    }

    /**
     * Derives a new import template from an existing one and a sample file. Only the column mapping
     * is new; fields and rules stay those of the base template.
     */
    public Result draft(String baseTplCode, byte[] xlsx, String fileName, Integer headerRowHint, String newName) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        if (!StringUtils.hasText(baseTplCode)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "请选一个同业务类型的基础模板（字段全集与规则从它来）");
        }
        ImportTemplate base = importService.templateOf(baseTplCode);
        int headerRow = headerRowHint != null && headerRowHint > 0 ? headerRowHint : detectHeaderRow(xlsx, base.sheetIndex);
        ImportTemplate tpl = base.withRows(headerRow, headerRow + 1);
        String sessionId = UUID.randomUUID().toString();
        AiImportMapService.MapCore core = mapService.mapColumns(tpl, xlsx, sessionId, PV);
        AiConversationRunner.Outcome o = core.outcome();

        // 必填字段是否都有列
        List<String> mappedFields = new ArrayList<>();
        core.columns().forEach(c -> {
            if (c.used() && c.field() != null && c.header() != null) {
                mappedFields.add(c.field());
            }
        });
        List<String> missing = new ArrayList<>();
        for (ImportTemplate.Column c : base.columns) {
            if (c.required() && !mappedFields.contains(c.field())) {
                missing.add(c.field() + "（" + c.label() + "）");
            }
        }
        boolean degraded = o.degradeReason() != null;
        if (!missing.isEmpty()) {
            return new Result(sessionId, degraded, "样例文件里找不到基础模板的必填字段：" + String.join("、", missing)
                    + "。补齐这些列（或换一个基础模板）后再起草", headerRow, core.columns(), missing, core.blocked(), null,
                    o.modelRef(), PV);
        }
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("baseTplCode", baseTplCode);
        payload.put("newTplCode", baseTplCode + "_AI" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyMMddHHmmss")));
        payload.put("name", StringUtils.hasText(newName) ? newName.trim()
                : "AI 起草：" + (fileName == null ? baseTplCode : fileName.replaceAll("\\.xlsx?$", "")));
        payload.put("headerRow", headerRow);
        payload.put("dataStartRow", headerRow + 1);
        payload.put("fileName", fileName == null ? "" : fileName);
        int maxCol = 0;
        for (AiImportMapService.ColumnMap c : core.columns()) {
            if (c.header() != null) {
                maxCol = Math.max(maxCol, ExcelReader.colLetterToIndex(c.col()));
            }
        }
        // 样例最后一个有表头的列：被引用但样例里没有的字段放在它之后的空列
        payload.put("sampleMaxCol", maxCol);
        ArrayNode cols = payload.putArray("columns");
        for (AiImportMapService.ColumnMap c : core.columns()) {
            if (c.used() && c.field() != null && c.header() != null) {
                ObjectNode n = cols.addObject();
                n.put("col", c.col());
                n.put("field", c.field());
                n.put("header", c.header());
                n.put("source", c.source());
            }
        }
        DraftService.DraftVO vo = draftService.draft(ImportTemplateDraftAction.OP_CODE, payload,
                new DraftService.DraftContext(sessionId, o.modelRef(), PV, null));
        return new Result(sessionId, degraded, degraded ? o.degradeReason() + "。列映射退回按字段名匹配的结果，确认前请逐列核对" : null,
                headerRow, core.columns(), List.of(), core.blocked(), vo, o.modelRef(), PV);
    }

    /** 前 10 行里第一行"至少 3 个非空、且一半以上不是纯数字"的就是表头；找不到按第 1 行 */
    static int detectHeaderRow(byte[] xlsx, int sheetIndex) {
        for (int r = 1; r <= HEADER_SCAN_ROWS; r++) {
            Map<String, String> row;
            try {
                row = ExcelReader.readHeaderRow(xlsx, sheetIndex, r);
            } catch (RuntimeException e) {
                break;
            }
            long nonEmpty = row.values().stream().filter(v -> v != null && !v.isBlank()).count();
            long textual = row.values().stream().filter(v -> v != null && !v.isBlank() && !v.trim().matches("[-+]?[0-9.]+")).count();
            if (nonEmpty >= 3 && textual * 2 > nonEmpty) {
                return r;
            }
        }
        return 1;
    }
}
