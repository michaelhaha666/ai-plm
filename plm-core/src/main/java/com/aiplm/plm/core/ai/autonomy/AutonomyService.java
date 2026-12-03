package com.aiplm.plm.core.ai.autonomy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * AI 自治级别（docs/21 §3.6，AI-D3）。
 *
 * <pre>
 *   L0 只读      查询、解释、摘要                  人：无
 *   L1 建议      给出候选                          人：选择采纳
 *   L2 起草-确认 产出完整草稿，确认前零落库         人：确认后才落库
 *   L3 执行+抽检 直接执行，结果可撤销               人：按比例抽检、处理异常
 *   L4 自主      直接执行，无人工环节               人：只看指标与告警
 * </pre>
 *
 * <p><b>四条硬规则</b>（服务层校验 + 表上 CHECK 兜底，两层都在）：
 * <ol>
 *   <li>只读操作恒为 L0；</li>
 *   <li>签字位（发布 / ECO 批准 / 权限变更 / 对外下发）最高 L2；</li>
 *   <li>不能一键撤销的操作最高 L2；</li>
 *   <li>当前级别不超过登记的上限（上限只能由迁移改，不开放接口 —— 改上限 = 改产品决策）。</li>
 * </ol>
 *
 * <p>V1_30 起：L3 的执行 / 撤销 / 抽检 / 按撤销率自动降级已交付（见 DraftService）；自动<b>升</b>级不做 ——
 * 升级是有证据的人为决定（docs/21 §8）。
 */
public interface AutonomyService {

    int L0_READ = 0;
    /** L1 建议：AI 给候选、人选择采纳（V1_39 起才有第一批实现） */
    int L1_SUGGEST = 1;
    int L2_DRAFT_CONFIRM = 2;
    int L3_EXECUTE_SAMPLED = 3;

    List<AutonomyVO> list();

    AutonomyVO get(String opCode);

    /** 当前级别。未登记的操作类型抛 {@code AI_AUTONOMY_NOT_FOUND} —— 未登记 ≠ 默认放行 */
    int levelOf(String opCode);

    /**
     * 改当前级别（需要 SYS 域 MANAGE_PERM）。违反任一硬规则抛 {@code AI_AUTONOMY_VIOLATION}，
     * 并写一条 HUMAN 审计（改级别本身就是一次"人"的写操作）。
     */
    AutonomyVO setLevel(String opCode, int level, String reason);

    /** L3 抽检比例（0~1）；未登记视为 1 —— 没人定过比例时宁可全检 */
    BigDecimal sampleRateOf(String opCode);

    /** 自动降级规则（JSON）；NULL = 尚未量本底，不自动降级（坑 21） */
    String demoteRuleOf(String opCode);

    /**
     * 系统按证据自动降级到 L2（docs/21 §3.6 规则 3：出错自动降级）。
     *
     * <p>★ 只能往下调、只能调到 L2：自动<b>升</b>级不在系统权限内（升级是有证据的人为决定）。
     * 不校验调用者权限 —— 触发它的是证据（撤销率），不是某个人；审计记 SYSTEM。
     *
     * @return 是否真的降了（已经 ≤ L2 时返回 false）
     */
    boolean autoDemote(String opCode, String reason, Map<String, Object> evidence);

    record AutonomyVO(
            String opCode,
            String name,
            String moduleCode,
            String opKind,
            Integer currentLevel,
            Integer maxLevel,
            Boolean signoff,
            Boolean undoable,
            BigDecimal sampleRate,
            /** 升级阈值是否已登记（未登记 = 尚未量本底，不得按证据自动升级） */
            Boolean promoteRuleReady,
            String description
    ) {
    }
}
