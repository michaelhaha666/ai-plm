package com.aiplm.plm.core.service;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.ChangeIssue;
import com.aiplm.plm.core.dto.AddAffectedCmd;
import com.aiplm.plm.core.dto.AffectedItemVO;
import com.aiplm.plm.core.dto.AffectedSuggestVO;
import com.aiplm.plm.core.dto.ChangeDetailVO;
import com.aiplm.plm.core.dto.ChangeExecResultVO;
import com.aiplm.plm.core.dto.ChangeIssueVO;
import com.aiplm.plm.core.dto.ChangeLockVO;
import com.aiplm.plm.core.dto.ChangeLogVO;
import com.aiplm.plm.core.dto.ChangeTransitionCmd;
import com.aiplm.plm.core.dto.ChangeVO;
import com.aiplm.plm.core.dto.CreateEcrCmd;
import com.aiplm.plm.core.dto.CountersignCmd;
import com.aiplm.plm.core.dto.CreateIssueCmd;
import com.aiplm.plm.core.dto.EmergencyCmd;
import com.aiplm.plm.core.dto.ReplacementVO;
import com.aiplm.plm.core.dto.VerifyChangeCmd;

import java.util.List;

/**
 * 变更域内核（UC-CHG-01 ~ UC-CHG-05 / UC-CHG-07）。
 *
 * <p><b>三段式</b>：问题（Issue）→ 变更申请（ECR，评估影响）→ 变更单（ECO，执行）。
 * 已闭环到"验证通过 → 关闭并解锁"；通知单（UC-CHG-06）与紧急快车道（CHG-05 AC-5）
 * 是后续阶段 —— 但表结构与状态机已就位，它们是"接着往下走"，不是"改造"。
 *
 * <p><b>★ 审批链是数据，不是代码</b>：{@link #transition} 认的 {@code action} 取自
 * {@code md_dict(CHANGE_TRANSITION)}，"什么状态能点什么、谁有资格点、要不要填意见"
 * 全在字典行里。加一级会签 = 插一行字典，本接口一个字不改（docs/12 D5）。
 *
 * <p><b>★ 影响项候选与影响项是两回事</b>：{@link #suggestAffected} 只<b>算</b>不写，
 * {@link #addAffected} 才落库。机器算出来的清单必须经人勾一遍 ——
 * 一个标准件被几百个父件引用时全量纳入，等于给了一张没人真看的清单，
 * 而"清单上写着"在法律上等于"评估过了"。
 */
public interface ChangeService {

    // ---------------- UC-CHG-01 变更问题 ----------------

    /**
     * 问题列表。
     *
     * <p><b>可见性规则（AC-3）</b>：CCB / ADMIN 看全部，其他人只看自己提交的。
     * 这条规则下推到 SQL（而不是查出来再过滤）—— 放在 LIMIT 之后过滤会让 total 虚高，
     * 列表上表现为"共 200 条"但翻到第 3 页就没了。
     */
    PageResult<ChangeIssueVO> pageIssues(long current, long size, String keyword, String stateCode);

    ChangeIssueVO createIssue(CreateIssueCmd cmd);

    /**
     * 该问题存在、且<b>对当前用户可见</b>（不存在或不可见都抛异常）。
     *
     * <p><b>为什么要单独开这个方法</b>：UC-CHG-01 AC-3 的可见性规则是
     * 「CCB 看全部、其余只看自己提交的」。这条规则此前只写在 {@code pageIssues} 的
     * SQL 下推里 —— 于是"列表看得见"与"能不能打开"是两套判定，
     * 而附件的读写（E30 新增）必须复用同一套，否则会出现
     * "列表里看不到这个问题，却能拿到它的证据附件"。
     */
    ChangeIssue requireVisibleIssue(Long issueId);

    // ---------------- UC-CHG-02 变更申请 ----------------

    PageResult<ChangeVO> pageChanges(long current, long size, String changeType, String keyword, String stateCode);

    /** 建 ECR，并把它要解决的问题关联上（AC-2）。建出来是 DRAFT，要显式提交才进入评审。 */
    ChangeVO createEcr(CreateEcrCmd cmd);

    ChangeDetailVO detail(Long id);

    /**
     * 反查影响项<b>候选</b>（不落库）。
     *
     * <p>种子 = "我要改的物料"。反查两条边：BOM 闭包（谁用它 → 那些父件都得看一眼）
     * 与文档引用（哪份图纸描述了它）。种子自身也在候选里（改的就是它）。
     *
     * @param seedPartIds part.id 列表；为空时回退到"该变更已有关联问题无从定位"→ 返回空
     */
    List<AffectedSuggestVO> suggestAffected(Long changeId, List<Long> seedPartIds);

    /** 批量落库影响项。已存在的（change_id + target_type + target_id）会被跳过而不是报错。 */
    List<AffectedItemVO> addAffected(Long changeId, List<AddAffectedCmd> items);

    /**
     * 移除一个影响项。
     *
     * <p>评估期（未执行）才允许移除 —— 执行开始后再删行等于"改过但没记录"，
     * 那是审计最怕的形状。执行阶段起由服务层拒绝。
     */
    void removeAffected(Long changeId, Long itemId);

    /**
     * 走一步审批链。
     *
     * <p>ECR 的 {@code APPROVE} 会<b>自动生成 ECO</b> 并写 {@code change_order_request}（AC-2）；
     * 没有任何影响项时拒绝批准（AC-1）。驳回必须带理由（AC-3）。
     */
    ChangeDetailVO transition(Long id, ChangeTransitionCmd cmd);

    /**
     * 当前登录人在该状态下<b>能点</b>哪些动作。
     *
     * <p>给前端做按钮显隐。为什么由后端算：资格判定涉及角色，
     * 把"哪些按钮该显示"写死在前端等于把审批链复制了一份到浏览器 ——
     * 管理员在字典里加一级会签后，前端按钮不会跟着变，"流程改了但页面没变"。
     */
    List<String> allowedActions(String stateCode);

    // ==================== UC-CHG-03 锁定 ====================

    /**
     * 给所有影响项上业务锁。
     *
     * <p><b>★ 这是业务锁不是权限</b>：上了锁之后连 ADMIN 都检不出来（AC-1）。
     * 用权限实现的话管理员天然能绕过，那就等于没锁。
     *
     * <p>对象已被他人检出时拒绝锁定（AC-2）—— 先催他检入再锁，
     * 否则锁住一个正被改的版本，那个人的改动会在检入时消失。
     */
    int lockAffected(Long changeId);

    /** 解锁（AC-3 取消时 / 验证通过时）。返回实际解锁行数 */
    int unlockAffected(Long changeId);

    /**
     * 标记"这个影响项的内容改完了"（UC-CHG-04 主流程第 1 步的收尾）。
     *
     * <p>执行前必须由工程师逐项 <b>检出 → 修改 → 检入</b>，改完一项标一项 ——
     * AC-1 的"还有未完成项就拒绝执行"数的是这里标的记号。
     *
     * <p>★ 它与"执行变更"是两件事：这里只是"内容改完了"，
     * 真正把 A 变成 B 是 {@link #execute} 在一个事务里做的。
     * 合在一起的话，改到一半断了就会出现改了内容但没升版的半成品。
     */
    AffectedItemVO markAffectedDone(Long changeId, Long itemId);

    /** 某对象正被哪些未关闭的变更单动（AC-4 的"正在 ECO-xxx 变更中及负责人"） */
    List<ChangeLockVO> locksOf(String targetType, Long targetId);

    // ==================== UC-CHG-04 执行 / UC-CHG-05 验证 ====================

    /**
     * 批量执行（UC-CHG-04）：一个事务内逐项处置 → 反查父件一并升版 → 状态转 VERIFYING。
     *
     * <p><b>★ AC-3 的"事务回滚"是本方法的生命线</b>：任何一项失败，
     * 前面已经升过的版本必须跟着回滚。否则生产上会出现
     * "零件升到 B 了、BOM 还指着 A"这种谁都答不出责任的幽灵状态。
     * 所以它整段是 {@code @Transactional(rollbackFor = Exception.class)}，
     * 并且<b>不捕获</b>策略抛出的异常。
     */
    ChangeExecResultVO execute(Long changeId);

    /**
     * 验证（UC-CHG-05 AC-1 / AC-2）：通过 → CLOSED 并解锁；不通过 → 退回 IMPLEMENTING。
     */
    ChangeDetailVO verify(Long changeId, VerifyChangeCmd cmd);

    /** UC-CHG-07 AC-4：这个对象被变号替代成了什么（没有则返回 null） */
    ReplacementVO replacementOf(String targetType, Long targetId);

    // ==================== UC-CHG-05 AC-5 紧急快车道 ====================

    /**
     * 把一张评估中的 ECR 切到紧急快车道：<b>跳过 CCB 评审直接生成可执行的 ECO</b>，
     * 同时在 ECO 上记一笔补签欠账（countersign_state=PENDING）。
     *
     * <p>★ 必须同时满足：能力 {@code CHANGE_EMERGENCY} 已启用（默认关）、操作人是 CCB、理由非空、
     * 至少一个影响项。快车道省掉的是"等评审"，不是"想清楚改什么"。
     */
    ChangeDetailVO emergency(Long ecrId, EmergencyCmd cmd);

    /**
     * 事后补签。<b>不改变更状态</b>：规则来自 {@code md_dict(CHANGE_SPECIAL_ACTION/COUNTERSIGN)}。
     *
     * <p>★ 补签人不能是批准走快车道的那个人 —— 自己给自己补签，等于没人复核过。
     */
    ChangeDetailVO countersign(Long ecoId, CountersignCmd cmd);

    /** 待补签清单（先斩后奏还没补票的 ECO） */
    List<ChangeVO> pendingCountersign();

    // ==================== UC-CHG-04 AC-5 执行日志 ====================

    /**
     * 一张单的完整操作链，按时间正序（最早的在最上面）。
     *
     * <p>★ 用正序而不是倒序：这是一条<b>流程</b>，读它是为了回答
     * "它是怎么走到现在这个状态的"；倒序适合"最近发生了什么"，
     * 但适合那个问题的地方是首页简报，不是这张单的档案页。
     */
    List<ChangeLogVO> logs(Long changeId);

    /**
     * 跨单检索日志：按动作 / 操作人 / 时间范围 / 单号关键字。
     *
     * <p>★ 为什么要跨单：审计和"这张单出过什么问题"是两种不同的问法。
     * 前者要的是"本周所有 REJECT 是谁批的" —— 只按单查就永远答不上来。
     */
    PageResult<ChangeLogVO> pageLogs(long current, long size, String keyword, String action,
                                     Long operatorId, String from, String to);

    /**
     * 处置策略清单：把"字典里写了哪些策略"和"代码里谁实现了它"并排给出。
     *
     * <p>★ <b>这两份清单本来就会不一致，而且不一致时不报错</b>：
     * 字典加一行很容易，执行器没写的时候，执行到该项才抛"未注册的策略"——
     * 在那之前界面上下拉框照常显示、评估照常提交，没人知道这一项会炸。
     * 所以这里把缺口直接列出来，而不是等执行时才发现。
     */
    List<StrategyView> strategies();

    /**
     * @param implemented 是否有执行器认领这个码
     * @param supports    支持的对象类型（PART_REVISION / DOC_REVISION）
     * @param implName    执行器实现类名（排障时用；没有实现时为空）
     * @param dictId      字典行 id，非系统内置项可在策略页里改名 / 停用 / 排序
     */
    record StrategyView(String code, String label, boolean enabled, boolean implemented,
                        List<String> supports, String implName, Long dictId, Integer sortOrder) {
    }
}
