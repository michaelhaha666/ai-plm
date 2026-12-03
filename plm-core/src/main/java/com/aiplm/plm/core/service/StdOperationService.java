package com.aiplm.plm.core.service;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.MdStdOperation;

import java.math.BigDecimal;
import java.util.List;

/**
 * 标准工序库（{@code md_std_operation}）—— 可复用的工序模板。
 *
 * <p><b>为什么现在做</b>：工艺路线的工序此前只能逐道手敲；车间里"去毛刺 / 清洗 /
 * 终检 / 包装"这类工序跨产品复用，每次重录工时既费工艺员的时间，又让同一道工序
 * 的 Te/Tp 在不同路线里各写各的，节拍核算失去统一口径。
 *
 * <p><b>三条口径</b>：
 * <ol>
 *   <li><b>拷贝语义</b>：插入路线 = 把模板值复制成 {@code process_operation} 的一行，
 *       不存模板 id、不建引用 —— 工艺文件一经编辑就是自己的，不随模板漂移。</li>
 *   <li><b>编码创建后不可改</b>（主数据纪律，同 md_prod_site）。</li>
 *   <li><b>校验与路线工序同源</b>：op_type 必须在字典 PROCESS_OP_TYPE；
 *       外协模板同样必须填单件工时（从库里拷出去的那一刻不能是被闸门拦住的）。</li>
 * </ol>
 *
 * <p><b>为什么可以随便删</b>：因为没有任何表引用它（拷贝语义），
 * 不需要 md_prod_site 那套"被引用就拒删"。删除即软删。
 */
public interface StdOperationService {

    /** 分页清单（keyword 匹配编码/名称；opType 过滤） */
    PageResult<StdOpVO> page(long current, long size, String keyword, String opType);

    /** 不分页清单（供"从标准工序库插入"的下拉，最多 200 条） */
    List<StdOpVO> list(String keyword, String opType);

    Long create(StdOpCmd cmd);

    /** 更新。<b>opCode 不参与更新</b>（口径二） */
    void update(Long id, StdOpCmd cmd);

    /** 软删（无引用，不需要"被引用就拒删"） */
    void remove(Long id);

    /** 按 id 取在库模板；不存在抛 {@code MD_STD_OP_NOT_FOUND}（给路线插入用） */
    MdStdOperation require(Long id);

    /**
     * 写入命令。字段与 {@code ProcessRouteCmd.SaveOperation} 同名同义，
     * 但没有 opNo / sourcePartId / outPartId —— 工序号属于路线（插入时分配），
     * 投料产出绑定具体产品，不属于模板。
     */
    record StdOpCmd(String opCode, String opName, String opType, String workCenterCode,
                    BigDecimal setupTimeMin, BigDecimal runTimeMin, Integer batchSize,
                    Boolean isKeyOp, Boolean isInspectionOp, String remark) {
    }

    /**
     * @param tcMin   Tc = Tp + Te/n（读时算，不存列，与路线工序同口径）
     * @param opTypeLabel 字典标签（前端不再硬编码镜像，见 labels.js 的口径分叉）
     */
    record StdOpVO(Long id, String opCode, String opName, String opType, String opTypeLabel,
                   String workCenterCode, BigDecimal setupTimeMin, BigDecimal runTimeMin,
                   Integer batchSize, BigDecimal tcMin, Boolean isKeyOp, Boolean isInspectionOp,
                   String remark) {
    }
}
