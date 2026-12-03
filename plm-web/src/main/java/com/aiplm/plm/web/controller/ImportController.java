package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.ImportPreviewVO;
import com.aiplm.plm.core.dto.ImportResultVO;
import com.aiplm.plm.core.service.BomImportService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * BOM Excel 两阶段导入（P2 验收 1 / P1.5 验收 6）。
 *
 * <p>两阶段导入：先 preview 拿全量错误报告，
 * 全绿才 commit。库中零残留是结构保证的，不是补偿出来的。
 */
@RestController
@RequestMapping("/api/imports")
public class ImportController {

    private final BomImportService importService;
    private final ObjectMapper objectMapper;

    public ImportController(BomImportService importService, ObjectMapper objectMapper) {
        this.importService = importService;
        this.objectMapper = objectMapper;
    }

    /**
     * 第一阶段：校验。multipart 上传 Excel。
     *
     * @param autoNumber 空编码自动发号（来图制造场景，受 MD_BATCH_IMPORT 能力门控）
     */
    @PostMapping("/preview")
    public R<ImportPreviewVO> preview(@RequestParam(defaultValue = "DESIGN_BOM_STD") String tplCode,
                                      @RequestParam("file") MultipartFile file,
                                      @RequestParam(defaultValue = "false") boolean autoNumber,
                                      /** 列映射覆盖 {列字母: 字段名}；不给就用模板 columns_json 的默认映射 */
                                      @RequestParam(required = false) String mapping) throws IOException {
        return R.ok(importService.preview(tplCode, file.getBytes(), autoNumber, parseMapping(mapping)));
    }

    /**
     * 解析列映射参数。只接受 {@code {"A":"partNumber"}} 这种扁平字符串映射。
     *
     * <p>解析不了就抛参数错误，不静默忽略 —— 静默忽略的后果是"照模板默认映射导入了，
     * 结果和 AI 给的建议不一样"，用户会以为 AI 猜错了，实际是参数根本没生效。
     */
    private Map<String, String> parseMapping(String mapping) {
        if (mapping == null || mapping.isBlank()) {
            return null;
        }
        try {
            Map<String, String> m = objectMapper.readValue(mapping,
                    objectMapper.getTypeFactory().constructMapType(LinkedHashMap.class, String.class, String.class));
            return m == null || m.isEmpty() ? null : m;
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "mapping 不是合法的 {列字母: 字段名} JSON（如 {\"A\":\"partNumber\"}）：" + e.getMessage());
        }
    }

    /** 第二阶段：提交（只接受 READY 状态的任务；提交前会重新校验） */
    @PostMapping("/{jobNo}/commit")
    public R<ImportResultVO> commit(@PathVariable String jobNo) {
        return R.ok(importService.commit(jobNo));
    }

    /** 事后查一个任务的错误清单 */
    @GetMapping("/{jobNo}")
    public R<ImportPreviewVO> job(@PathVariable String jobNo) {
        return R.ok(importService.job(jobNo));
    }
}
