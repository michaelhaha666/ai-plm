package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.BomSnapshot;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartErpProjection;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.domain.ProcessBomLine;
import com.aiplm.plm.core.domain.ProcessOperation;
import com.aiplm.plm.core.domain.ProcessRoute;
import com.aiplm.plm.core.domain.SysExternalSystem;
import com.aiplm.plm.core.domain.SysIntegrationLog;
import com.aiplm.plm.core.domain.SysObjectExtState;
import com.aiplm.plm.core.enums.LifecycleState;
import com.aiplm.plm.core.job.IntegrationEnqueuedEvent;
import com.aiplm.plm.core.mapper.BomSnapshotMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.ChangeAffectedItemMapper;
import com.aiplm.plm.core.mapper.ChangeItemMapper;
import com.aiplm.plm.core.mapper.PartErpProjectionMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.mapper.ProcessBomLineMapper;
import com.aiplm.plm.core.mapper.ProcessOperationMapper;
import com.aiplm.plm.core.mapper.ProcessRouteMapper;
import com.aiplm.plm.core.mapper.SysExternalSystemMapper;
import com.aiplm.plm.core.mapper.SysIntegrationLogMapper;
import com.aiplm.plm.core.mapper.SysObjectExtStateMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.IntegrationService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * ERP 集成实现。设计说明见接口注释；这里只记实现上的几个"为什么"。
 *
 * <ol>
 *   <li><b>入队方法不加 {@code @Transactional}、自己吞掉异常</b>：它们在发布事务里被调用。
 *       若做成事务代理方法，里面任何一个异常穿过代理边界都会把外层事务标成 rollback-only
 *       （即使调用方 catch 了，提交时照样回滚 —— docs/20 有这一坑），发布就被集成拖垮了。</li>
 *   <li><b>租户取对象自己的 {@code tenant_id}</b>，不读 {@code TenantContext}：
 *       定时扫描与派发跑在后台线程上，没有请求上下文。</li>
 *   <li><b>派发用 CAS 抢占</b>（{@code result} 从 PENDING/FAILED 改 SENDING，判影响行数），
 *       多实例同时派发也只有一个能发出去。</li>
 * </ol>
 */
@Slf4j
@Service
public class IntegrationServiceImpl implements IntegrationService {

    private static final String OUT = "OUT";
    private static final String IN = "IN";
    private static final String R_PENDING = "PENDING";
    private static final String R_SENDING = "SENDING";
    private static final String R_SUCCESS = "SUCCESS";
    private static final String R_FAILED = "FAILED";
    private static final String R_SKIPPED = "SKIPPED";
    private static final String T_PART_REVISION = "PART_REVISION";
    private static final String ERP_DOMAIN = "ERP";
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private final SysIntegrationLogMapper logMapper;
    private final SysExternalSystemMapper systemMapper;
    private final PartMapper partMapper;
    private final PartRevisionMapper revisionMapper;
    private final BomStructureMapper structureMapper;
    private final BomSnapshotMapper snapshotMapper;
    private final ChangeItemMapper changeItemMapper;
    private final ChangeAffectedItemMapper affectedMapper;
    private final PartErpProjectionMapper projectionMapper;
    private final SysObjectExtStateMapper extStateMapper;
    private final ProcessRouteMapper processRouteMapper;
    private final ProcessOperationMapper processOperationMapper;
    private final ProcessBomLineMapper processBomLineMapper;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher events;
    private final HttpClient http;

    @Value("${plm.integration.exchange-root:}")
    private String exchangeRoot;

    @Value("${plm.vault.root:var/vault}")
    private String vaultRoot;

    @Value("${plm.integration.max-retries:5}")
    private int maxRetries;

    @Value("${plm.integration.retry-base-seconds:60}")
    private long retryBaseSeconds;

    @Value("${plm.integration.http-timeout-ms:10000}")
    private long httpTimeoutMs;

    public IntegrationServiceImpl(SysIntegrationLogMapper logMapper, SysExternalSystemMapper systemMapper,
                                  PartMapper partMapper, PartRevisionMapper revisionMapper,
                                  BomStructureMapper structureMapper, BomSnapshotMapper snapshotMapper,
                                  ChangeItemMapper changeItemMapper, ChangeAffectedItemMapper affectedMapper,
                                  PartErpProjectionMapper projectionMapper, SysObjectExtStateMapper extStateMapper,
                                  ProcessRouteMapper processRouteMapper,
                                  ProcessOperationMapper processOperationMapper,
                                  ProcessBomLineMapper processBomLineMapper,
                                  AclService aclService, AuditService auditService, ObjectMapper objectMapper,
                                  ApplicationEventPublisher events) {
        this.logMapper = logMapper;
        this.systemMapper = systemMapper;
        this.partMapper = partMapper;
        this.revisionMapper = revisionMapper;
        this.structureMapper = structureMapper;
        this.snapshotMapper = snapshotMapper;
        this.changeItemMapper = changeItemMapper;
        this.affectedMapper = affectedMapper;
        this.projectionMapper = projectionMapper;
        this.extStateMapper = extStateMapper;
        this.processRouteMapper = processRouteMapper;
        this.processOperationMapper = processOperationMapper;
        this.processBomLineMapper = processBomLineMapper;
        this.aclService = aclService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.events = events;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    // ==================================================================
    // 入队（发布事务内调用，永不抛）
    // ==================================================================

    @Override
    public int enqueuePartRelease(Long partRevisionId) {
        try {
            int n = doEnqueuePart(partRevisionId);
            kick(n);
            return n;
        } catch (Exception e) {
            log.warn("物料下发入队失败（不影响发布，定时扫描会补）：revision={}", partRevisionId, e);
            return 0;
        }
    }

    @Override
    public int enqueueBomPublish(Long structureId) {
        try {
            int n = doEnqueueBom(structureId);
            kick(n);
            return n;
        } catch (Exception e) {
            log.warn("BOM 下发入队失败（不影响发布）：structure={}", structureId, e);
            return 0;
        }
    }

    /**
     * 工艺路线发布后的下发入队。
     *
     * <p><b>两类业务键、两个目标</b>：{@code PROCESS_ROUTE} 给 ERP（路线 + 工时定额），
     * {@code PBOM} 给 MES（作业指导的结构依据）。合成一条是错的 ——
     * 两边要的字段不一样，且任何一边接口故障不应把另一边也卡住。
     *
     * <p>幂等键带内容指纹（与 BOM 同一套）：同一条路线重复发布不产生第二条；
     * 内容真改了才是新的一次下发。
     */
    @Override
    public int enqueueProcessRoute(Long routeId) {
        try {
            int n = doEnqueueProcessRoute(routeId);
            kick(n);
            return n;
        } catch (Exception e) {
            log.warn("工艺路线下发入队失败（不影响发布）：route={}", routeId, e);
            return 0;
        }
    }

    @Override
    public int enqueueChangeClose(Long changeId) {        try {
            ChangeItem item = changeItemMapper.selectById(changeId);
            if (item == null) {
                return 0;
            }
            List<ChangeAffectedItem> rows = affectedMapper.selectList(Wrappers.<ChangeAffectedItem>lambdaQuery()
                    .eq(ChangeAffectedItem::getChangeId, changeId)
                    .eq(ChangeAffectedItem::getTargetType, T_PART_REVISION));
            Set<Long> revIds = new LinkedHashSet<>();
            for (ChangeAffectedItem a : rows) {
                // 执行后的"结果版本"：升版 → 新大版本；改号 → 新物料的版本；其余 → 原版本
                Long rid = a.getNewRevisionId() != null ? a.getNewRevisionId()
                        : a.getNewTargetId() != null ? a.getNewTargetId() : a.getTargetId();
                if (rid != null) {
                    revIds.add(rid);
                }
            }
            int n = 0;
            for (Long rid : revIds) {
                // ★ 只发发布态（UC-CHG-05 AC-3）：判废的旧版、仍在工作中的对象一律不发
                n += doEnqueuePart(rid);
                BomStructure s = structureMapper.selectOne(Wrappers.<BomStructure>lambdaQuery()
                        .eq(BomStructure::getParentPartRevisionId, rid)
                        .eq(BomStructure::getStateCode, LifecycleState.RELEASED)
                        .last("LIMIT 1"));
                if (s != null) {
                    n += doEnqueueBom(s.getId());
                }
            }
            log.info("ECO {} 关闭：受影响 {} 个版本，入队 {} 条下发", item.getChangeNo(), revIds.size(), n);
            kick(n);
            return n;
        } catch (Exception e) {
            log.warn("ECO 关闭下发入队失败（不影响关闭）：change={}", changeId, e);
            return 0;
        }
    }

    @Override
    public ScanResultVO scanReleased() {
        List<PartRevision> revs = revisionMapper.selectList(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getLatest, Boolean.TRUE)
                .eq(PartRevision::getStateCode, LifecycleState.RELEASED));
        int n = 0;
        for (PartRevision r : revs) {
            try {
                n += doEnqueuePart(r.getId());
            } catch (Exception e) {
                log.warn("扫描入队失败：revision={}", r.getId(), e);
            }
        }
        kick(n);
        return new ScanResultVO(revs.size(), n);
    }

    /** Queues a released part revision for each subscribed system. */
    private int doEnqueuePart(Long partRevisionId) throws IOException {
        PartRevision rev = revisionMapper.selectById(partRevisionId);
        if (rev == null || !LifecycleState.isReleased(rev.getStateCode())) {
            return 0;
        }
        Part part = partMapper.selectById(rev.getPartId());
        if (part == null || part.getDeletedAt() == null || part.getDeletedAt() != 0L) {
            return 0;
        }
        int n = 0;
        for (SysExternalSystem sys : receivers(rev.getTenantId(), PART_MASTER)) {
            String idem = PART_MASTER + ":" + part.getPartNumber() + ":" + rev.getRevision();
            if (queued(sys, idem)) {
                continue;
            }
            String payload = objectMapper.writeValueAsString(partPayload(part, rev, sys.getSysCode()));
            n += insert(rev.getTenantId(), sys, PART_MASTER, rev.getId(), part.getPartNumber() + "/" + rev.getRevision(),
                    idem, payload);
        }
        return n;
    }

    /** Queues a published BOM for each subscribed system, once for each content change. */
    private int doEnqueueBom(Long structureId) throws IOException {
        BomStructure s = structureMapper.selectById(structureId);
        if (s == null || !LifecycleState.RELEASED.equalsIgnoreCase(s.getStateCode()) || s.getContentHash() == null) {
            return 0;
        }
        PartRevision rev = revisionMapper.selectById(s.getParentPartRevisionId());
        Part part = rev == null ? null : partMapper.selectById(rev.getPartId());
        if (part == null) {
            return 0;
        }
        BomSnapshot snap = snapshotMapper.selectOne(Wrappers.<BomSnapshot>lambdaQuery()
                .eq(BomSnapshot::getStructureId, structureId).last("LIMIT 1"));
        int n = 0;
        for (SysExternalSystem sys : receivers(s.getTenantId(), BOM)) {
            // 幂等键带内容指纹：重复发布同一内容 ⇒ 同一个键 ⇒ 不产生第二条（UC-BOM-04 AC-4）；
            // 内容真变了才是新的一次下发
            String idem = BOM + ":" + s.getId() + ":"
                    + s.getContentHash().substring(0, Math.min(32, s.getContentHash().length()));
            if (queued(sys, idem)) {
                if (idem.equals(baseKeyOfLatestBom(sys, s.getId(), idem.length()))) {
                    continue;
                }
                // Content went A -> B -> A: the receiver currently holds B, so A has to be sent again.
                // The publish time keeps the key unique and still collapses repeated calls for one publish.
                idem = idem + ":" + s.getPublishedAt();
                if (queued(sys, idem)) {
                    continue;
                }
            }
            ObjectNode p = objectMapper.createObjectNode();
            p.put("bizType", BOM);
            p.put("parentPartNumber", part.getPartNumber());
            p.put("parentRevision", rev.getRevision());
            p.put("viewCode", s.getViewCode());
            p.put("contentHash", s.getContentHash());
            p.put("publishedAt", String.valueOf(s.getPublishedAt()));
            p.set("snapshot", snap == null ? null : objectMapper.readTree(snap.getSnapshotJson()));
            n += insert(s.getTenantId(), sys, BOM, s.getId(),
                    part.getPartNumber() + "/" + rev.getRevision() + "/" + s.getViewCode(),
                    idem, objectMapper.writeValueAsString(p));
        }
        return n;
    }

    /** Queues a released process route with its operations and materials. */
    private int doEnqueueProcessRoute(Long routeId) throws IOException {
        ProcessRoute r = processRouteMapper.selectById(routeId);
        if (r == null || !LifecycleState.RELEASED.equalsIgnoreCase(r.getStateCode())
                || r.getContentHash() == null) {
            return 0;
        }
        PartRevision rev = revisionMapper.selectById(r.getPartRevisionId());
        Part part = rev == null ? null : partMapper.selectById(rev.getPartId());
        if (part == null) {
            return 0;
        }
        List<ProcessOperation> ops = processOperationMapper.selectList(
                Wrappers.<ProcessOperation>lambdaQuery()
                        .eq(ProcessOperation::getRouteId, routeId)
                        .eq(ProcessOperation::getDeletedAt, 0L)
                        .orderByAsc(ProcessOperation::getOpNo));
        List<ProcessBomLine> lines = processBomLineMapper.selectList(
                Wrappers.<ProcessBomLine>lambdaQuery()
                        .eq(ProcessBomLine::getRouteId, routeId)
                        .eq(ProcessBomLine::getDeletedAt, 0L)
                        .orderByAsc(ProcessBomLine::getOperationId)
                        .orderByAsc(ProcessBomLine::getLineNumber));
        String hash = r.getContentHash().substring(0, Math.min(32, r.getContentHash().length()));
        int n = 0;

        // ① 路线 + 工时 → ERP
        if (!ops.isEmpty()) {
            ObjectNode p = objectMapper.createObjectNode();
            p.put("bizType", PROCESS_ROUTE);
            p.put("routeCode", r.getRouteCode());
            p.put("routeName", r.getRouteName());
            p.put("routeType", r.getRouteType());
            p.put("siteCode", r.getSiteCode());
            p.put("versionLabel", r.getVersionLabel());
            p.put("partNumber", part.getPartNumber());
            p.put("revision", rev.getRevision());
            p.put("contentHash", r.getContentHash());
            ArrayNode arr = p.putArray("operations");
            for (ProcessOperation op : ops) {
                ObjectNode o = arr.addObject();
                o.put("opNo", op.getOpNo());
                o.put("opName", op.getOpName());
                o.put("opType", op.getOpType());
                o.put("workCenterCode", op.getWorkCenterCode());
                o.put("setupTimeMin", op.getSetupTimeMin());
                o.put("runTimeMin", op.getRunTimeMin());
                o.put("batchSize", op.getBatchSize());
                // Tc 是算出来的：ERP 拿到的和 PLM 页面上看到的是同一个公式的结果
                o.put("tcMin", tcOf(op));
                o.put("isKeyOp", op.getIsKeyOp());
                o.put("isInspectionOp", op.getIsInspectionOp());
            }
            for (SysExternalSystem sys : receivers(r.getTenantId(), PROCESS_ROUTE)) {
                String idem = PROCESS_ROUTE + ":" + r.getRouteCode() + ":" + r.getVersionLabel() + ":" + hash;
                if (queued(sys, idem)) {
                    continue;
                }
                n += insert(r.getTenantId(), sys, PROCESS_ROUTE, r.getId(),
                        r.getRouteCode() + "/" + r.getVersionLabel(),
                        idem, objectMapper.writeValueAsString(p));
            }
        }

        // ② PBOM 结构 → MES
        if (!lines.isEmpty()) {
            Map<Long, String> opNoById = new java.util.HashMap<>();
            ops.forEach(o -> opNoById.put(o.getId(), o.getOpNo()));
            ObjectNode p = objectMapper.createObjectNode();
            p.put("bizType", PBOM);
            p.put("routeCode", r.getRouteCode());
            p.put("versionLabel", r.getVersionLabel());
            p.put("partNumber", part.getPartNumber());
            p.put("revision", rev.getRevision());
            p.put("contentHash", r.getContentHash());
            ArrayNode arr = p.putArray("lines");
            for (ProcessBomLine l : lines) {
                ObjectNode o = arr.addObject();
                o.put("opNo", opNoById.get(l.getOperationId()));
                o.put("lineNumber", l.getLineNumber());
                o.put("childPartId", l.getChildPartId());
                o.put("quantity", l.getQuantity());
                o.put("unit", l.getUnit());
                o.put("scrapRate", l.getScrapRate());
                o.put("itemRole", l.getItemRole());
                o.put("findNumber", l.getFindNumber());
            }
            for (SysExternalSystem sys : receivers(r.getTenantId(), PBOM)) {
                String idem = PBOM + ":" + r.getId() + ":" + hash;
                if (queued(sys, idem)) {
                    continue;
                }
                n += insert(r.getTenantId(), sys, PBOM, r.getId(),
                        r.getRouteCode() + "/" + r.getVersionLabel(),
                        idem, objectMapper.writeValueAsString(p));
            }
        }
        return n;
    }

    /** 单件累计工时 Tc = Tp + Te / n（与 ProcessRouteServiceImpl 同一公式） */
    private static BigDecimal tcOf(ProcessOperation op) {
        BigDecimal tp = op.getRunTimeMin() == null ? BigDecimal.ZERO : op.getRunTimeMin();
        BigDecimal te = op.getSetupTimeMin() == null ? BigDecimal.ZERO : op.getSetupTimeMin();
        int n = op.getBatchSize() == null || op.getBatchSize() < 1 ? 1 : op.getBatchSize();
        return tp.add(te.divide(BigDecimal.valueOf(n), 6, RoundingMode.HALF_UP))
                .setScale(2, RoundingMode.HALF_UP);
    }

    private ObjectNode partPayload(Part part, PartRevision rev, String targetSys) {        ObjectNode p = objectMapper.createObjectNode();
        p.put("bizType", PART_MASTER);
        p.put("partNumber", part.getPartNumber());
        p.put("name", part.getName());
        p.put("revision", rev.getRevision());
        p.put("unit", part.getUnit());
        p.put("sourceType", part.getSourceType());
        p.put("partCategory", part.getPartCategory());
        p.put("drawingNo", part.getDrawingNo());
        p.put("material", part.getMaterialText());
        p.put("stateCode", rev.getStateCode());
        p.put("releasedAt", rev.getReleasedAt() == null ? null : rev.getReleasedAt().toString());
        p.put("revisionReason", rev.getRevisionReason());
        // ★ 回读来的外部事实只转发给"别的"系统：数据来源就是目标系统时一律跳过（UC-INT-02 AC-3）——
        //   把 ERP 的成本再"下发"回 ERP，等于用 PLM 里的旧值去覆盖 ERP 自己刚改过的新值。
        ArrayNode ext = objectMapper.createArrayNode();
        for (PartErpProjection pr : projectionMapper.selectList(Wrappers.<PartErpProjection>lambdaQuery()
                .eq(PartErpProjection::getPartId, part.getId()))) {
            if (targetSys.equalsIgnoreCase(pr.getSourceSystem())) {
                continue;
            }
            ObjectNode o = ext.addObject();
            o.put("sourceSystem", pr.getSourceSystem());
            o.put("stdCost", pr.getStdCost());
            o.put("currency", pr.getCurrency());
            o.put("stockQty", pr.getStockQty());
        }
        if (!ext.isEmpty()) {
            p.set("externalFacts", ext);
        }
        return p;
    }

    private List<SysExternalSystem> receivers(Long tenantId, String bizType) {
        return systemMapper.selectList(Wrappers.<SysExternalSystem>lambdaQuery()
                        .eq(SysExternalSystem::getTenantId, tenantId)
                        .eq(SysExternalSystem::getEnabled, Boolean.TRUE)
                        .eq(SysExternalSystem::getDeletedAt, 0L)
                        .isNotNull(SysExternalSystem::getOutboundBizTypes))
                .stream()
                .filter(s -> Arrays.stream(s.getOutboundBizTypes().split(",")).map(String::trim)
                        .anyMatch(bizType::equalsIgnoreCase))
                .toList();
    }

    /** Idempotency key of the newest outbound message for this BOM, cut to the part without the publish time. */
    private String baseKeyOfLatestBom(SysExternalSystem sys, Long structureId, int baseLength) {
        SysIntegrationLog last = logMapper.selectOne(Wrappers.<SysIntegrationLog>lambdaQuery()
                .select(SysIntegrationLog::getIdemKey)
                .eq(SysIntegrationLog::getSysCode, sys.getSysCode())
                .eq(SysIntegrationLog::getDirection, OUT)
                .eq(SysIntegrationLog::getBizType, BOM)
                .eq(SysIntegrationLog::getBizId, structureId)
                .orderByDesc(SysIntegrationLog::getId)
                .last("LIMIT 1"));
        String key = last == null ? null : last.getIdemKey();
        return key == null || key.length() <= baseLength ? key : key.substring(0, baseLength);
    }

    /**
     * 这个幂等键是否已经入过队（纯索引命中：`uk_il_idem(sys_code, idem_key)`）。
     *
     * <p>★ 为什么要在**构造报文之前**问一句（2026-11-08 实测）：`insert()` 用的是
     * {@code INSERT IGNORE}，撞唯一键时**整行仍要拼一遍**——包括 `payload_json`
     * （BOM 报文可达 MB 级）。夜间 {@link #scanReleased()} 会把**全库**已发布版本过一遍，
     * 在回归库（3600+ 个已发布版本）上实测 **174s 且 enqueued=0**：时间全花在
     * "拼一个 MB 级报文 → 插进去 → 被唯一键丢掉"上。先查一次幂等键（走索引，微秒级）
     * 就能整段跳过；小库看不出差别，客户库上就是一个跑不完的夜间任务。
     *
     * <p>并发下两个线程可能都查到"没有"：最终仍由 `INSERT IGNORE` + 唯一键兜底，
     * 语义不变（仍是"同一幂等键只有一条"）。
     */
    private boolean queued(SysExternalSystem sys, String idemKey) {
        Long n = logMapper.selectCount(Wrappers.<SysIntegrationLog>lambdaQuery()
                .eq(SysIntegrationLog::getSysCode, sys.getSysCode())
                .eq(SysIntegrationLog::getIdemKey, idemKey));
        return n != null && n > 0;
    }

    /**
     * Writes one outbox row. A duplicate key means another thread queued the same message, which is
     * not an error.
     */
    private int insert(Long tenantId, SysExternalSystem sys, String bizType, Long bizId, String bizKey,
                       String idemKey, String payload) {
        SysIntegrationLog row = new SysIntegrationLog();
        row.setId(IdWorker.getId());
        row.setTenantId(tenantId);
        row.setSysCode(sys.getSysCode());
        row.setDirection(OUT);
        row.setExchangeType(sys.getExchangeType());
        row.setBizType(bizType);
        row.setBizId(bizId);
        row.setBizKey(bizKey);
        row.setIdemKey(idemKey);
        row.setPayloadJson(payload);
        row.setResult(R_PENDING);
        row.setRetryCount(0);
        row.setNextRetryAt(LocalDateTime.now());
        Long uid = UserContext.get() == UserContext.SYSTEM_USER_ID ? null : UserContext.get();
        row.setCreatedBy(uid);
        row.setUpdatedBy(uid);
        return logMapper.insertIgnore(row);
    }

    private void kick(int n) {
        if (n > 0) {
            events.publishEvent(new IntegrationEnqueuedEvent(n));
        }
    }

    // ==================================================================
    // 派发
    // ==================================================================

    @Override
    public int dispatchDue(int batchSize) {
        // ★ 排队查询不带报文列：BOM 报文可达 MB 级（一份 3000 行 BOM 的快照约 1.5MB），
        //   带着它 ORDER BY 会撑爆 MySQL 的 sort buffer（实测 "Out of sort memory"），
        //   于是派发器整轮失败、列表页 500。报文在抢占成功后按主键单取。
        List<SysIntegrationLog> due = logMapper.selectList(Wrappers.<SysIntegrationLog>lambdaQuery()
                .select(SysIntegrationLog.class, f -> !"payload_json".equals(f.getColumn()))
                .eq(SysIntegrationLog::getDirection, OUT)
                .in(SysIntegrationLog::getResult, R_PENDING, R_FAILED)
                .isNotNull(SysIntegrationLog::getNextRetryAt)
                .le(SysIntegrationLog::getNextRetryAt, LocalDateTime.now())
                .orderByAsc(SysIntegrationLog::getNextRetryAt)
                .last("LIMIT " + Math.max(1, batchSize)));
        int n = 0;
        for (SysIntegrationLog row : due) {
            int claimed = logMapper.update(null, Wrappers.<SysIntegrationLog>lambdaUpdate()
                    .eq(SysIntegrationLog::getId, row.getId())
                    .eq(SysIntegrationLog::getResult, row.getResult())
                    .set(SysIntegrationLog::getResult, R_SENDING));
            if (claimed == 0) {
                continue;   // 被别的派发器抢走了
            }
            n++;
            try {
                TenantContext.set(row.getTenantId());
                SysIntegrationLog full = logMapper.selectById(row.getId());
                row.setPayloadJson(full == null ? null : full.getPayloadJson());
                sendOne(row);
            } catch (Exception e) {
                log.error("派发集成日志 {} 时发生意外异常", row.getId(), e);
                fail(row, "派发器异常：" + e, 0);
            } finally {
                TenantContext.clear();
            }
        }
        return n;
    }

    /** Sends one claimed message and records the result, including the next retry time on failure. */
    private void sendOne(SysIntegrationLog row) {
        long t0 = System.currentTimeMillis();
        String notReleased = stillReleasedProblem(row);
        if (notReleased != null) {
            logMapper.update(null, Wrappers.<SysIntegrationLog>lambdaUpdate()
                    .eq(SysIntegrationLog::getId, row.getId())
                    .set(SysIntegrationLog::getResult, R_SKIPPED)
                    .set(SysIntegrationLog::getErrorMessage, notReleased)
                    .set(SysIntegrationLog::getNextRetryAt, null));
            return;
        }
        SysExternalSystem sys = systemMapper.selectOne(Wrappers.<SysExternalSystem>lambdaQuery()
                .eq(SysExternalSystem::getTenantId, row.getTenantId())
                .eq(SysExternalSystem::getSysCode, row.getSysCode())
                .eq(SysExternalSystem::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (sys == null || !Boolean.TRUE.equals(sys.getEnabled())) {
            fail(row, "外部系统 " + row.getSysCode() + " 不存在或已停用", (int) (System.currentTimeMillis() - t0));
            return;
        }
        try {
            String ref = "FILE".equalsIgnoreCase(sys.getExchangeType())
                    ? writeOutboxFile(sys, row)
                    : postApi(sys, row);
            logMapper.update(null, Wrappers.<SysIntegrationLog>lambdaUpdate()
                    .eq(SysIntegrationLog::getId, row.getId())
                    .set(SysIntegrationLog::getResult, R_SUCCESS)
                    .set(SysIntegrationLog::getExchangeType, sys.getExchangeType())
                    .set(SysIntegrationLog::getExchangeRef, truncate(ref, 500))
                    .set(SysIntegrationLog::getErrorMessage, null)
                    .set(SysIntegrationLog::getNextRetryAt, null)
                    .set(SysIntegrationLog::getDurationMs, (int) (System.currentTimeMillis() - t0)));
        } catch (Exception e) {
            fail(row, e.getClass().getSimpleName() + ": " + e.getMessage(), (int) (System.currentTimeMillis() - t0));
        }
    }

    /** 派发前再判一次发布态：入队到派发之间对象可能被判废（UC-INT-01 AC-3） */
    private String stillReleasedProblem(SysIntegrationLog row) {
        if (PART_MASTER.equals(row.getBizType())) {
            PartRevision r = revisionMapper.selectById(row.getBizId());
            if (r == null || !LifecycleState.isReleased(r.getStateCode())) {
                return "对象已不是发布态（" + (r == null ? "已删除" : r.getStateCode()) + "），不下发";
            }
        } else if (BOM.equals(row.getBizType())) {
            BomStructure s = structureMapper.selectById(row.getBizId());
            if (s == null || !LifecycleState.RELEASED.equalsIgnoreCase(s.getStateCode())) {
                return "BOM 已不是发布态（" + (s == null ? "已删除" : s.getStateCode()) + "），不下发";
            }
        } else if (PROCESS_ROUTE.equals(row.getBizType()) || PBOM.equals(row.getBizType())) {
            // 入队到派发之间路线可能被判废（RELEASED → OBSOLETE），
            // 那时把工艺下发给车间等于让车间按废弃工艺生产 —— 必须拦在派发前
            ProcessRoute r = processRouteMapper.selectById(row.getBizId());
            if (r == null || !LifecycleState.RELEASED.equalsIgnoreCase(r.getStateCode())) {
                return "工艺路线已不是发布态（" + (r == null ? "已删除" : r.getStateCode()) + "），不下发";
            }
        }
        return null;
    }

    /** 失败：重试次数 +1；没到上限 ⇒ 按指数退避排进重试队列；到上限 ⇒ 出队（next_retry_at=NULL）等人工重放 */
    private void fail(SysIntegrationLog row, String error, int durationMs) {
        int tries = (row.getRetryCount() == null ? 0 : row.getRetryCount()) + 1;
        LocalDateTime next = null;
        String msg = error;
        if (tries < maxRetries) {
            long delay = Math.min(3600L, retryBaseSeconds * (1L << Math.min(10, tries - 1)));
            next = LocalDateTime.now().plusSeconds(delay);
        } else {
            msg = "已达最大重试次数 " + maxRetries + "，等待人工重放。最后一次错误：" + error;
        }
        logMapper.update(null, Wrappers.<SysIntegrationLog>lambdaUpdate()
                .eq(SysIntegrationLog::getId, row.getId())
                .set(SysIntegrationLog::getResult, R_FAILED)
                .set(SysIntegrationLog::getRetryCount, tries)
                .set(SysIntegrationLog::getNextRetryAt, next)
                .set(SysIntegrationLog::getErrorMessage, truncate(msg, 1000))
                .set(SysIntegrationLog::getDurationMs, durationMs));
    }

    /**
     * Writes the message to the exchange folder under a temporary name, then renames it so that
     * readers never see a partial file.
     */
    private String writeOutboxFile(SysExternalSystem sys, SysIntegrationLog row) throws IOException {
        Path out = exchangeDir(sys).resolve("out");
        Files.createDirectories(out);
        String name = row.getBizType() + "_" + row.getBizKey().replaceAll("[^A-Za-z0-9._-]", "_")
                + "_" + row.getId() + ".json";
        // 先写临时文件再原子改名：对方的文件监听不会读到半个文件
        Path tmp = out.resolve(name + ".tmp");
        ObjectNode env = objectMapper.createObjectNode();
        env.put("logId", String.valueOf(row.getId()));
        env.put("idemKey", row.getIdemKey());
        env.put("sysCode", row.getSysCode());
        env.put("generatedAt", LocalDateTime.now().toString());
        env.set("data", objectMapper.readTree(row.getPayloadJson()));
        Files.writeString(tmp, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(env),
                StandardCharsets.UTF_8);
        Files.move(tmp, out.resolve(name), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return name;
    }

    private String postApi(SysExternalSystem sys, SysIntegrationLog row) throws IOException, InterruptedException {
        String url = sys.getBaseUrl().replaceAll("/+$", "") + "/plm/" + row.getBizType();
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(httpTimeoutMs))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("X-Idempotency-Key", row.getIdemKey() == null ? String.valueOf(row.getId()) : row.getIdemKey())
                .POST(HttpRequest.BodyPublishers.ofString(row.getPayloadJson(), StandardCharsets.UTF_8));
        authorize(b, sys);
        HttpResponse<String> resp = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() / 100 != 2) {
            throw new IOException("HTTP " + resp.statusCode() + " " + truncate(resp.body(), 300));
        }
        return "HTTP " + resp.statusCode() + " " + truncate(resp.body(), 200);
    }

    private static void authorize(HttpRequest.Builder b, SysExternalSystem sys) {
        String secret = sys.getAuthSecret();
        if ("BASIC".equalsIgnoreCase(sys.getAuthType()) && secret != null) {
            String raw = (sys.getAuthUsername() == null ? "" : sys.getAuthUsername()) + ":" + secret;
            b.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8)));
        } else if (("TOKEN".equalsIgnoreCase(sys.getAuthType()) || "OAUTH2".equalsIgnoreCase(sys.getAuthType()))
                && secret != null) {
            b.header("Authorization", "Bearer " + secret);
        }
    }

    private Path exchangeDir(SysExternalSystem sys) {
        if (StringUtils.hasText(sys.getExchangeDir())) {
            return Path.of(sys.getExchangeDir()).toAbsolutePath().normalize();
        }
        Path root = StringUtils.hasText(exchangeRoot)
                ? Path.of(exchangeRoot)
                // 与文件仓库并排放：var/vault → var/exchange（同一套"绝对路径"理由，见坑 18）
                : Path.of(vaultRoot).toAbsolutePath().normalize().getParent().resolve("exchange");
        return root.toAbsolutePath().normalize().resolve(sys.getSysCode());
    }

    @Override
    public int recoverStale(int minutes) {
        return logMapper.update(null, Wrappers.<SysIntegrationLog>lambdaUpdate()
                .eq(SysIntegrationLog::getResult, R_SENDING)
                .lt(SysIntegrationLog::getUpdatedAt, LocalDateTime.now().minusMinutes(minutes))
                .set(SysIntegrationLog::getResult, R_FAILED)
                .set(SysIntegrationLog::getNextRetryAt, LocalDateTime.now())
                .set(SysIntegrationLog::getErrorMessage, "派发中断（进程退出），已放回队列"));
    }

    // ==================================================================
    // 回读（UC-INT-02）
    // ==================================================================

    @Override
    public List<PullResultVO> pullAll() {
        List<SysExternalSystem> systems = systemMapper.selectList(Wrappers.<SysExternalSystem>lambdaQuery()
                .eq(SysExternalSystem::getEnabled, Boolean.TRUE)
                .eq(SysExternalSystem::getInboundEnabled, Boolean.TRUE)
                .eq(SysExternalSystem::getDeletedAt, 0L));
        List<PullResultVO> out = new ArrayList<>();
        for (SysExternalSystem sys : systems) {
            try {
                TenantContext.set(sys.getTenantId());
                out.add(pullOne(sys));
            } finally {
                TenantContext.clear();
            }
        }
        return out;
    }

    /**
     * Reads inbound data of one system. Each file ends up in the done or error folder; a system with
     * an API is queried over HTTP.
     */
    private PullResultVO pullOne(SysExternalSystem sys) {
        int files = 0;
        int[] acc = new int[4];   // items, upserted, unknown, extStates
        String error = null;
        try {
            if ("FILE".equalsIgnoreCase(sys.getExchangeType())) {
                Path in = exchangeDir(sys).resolve("in");
                Files.createDirectories(in);
                Path done = in.resolve("done");
                Path bad = in.resolve("error");
                List<Path> list = new ArrayList<>();
                try (DirectoryStream<Path> ds = Files.newDirectoryStream(in, "*.json")) {
                    ds.forEach(list::add);
                }
                list.sort(null);
                for (Path f : list) {
                    files++;
                    long t0 = System.currentTimeMillis();
                    try {
                        JsonNode root = objectMapper.readTree(Files.readString(f, StandardCharsets.UTF_8));
                        int[] r = applyItems(sys, root);
                        for (int i = 0; i < 4; i++) {
                            acc[i] += r[i];
                        }
                        inboundLog(sys, f.getFileName().toString(), R_SUCCESS, null, r, t0);
                        Files.createDirectories(done);
                        Files.move(f, done.resolve(TS.format(LocalDateTime.now()) + "_" + f.getFileName()),
                                StandardCopyOption.REPLACE_EXISTING);
                    } catch (Exception e) {
                        inboundLog(sys, f.getFileName().toString(), R_FAILED, e.toString(), new int[4], t0);
                        Files.createDirectories(bad);
                        Files.move(f, bad.resolve(TS.format(LocalDateTime.now()) + "_" + f.getFileName()),
                                StandardCopyOption.REPLACE_EXISTING);
                        error = "文件 " + f.getFileName() + " 解析失败：" + e.getMessage();
                    }
                }
            } else {
                long t0 = System.currentTimeMillis();
                String url = sys.getBaseUrl().replaceAll("/+$", "") + "/plm/" + PART_COST;
                HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofMillis(httpTimeoutMs)).GET();
                authorize(b, sys);
                try {
                    HttpResponse<String> resp = http.send(b.build(),
                            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    if (resp.statusCode() / 100 != 2) {
                        throw new IOException("HTTP " + resp.statusCode());
                    }
                    int[] r = applyItems(sys, objectMapper.readTree(resp.body()));
                    acc = r;
                    inboundLog(sys, url, R_SUCCESS, null, r, t0);
                } catch (Exception e) {
                    inboundLog(sys, url, R_FAILED, e.toString(), new int[4], t0);
                    error = e.toString();
                }
            }
        } catch (IOException e) {
            error = e.toString();
        }
        return new PullResultVO(sys.getSysCode(), sys.getExchangeType(), files, acc[0], acc[1], acc[2], acc[3], error);
    }

    /**
     * 落投影。返回 [条目数, 写入投影数, 未知物料数, 外部状态写入/清除数]。
     *
     * <p>★ 采购状态写 {@code sys_object_ext_state(domain=ERP)}，<b>不碰</b> PLM 自己的生命周期状态 ——
     * 于是"PLM 设计中 + ERP 采购停用"这种组合能原样并存（UC-INT-02 AC-2）。
     */
    private int[] applyItems(SysExternalSystem sys, JsonNode root) {
        JsonNode items = root.has("items") ? root.get("items") : root;
        int[] r = new int[4];
        if (items == null || !items.isArray()) {
            throw new IllegalArgumentException("报文缺少 items 数组");
        }
        LocalDateTime now = LocalDateTime.now();
        for (JsonNode it : items) {
            r[0]++;
            String pn = text(it, "partNumber");
            Part part = pn == null ? null : partMapper.selectOne(Wrappers.<Part>lambdaQuery()
                    .eq(Part::getTenantId, sys.getTenantId())
                    .eq(Part::getPartNumber, pn)
                    .eq(Part::getDeletedAt, 0L)
                    .last("LIMIT 1"));
            if (part == null) {
                r[2]++;
                continue;
            }
            PartErpProjection p = projectionMapper.selectOne(Wrappers.<PartErpProjection>lambdaQuery()
                    .eq(PartErpProjection::getTenantId, sys.getTenantId())
                    .eq(PartErpProjection::getPartId, part.getId())
                    .eq(PartErpProjection::getSysCode, sys.getSysCode())
                    .last("LIMIT 1"));
            boolean fresh = p == null;
            if (fresh) {
                p = new PartErpProjection();
                p.setId(IdWorker.getId());
                p.setTenantId(sys.getTenantId());
                p.setPartId(part.getId());
                p.setSysCode(sys.getSysCode());
            }
            p.setSourceSystem(sys.getSysCode());
            p.setErpItemCode(text(it, "erpItemCode"));
            p.setStdCost(decimal(it, "stdCost"));
            p.setCurrency(text(it, "currency"));
            p.setStockQty(decimal(it, "stockQty"));
            p.setStockUnit(text(it, "stockUnit"));
            p.setSyncedAt(now);
            p.setRawJson(it.toString());
            if (fresh) {
                projectionMapper.insert(p);
            } else {
                projectionMapper.updateById(p);
            }
            r[1]++;

            if (it.has("purchaseState")) {
                String st = text(it, "purchaseState");
                SysObjectExtState es = extStateMapper.selectOne(Wrappers.<SysObjectExtState>lambdaQuery()
                        .eq(SysObjectExtState::getOwnerType, "PART")
                        .eq(SysObjectExtState::getOwnerId, part.getId())
                        .eq(SysObjectExtState::getDomainCode, ERP_DOMAIN)
                        .last("LIMIT 1"));
                if (st == null || "ACTIVE".equalsIgnoreCase(st)) {
                    if (es != null) {
                        extStateMapper.deleteById(es.getId());
                        r[3]++;
                    }
                } else {
                    boolean blocking = !it.has("purchaseBlocking") || it.get("purchaseBlocking").asBoolean(true);
                    if (es == null) {
                        es = new SysObjectExtState();
                        es.setTenantId(sys.getTenantId());
                        es.setOwnerType("PART");
                        es.setOwnerId(part.getId());
                        es.setDomainCode(ERP_DOMAIN);
                    }
                    es.setStateCode(st);
                    es.setStateLabel(text(it, "purchaseStateLabel"));
                    es.setIsBlocking(blocking);
                    es.setSyncedAt(now);
                    es.setRemark("由 " + sys.getSysCode() + " 回读维护（该字段由 ERP 维护，PLM 侧不可编辑）");
                    if (es.getId() == null) {
                        extStateMapper.insert(es);
                    } else {
                        extStateMapper.updateById(es);
                    }
                    r[3]++;
                }
            }
        }
        return r;
    }

    /** Records the result of one inbound file. */
    private void inboundLog(SysExternalSystem sys, String ref, String result, String error, int[] r, long t0) {
        SysIntegrationLog row = new SysIntegrationLog();
        row.setId(IdWorker.getId());
        row.setTenantId(sys.getTenantId());
        row.setSysCode(sys.getSysCode());
        row.setDirection(IN);
        row.setExchangeType(sys.getExchangeType());
        row.setBizType(PART_COST);
        row.setBizKey(truncate(ref, 100));
        row.setExchangeRef(truncate(ref, 500));
        row.setPayloadJson("{\"items\":" + r[0] + ",\"upserted\":" + r[1] + ",\"unknownParts\":" + r[2]
                + ",\"extStates\":" + r[3] + "}");
        row.setResult(result);
        row.setErrorMessage(truncate(error, 1000));
        row.setRetryCount(0);
        row.setDurationMs((int) (System.currentTimeMillis() - t0));
        logMapper.insert(row);
    }

    // ==================================================================
    // 查询 / 重放
    // ==================================================================

    @Override
    public PageResult<LogVO> page(LogQuery q) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        // 列表不带报文列（理由同 dispatchDue）；报文在详情里单取
        var w = Wrappers.<SysIntegrationLog>lambdaQuery()
                .select(SysIntegrationLog.class, f -> !"payload_json".equals(f.getColumn()))
                .eq(SysIntegrationLog::getTenantId, TenantContext.get())
                .eq(StringUtils.hasText(q.sysCode()), SysIntegrationLog::getSysCode, q.sysCode())
                .eq(StringUtils.hasText(q.direction()), SysIntegrationLog::getDirection, q.direction())
                .eq(StringUtils.hasText(q.bizType()), SysIntegrationLog::getBizType, q.bizType())
                .eq(StringUtils.hasText(q.result()), SysIntegrationLog::getResult, q.result())
                .and(StringUtils.hasText(q.keyword()), x -> x.like(SysIntegrationLog::getBizKey, q.keyword())
                        .or().like(SysIntegrationLog::getIdemKey, q.keyword()))
                .orderByDesc(SysIntegrationLog::getId);
        Page<SysIntegrationLog> page = logMapper.selectPage(new Page<>(q.current(), q.size()), w);
        return new PageResult<>(page.getTotal(), page.getPages(), page.getCurrent(), page.getSize(),
                page.getRecords().stream().map(r -> toVO(r, false)).toList());
    }

    @Override
    public LogVO detail(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return toVO(requireLog(id), true);
    }

    @Override
    public LogVO replay(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        SysIntegrationLog row = requireLog(id);
        if (!OUT.equals(row.getDirection())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "回读日志不能重放；要重新回读请点「立即回读」");
        }
        if (R_SENDING.equals(row.getResult())) {
            throw BizException.of(ErrorCode.CONFLICT, "该条正在派发中，请稍后刷新");
        }
        // 同一行回到队列：幂等键不变 ⇒ 不会因为重放多出一条日志
        int n = logMapper.update(null, Wrappers.<SysIntegrationLog>lambdaUpdate()
                .eq(SysIntegrationLog::getId, id)
                .eq(SysIntegrationLog::getResult, row.getResult())
                .set(SysIntegrationLog::getResult, R_PENDING)
                .set(SysIntegrationLog::getNextRetryAt, LocalDateTime.now())
                .set(SysIntegrationLog::getUpdatedBy, UserContext.get()));
        if (n == 0) {
            throw BizException.of(ErrorCode.CONFLICT, "状态已变化，请刷新后重试");
        }
        try (var scope = auditService.scope()) {
            auditService.human("INTEGRATION_REPLAY", "INTEGRATION_LOG", id, row.getIdemKey(),
                    kv("from", row.getResult(), "sysCode", row.getSysCode(), "bizKey", row.getBizKey()));
        }
        kick(1);
        return toVO(requireLog(id), true);
    }

    @Override
    public List<ProjectionVO> projectionsOfPart(Long partId) {
        aclService.require(UserContext.get(), AclTargets.PART, partId, PermBits.READ);
        List<PartErpProjection> rows = projectionMapper.selectList(Wrappers.<PartErpProjection>lambdaQuery()
                .eq(PartErpProjection::getTenantId, TenantContext.get())
                .eq(PartErpProjection::getPartId, partId)
                .orderByAsc(PartErpProjection::getSysCode));
        return toProjectionVOs(rows);
    }

    @Override
    public PageResult<ProjectionVO> pageProjections(long current, long size, String keyword) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        var w = Wrappers.<PartErpProjection>lambdaQuery()
                .eq(PartErpProjection::getTenantId, TenantContext.get())
                .orderByDesc(PartErpProjection::getSyncedAt);
        if (StringUtils.hasText(keyword)) {
            List<Long> ids = partMapper.selectList(Wrappers.<Part>lambdaQuery()
                            .eq(Part::getTenantId, TenantContext.get())
                            .and(x -> x.like(Part::getPartNumber, keyword).or().like(Part::getName, keyword))
                            .last("LIMIT 500"))
                    .stream().map(Part::getId).toList();
            if (ids.isEmpty()) {
                return PageResult.empty(current, size);
            }
            w.in(PartErpProjection::getPartId, ids);
        }
        Page<PartErpProjection> page = projectionMapper.selectPage(new Page<>(current, size), w);
        return new PageResult<>(page.getTotal(), page.getPages(), page.getCurrent(), page.getSize(),
                toProjectionVOs(page.getRecords()));
    }

    private List<ProjectionVO> toProjectionVOs(List<PartErpProjection> rows) {
        Collection<Long> ids = rows.stream().map(PartErpProjection::getPartId).collect(Collectors.toSet());
        Map<Long, Part> parts = ids.isEmpty() ? Map.of()
                : partMapper.selectBatchIds(ids).stream().collect(Collectors.toMap(Part::getId, Function.identity()));
        return rows.stream().map(r -> {
            Part p = parts.get(r.getPartId());
            return new ProjectionVO(r.getId(), r.getPartId(), p == null ? null : p.getPartNumber(),
                    p == null ? null : p.getName(), r.getSysCode(), r.getSourceSystem(), r.getErpItemCode(),
                    r.getStdCost(), r.getCurrency(), r.getStockQty(), r.getStockUnit(), r.getSyncedAt());
        }).toList();
    }

    private SysIntegrationLog requireLog(Long id) {
        SysIntegrationLog row = logMapper.selectOne(Wrappers.<SysIntegrationLog>lambdaQuery()
                .eq(SysIntegrationLog::getId, id)
                .eq(SysIntegrationLog::getTenantId, TenantContext.get()));
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "集成日志不存在：" + id);
        }
        return row;
    }

    private static LogVO toVO(SysIntegrationLog r, boolean withPayload) {
        return new LogVO(r.getId(), r.getSysCode(), r.getDirection(), r.getExchangeType(), r.getBizType(),
                r.getBizId(), r.getBizKey(), r.getIdemKey(), r.getResult(), r.getErrorMessage(), r.getRetryCount(),
                r.getNextRetryAt(), r.getExchangeRef(), r.getDurationMs(), withPayload ? r.getPayloadJson() : null,
                r.getCreatedAt(), r.getUpdatedAt());
    }

    private static String text(JsonNode n, String f) {
        JsonNode v = n.get(f);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static BigDecimal decimal(JsonNode n, String f) {
        JsonNode v = n.get(f);
        if (v == null || v.isNull() || v.asText().isBlank()) {
            return null;
        }
        return new BigDecimal(v.asText());
    }

    private static String truncate(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
