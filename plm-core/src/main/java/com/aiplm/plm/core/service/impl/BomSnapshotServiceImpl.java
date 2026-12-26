package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.domain.BomSnapshot;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.BomSnapshotVO;
import com.aiplm.plm.core.dto.BomStructureVO;
import com.aiplm.plm.core.dto.BomTreeNodeVO;
import com.aiplm.plm.core.dto.EffectivityQuery;
import com.aiplm.plm.core.dto.PublishResultVO;
import com.aiplm.plm.core.mapper.BomSnapshotMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.service.BomClosureService;
import com.aiplm.plm.core.service.BomFingerprintService;
import com.aiplm.plm.core.service.BomSnapshotService;
import com.aiplm.plm.core.service.BomStructureService;
import com.aiplm.plm.core.service.BomTreeService;
import com.aiplm.plm.core.service.PlmLookupService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Publishes BOMs as snapshots and answers reads from them. Snapshots are rebuilt by publishing again
 * and refreshed after a change order has altered the parts they contain.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BomSnapshotServiceImpl implements BomSnapshotService {

    private final BomSnapshotMapper snapshotMapper;
    private final BomStructureMapper structureMapper;
    private final BomWalkSupport walkSupport;
    private final BomStructureService structureService;
    private final BomTreeService treeService;
    private final BomFingerprintService fingerprintService;
    private final BomClosureService closureService;
    private final PlmLookupService lookup;
    private final ObjectMapper objectMapper;
    private final AclService aclService;
    private final AuditService auditService;
    private final EffectivityTreePruner effectivityTreePruner;
    private final org.springframework.transaction.PlatformTransactionManager txManager;

    /** 发布后把 BOM 下发入队（UC-BOM-04 AC-4）；@Lazy 只为不改变既有 Bean 初始化顺序 */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.aiplm.plm.core.service.IntegrationService integrationService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PublishResultVO publish(Long structureId) {
        try (var scope = auditService.scope()) {
            PublishResultVO r = doPublish(structureId);
            auditService.human("PUBLISH", AclTargets.BOM, structureId, null,
                    kv("state", r.stateCode(), "nodeCount", r.nodeCount(), "contentHash", r.contentHash()));
            return r;
        }
    }

    /**
     * Publishes a BOM: expands the tree, rebuilds the closure rows, sets the state, replaces the
     * snapshot and queues the message to external systems, all in one transaction. Cycles and
     * unreleased children are returned as warnings.
     */
    private PublishResultVO doPublish(Long structureId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CHANGE_STATE);
        long tenantId = TenantContext.get();
        BomStructure structure = structureService.require(structureId);

        BomWalkSupport.WalkResult walk = walkSupport.walk(structureId, BomWalkSupport.MAX_SAFE_DEPTH);
        List<String> warnings = new ArrayList<>();
        if (walk.hasCycle()) {
            // 有环还能不能发布？能 —— 但必须写进 warnings 让人看见。
            // 直接拒绝发布会让"某一处挂错"卡死整个发布；而允许发布但不提示，
            // 下游就会拿到一棵残缺（成环那一枝没进闭包）的树。
            warnings.addAll(walk.cycles());
        }

        // 提示"引用了未发布子件"。这是允许的（客户经常先发父件），
        // 但必须提示 —— 否则下游照这份 BOM 备料时才发现子件还在改
        Set<Long> childRevIds = new LinkedHashSet<>();
        for (BomWalkSupport.WalkNode n : walk.nodes()) {
            if (n.resolvedRevisionId() != null) {
                childRevIds.add(n.resolvedRevisionId());
            }
        }
        if (!childRevIds.isEmpty()) {
            Map<Long, PartRevision> childRevs = lookup.revisionsByIds(childRevIds);
            Map<Long, Part> childParts = lookup.partsByIds(
                    childRevs.values().stream().map(PartRevision::getPartId).toList());
            List<String> unreleased = new ArrayList<>();
            for (BomWalkSupport.WalkNode n : walk.nodes()) {
                PartRevision r = childRevs.get(n.resolvedRevisionId());
                if (r != null && !"RELEASED".equalsIgnoreCase(r.getStateCode())) {
                    Part p = childParts.get(r.getPartId());
                    unreleased.add(n.lineNumber() + "(" + (p == null ? n.childPartId() : p.getPartNumber())
                            + " " + r.getRevision() + "=" + r.getStateCode() + ")");
                }
            }
            if (!unreleased.isEmpty()) {
                warnings.add("有 " + unreleased.size() + " 行引用的子件大版本尚未发布（允许，但下游按此 BOM 备料前请留意）："
                        + String.join("、", unreleased.size() > 10 ? unreleased.subList(0, 10) : unreleased)
                        + (unreleased.size() > 10 ? " 等" : ""));
            }
        }

        String snapshotJson = buildSnapshotJson(structure, walk, childRevIds);

        // ★ 指纹只从"内容"算，快照 JSON 里的 generatedAt 不参与。
        //   以前用的是 sha256(整份快照 JSON)，而 JSON 里有 generatedAt ——
        //   于是每次发布指纹必然不同，下面的 sameAsLast 永远为 false，
        //   "本次发布与上次完全一致"那条提示从来没出现过（潜在 bug，一并修掉）。
        String fingerprint = fingerprintService.of(structureId, structure.getViewCode(), walk);

        BomSnapshot existing = snapshotMapper.selectOne(Wrappers.<BomSnapshot>lambdaQuery()
                .eq(BomSnapshot::getStructureId, structureId)
                .last("LIMIT 1"));
        boolean sameAsLast = existing != null && fingerprint.equals(existing.getContentHash());

        // 闭包只在发布时重建（docs/12 决策 8）
        int closureRows = closureService.rebuild(structureId);

        // ★ 顺序仍然是"结构头先写、快照后写"，但它已经不再是判新鲜度的前提
        //   （E7 之前是：isStale 拿 structure.updated_at 与快照时间戳比，
        //    顺序一颠倒就会刚发布完就被判过期 —— 那次的事故见 docs/20）。
        //   现在比的是内容指纹，与写入先后无关；保留这个顺序只是不想再改一次已经验证过的东西。
        LocalDateTime now = LocalDateTime.now();
        BomStructure patch = new BomStructure();
        patch.setId(structureId);
        patch.setStateCode("RELEASED");
        patch.setNodeCount(walk.nodeCount());
        patch.setMaxDepth(walk.maxDepth());
        patch.setContentHash(fingerprint);
        patch.setPublishedAt(now);
        patch.setPublishedBy(UserContext.get());
        patch.setUpdatedBy(UserContext.get());
        structureMapper.updateById(patch);

        // ★ 快照用"先删后插"整体重写，不用 UPDATE。两个原因：
        //   ① 内容与上次完全相同时，UPDATE 不会真正改动任何列，
        //      MySQL 的 ON UPDATE CURRENT_TIMESTAMP(3) 也就不触发 →
        //      快照时间戳停在旧值 → 重发布之后又被判为过期。
        //   ② 快照是派生数据、不保留历史，"覆盖"用删+插表达更直白，
        //      也省掉"哪些列要显式赋值"这类容易漏的维护成本。
        if (existing != null) {
            snapshotMapper.deleteById(existing.getId());
            if (sameAsLast) {
                warnings.add("本次发布内容与上次完全一致（content_hash 相同），"
                        + "快照未变化 —— 若你是想刷新闭包，闭包已重建");
            }
        }
        BomSnapshot snap = new BomSnapshot();
        snap.setId(IdWorker.getId());
        snap.setTenantId(tenantId);
        snap.setStructureId(structureId);
        snap.setSnapshotJson(snapshotJson);
        snap.setNodeCount(walk.nodeCount());
        snap.setMaxDepth(walk.maxDepth());
        snap.setContentHash(fingerprint);
        snap.setCreatedBy(UserContext.get());
        snap.setUpdatedBy(UserContext.get());
        snapshotMapper.insert(snap);

        // 自己的新指纹已经随上面的 patch 写进去了。祖先结构在前一次行变更时
        // 被清成了 NULL，这里不去顺手重算它们 —— 重算要逐个展开（成本随引用它的
        // 产品数线性增长），而它们的展开此刻未必合法（可能正在被别人编辑）。
        // 留在 NULL 的含义是"无法证明新鲜" ⇒ 读取退回实时展开，答案仍然正确，
        // 直到它们自己重新发布（或刷一次计数器）才恢复快照快路径。代价是慢，不是错。

        // ★ 在同一事务里入队：发布回滚则入队一起回滚；入队本身不抛（INSERT IGNORE + 自吞异常）
        integrationService.enqueueBomPublish(structureId);

        log.info("BOM 发布：结构 {} → RELEASED，{} 节点 / {} 层 / 闭包 {} 行 / 指纹 {}",
                structureId, walk.nodeCount(), walk.maxDepth(), closureRows, fingerprint.substring(0, 16));
        return new PublishResultVO(structureId, "RELEASED", walk.nodeCount(), walk.maxDepth(),
                fingerprint.substring(0, 16), closureRows, warnings);
    }

    /**
     * 快照是否已过期。
     *
     * <p>判据两条，第二条在 E7 之后从"时间戳"换成了"内容指纹"：
     * <ol>
     *   <li>结构性：快照存在但结构不是 {@code RELEASED}。已发布 BOM 不允许直接编辑
     *       （{@code BomTreeServiceImpl.assertEditable}），而撤销发布会**删掉**快照
     *       （见 {@link #revoke}）。所以"快照还在、状态却不是已发布"本身就是不一致。</li>
     *   <li>内容性：{@code bom_structure.content_hash} 与快照记下的指纹不相等。
     *       同 ⇒ 内容一致 ⇒ 快照新鲜；不同 ⇒ 内容确实变了。</li>
     * </ol>
     *
     * <p>为什么不再比时间戳（E7 之前的实现）：
     * <ul>
     *   <li>"手工刷计数器"会把 {@code structure.updated_at} 推到快照之后，
     *       内容一行没变却被判过期 —— 已发布 BOM 白跑一次递归展开；</li>
     *   <li>"改完又改回"（数量 2→3→2）内容其实一致，时间戳却前进两次，同样误报；</li>
     *   <li>P3 的变更单要允许改已发布的 BOM，那时"基线到底动没动"是可信性问题，
     *       不能建立在一个能被无关写操作推动的量上。</li>
     * </ul>
     * 指纹把这些噪音一次性切掉：中间发生过多少次写都不要紧，只看当前内容是什么。
     *
     * <p>为什么 NULL 一律判过期：{@code NULL} 是"不敢证明新鲜"的意思 ——
     * 可能是行变更后还没重算，也可能是子孙结构变过（{@code BomFingerprintService}
     * 会把祖先结构的指纹清成 NULL）。**宁可退回实时展开，也不能拿旧快照答新问题。**
     * 这是本项目反复出现过的一条教训（闸门最坏的失败方式是"没检查却显示通过"）。
     *
     * <p>副作用可以顺手记一笔：判据不再依赖 {@link #publish} 里"结构头先写、快照后写"
     * 的顺序了 —— 那条注释留在原地是因为它救过一次，但已经不是承重条件。
     */
    private boolean isStale(BomStructure structure, BomSnapshot snap) {
        if (snap == null || structure == null) {
            return false;
        }
        if (!"RELEASED".equalsIgnoreCase(structure.getStateCode())) {
            return true;
        }
        String current = structure.getContentHash();
        String frozen = snap.getContentHash();
        if (current == null || frozen == null) {
            return true;
        }
        return !current.equals(frozen);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BomStructureVO revoke(Long structureId) {
        try (var scope = auditService.scope()) {
            BomStructureVO r = doRevoke(structureId);
            auditService.human("REVOKE", AclTargets.BOM, structureId, r.parentPartNumber(), kv("state", r.stateCode()));
            return r;
        }
    }

    /** Reopens a published BOM and drops its snapshot. */
    private BomStructureVO doRevoke(Long structureId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CHANGE_STATE);
        BomStructure structure = structureService.require(structureId);
        if (!"RELEASED".equalsIgnoreCase(structure.getStateCode())) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED,
                    "该 BOM 当前状态是 " + structure.getStateCode() + "，不是已发布，无需撤销");
        }
        snapshotMapper.delete(Wrappers.<BomSnapshot>lambdaQuery()
                .eq(BomSnapshot::getStructureId, structureId));
        BomStructure patch = new BomStructure();
        patch.setId(structureId);
        patch.setStateCode("INWORK");
        patch.setUpdatedBy(UserContext.get());
        structureMapper.updateById(patch);
        log.info("BOM 撤销发布：结构 {} → INWORK，快照已丢弃", structureId);
        return structureService.get(structureId);
    }

    @Override
    public BomSnapshotVO snapshotInfo(Long structureId) {
        BomStructure structure = structureService.require(structureId);
        BomSnapshot snap = snapshotMapper.selectOne(Wrappers.<BomSnapshot>lambdaQuery()
                .eq(BomSnapshot::getStructureId, structureId)
                .last("LIMIT 1"));
        if (snap == null) {
            return new BomSnapshotVO(structureId, structure.getViewCode(), structure.getStateCode(),
                    null, null, null, null, null,
                    "该 BOM 尚无快照（未发布过）。读取将走实时递归展开");
        }
        boolean stale = isStale(structure, snap);
        String reason = null;
        if (stale) {
            reason = snap.getContentHash() == null || structure.getContentHash() == null
                    ? "无法确定该 BOM 当前内容是否与快照一致（内容指纹缺失或被子孙改动作废），"
                            + "读取会退回实时展开以保证答案正确，重新发布即可恢复快照快路径"
                    : "快照记的内容指纹与当前内容不一致 —— 该 BOM 发布之后内容又变过（快照指纹 "
                            + snap.getContentHash().substring(0, 16) + "… / 当前 "
                            + structure.getContentHash().substring(0, 16) + "…），请重新发布";
        }
        return new BomSnapshotVO(structureId, structure.getViewCode(), structure.getStateCode(),
                snap.getNodeCount(), snap.getMaxDepth(), snap.getContentHash(), snap.getCreatedAt(), stale,
                reason);
    }

    @Override
    public BomTreeNodeVO readSnapshotTree(Long structureId) {
        BomStructure structure = structureService.require(structureId);
        BomSnapshot snap = snapshotMapper.selectOne(Wrappers.<BomSnapshot>lambdaQuery()
                .eq(BomSnapshot::getStructureId, structureId)
                .last("LIMIT 1"));
        if (snap == null) {
            throw BizException.of(ErrorCode.BOM_SNAPSHOT_MISSING,
                    "该 BOM 还没有快照（未发布过），无法走快照读取。"
                            + "请改用实时读取，或先发布");
        }
        return parseSnapshot(structure, snap.getSnapshotJson());
    }

    @Override
    public BomTreeNodeVO readTree(Long structureId, int maxDepth, EffectivityQuery effectivity) {
        return readTree(structureId, maxDepth, effectivity, null, null);
    }

    @Override
    public BomTreeNodeVO readTree(Long structureId, int maxDepth, EffectivityQuery effectivity,
                                  String effectivityMode, String effectivityNote) {
        BomStructure structure = structureService.require(structureId);
        // ★ 只查"判新鲜度要用的那几列"，**不碰 snapshot_json**。
        //   3000 节点的快照 JSON 是几百 KB 量级，而这条路径上有两种情况根本用不到它：
        //   ① 快照已过期，要退回实时展开；② 这次查询要生效性过滤 / 只要前几层。
        //   以前这里先 `selectCount` 再由 readSnapshotTree 重新 require+selectOne（连 JSON 一起读），
        //   一次"打开 BOM"白跑三趟库，其中一趟就是那几百 KB。
        BomSnapshot meta = snapshotMapper.selectOne(Wrappers.<BomSnapshot>lambdaQuery()
                .select(BomSnapshot::getId, BomSnapshot::getStructureId, BomSnapshot::getNodeCount,
                        BomSnapshot::getMaxDepth, BomSnapshot::getContentHash,
                        BomSnapshot::getCreatedAt, BomSnapshot::getUpdatedAt)
                .eq(BomSnapshot::getStructureId, structureId)
                .last("LIMIT 1"));

        // ★ 生效性过滤**不再**强制走实时路径（UC-EFF-02）：快照是发布时的**全量**展开，
        //   生效性在展开之后按实时挂载裁剪（EffectivityTreePruner），与实时展开答案一致。
        //   以前带 asOf 就退回实时递归；"不传日期默认按今天"之后每次读取都带日期，
        //   不改的话快照快路径就成了摆设（3000 节点 158ms → 622ms）。
        boolean needLive = false;
        int treeDepth = structure.getMaxDepth() == null ? 0 : structure.getMaxDepth();
        if (maxDepth > 0 && maxDepth < treeDepth) {
            // 只要前几层时快照反而更费（要先解析整棵树再剪），不如直接递归
            needLive = true;
        }

        if (meta != null && !needLive) {
            if (isStale(structure, meta)) {
                // ★ 过期快照不能拿去回答读取。以前这里只看"快照在不在"，
                //   把 stale 这个信号算了却不用 —— 于是"接口告诉你快照过期了、
                //   读取照旧拿过期数据答"，两边自相矛盾。
                log.warn("结构 {} 的快照内容已与当前不一致（快照指纹 {} / 当前指纹 {}），"
                                + "本次退回实时递归展开",
                        structureId, meta.getContentHash(), structure.getContentHash());
            } else {
                BomSnapshot snap = snapshotMapper.selectOne(Wrappers.<BomSnapshot>lambdaQuery()
                        .select(BomSnapshot::getSnapshotJson)
                        .eq(BomSnapshot::getStructureId, structureId)
                        .last("LIMIT 1"));
                if (snap != null) {
                    try {
                        BomTreeNodeVO root = parseSnapshot(structure, snap.getSnapshotJson());
                        effectivityTreePruner.apply(root, effectivity, effectivityMode, effectivityNote);
                        return root;
                    } catch (BizException e) {
                        // 快照坏了（JSON 不合法等）：退回实时展开，但要把原因记下来。
                        // 可选产物不该把功能打挂 —— 与 bom_diff 缓存同一条原则
                        log.warn("结构 {} 快照不可用，退回实时展开：{}", structureId, e.getMessage());
                    }
                }
            }
        }
        return treeService.tree(structureId, maxDepth, effectivity, effectivityMode, effectivityNote);
    }

    // ------------------------------------------------------------------

    /**
     * 生成快照 JSON。
     *
     * <p>结构刻意做成扁平节点 + path/depth，不是嵌套 JSON：
     * 扁平列表的序列化结果稳定（键顺序固定），因此 content_hash 才可比。
     * 嵌套结构在"子节点顺序"上的任何波动都会改 hash，于是"内容没变"被报成"变了"，
     * 而 hash 的唯一用途正是快速判等。
     */
    @Override
    public RefreshResult refreshAfterChange(java.util.Collection<Long> partIds, int limit) {
        long tenantId = TenantContext.get();
        Set<Long> ids = new LinkedHashSet<>();
        for (Long p : partIds == null ? List.<Long>of() : partIds) {
            ids.addAll(fingerprintService.structuresAffectedByNewRevision(p));
        }
        if (ids.isEmpty()) {
            return new RefreshResult(0, 0, 0, 0, 0, List.of());
        }
        // 只要"已发布、指纹被清成 NULL"的：编辑态没有快照可刷，指纹还在的说明已经新鲜
        List<BomStructure> todo = structureMapper.selectList(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getTenantId, tenantId).eq(BomStructure::getDeletedAt, 0L)
                .eq(BomStructure::getStateCode, "RELEASED").isNull(BomStructure::getContentHash)
                .in(BomStructure::getId, ids));
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(txManager);
        tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        List<Long> done = new ArrayList<>();
        int cycle = 0;
        int failed = 0;
        int over = Math.max(0, todo.size() - Math.max(0, limit));
        for (BomStructure st : todo.subList(0, todo.size() - over)) {
            try {
                Boolean ok = tx.execute(status -> refreshOne(st, tenantId));
                if (Boolean.TRUE.equals(ok)) {
                    done.add(st.getId());
                } else {
                    cycle++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("ECO 关闭后刷新快照失败：结构 {}（留在实时展开，答案仍正确）：{}", st.getId(), e.getMessage());
            }
        }
        return new RefreshResult(todo.size(), done.size(), cycle, over, failed, done);
    }

    /** 重算一棵已发布结构的快照与指纹。有环返回 false（不刷，留在实时展开） */
    private boolean refreshOne(BomStructure structure, long tenantId) {
        BomWalkSupport.WalkResult walk = walkSupport.walk(structure.getId(), BomWalkSupport.MAX_SAFE_DEPTH);
        if (walk.hasCycle()) {
            return false;
        }
        Set<Long> childRevIds = new LinkedHashSet<>();
        for (BomWalkSupport.WalkNode n : walk.nodes()) {
            if (n.resolvedRevisionId() != null) {
                childRevIds.add(n.resolvedRevisionId());
            }
        }
        String snapshotJson = buildSnapshotJson(structure, walk, childRevIds);
        String fingerprint = fingerprintService.of(structure.getId(), structure.getViewCode(), walk);
        // 只写派生列；state / published_at / published_by 不在 SET 里 —— 这不是重新发布
        structureMapper.update(null, Wrappers.<BomStructure>lambdaUpdate()
                .set(BomStructure::getContentHash, fingerprint)
                .set(BomStructure::getNodeCount, walk.nodeCount())
                .set(BomStructure::getMaxDepth, walk.maxDepth())
                .eq(BomStructure::getId, structure.getId()).eq(BomStructure::getStateCode, "RELEASED"));
        snapshotMapper.delete(Wrappers.<BomSnapshot>lambdaQuery().eq(BomSnapshot::getStructureId, structure.getId()));
        BomSnapshot snap = new BomSnapshot();
        snap.setId(IdWorker.getId());
        snap.setTenantId(tenantId);
        snap.setStructureId(structure.getId());
        snap.setSnapshotJson(snapshotJson);
        snap.setNodeCount(walk.nodeCount());
        snap.setMaxDepth(walk.maxDepth());
        snap.setContentHash(fingerprint);
        snap.setCreatedBy(UserContext.get());
        snap.setUpdatedBy(UserContext.get());
        snapshotMapper.insert(snap);
        return true;
    }

    /**
     * Serialises the expanded tree. Part data is copied into the snapshot so that later changes do
     * not alter it.
     */
    private String buildSnapshotJson(BomStructure structure, BomWalkSupport.WalkResult walk,
                                     Set<Long> childRevIds) {
        Map<Long, Part> parts = lookup.partsByIds(
                walk.nodes().stream().map(BomWalkSupport.WalkNode::childPartId).toList());
        Map<Long, PartRevision> revs = lookup.revisionsByIds(childRevIds);

        ObjectNode root = objectMapper.createObjectNode();
        root.put("structureId", structure.getId());
        root.put("viewCode", structure.getViewCode());
        root.put("generatedAt", LocalDateTime.now().toString());
        root.put("nodeCount", walk.nodeCount());
        root.put("maxDepth", walk.maxDepth());
        ArrayNode arr = root.putArray("nodes");
        for (BomWalkSupport.WalkNode n : walk.nodes()) {
            Part p = parts.get(n.childPartId());
            PartRevision r = n.resolvedRevisionId() == null ? null : revs.get(n.resolvedRevisionId());
            ObjectNode o = arr.addObject();
            o.put("lineId", n.lineId());
            o.put("lineNumber", n.lineNumber());
            o.put("partId", n.childPartId());
            o.put("partNumber", p == null ? null : p.getPartNumber());
            o.put("partName", p == null ? null : p.getName());
            o.put("partCategory", p == null ? null : p.getPartCategory());
            o.put("sourceType", p == null ? null : p.getSourceType());
            o.put("partUnit", p == null ? null : p.getUnit());
            if (n.childRevisionId() != null) {
                o.put("childRevisionId", n.childRevisionId());
            }
            if (n.resolvedRevisionId() != null) {
                o.put("resolvedRevisionId", n.resolvedRevisionId());
            }
            o.put("resolvedRevision", r == null ? null : r.getRevision());
            o.put("quantity", n.quantity() == null ? BigDecimal.ONE : n.quantity());
            o.put("unit", n.unit());
            o.put("findNumber", n.findNumber());
            o.put("referenceDesignatorType", n.referenceDesignatorType());
            o.put("optional", Boolean.TRUE.equals(n.optional()));
            o.put("phantom", Boolean.TRUE.equals(n.phantom()));
            o.put("sortOrder", n.sortOrder() == null ? 0 : n.sortOrder());
            o.put("depth", n.depth());
            o.put("path", n.path());
            o.put("cycled", n.cycle());
        }
        try {
            // 不要 pretty print：多出来的空白会让 hash 与字节数都变大，
            // 而这份 JSON 是给程序读的（人要看的是界面）
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "快照序列化失败：" + e.getMessage());
        }
    }

    /** 从快照 JSON 还原树。只有一次 DB 查询（快照本身）+ 内存组装，不递归查库 */
    private BomTreeNodeVO parseSnapshot(BomStructure structure, String json) {
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR,
                    "快照 JSON 无法解析（结构 " + structure.getId() + "）：" + e.getMessage());
        }
        BomTreeNodeVO treeRoot = new BomTreeNodeVO();
        PartRevision rootRev = lookup.requireRevision(structure.getParentPartRevisionId());
        Part rootPart = lookup.requirePart(rootRev.getPartId());
        treeRoot.setPartId(rootPart.getId());
        treeRoot.setPartNumber(rootPart.getPartNumber());
        treeRoot.setPartName(rootPart.getName());
        treeRoot.setPartCategory(rootPart.getPartCategory());
        treeRoot.setSourceType(rootPart.getSourceType());
        treeRoot.setChildRevision(rootRev.getRevision());
        treeRoot.setChildRevisionId(rootRev.getId());
        treeRoot.setDepth(0);
        treeRoot.setPath("");

        JsonNode nodes = root.get("nodes");
        if (nodes == null || !nodes.isArray()) {
            return treeRoot;
        }
        Map<String, BomTreeNodeVO> byPath = new LinkedHashMap<>();
        // 第一遍：建节点（按 JSON 里的顺序 = 发布时的 BFS 顺序，父必在子之前）
        for (JsonNode n : nodes) {
            BomTreeNodeVO vo = new BomTreeNodeVO();
            vo.setLineId(n.path("lineId").asLong());
            vo.setLineNumber(text(n, "lineNumber"));
            vo.setPartId(n.path("partId").asLong());
            vo.setPartNumber(text(n, "partNumber"));
            vo.setPartName(text(n, "partName"));
            vo.setPartCategory(text(n, "partCategory"));
            vo.setSourceType(text(n, "sourceType"));
            vo.setChildRevisionId(n.hasNonNull("childRevisionId") ? n.get("childRevisionId").asLong() : null);
            vo.setResolvedRevisionId(n.hasNonNull("resolvedRevisionId") ? n.get("resolvedRevisionId").asLong() : null);
            vo.setResolvedRevision(text(n, "resolvedRevision"));
            vo.setQuantity(n.hasNonNull("quantity")
                    ? n.get("quantity").decimalValue() : BigDecimal.ONE);
            vo.setUnit(text(n, "unit"));
            vo.setFindNumber(text(n, "findNumber"));
            vo.setReferenceDesignatorType(text(n, "referenceDesignatorType"));
            vo.setOptional(n.path("optional").asBoolean(false));
            vo.setPhantom(n.path("phantom").asBoolean(false));
            vo.setSortOrder(n.path("sortOrder").asInt(0));
            vo.setDepth(n.path("depth").asInt(1));
            vo.setPath(text(n, "path"));
            vo.setCycled(n.path("cycled").asBoolean(false));
            byPath.put(vo.getPath(), vo);
        }
        // 第二遍：按 path 挂
        for (BomTreeNodeVO vo : byPath.values()) {
            if (vo.getDepth() == 1) {
                treeRoot.getChildren().add(vo);
                continue;
            }
            int idx = vo.getPath().lastIndexOf('/');
            if (idx < 0) {
                treeRoot.getChildren().add(vo);
                continue;
            }
            BomTreeNodeVO parent = byPath.get(vo.getPath().substring(0, idx));
            if (parent == null) {
                // 父不在快照里（理论上不会发生）——挂到根上而不是丢掉，
                // 丢掉会让用户以为数据没了
                treeRoot.getChildren().add(vo);
            } else {
                parent.getChildren().add(vo);
            }
        }
        return treeRoot;
    }

    private String text(JsonNode n, String field) {
        return n.hasNonNull(field) ? n.get(field).asText() : null;
    }

}
