package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.AddBomLineCmd;
import com.aiplm.plm.core.dto.BomLineVO;
import com.aiplm.plm.core.dto.BomSnapshotVO;
import com.aiplm.plm.core.dto.BomStructureVO;
import com.aiplm.plm.core.dto.BomTreeNodeVO;
import com.aiplm.plm.core.dto.CreateStructureCmd;
import com.aiplm.plm.core.dto.EffectivityQuery;
import com.aiplm.plm.core.dto.PublishResultVO;
import com.aiplm.plm.core.dto.ReorderLinesCmd;
import com.aiplm.plm.core.dto.UpdateBomLineCmd;
import com.aiplm.plm.core.dto.WhereUsedResultVO;
import com.aiplm.plm.core.service.BomClosureService;
import com.aiplm.plm.core.service.BomExportService;
import com.aiplm.plm.core.service.BomSnapshotService;
import com.aiplm.plm.core.service.BomStructureService;
import com.aiplm.plm.core.service.BomTreeService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * BOM 结构与树接口（P2 核心）。
 *
 * <p>路由约定：结构头是一等资源（/api/bom/structures/{id}），
 * 行挂在结构头下；"反查"按物料查（/api/bom/parts/{partId}/where-used），
 * 因为问句是"这个件被谁用了"，不是"这棵树里谁被用了"。
 */
@RestController
@RequestMapping("/api/bom")
public class BomController {

    private final BomStructureService structureService;
    private final BomTreeService treeService;
    private final BomSnapshotService snapshotService;
    private final BomClosureService closureService;
    private final BomExportService exportService;
    private final AclService aclService;

    public BomController(BomStructureService structureService,
                         BomTreeService treeService,
                         BomSnapshotService snapshotService,
                         BomClosureService closureService,
                         BomExportService exportService,
                         AclService aclService) {
        this.structureService = structureService;
        this.treeService = treeService;
        this.snapshotService = snapshotService;
        this.closureService = closureService;
        this.exportService = exportService;
        this.aclService = aclService;
    }

    /**
     * Permission gate for this controller. It sits here rather than in the services because jobs and
     * other services reuse the same read methods without a signed-in user.
     */
    private void requireBom(long perm) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, perm);
    }

    // ---------------- 结构头 ----------------

    /**
     * 结构分页列表。给「BOM 结构」页与「差异对比」的选树用。
     *
     * <p>★ 这个端点不是装饰：没有它，界面只能让用户手输结构 id，
     * 而那个 id 只出现在编辑器地址栏里 —— 对用户不是一个可用入口。
     *
     * @param keyword   父件编码或名称模糊匹配（查不到时返回空页，不是返回全量）
     * @param viewCode  视图过滤
     * @param stateCode INWORK / RELEASED
     */
    @GetMapping("/structures")
    public R<PageResult<BomStructureVO>> pageStructures(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String viewCode,
            @RequestParam(required = false) String stateCode) {
        requireBom(PermBits.READ);
        return R.ok(structureService.pageStructures(current, size, keyword, viewCode, stateCode));
    }

    /** 幂等打开（或创建）一个结构头：同一父件大版本 + 视图只会有一棵编辑态树 */
    @PostMapping("/structures")
    public R<BomStructureVO> openOrCreate(@Valid @RequestBody CreateStructureCmd cmd) {
        return R.ok(structureService.openOrCreate(cmd));
    }

    @GetMapping("/structures/{id}")
    public R<BomStructureVO> get(@PathVariable Long id) {
        requireBom(PermBits.READ);
        return R.ok(structureService.get(id));
    }

    @GetMapping("/revisions/{revisionId}/structures")
    public R<List<BomStructureVO>> listByRevision(@PathVariable Long revisionId) {
        requireBom(PermBits.READ);
        return R.ok(structureService.listByRevision(revisionId));
    }

    // ---------------- 树与行 ----------------

    /**
     * 读树。统一入口：已发布走快照（验收 5 的 &lt;300ms 路径），草稿走活树。
     *
     * <p>生效性口径（UC-EFF-02，结果写在根节点 {@code effectivitySummary}）：
     * <ul>
     *   <li>给了 asOf / serial / lot / configItemId 任一维 ⇒ 按给定上下文裁剪（{@code CONTEXT}）；</li>
     *   <li>什么都没给 ⇒ <b>按今天</b>裁剪，并标注"未指定上下文，按今天计算"（{@code DEFAULT_TODAY}，AC-4）；</li>
     *   <li>{@code effectivity=ALL} ⇒ 显式不裁剪（{@code ALL}）。BOM 编辑器用它 —— 编辑要看见每一行，
     *       包括还没生效 / 已经失效的行，否则那些行就改不了。</li>
     * </ul>
     * 裁剪是三重的：结构行 + 子件版本 + 替代料（AC-1 / AC-2），三态语义见 EffectivityRules。
     */
    @GetMapping("/structures/{id}/tree")
    public R<BomTreeNodeVO> tree(@PathVariable Long id,
                                 @RequestParam(defaultValue = "40") int maxDepth,
                                 @RequestParam(required = false) LocalDateTime asOf,
                                 @RequestParam(required = false) String serial,
                                 @RequestParam(required = false) String lot,
                                 @RequestParam(required = false) Long configItemId,
                                 @RequestParam(required = false) String effectivity) {
        requireBom(PermBits.READ);
        EffectivityQuery q = new EffectivityQuery(asOf, serial, lot, configItemId);
        String mode;
        String note;
        if (!q.isEmpty()) {
            mode = "CONTEXT";
            note = "按上下文展开：" + describe(q);
        } else if ("ALL".equalsIgnoreCase(effectivity)) {
            mode = "ALL";
            note = "未按生效性过滤（全部行，含未生效 / 已失效）";
        } else {
            LocalDateTime now = LocalDateTime.now();
            q = EffectivityQuery.at(now);
            mode = "DEFAULT_TODAY";
            note = "未指定上下文，按今天（" + now.toLocalDate() + "）计算";
        }
        // ★ 必须走 snapshotService.readTree，不能直接调 treeService.tree。
        //   treeService.tree 是**递归 CTE 实时展开**：3000 节点的树实测 622ms（中位）；
        //   而 readTree 在结构已发布且快照新鲜时一次主键读 + 反序列化，实测 158ms。
        //   这里曾经直连 treeService，"快照加速"整条链路就成了**没有入口的死代码** ——
        //   导出（BomExportServiceImpl）走的是 readTree，所以导出很快、页面很慢，
        //   这个不对称正是它一直没被发现的原因。
        //   readTree 内部自己判断"该不该用快照"：生效性过滤、只要前几层、快照过期
        //   三种情况都会自动退回实时展开，语义与原来一致。
        return R.ok(snapshotService.readTree(id, maxDepth, q, mode, note));
    }

    /** Readable description of the filter, written into the exported file. */
    private static String describe(EffectivityQuery q) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (q.asOf() != null) {
            parts.add("日期 " + q.asOf().toLocalDate());
        }
        if (q.serial() != null && !q.serial().isBlank()) {
            parts.add("序列号 " + q.serial());
        }
        if (q.lot() != null && !q.lot().isBlank()) {
            parts.add("批次 " + q.lot());
        }
        if (q.configItemId() != null) {
            parts.add("配置项 #" + q.configItemId());
        }
        return String.join(" / ", parts);
    }

    @GetMapping("/structures/{id}/lines")
    public R<List<BomLineVO>> lines(@PathVariable Long id) {
        requireBom(PermBits.READ);
        return R.ok(treeService.lines(id));
    }

    @GetMapping("/lines/{lineId}")
    public R<BomLineVO> getLine(@PathVariable Long lineId) {
        requireBom(PermBits.READ);
        return R.ok(treeService.getLine(lineId));
    }

    @PostMapping("/structures/{id}/lines")
    public R<BomLineVO> addLine(@PathVariable Long id, @Valid @RequestBody AddBomLineCmd cmd) {
        return R.ok(treeService.addLine(cmd));
    }

    @PutMapping("/lines/{lineId}")
    public R<BomLineVO> updateLine(@PathVariable Long lineId, @Valid @RequestBody UpdateBomLineCmd cmd) {
        return R.ok(treeService.updateLine(lineId, cmd));
    }

    @DeleteMapping("/lines/{lineId}")
    public R<Void> deleteLine(@PathVariable Long lineId) {
        treeService.deleteLine(lineId);
        return R.ok(null);
    }

    /** 整序提交（幂等）：拖拉排序交互会重复触发，端上只发最终顺序 */
    @PostMapping("/structures/{id}/reorder")
    public R<Void> reorder(@PathVariable Long id, @Valid @RequestBody ReorderLinesCmd cmd) {
        treeService.reorder(id, cmd);
        return R.ok(null);
    }

    @PostMapping("/structures/{id}/refresh-counters")
    public R<Integer> refreshCounters(@PathVariable Long id) {
        requireBom(PermBits.UPDATE);
        return R.ok(treeService.refreshCounters(id));
    }

    // ---------------- 发布 / 快照 / 闭包 ----------------

    /** 发布：建快照 + 重建闭包 + 冻结编辑。发布前的环检测在这里兜底 */
    @PostMapping("/structures/{id}/publish")
    public R<PublishResultVO> publish(@PathVariable Long id) {
        return R.ok(snapshotService.publish(id));
    }

    @PostMapping("/structures/{id}/revoke")
    public R<BomStructureVO> revoke(@PathVariable Long id) {
        return R.ok(snapshotService.revoke(id));
    }

    @GetMapping("/structures/{id}/snapshot")
    public R<BomSnapshotVO> snapshotInfo(@PathVariable Long id) {
        requireBom(PermBits.READ);
        return R.ok(snapshotService.snapshotInfo(id));
    }

    /** 手动重建闭包（发布会自动做；这个端点给运维修数据用） */
    @PostMapping("/structures/{id}/rebuild-closure")
    public R<Integer> rebuildClosure(@PathVariable Long id) {
        requireBom(PermBits.UPDATE);
        return R.ok(closureService.rebuild(id));
    }

    // ---------------- 反查（验收 3） ----------------

    /**
     * "这个零件被哪些父件用到"。走 bom_closure（只在发布时重建），
     * 并明确区分"没有父件"与"有草稿 BOM 在用但还没发布"。
     */
    @GetMapping("/parts/{partId}/where-used")
    public R<WhereUsedResultVO> whereUsed(@PathVariable Long partId,
                                          @RequestParam(defaultValue = "200") int limit) {
        requireBom(PermBits.READ);
        return R.ok(closureService.whereUsed(partId, limit));
    }

    // ---------------- 导出 ----------------

    /** 多级 BOM 导出为 xlsx；列来自导入模板（往返一致） */
    @GetMapping("/structures/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable Long id,
                                         @RequestParam(required = false) String tplCode) {
        requireBom(PermBits.READ);
        byte[] xlsx = exportService.exportStructure(id, tplCode);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"bom-" + id + ".xlsx\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(xlsx);
    }
}
