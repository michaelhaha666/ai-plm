package com.aiplm.plm.core.ai.metrics;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.ai.autonomy.AutonomyService.AutonomyVO;
import com.aiplm.plm.core.domain.AiMetricBaseline;
import com.aiplm.plm.core.mapper.AiMetricsMapper;
import com.aiplm.plm.core.mapper.AiSuggestionMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.OperationShare;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 「减人」指标（docs/21 §3.6「怎么衡量人工操作很少」）+ 本底快照。
 *
 * <p>四个指标都从已有留痕现算，不另埋点：
 * <ol>
 *   <li><b>人工操作占比</b>：审计日志里人发起的写操作 ÷（人 + AI）写操作，按模块、按周 ——
 *       口径与 {@link AuditService#operationShare} 完全一致；</li>
 *   <li><b>人工修改率</b>：L2 草稿被确认时改过值的比例（{@code ai_draft.modified}）；</li>
 *   <li><b>撤销率 / 抽检不合格率</b>：L3 直接执行后被撤销、被抽检判不合格的比例；</li>
 *   <li><b>签字位处理时长</b>：起草到人做出确认 / 拒绝决定的平均时长。</li>
 * </ol>
 *
 * <p>★ 证据状态（{@link OpEvidence#evidenceStatus}）把"能不能按证据升级"说清楚，而不是只摆数：
 * 没数据 / 样本不足（&lt; {@value #MIN_SAMPLES}）/ 样本够了但升级阈值没登记 / 可评估。
 * 阈值本身不在这里定 —— 要拿本底去和产品负责人、客户一起定（坑 21：先量本底再定阈值）。
 *
 * <p>本底快照只追加不改：定阈值时引用的是"哪一次、谁、按什么窗口、在什么数据上量的"。
 */
@Service
public class AiMetricsService {

    /** 判断"样本够不够拿来定阈值"的下限。是统计常识上的起步值，不是业务阈值 */
    public static final int MIN_SAMPLES = 30;
    public static final String EV_NO_DATA = "NO_DATA";
    public static final String EV_INSUFFICIENT = "INSUFFICIENT";
    public static final String EV_THRESHOLD_MISSING = "THRESHOLD_MISSING";
    public static final String EV_READY = "READY";
    private static final int NOTE_MAX = 500;

    private final AiMetricsMapper mapper;
    private final AuditService auditService;
    private final AutonomyService autonomyService;
    private final AclService aclService;
    private final ObjectMapper objectMapper;
    private final AiSuggestionMapper suggestionMapper;

    public AiMetricsService(AiMetricsMapper mapper, AuditService auditService, AutonomyService autonomyService,
                            AclService aclService, ObjectMapper objectMapper, AiSuggestionMapper suggestionMapper) {
        this.mapper = mapper;
        this.suggestionMapper = suggestionMapper;
        this.auditService = auditService;
        this.autonomyService = autonomyService;
        this.aclService = aclService;
        this.objectMapper = objectMapper;
    }

    /** 计数一律 int：long 会被全局序列化成字符串（前端 id 精度规则），计数不该是字符串 */
    public record ModuleShare(String module, int human, int ai, int system, Double humanShare) {
    }

    public record WeekRow(String week, String firstDay, int human, int ai, int system, Double humanShare) {
    }

    public record OpEvidence(String opCode, String name, String moduleCode, Integer currentLevel, Integer maxLevel,
                             Boolean signoff, Boolean undoable, Boolean promoteRuleReady, Boolean demoteRuleReady,
                             int total, int pending, int confirmed, int modified, int rejected, int stale,
                             int executed, int undone, int sampled, int reviewPass, int reviewFail,
                             Double adoptionRate, Double modifyRate, Double undoRate, Double sampleFailRate,
                             Double avgDecisionMinutes, int sampleSize, String evidenceStatus) {
    }

    public record Metrics(int windowDays, String windowStart, String windowEnd, ModuleShare total,
                          List<ModuleShare> modules, List<WeekRow> weeks, List<OpEvidence> ops, int minSamples) {
    }

    public record BaselineVO(String id, int windowDays, String windowStart, String windowEnd, String note,
                             String createdBy, String createdAt, JsonNode metrics) {
    }

    // ==================================================================

    /** Usage and acceptance figures of the AI features over the last {@code days} days. */
    public Metrics metrics(int days) {
        requireView();
        int d = Math.max(1, Math.min(days, 366));
        LocalDateTime end = LocalDateTime.now();
        LocalDateTime since = end.minusDays(d);
        long tenantId = TenantContext.get();

        // ---- 1. 人工操作占比：按模块（复用审计服务，口径唯一）+ 合计 ----
        List<ModuleShare> modules = new ArrayList<>();
        int th = 0;
        int ta = 0;
        int ts = 0;
        for (OperationShare s : auditService.operationShare(d)) {
            ModuleShare m = new ModuleShare(s.module(), (int) s.human(), (int) s.ai(), (int) s.system(), s.humanShare());
            modules.add(m);
            th += m.human();
            ta += m.ai();
            ts += m.system();
        }
        ModuleShare total = new ModuleShare("ALL", th, ta, ts, share(th, th + ta));

        // ---- 2. 按周 ----
        Map<String, int[]> weeks = new TreeMap<>();
        Map<String, String> firstDay = new HashMap<>();
        for (Map<String, Object> r : mapper.weeklyWrites(tenantId, since)) {
            String wk = String.valueOf(r.get("wk"));
            int[] a = weeks.computeIfAbsent(wk, k -> new int[3]);
            int cnt = num(r.get("cnt"));
            switch (String.valueOf(r.get("actor"))) {
                case AuditService.ACTOR_AI -> a[1] += cnt;
                case AuditService.ACTOR_SYSTEM -> a[2] += cnt;
                default -> a[0] += cnt;
            }
            String fd = String.valueOf(r.get("firstDay"));
            firstDay.merge(wk, fd, (x, y) -> x.compareTo(y) <= 0 ? x : y);
        }
        List<WeekRow> weekRows = new ArrayList<>();
        weeks.forEach((wk, a) -> weekRows.add(new WeekRow(wk, firstDay.get(wk), a[0], a[1], a[2], share(a[0], a[0] + a[1]))));

        // ---- 3. 每类 AI 写操作的证据 ----
        Map<String, Map<String, Object>> outcomes = new HashMap<>();
        for (Map<String, Object> r : mapper.draftOutcomes(tenantId, since)) {
            outcomes.put(String.valueOf(r.get("opCode")), r);
        }
        // L1 建议（V1_39）：采纳 ≙ 确认、不采纳 ≙ 拒绝、选了非第一候选 ≙ 人工修改 —— 与 L2 同一张证据表，口径一致
        for (Map<String, Object> r : suggestionMapper.outcomes(tenantId, since)) {
            Map<String, Object> m = new HashMap<>(outcomes.getOrDefault(String.valueOf(r.get("opCode")), Map.of()));
            m.merge("total", num(r.get("total")), (a, b) -> num(a) + num(b));
            m.merge("pending", num(r.get("pending")), (a, b) -> num(a) + num(b));
            m.merge("confirmed", num(r.get("adopted")), (a, b) -> num(a) + num(b));
            m.merge("modified", num(r.get("notFirst")), (a, b) -> num(a) + num(b));
            m.merge("rejected", num(r.get("dismissed")), (a, b) -> num(a) + num(b));
            m.merge("decidedN", num(r.get("decidedN")), (a, b) -> num(a) + num(b));
            m.merge("decidedSeconds", longNum(r.get("decidedSeconds")), (a, b) -> longNum(a) + longNum(b));
            outcomes.put(String.valueOf(r.get("opCode")), m);
        }
        List<OpEvidence> ops = new ArrayList<>();
        for (AutonomyVO p : autonomyService.list()) {
            if ("READ".equalsIgnoreCase(p.opKind())) {
                continue; // 只读操作（L0）没有"人工修改 / 撤销"可言
            }
            ops.add(evidence(p, outcomes.getOrDefault(p.opCode(), Map.of()),
                    StringUtils.hasText(autonomyService.demoteRuleOf(p.opCode()))));
        }
        return new Metrics(d, since.toString(), end.toString(), total, modules, weekRows, ops, MIN_SAMPLES);
    }

    /** 记录本底：现算一遍、整份存下。note 必填（数据来源与用途） */
    public BaselineVO snapshot(int days, String note) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        if (!StringUtils.hasText(note)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "请写明这份本底的数据来源与用途（例如：客户试运行第 2~4 周）");
        }
        if (note.length() > NOTE_MAX) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "说明过长（上限 " + NOTE_MAX + " 字）");
        }
        Metrics m = metrics(days);
        AiMetricBaseline b = new AiMetricBaseline();
        b.setTenantId(TenantContext.get());
        b.setWindowDays(m.windowDays());
        b.setWindowStart(LocalDateTime.parse(m.windowStart()));
        b.setWindowEnd(LocalDateTime.parse(m.windowEnd()));
        b.setNote(note.trim());
        b.setCreatedBy(UserContext.get());
        try {
            b.setMetricsJson(objectMapper.writeValueAsString(m));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        mapper.insert(b);
        auditService.record(AuditService.AuditEntry.human("AI_METRIC_BASELINE", AclTargets.SYS, b.getId(),
                "本底 " + m.windowDays() + " 天", null, "{\"windowDays\":" + m.windowDays() + "}"));
        return toVO(mapper.selectById(b.getId()));
    }

    public List<BaselineVO> baselines(int limit) {
        requireView();
        return mapper.selectList(Wrappers.<AiMetricBaseline>lambdaQuery()
                        .eq(AiMetricBaseline::getTenantId, TenantContext.get())
                        .orderByDesc(AiMetricBaseline::getCreatedAt)
                        .last("LIMIT " + Math.max(1, Math.min(limit, 100))))
                .stream().map(this::toVO).toList();
    }

    // ==================================================================

    /** Acceptance figures of one operation, used to judge whether its autonomy level should change. */
    static OpEvidence evidence(AutonomyVO p, Map<String, Object> r, boolean demoteRuleReady) {
        int total = num(r.get("total"));
        int confirmed = num(r.get("confirmed"));
        int modified = num(r.get("modified"));
        int rejected = num(r.get("rejected"));
        int executed = num(r.get("executed"));
        int undone = num(r.get("undone"));
        int pass = num(r.get("reviewPass"));
        int fail = num(r.get("reviewFail"));
        int decidedN = num(r.get("decidedN"));
        long decidedSec = longNum(r.get("decidedSeconds"));
        // 样本 = 有结局的（人做过决定的 + AI 直接执行的）；待确认、作废的不算
        int sample = confirmed + rejected + executed;
        String status;
        if (sample == 0) {
            status = EV_NO_DATA;
        } else if (sample < MIN_SAMPLES) {
            status = EV_INSUFFICIENT;
        } else if (!Boolean.TRUE.equals(p.promoteRuleReady())) {
            status = EV_THRESHOLD_MISSING;
        } else {
            status = EV_READY;
        }
        return new OpEvidence(p.opCode(), p.name(), p.moduleCode(), p.currentLevel(), p.maxLevel(), p.signoff(),
                p.undoable(), p.promoteRuleReady(), demoteRuleReady,
                total, num(r.get("pending")), confirmed, modified, rejected, num(r.get("stale")), executed, undone,
                num(r.get("sampled")), pass, fail,
                share(confirmed, confirmed + rejected), share(modified, confirmed), share(undone, executed),
                share(fail, pass + fail),
                decidedN == 0 ? null : Math.round(decidedSec / 60.0 / decidedN * 10) / 10.0, sample, status);
    }

    private void requireView() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.READ);
    }

    private BaselineVO toVO(AiMetricBaseline b) {
        JsonNode m;
        try {
            m = objectMapper.readTree(b.getMetricsJson());
        } catch (Exception e) {
            m = null;
        }
        return new BaselineVO(String.valueOf(b.getId()), b.getWindowDays(), String.valueOf(b.getWindowStart()),
                String.valueOf(b.getWindowEnd()), b.getNote(), String.valueOf(b.getCreatedBy()),
                String.valueOf(b.getCreatedAt()), m);
    }

    /** 分母为 0 → null（没有数据 ≠ 0%） */
    private static Double share(int part, int whole) {
        return whole == 0 ? null : Math.round((double) part / whole * 1000) / 1000.0;
    }

    private static int num(Object o) {
        return o instanceof Number n ? n.intValue() : o == null ? 0 : Integer.parseInt(String.valueOf(o));
    }

    private static long longNum(Object o) {
        return o instanceof Number n ? n.longValue() : o == null ? 0 : Long.parseLong(String.valueOf(o));
    }
}
