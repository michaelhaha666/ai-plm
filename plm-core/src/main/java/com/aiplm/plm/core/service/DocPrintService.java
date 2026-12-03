package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.PrintFileVO;
import com.aiplm.plm.core.dto.PrintRequestVO;
import com.aiplm.plm.core.dto.SavePrintCmd;

import java.util.List;

/**
 * 打印管控。
 *
 * <p>★ <b>管控的对象不是"能不能打印"，而是"打了多少份"</b>：
 * 车间必须能打印图纸。禁掉打印只会让人去截屏或拍照 ——
 * 管控手段一旦与工作方式冲突，结果是管控形同虚设<b>而且连痕迹都没有</b>。
 * 所以这里的设计是"允许打印、每份登记"：申请份数、实际回写份数、策略上限三件事分开记。
 *
 * <p>★ <b>策略的判定结果必须随申请单一起存下来</b>（{@code maxCopies} / {@code needApproval} /
 * {@code policyCode}）：它们回答的是"当初凭什么批的"。策略后来被改了，
 * 审批记录仍然要能自证 —— 凡是要拿去审计的判定，都必须把判据一起存下来。
 *
 * <p><b>水印默认开</b>：打印件一旦离开系统就不可控，
 * 水印是它唯一还能被追溯的线索（谁在什么时间打的）。默认关掉等于默认放弃追溯能力。
 */
public interface DocPrintService {

    /**
     * 提交打印申请。命中"需审批"策略时落到 PENDING，否则直接 APPROVED。
     *
     * <p>申请份数超过策略上限时<b>明确拒绝</b>（{@code PRINT_EXCEED_MAX}），
     * 而不是自动截断到上限 —— 静默改成 1 份的结果是车间以为申请了 3 份、
     * 打出来只有 1 份，而这个差异没有任何记录。
     */
    PrintRequestVO apply(SavePrintCmd cmd);

    /** 审批通过：PENDING → APPROVED */
    PrintRequestVO approve(Long id);

    /** 审批驳回：PENDING → REJECTED */
    PrintRequestVO reject(Long id);

    /**
     * 登记实际打印份数（累加）。打满申请份数后自动置 DONE。
     *
     * <p>为什么必须回写而不是只记申请：申请了 3 份、实际打了 5 份这种事
     * 只有在"实际份数有地方记"时才可能被发现。
     */
    PrintRequestVO register(Long id, int copies);

    /** 取消申请：尚未打印完的可以取消 */
    PrintRequestVO cancel(Long id);

    /**
     * 生成打印件（UC-DOC-06 AC-4：打印申请通过后生成打印文件，强制叠加水印）。
     *
     * <p>★ <b>只有"已通过审批"的申请才产得出打印件</b>。PENDING / REJECTED / CANCELLED
     * 一律拒绝 —— 审批还没走完就先把文件给出去，审批本身就成了一道摆设。
     *
     * <p>★ <b>水印不看申请单上的 {@code watermarkApplied} 快照</b>：那一列是"策略说要不要"，
     * 而打印件离开系统之后就不可控了，所以这里取"水印能力开着就叠"。
     * 真要不叠，请关掉水印能力（关能力 = 什么都不加，这是一条已经定死的语义）。
     *
     * <p>产物<b>存一份文件</b>而不是每次现场渲染：打印件是发出去的实物，
     * 事后要能拿出"当时发出去的就是这一份"。
     */
    PrintFileVO render(Long id);

    /** 已生成过的打印件（不重新渲染）；没生成过返回 null。 */
    PrintFileVO fileOf(Long id);

    PrintRequestVO get(Long id);

    List<PrintRequestVO> list(String state, Long docRevisionId);

    /** 我提交的申请 */
    List<PrintRequestVO> mine();
}
