package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.CreateMigrationBatchCmd;
import com.aiplm.plm.core.dto.MigrationBatchVO;
import com.aiplm.plm.core.service.MigrationService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 历史数据迁移编排（E34 · 工程完备性 #6）。
 *
 * <p><b>它解决的是现有两阶段导入解决不了的三件事</b>：
 * <ol>
 *   <li><b>顺序依赖</b>：一次迁移要按 分类 → 主数据 → BOM → 文档 跑。
 *       单看每次 preview 都对，串起来却会产出成片的假错误
 *       （物料还没建，BOM 每行都报"子件不存在"）。
 *       这里<b>前一阶段不过就停住，后续标 SKIPPED</b>；</li>
 *   <li><b>错误行报告可导出</b>：15 万行的错误不可能只在响应体里看，
 *       客户要拿回表格改数据。</li>
 *   <li><b>映射可保存与复用</b>：改映射重跑是迁移的常态，
 *       不落库就每次都要重填一遍。</li>
 * </ol>
 *
 * <p>解析与校验本身<b>不在这里</b>，全部走 {@code BomImportService}——
 * 这一层只做编排、留痕与出报告。
 */
@RestController
@RequestMapping("/api/migration/batches")
public class MigrationController {

    private final MigrationService migrationService;

    public MigrationController(MigrationService migrationService) {
        this.migrationService = migrationService;
    }

    /** 建批次（含各阶段与列映射）。只登记不执行。 */
    @PostMapping
    public R<MigrationBatchVO> create(@RequestBody CreateMigrationBatchCmd cmd) {
        return R.ok(migrationService.create(cmd));
    }

    /**
     * 触发执行。方法**立即返回**，真正的导入在后台线程池跑；
     * 用 {@code GET /{batchNo}} 轮询进度。
     *
     * @param commitMode true = 校验全绿就真落库；false = 只校验不落库（dry-run）。
     *                   注意这里<b>不覆盖</b>批次建好时定的 mode，只在同一批次尚未定过
     *                   首次执行时生效 —— 避免"建了个 dry-run 批次，却被一次请求改成真导入"。
     */
    @PostMapping("/{batchNo}/run")
    public R<MigrationBatchVO> run(@PathVariable String batchNo,
                                   @RequestParam(defaultValue = "false") boolean commitMode) {
        return R.ok(migrationService.run(batchNo, commitMode));
    }

    /** 列表 */
    @GetMapping
    public R<List<MigrationBatchVO>> list() {
        return R.ok(migrationService.list());
    }

    /** 详情（含各阶段进度与统计） */
    @GetMapping("/{batchNo}")
    public R<MigrationBatchVO> detail(@PathVariable String batchNo) {
        return R.ok(migrationService.detail(batchNo));
    }

    /**
     * 下载这个批次的错误行报告（CSV）。
     *
     * <p>带 UTF-8 BOM，Excel 双击直接打开不乱码。
     * 没有错误时也会给一份只有表头的空报告 —— 空报告与"报告没生成"
     * 必须是两种可区分的状态，否则客户会以为导出坏了。
     */
    @GetMapping("/{batchNo}/report")
    public ResponseEntity<byte[]> report(@PathVariable String batchNo) {
        byte[] csv = migrationService.report(batchNo);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename*=UTF-8''" + batchNo + "-errors.csv")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(csv);
    }
}
