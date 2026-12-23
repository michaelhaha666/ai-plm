package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.DocSecurityVO;
import com.aiplm.plm.core.dto.SecurityLevelVO;

import java.util.List;

/**
 * 文档密级（P1.5）。
 *
 * <p><b>为什么密级要有专门的服务，而不是一个字段读写</b>：
 * 密级的"值"和密级的"判定结果"是两件事。值可能在四个地方
 * （版本覆盖 / 文档主数据 / 策略推导 / 兜底字典），而**判定**还要加上
 * 访问者自身的密级上限。把这份逻辑散在各个 Controller 里，
 * 结果一定是某个出口（下载最容易漏）不做校验 ——
 * 而这类漏口的形态是"下载通道绕过所有密级控制"，发现时通常已经在客户那里了。
 *
 * <p>★ 因此 {@link #requireReadable} 是**所有读文件出口的统一前置**：
 * 预览、下载、打印请求都必须先过这一道。
 */
public interface DocSecurityService {

    /** 可用密级清单（按 rank 升序）。含 needClearance / watermark 等语义字段。 */
    List<SecurityLevelVO> levels();

    /** 某文档的密级判定结果（含来源、调用者密级、是否可读、是否要水印）。 */
    DocSecurityVO get(Long docId);

    /**
     * 设置文档密级。
     *
     * @param reason 理由。升密可以不填，降密则会在这里被<b>直接拒绝</b> ——
     *               降密必须走 {@link #downgrade}，理由是"必须有变更单"，
     *               而不是"必须有一句解释"。解释回答不了谁批的、什么时候生效、
     *               影响面有没有评估过；而这三点恰恰是密级下降这件事的全部要害。
     */
    DocSecurityVO setLevel(Long docId, String levelCode, String reason);

    /**
     * 新建文档时按策略自动定级并<b>落库</b>（UC-DOC-04 AC-1："When 保存"）。
     *
     * <p>★ 为什么一定要落库，不能只在读时推导：只读推导意味着
     * <b>改一次策略就追溯地改掉所有历史文档的密级</b> —— 昨天还是"内部"的一千份图纸，
     * 今天因为有人调了策略全变成"秘密"，而这个决定没有任何人做过、也没有任何记录。
     * 定级是一次判定，判定结果必须固化在文档上；后面要改，走升密（随时可改）
     * 或降密（必须变更单）。
     *
     * <p>只在文档当前<b>没有</b>密级时写入：人工指定的优先（创建时指定了就不用策略猜）。
     *
     * @param manualLevelCode 创建时人工指定的密级（可空）。给了就以它为准并记为人工设定。
     * @return 定下的密级编码；既没人工指定、策略也没命中时返回 null（读取时走兜底）
     */
    String assignOnCreate(Long docId, String manualLevelCode);

    /**
     * 在一次变更里降低文档密级 —— 降密的<b>唯一</b>入口。
     *
     * @param changeNo 变更单号。必须存在、且该文档（或其某个版本）在其影响项里。
     *                 校验"在影响项里"而不是"单子存在就行"：后者允许拿一张无关的
     *                 变更单给任意文档降密，变更流程也就形同虚设了。
     */
    DocSecurityVO downgrade(Long docId, String levelCode, String changeNo);

    /** 调用者自己的密级（没配按最低算）。 */
    SecurityLevelVO myClearance();

    /** 读文件前的统一校验：密级不够直接抛 {@code DOC_SECURITY_DENIED}。 */
    void requireReadable(Long docId);

    /**
     * 按物理文件反查文档并校验密级 —— 给 {@code /api/files/{fileId}} 这个下载出口用。
     *
     * <p>为什么需要它：下载接口只拿到一个 fileId，而密级挂在文档上。
     * 不做这一步的话，只要知道文件的 id 就能把内容取走，
     * 而"文件 id 是自增的"这件事让猜测的成本几乎为零 ——
     * 这是整个密级体系里最容易被绕过去的一个口子。
     *
     * <p>不属于任何文档的文件（导入上传的临时件、其他业务附件）放行：
     * 它们不受文档密级约束，该由各自的业务权限去管。
     */
    void requireReadableByFile(Long fileId);

    /**
     * Permission to read a file. Users without a general right on files may read the primary file of a
     * document they may read, for example one in a folder that was shared with them.
     */
    void requireFilePermission(Long fileId);

    /** 预览/打印要叠加的水印文案；不需要水印时返回 null。 */
    String watermarkText(Long docId);

    /**
     * 打印是否需要审批（由 {@code md_access_policy}(PRINT) 与密级共同决定）。
     *
     * <p>取"密级要求 或 策略要求"：两者语义不同 —— 密级说的是"这类文档要慎重"，
     * 策略说的是"这条具体的文档被点了名"，所以用 OR 而不是让后者覆盖前者。
     */
    boolean printNeedsApproval(Long docId);
}
