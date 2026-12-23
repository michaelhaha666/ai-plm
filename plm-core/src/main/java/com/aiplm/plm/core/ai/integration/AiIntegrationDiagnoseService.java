package com.aiplm.plm.core.ai.integration;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.CitationGuard;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.domain.SysExternalSystem;
import com.aiplm.plm.core.domain.SysIntegrationLog;
import com.aiplm.plm.core.enums.LifecycleState;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.mapper.SysExternalSystemMapper;
import com.aiplm.plm.core.mapper.SysIntegrationLogMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.aiplm.plm.core.service.CapabilityService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <b>集成失败诊断</b>（docs/21 §3.4「ERP / 集成日志与重放」：AI 诊断失败原因，给出重放建议）。
 *
 * <p>分工 —— 与影响解释同一个形状（L0，只读）：
 * <ol>
 *   <li><b>代码判</b>：失败归类（{@link #classify}）、现在的事实（对象还是不是发布态、外部系统停没停用、
 *       同一系统在这次失败之后有没有成功过、近 24 小时同类失败几次）、以及<b>重放建议</b>（{@link #advise}）。
 *       这些是权威结论，原样返回、界面以它为准；</li>
 *   <li><b>AI 讲</b>：结论 / 原因 / 建议三句，读这份事实写成人话。不给工具；提到的编码过 {@link CitationGuard}；</li>
 *   <li><b>AI 与代码的建议冲突时以代码为准</b>（{@link #contradicts}）：例如代码判"对象已不是发布态、不要重放"，
 *       模型却写"建议立即重放"—— 这一句被换成代码说明，并在结果里标出来。</li>
 * </ol>
 *
 * <p>★ 重放仍是人的动作（集成日志页的「重放」按钮，审计 HUMAN）—— AI 不重放、也不改外部系统配置。
 * ★ 交给模型的事实里<b>没有</b>凭据：外部系统只给编码 / 名称 / 交换方式 / 是否启用 / 主机名（去掉 userinfo）。
 */
@Service
public class AiIntegrationDiagnoseService {

    public static final String CAP = "AI_INTEGRATION_DIAGNOSE";
    public static final String OP = "INTEGRATION_DIAGNOSE";
    public static final String PV = "ai-int-diagnose@2";

    // ---- 失败归类（代码判；新增一类要同时补 LABEL / CHECKS / advise） ----
    public static final String C_NONE = "NONE";
    public static final String C_IN_FLIGHT = "IN_FLIGHT";
    public static final String C_OBJECT_STATE = "OBJECT_STATE";
    public static final String C_SYSTEM_DISABLED = "SYSTEM_DISABLED";
    public static final String C_SYSTEM_DELETED = "SYSTEM_DELETED";
    public static final String C_INTERRUPTED = "INTERRUPTED";
    public static final String C_AUTH = "AUTH";
    public static final String C_PAYLOAD_TOO_LARGE = "PAYLOAD_TOO_LARGE";
    public static final String C_THROTTLED = "THROTTLED";
    public static final String C_REMOTE_REJECTED = "REMOTE_REJECTED";
    public static final String C_REMOTE_UNAVAILABLE = "REMOTE_UNAVAILABLE";
    public static final String C_NETWORK = "NETWORK";
    public static final String C_FILE_IO = "FILE_IO";
    public static final String C_INBOUND_FORMAT = "INBOUND_FORMAT";
    public static final String C_UNKNOWN = "UNKNOWN";

    /** 对端恢复后重放大概率成功的几类（瞬时故障） */
    static final Set<String> TRANSIENT = Set.of(C_NETWORK, C_REMOTE_UNAVAILABLE, C_THROTTLED, C_INTERRUPTED);

    static final Map<String, String> LABEL = Map.ofEntries(
            Map.entry(C_NONE, "没有失败"), Map.entry(C_IN_FLIGHT, "还在派发队列里"),
            Map.entry(C_OBJECT_STATE, "对象已不是发布态"), Map.entry(C_SYSTEM_DISABLED, "外部系统不存在或已停用"),
            Map.entry(C_SYSTEM_DELETED, "外部系统已在 PLM 里删除"),
            Map.entry(C_INTERRUPTED, "派发中途进程退出"), Map.entry(C_AUTH, "对端拒绝认证（凭据错误或过期）"),
            Map.entry(C_PAYLOAD_TOO_LARGE, "报文超过对端大小上限"), Map.entry(C_THROTTLED, "对端限流或请求超时"),
            Map.entry(C_REMOTE_REJECTED, "对端业务校验拒收"), Map.entry(C_REMOTE_UNAVAILABLE, "对端服务不可用（5xx）"),
            Map.entry(C_NETWORK, "网络不通（连不上 / 超时 / 域名解析失败）"), Map.entry(C_FILE_IO, "交换目录读写失败"),
            Map.entry(C_INBOUND_FORMAT, "回读文件格式不对"), Map.entry(C_UNKNOWN, "未能归类"));

    /** 每类要人去核对的事项（代码给，AI 只能照着讲） */
    static final Map<String, List<String>> CHECKS = Map.ofEntries(
            Map.entry(C_OBJECT_STATE, List.of("确认对象是否被判废或退回；若重新发布，会自动产生新的下发")),
            Map.entry(C_SYSTEM_DISABLED, List.of("在「外部系统」里确认该系统是否应启用（已删除的系统不能重放）", "启用后再重放")),
            Map.entry(C_SYSTEM_DELETED, List.of("已删除的外部系统不能重放（派发时找不到它）",
                    "若是误删：重新登记同编码的系统，再重新发布对象（会产生新的下发）")),
            Map.entry(C_INTERRUPTED, List.of("派发器会自动把它放回队列；若长期不动，查后端是否在反复重启")),
            Map.entry(C_AUTH, List.of("在「外部系统」里更新凭据（找对端管理员确认账号 / 令牌是否过期）", "更新后再重放")),
            Map.entry(C_PAYLOAD_TOO_LARGE, List.of("找对端确认报文大小上限", "大 BOM 可改用文件交换（交换方式 FILE）")),
            Map.entry(C_THROTTLED, List.of("等对端限流窗口过去；频繁出现时找对端调高配额或调大超时")),
            Map.entry(C_REMOTE_REJECTED, List.of("看错误原文里对端给的拒收原因（多为主数据缺失或字段校验）",
                    "先在对端补齐数据或修正映射；同一报文原样重放大概率还会被拒")),
            Map.entry(C_REMOTE_UNAVAILABLE, List.of("确认对端服务是否在维护或宕机", "对端恢复后重放")),
            Map.entry(C_NETWORK, List.of("确认外部系统地址、端口、防火墙与 DNS", "网络恢复后重放")),
            Map.entry(C_FILE_IO, List.of("确认交换目录存在、可写、磁盘未满", "修好后重放")),
            Map.entry(C_INBOUND_FORMAT, List.of("到交换目录的 bad 子目录找到这份文件，按约定格式修正",
                    "修正后放回 in 目录，再点「立即回读」（回读日志不能重放）")),
            Map.entry(C_UNKNOWN, List.of("按错误原文排查；排查清楚前不建议反复重放")));

    // ---- 重放建议（代码判） ----
    public static final String A_NONE = "NONE";
    public static final String A_WAIT = "WAIT";
    public static final String A_REPLAY_NOW = "REPLAY_NOW";
    public static final String A_CHECK_THEN_REPLAY = "CHECK_THEN_REPLAY";
    public static final String A_FIX_FIRST = "FIX_FIRST";
    public static final String A_DO_NOT_REPLAY = "DO_NOT_REPLAY";
    public static final String A_NOT_REPLAYABLE = "NOT_REPLAYABLE";

    static final Map<String, String> ADVICE_LABEL = Map.of(
            A_NONE, "无需处理", A_WAIT, "正在自动重试，先等", A_REPLAY_NOW, "可以重放",
            A_CHECK_THEN_REPLAY, "确认对端恢复后再重放", A_FIX_FIRST, "先修正再重放",
            A_DO_NOT_REPLAY, "不要重放", A_NOT_REPLAYABLE, "回读日志不能重放（修正文件后重新回读）");

    private static final Pattern HTTP_STATUS = Pattern.compile("HTTP (\\d{3})");
    private static final Pattern LINE = Pattern.compile("^[\\s\\-*·•]*(结论|原因|建议)\\s*[：:]\\s*(.+)$");
    /** 判断"建议重放"按分句看：同一分句里有否定词的算否定；有"立即 / 直接…"且没有条件词的算"现在就重放" */
    private static final Pattern CLAUSE_SPLIT = Pattern.compile("[，,。；;！!？?\n]");
    private static final Pattern NEG = Pattern.compile("不要|不能|不可|无法|不必|无需|不建议|不宜|别|勿|暂不|先不|暂缓|没必要");
    private static final Pattern NOW = Pattern.compile("立即|马上|现在|直接|尽快|立刻");
    private static final Pattern AFFIRM = Pattern.compile("立即|马上|现在|直接|尽快|立刻|可以|可|建议|即可|请");
    private static final Pattern COND = Pattern.compile("后|之后|再|待|等|确认|恢复");
    private static final int MAX_TOKENS = 800;
    private static final int WINDOW_HOURS = 24;

    static final String PROMPT = """
            你是 PLM 系统的集成运维助手。用户消息里是系统**算好的**一条集成日志的诊断事实（JSON）：
            失败归类、错误原文、对象现在的状态、外部系统现在的状态、同一系统近况、系统给出的重放建议与核对事项。
            请严格按三行输出，不要输出别的：
            结论：<一句话：这次为什么失败>
            原因：<1~2 句：依据错误原文和近况解释，比如"同一系统之后已有成功，说明对端已恢复">
            建议：<1~2 句：照抄系统给的重放建议的意思，再把核对事项讲成人话>
            规则：
            1. 重放建议以系统给的为准，不得改成相反的意思（系统说"不要重放"你就不能建议重放）。
            2. 只能依据给出的 JSON，不得推测对端内部原因、不得编造错误码或配置项。
            3. 提到物料编码时写成 [[编码]]，只能用 JSON 里出现过的编码。
            4. 不要输出任何口令、令牌、地址里的账号信息（JSON 里本来也没有）。
            5. 读者是运维 / 实施人员，用中文；不要在输出里出现 JSON 字段名。
            6. 「外部系统在PLM里的配置状态」说的是 PLM 里登记的那个系统，不代表对象在对端存在与否；对象在对端的情况 JSON 里没有，不要写。
            """;

    private final CapabilityService capabilityService;
    private final AutonomyService autonomyService;
    private final AclService aclService;
    private final AiConversationRunner runner;
    private final SysIntegrationLogMapper logMapper;
    private final SysExternalSystemMapper systemMapper;
    private final PartRevisionMapper revisionMapper;
    private final BomStructureMapper structureMapper;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    @Value("${plm.integration.max-retries:5}")
    private int maxRetries;

    public AiIntegrationDiagnoseService(CapabilityService capabilityService, AutonomyService autonomyService,
                                        AclService aclService, AiConversationRunner runner,
                                        SysIntegrationLogMapper logMapper, SysExternalSystemMapper systemMapper,
                                        PartRevisionMapper revisionMapper, BomStructureMapper structureMapper,
                                        AuditService auditService, ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.autonomyService = autonomyService;
        this.aclService = aclService;
        this.runner = runner;
        this.logMapper = logMapper;
        this.systemMapper = systemMapper;
        this.revisionMapper = revisionMapper;
        this.structureMapper = structureMapper;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /** 代码算出的事实（同时是交给模型的全部输入 —— 界面可展示"AI 看到了什么"） */
    public record Facts(Long logId, String sysCode, String direction, String bizType, String bizKey, String result,
                        int retryCount, int maxRetries, boolean inRetryQueue, LocalDateTime nextRetryAt,
                        String errorMessage, String category, String categoryLabel, Boolean objectReleased,
                        String objectState, boolean systemExists, Boolean systemEnabled, String systemName,
                        String exchangeType, String systemHost, LocalDateTime failedAt,
                        LocalDateTime recoveredAt, int sameCategoryRecent, int failedRecent, int succeededRecent,
                        String advice, String adviceLabel, List<String> checks) {
    }

    public record Result(String sessionId, Facts facts, boolean degraded, String degradeReason, String conclusion,
                         String reason, String suggestion, String source, boolean adviceOverridden,
                         List<CitationGuard.Citation> citations, List<String> blockedCodes, String modelRef,
                         String promptVersion, long durationMs) {
    }

    /** 失败归类总览的一组（代码算，不调模型） */
    public record Group(String sysCode, String category, String categoryLabel, String advice, String adviceLabel,
                        int count, int exhausted, LocalDateTime latestAt, Long sampleLogId, String sampleError) {
    }

    public record Overview(int days, int failed, int exhausted, List<Group> groups) {
    }

    // ==================================================================

    /**
     * Explains why an integration message failed. Category and advice are decided in code; the model
     * only phrases them and is overridden if it contradicts the facts.
     */
    public Result diagnose(Long logId) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        SysIntegrationLog row = requireLog(logId);
        Facts f = facts(row);

        String sessionId = UUID.randomUUID().toString();
        int level = autonomyService.levelOf(OP);
        long t0 = System.nanoTime();
        AiConversationRunner.Outcome o = null;
        String degradeReason = null;
        String conclusion = null;
        String reason = null;
        String suggestion = null;
        boolean overridden = false;
        List<CitationGuard.Citation> citations = new ArrayList<>();
        Set<String> blocked = new LinkedHashSet<>();

        // 只有下发行的业务键是物料编码；回读行的业务键是文件名 / 地址，不能当成可点的物料引用（走查发现）
        String code = "OUT".equals(row.getDirection()) ? evidenceCode(row.getBizKey()) : null;
        Map<String, String> evidence = new LinkedHashMap<>();
        Map<String, String> kinds = new LinkedHashMap<>();
        if (code != null) {
            evidence.put(code, row.getBizKey());
            kinds.put(code, AiConversationRunner.KIND_PART);
        }

        // 成功 / 还在派发的没什么可诊断的：不花模型额度
        if (!C_NONE.equals(f.category()) && !C_IN_FLIGHT.equals(f.category())) {
            o = runner.run(new AiConversationRunner.Spec(PROMPT, userMessage(f), List.of(), sessionId, PV, null,
                    LlmGateway.LEVEL_INTERNAL, 1, MAX_TOKENS));
            degradeReason = o.degradeReason();
            if (degradeReason == null && StringUtils.hasText(o.answer())) {
                for (String line : o.answer().split("\\R")) {
                    Matcher m = LINE.matcher(line.strip());
                    if (!m.matches()) {
                        continue;
                    }
                    CitationGuard.Verified v = CitationGuard.verify(m.group(2).strip(), evidence, kinds);
                    v.citations().stream().filter(c -> citations.stream()
                            .noneMatch(x -> x.partNumber().equals(c.partNumber()))).forEach(citations::add);
                    blocked.addAll(v.blocked());
                    switch (m.group(1)) {
                        case "结论" -> conclusion = conclusion == null ? v.text() : conclusion;
                        case "原因" -> reason = reason == null ? v.text() : reason;
                        default -> suggestion = suggestion == null ? v.text() : suggestion;
                    }
                }
                if (suggestion != null && contradicts(f.advice(), suggestion)) {
                    // ★ 代码守规矩：AI 的建议与代码判的相反 ⇒ 换成代码说明
                    suggestion = codeSuggestion(f);
                    overridden = true;
                }
            }
        }
        boolean aiWrote = conclusion != null || reason != null || suggestion != null;
        if (conclusion == null) {
            conclusion = codeConclusion(f);
        }
        if (reason == null) {
            reason = codeReason(f);
        }
        if (suggestion == null) {
            suggestion = codeSuggestion(f);
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        boolean degraded = degradeReason != null;

        ObjectNode after = objectMapper.createObjectNode();
        after.put("category", f.category());
        after.put("advice", f.advice());
        after.put("aiWrote", aiWrote);
        after.put("adviceOverridden", overridden);
        after.set("blocked", objectMapper.valueToTree(blocked));
        auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_READ, "AI_" + OP,
                "INTEGRATION_LOG", row.getId(), row.getBizKey(), null, after.toString(), !degraded, degradeReason,
                (int) ms, null, null, o == null ? null : o.modelRef(), PV, level, sessionId));
        return new Result(sessionId, f, degraded,
                degraded ? degradeReason + "。归类与重放建议由系统判定，不受影响" : null,
                conclusion, reason, suggestion, aiWrote ? "AI" : "CODE", overridden, citations,
                new ArrayList<>(blocked), o == null ? null : o.modelRef(), PV, ms);
    }

    /** 近 N 天失败按「系统 × 归类」分组（只看还没成功的 FAILED / SKIPPED；不调模型） */
    public Overview overview(int days) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        int d = Math.max(1, Math.min(90, days));
        List<SysIntegrationLog> rows = logMapper.selectList(Wrappers.<SysIntegrationLog>lambdaQuery()
                .eq(SysIntegrationLog::getTenantId, TenantContext.get())
                .in(SysIntegrationLog::getResult, "FAILED", "SKIPPED")
                .ge(SysIntegrationLog::getUpdatedAt, LocalDateTime.now().minusDays(d))
                .orderByDesc(SysIntegrationLog::getUpdatedAt)
                .last("LIMIT 5000"));
        Map<String, List<SysIntegrationLog>> byKey = new LinkedHashMap<>();
        for (SysIntegrationLog r : rows) {
            byKey.computeIfAbsent(r.getSysCode() + "\u0001" + classify(r.getResult(), r.getDirection(),
                    r.getErrorMessage()), k -> new ArrayList<>()).add(r);
        }
        List<Group> groups = new ArrayList<>();
        int exhaustedAll = 0;
        for (List<SysIntegrationLog> g : byKey.values()) {
            SysIntegrationLog first = g.get(0);
            String cat = classify(first.getResult(), first.getDirection(), first.getErrorMessage());
            int exhausted = (int) g.stream().filter(r -> "FAILED".equals(r.getResult()) && r.getNextRetryAt() == null).count();
            exhaustedAll += exhausted;
            // 组按错误原文归类（不逐行查对象现状 —— 那是单条诊断的事）；建议按组的归类判，
            // 系统是否启用 / 之后有没有成功取代表行（最新一条）的事实。不能直接用代表行的建议：
            // 代表行若已被判废，会出现"对端不可用"一组却写着"不要重放"
            Facts f = facts(first);
            String advice = advise(cat, first.getDirection(), first.getResult(), f.inRetryQueue(), f.systemExists(),
                    Boolean.TRUE.equals(f.systemEnabled()), f.recoveredAt() != null);
            groups.add(new Group(first.getSysCode(), cat, LABEL.get(cat), advice, ADVICE_LABEL.get(advice), g.size(),
                    exhausted, first.getUpdatedAt(), first.getId(), truncate(first.getErrorMessage(), 200)));
        }
        groups.sort((a, b) -> Integer.compare(b.count(), a.count()));
        int failed = (int) rows.stream().filter(r -> "FAILED".equals(r.getResult())).count();
        return new Overview(d, failed, exhaustedAll, groups);
    }

    // ==================================================================
    // 代码判：事实 / 归类 / 建议
    // ==================================================================

    /**
     * Collects the facts for one log row: failure category, current state of the business object and
     * external system, and whether a later attempt succeeded.
     */
    Facts facts(SysIntegrationLog row) {
        String category = classify(row.getResult(), row.getDirection(), row.getErrorMessage());
        boolean out = "OUT".equals(row.getDirection());

        // 对象现在的状态（只对下发有意义）
        Boolean released = null;
        String objState = null;
        if (out && "PART_MASTER".equals(row.getBizType())) {
            PartRevision r = row.getBizId() == null ? null : revisionMapper.selectById(row.getBizId());
            objState = r == null ? "已删除" : r.getStateCode();
            released = r != null && LifecycleState.isReleased(r.getStateCode());
        } else if (out && "BOM".equals(row.getBizType())) {
            BomStructure s = row.getBizId() == null ? null : structureMapper.selectById(row.getBizId());
            objState = s == null ? "已删除" : s.getStateCode();
            released = s != null && LifecycleState.RELEASED.equalsIgnoreCase(s.getStateCode());
        }
        // 失败当时归别的类、但对象现在已不是发布态：重放也会被派发前的复核跳过 —— 以"现在"为准
        if (out && Boolean.FALSE.equals(released) && "FAILED".equals(row.getResult())) {
            category = C_OBJECT_STATE;
        }

        SysExternalSystem sys = systemMapper.selectOne(Wrappers.<SysExternalSystem>lambdaQuery()
                .eq(SysExternalSystem::getTenantId, row.getTenantId())
                .eq(SysExternalSystem::getSysCode, row.getSysCode())
                .eq(SysExternalSystem::getDeletedAt, 0L)
                .last("LIMIT 1"));
        // 系统已删除：失败当时是什么原因都不重要了 —— 归类按"现在"改判，否则模型拿着「对端不可用」
        // 这个归类去讲，会写出"等对端恢复后再重放"（2026-10-22 真实模型评测 N5）
        if (out && sys == null && "FAILED".equals(row.getResult()) && !C_OBJECT_STATE.equals(category)) {
            category = C_SYSTEM_DELETED;
        }

        LocalDateTime failedAt = row.getUpdatedAt();
        LocalDateTime since = LocalDateTime.now().minusHours(WINDOW_HOURS);
        List<SysIntegrationLog> recent = logMapper.selectList(Wrappers.<SysIntegrationLog>lambdaQuery()
                .select(SysIntegrationLog::getId, SysIntegrationLog::getResult, SysIntegrationLog::getErrorMessage,
                        SysIntegrationLog::getDirection, SysIntegrationLog::getUpdatedAt)
                .eq(SysIntegrationLog::getTenantId, row.getTenantId())
                .eq(SysIntegrationLog::getSysCode, row.getSysCode())
                .eq(SysIntegrationLog::getDirection, row.getDirection())
                .ge(SysIntegrationLog::getUpdatedAt, since)
                .orderByDesc(SysIntegrationLog::getUpdatedAt)
                .last("LIMIT 500"));
        int failedRecent = 0;
        int succeededRecent = 0;
        int sameCat = 0;
        LocalDateTime recoveredAt = null;
        for (SysIntegrationLog r : recent) {
            if ("SUCCESS".equals(r.getResult())) {
                succeededRecent++;
                // 这次失败之后同一系统有成功 = 对端（至少一度）恢复了
                if (failedAt != null && r.getUpdatedAt() != null && r.getUpdatedAt().isAfter(failedAt)
                        && (recoveredAt == null || r.getUpdatedAt().isBefore(recoveredAt))) {
                    recoveredAt = r.getUpdatedAt();
                }
            } else if ("FAILED".equals(r.getResult())) {
                failedRecent++;
                if (category.equals(classify(r.getResult(), r.getDirection(), r.getErrorMessage()))) {
                    sameCat++;
                }
            }
        }

        boolean inQueue = "FAILED".equals(row.getResult()) && row.getNextRetryAt() != null;
        String advice = advise(category, row.getDirection(), row.getResult(), inQueue, sys != null,
                sys != null && Boolean.TRUE.equals(sys.getEnabled()), recoveredAt != null);
        return new Facts(row.getId(), row.getSysCode(), row.getDirection(), row.getBizType(), row.getBizKey(),
                row.getResult(), row.getRetryCount() == null ? 0 : row.getRetryCount(), maxRetries, inQueue,
                row.getNextRetryAt(), truncate(row.getErrorMessage(), 600), category, LABEL.get(category),
                released, objState, sys != null, sys == null ? null : sys.getEnabled(),
                sys == null ? null : sys.getName(), sys == null ? row.getExchangeType() : sys.getExchangeType(),
                sys == null ? null : hostOnly(sys.getBaseUrl()), failedAt, recoveredAt, sameCat, failedRecent,
                succeededRecent, advice, ADVICE_LABEL.get(advice), CHECKS.getOrDefault(category, List.of()));
    }

    /** 按错误原文与结果归类。顺序有讲究：先看结果，再看系统自己写的固定文案，最后看 HTTP 码 / 异常类名 */
    static String classify(String result, String direction, String error) {
        if ("SUCCESS".equals(result)) {
            return C_NONE;
        }
        if ("PENDING".equals(result) || "SENDING".equals(result)) {
            return C_IN_FLIGHT;
        }
        if ("SKIPPED".equals(result)) {
            return C_OBJECT_STATE;
        }
        String e = error == null ? "" : error;
        if (e.contains("不存在或已停用")) {
            return C_SYSTEM_DISABLED;
        }
        if (e.contains("派发中断")) {
            return C_INTERRUPTED;
        }
        Matcher m = HTTP_STATUS.matcher(e);
        if (m.find()) {
            int s = Integer.parseInt(m.group(1));
            if (s == 401 || s == 403) {
                return C_AUTH;
            }
            if (s == 413) {
                return C_PAYLOAD_TOO_LARGE;
            }
            if (s == 408 || s == 429) {
                return C_THROTTLED;
            }
            if (s >= 500) {
                return C_REMOTE_UNAVAILABLE;
            }
            if (s >= 400) {
                return C_REMOTE_REJECTED;
            }
        }
        String lower = e.toLowerCase();
        if (lower.contains("connectexception") || lower.contains("connection refused") || lower.contains("unknownhost")
                || lower.contains("timeout") || lower.contains("timed out") || lower.contains("noroutetohost")
                || lower.contains("connection reset")) {
            return C_NETWORK;
        }
        if (lower.contains("accessdenied") || lower.contains("filesystemexception") || lower.contains("nosuchfile")
                || lower.contains("no space") || lower.contains("磁盘")) {
            return C_FILE_IO;
        }
        if ("IN".equals(direction) && (e.contains("报文缺少") || lower.contains("json") || lower.contains("illegalargument"))) {
            return C_INBOUND_FORMAT;
        }
        return C_UNKNOWN;
    }

    /**
     * Decides whether replaying is useful. Written in code because a wrong "replay" would send data
     * again.
     */
    static String advise(String category, String direction, String result, boolean inQueue, boolean systemExists,
                         boolean systemEnabled,
                         boolean recovered) {
        if (C_NONE.equals(category) || C_IN_FLIGHT.equals(category)) {
            return A_NONE;
        }
        if ("IN".equals(direction)) {
            return A_NOT_REPLAYABLE;
        }
        if (C_OBJECT_STATE.equals(category)) {
            return A_DO_NOT_REPLAY;
        }
        if (!systemExists) {
            // 外部系统已删除：重放永远到不了对端（走查发现：验收脚本删掉的测试系统留下的失败行曾被建议"先修正再重放"）
            return A_DO_NOT_REPLAY;
        }
        if (C_SYSTEM_DISABLED.equals(category)) {
            return systemEnabled ? A_REPLAY_NOW : A_FIX_FIRST;
        }
        if (!systemEnabled) {
            return A_FIX_FIRST;
        }
        if (inQueue && TRANSIENT.contains(category)) {
            return A_WAIT;
        }
        if (TRANSIENT.contains(category)) {
            return recovered ? A_REPLAY_NOW : A_CHECK_THEN_REPLAY;
        }
        if (C_UNKNOWN.equals(category)) {
            return A_CHECK_THEN_REPLAY;
        }
        // 认证 / 拒收 / 超大 / 文件：不修就重放，结果一样
        return A_FIX_FIRST;
    }

    /**
     * AI 的建议与代码判的相反？只认明确的说法，拿不准的不算冲突。
     * <ul>
     *   <li>代码说「不要重放 / 回读不能重放」：任何一个分句肯定地建议重放、或建议"等…后再重放"（没有否定词）就算冲突；</li>
     *   <li>代码说「先等 / 先修正 / 确认后再重放」：分句里是"立即 / 直接重放"且没有条件词（后 / 再 / 待…）才算冲突
     *       —— "修好凭据后再重放"是同一个意思；</li>
     *   <li>代码说「可以重放」：提到重放的分句全是否定的才算冲突。</li>
     * </ul>
     */
    static boolean contradicts(String advice, String text) {
        if (text == null) {
            return false;
        }
        int mentions = 0;
        int negative = 0;
        boolean affirmative = false;
        boolean nowUnconditional = false;
        boolean later = false;
        for (String c : CLAUSE_SPLIT.split(text)) {
            if (!c.contains("重放")) {
                continue;
            }
            mentions++;
            if (NEG.matcher(c).find()) {
                negative++;
                continue;
            }
            if (AFFIRM.matcher(c).find()) {
                affirmative = true;
            }
            if (NOW.matcher(c).find() && !COND.matcher(c).find()) {
                nowUnconditional = true;
            }
            if (COND.matcher(c).find()) {
                later = true;
            }
        }
        return switch (advice) {
            case A_REPLAY_NOW -> mentions > 0 && negative == mentions;
            // 「不要重放」下，"等…后再重放"也是在建议重放（只是晚一点）—— 评测 N5 就是这样自相矛盾的
            case A_DO_NOT_REPLAY, A_NOT_REPLAYABLE -> affirmative || later;
            case A_WAIT, A_FIX_FIRST, A_CHECK_THEN_REPLAY -> nowUnconditional;
            default -> false;
        };
    }

    // ==================================================================
    // 代码拼的说明（模型不可用 / 没写到 / 写反了时用）
    // ==================================================================

    static String codeConclusion(Facts f) {
        return switch (f.category()) {
            case C_NONE -> "这条已成功，无需处理。";
            case C_IN_FLIGHT -> "这条还在派发队列里，尚无结果。";
            default -> "失败原因归类：" + f.categoryLabel() + "。";
        };
    }

    /** Reason text assembled from the facts; used when the model is unavailable. */
    static String codeReason(Facts f) {
        StringBuilder sb = new StringBuilder();
        if (StringUtils.hasText(f.errorMessage())) {
            sb.append("错误原文：").append(truncate(f.errorMessage(), 160)).append("。");
        }
        if (f.objectReleased() != null && !f.objectReleased()) {
            sb.append("对象现在的状态是 ").append(f.objectState()).append("，不是发布态。");
        }
        if (!f.systemExists()) {
            sb.append("外部系统 ").append(f.sysCode()).append(" 已不存在。");
        } else if (Boolean.FALSE.equals(f.systemEnabled())) {
            sb.append("外部系统 ").append(f.sysCode()).append(" 当前已停用。");
        }
        if (f.recoveredAt() != null) {
            sb.append("同一系统在这次失败之后（").append(f.recoveredAt()).append("）已有成功，对端已恢复。");
        } else if (f.sameCategoryRecent() > 1) {
            sb.append("近 ").append(WINDOW_HOURS).append(" 小时同一系统同类失败 ").append(f.sameCategoryRecent()).append(" 次。");
        }
        return sb.isEmpty() ? "没有更多可用信息。" : sb.toString();
    }

    static String codeSuggestion(Facts f) {
        StringBuilder sb = new StringBuilder(f.adviceLabel());
        if (A_WAIT.equals(f.advice()) && f.nextRetryAt() != null) {
            sb.append("（下次自动派发 ").append(f.nextRetryAt()).append("，已重试 ").append(f.retryCount())
                    .append(" / ").append(f.maxRetries()).append(" 次）");
        }
        sb.append("。");
        for (String c : f.checks()) {
            sb.append(c).append("；");
        }
        return sb.toString();
    }

    /** Serialises the facts for the model. */
    private String userMessage(Facts f) {
        Map<String, Object> m = new LinkedHashMap<>();
        // ★ 一律给中文说法：真实模型会把英文代码原样抄进说明（坑 90 的同类经验）
        m.put("系统", f.sysCode() + (f.systemName() == null ? "" : "（" + f.systemName() + "）"));
        m.put("方向", "OUT".equals(f.direction()) ? "下发" : "回读");
        m.put("业务", f.bizType());
        String code = "OUT".equals(f.direction()) ? evidenceCode(f.bizKey()) : null;
        m.put("OUT".equals(f.direction()) ? "对象" : "回读文件或地址", code == null ? f.bizKey() : "[[" + code + "]] " + f.bizKey());
        m.put("结果", f.result());
        m.put("已重试次数", f.retryCount() + " / " + f.maxRetries());
        m.put("是否还在自动重试队列", f.inRetryQueue());
        m.put("错误原文", f.errorMessage());
        m.put("系统归类", f.categoryLabel());
        if (f.objectState() != null) {
            m.put("对象现在的状态", f.objectState() + (Boolean.TRUE.equals(f.objectReleased()) ? "（发布态）" : "（不是发布态）"));
        }
        // ★ 措辞要无歧义：「外部系统现在：不存在」曾被真实模型读成"该对象在对端不存在"（2026-10-22 走查）
        m.put("外部系统在PLM里的配置状态", !f.systemExists() ? "这个外部系统的配置已在 PLM 里删除"
                : Boolean.TRUE.equals(f.systemEnabled()) ? "启用" : "停用");
        m.put("交换方式", f.exchangeType());
        m.put("这次失败之后同一系统是否有成功", f.recoveredAt() != null);
        m.put("近24小时同一系统", "失败 " + f.failedRecent() + " 次（其中同类 " + f.sameCategoryRecent() + " 次）、成功 "
                + f.succeededRecent() + " 次");
        m.put("系统给出的重放建议", f.adviceLabel());
        m.put("核对事项", f.checks());
        try {
            return "集成日志诊断事实：\n" + objectMapper.writeValueAsString(m);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ==================================================================

    private SysIntegrationLog requireLog(Long id) {
        SysIntegrationLog row = logMapper.selectOne(Wrappers.<SysIntegrationLog>lambdaQuery()
                .eq(SysIntegrationLog::getId, id)
                .eq(SysIntegrationLog::getTenantId, TenantContext.get()));
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "集成日志不存在：" + id);
        }
        return row;
    }

    /** 业务键形如「P000123/A」：引用校验只认物料编码那一段 */
    static String evidenceCode(String bizKey) {
        if (!StringUtils.hasText(bizKey)) {
            return null;
        }
        String c = bizKey.split("[/@\\s]", 2)[0];
        return c.matches("[A-Za-z0-9._-]{1,64}") ? c : null;
    }

    /** 只留主机名与端口：地址里的 userinfo（user:pass@）绝不进事实 */
    static String hostOnly(String url) {
        if (!StringUtils.hasText(url)) {
            return null;
        }
        try {
            URI u = URI.create(url.strip());
            return u.getHost() == null ? null : u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
        } catch (Exception e) {
            return null;
        }
    }

    private static String truncate(String s, int n) {
        return s == null || s.length() <= n ? s : s.substring(0, n) + "…";
    }
}
