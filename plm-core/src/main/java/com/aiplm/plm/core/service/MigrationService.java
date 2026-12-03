package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.CreateMigrationBatchCmd;
import com.aiplm.plm.core.dto.MigrationBatchVO;

import java.util.List;

/**
 * 历史数据迁移编排（E34 · 工程完备性 #6）。
 *
 * <p><b>这一层刻意做薄</b>：解析、校验、落库全部复用 {@link BomImportService}
 * 的两阶段导入。本服务只补它缺的三件事：
 * <ol>
 *   <li><b>跨对象编排</b>：一次迁移按 分类 → 主数据 → BOM → 文档 的顺序跑，
 *       前一阶段校验不过就停住，后续标 SKIPPED；</li>
 *   <li><b>错误行报告可导出</b>：整批错误汇总成一份 CSV 落到 vault，
 *       客户拿回去改数据；</li>
 *   <li><b>映射可保存与复用</b>：映射随阶段落库，改完重跑不用重填。</li>
 * </ol>
 *
 * <p>★ 为什么"不做部分导入"：
 *   库里一半老数据、一半新数据，边界说不清，
 *   回滚时连"该删哪些"都答不上来。整批成功或整批停住，是唯一能交代清楚的语义。
 */
public interface MigrationService {

    /** 建批次（含各阶段与映射），返回 PENDING 状态的批次 */
    MigrationBatchVO create(CreateMigrationBatchCmd cmd);

    /**
     * 触发执行：按 mode 决定是 dry-run 还是真落库；方法立即返回，执行在后台。
     *
     * @param commitMode <b>仅在批次仍是 PENDING 时生效</b>，用于首次执行时定 mode。
     *                   已经跑过的批次不会被一次请求从 dry-run 改成真导入 ——
     *                   否则"我建的是演练批次"这句话就不作数了。
     */
    MigrationBatchVO run(String batchNo, boolean commitMode);

    MigrationBatchVO detail(String batchNo);

    List<MigrationBatchVO> list();

    /** 导出这个批次的错误行报告（CSV，带 BOM） */
    byte[] report(String batchNo);
}
