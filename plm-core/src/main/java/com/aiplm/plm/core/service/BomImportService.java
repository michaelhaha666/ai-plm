package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.ImportPreviewVO;
import com.aiplm.plm.core.dto.ImportResultVO;
import com.aiplm.plm.core.imports.ImportTemplate;

import java.util.Map;

/**
 * BOM Excel 两阶段导入（P2 验收 1 / P1.5 验收 6）。
 *
 * <p><b>两阶段的含义</b>：
 * <ol>
 *   <li><b>preview</b>：全量校验，<b>一次列出所有错误</b>（不是遇到第一个就停），
 *       落 {@code sys_import_job} + {@code sys_import_error}，业务表零写入。</li>
 *   <li><b>commit</b>：只接受校验全绿的任务；提交前<b>再校验一遍</b>（见实现注释），
 *       然后在一个事务里建物料、建 BOM 结构、挂行、挂引用。</li>
 * </ol>
 * "库中零残留"不是靠补偿逻辑实现的，是结构保证的：校验阶段根本不碰业务表，
 * 提交阶段任何一行抛异常整体回滚。
 */
public interface BomImportService {

    /**
     * 第一阶段：校验并出报告。任务号由本方法生成并返回。
     *
     * @param tplCode    模板编码（如 DESIGN_BOM_STD）
     * @param xlsx       Excel 文件字节
     * @param autoNumber 空编码行是否自动发号（来图制造场景）
     */
    ImportPreviewVO preview(String tplCode, byte[] xlsx, boolean autoNumber);

    /**
     * 取模板（含 {@code columns_json} 解析结果）。
     *
     * <p>AI 列映射要拿"模板有哪些字段、每列默认是什么"当候选与白名单，
     * 而这份知识只在 {@code sys_import_template} 里；让调用方自己解析等于复制一份校验逻辑
     * （启用状态、租户、JSON 解析），漏一处就两边行为不一致。
     */
    ImportTemplate templateOf(String tplCode);

    /**
     * 第一阶段（带列映射覆盖）。
     *
     * @param colToField 覆盖模板 {@code columns_json} 的「列字母 → 字段」映射；null / 空 = 用模板默认。
     *                   客户表头与模板字段名不一致时，由 AI 猜出映射后从这里传进来 ——
     *                   <b>本次有效，不改模板</b>（改模板是客户的主数据决策，不该被一次上传改掉）。
     */
    ImportPreviewVO preview(String tplCode, byte[] xlsx, boolean autoNumber, Map<String, String> colToField);

    /**
     * 第二阶段：落库。要求任务处于 READY（校验全绿）；
     * 会重新读文件、重新校验 —— preview 与 commit 之间模板或库都可能变了。
     */
    ImportResultVO commit(String jobNo);

    /** 重新取一个任务的校验报告（树形预览只在 preview 响应里给，不落库） */
    ImportPreviewVO job(String jobNo);
}
