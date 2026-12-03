package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.mapper.BomClosureMapper;
import com.aiplm.plm.core.mapper.BomLineMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.service.BomFingerprintService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * {@link BomFingerprintService} 的实现。
 *
 * <p>见接口注释里"为什么不用时间戳"。这里只回答三个实现层面的问题。
 *
 * <h3>1. 规范形里放什么</h3>
 * 放能决定"这棵树长什么样、数量是多少"的字段：父子关系（path/depth）、
 * 子件与其解析结果（childPartId / resolvedRevisionId）、数量与单位、位号、
 * 可选/虚拟、排序与行号、是否成环。
 *
 * <p>刻意不放四样东西：
 * <ul>
 *   <li>时间戳（含 {@code generatedAt}）—— 放了就等于把" Wall clock"写进指纹，
 *       每次发布指纹都不同，判新鲜退化成"永远不相等"，E7 白做；</li>
 *   <li>行的 remark —— 快照 JSON 里本来就没有它，改备注不会让读出来
 *       的内容不同，判过期是虚惊；</li>
 *   <li>从主数据抄过来的展示字段（partNumber / partName / partCategory /
 *       sourceType）—— 快照里虽有（给界面看），但它们不是"结构内容"：
 *       改个名字不该让已发布基线变成"不知道新不新鲜"（这条客气的例外
 *       见 {@code docs/20} 与本文件的最后一条注释）；</li>
 *   <li>每个节点的 structureId —— 它是实现细节；同一个平面 Mirror 两棵树
 *       内容一致就该有同一个指纹。</li>
 * </ul>
 *
 * <h3>2. 为什么 clear 而不是 update</h3>
 * 行变更时把指纹清空，不试图当场算出新值。当场算要再展开一次完整子树
 * （而对每一行都这么干，就是 E6 那类性能问题的入口）。清空的安全边际在
 * {@code isStale} 那一侧：NULL ⇒ 过期 ⇒ 退回实时展开 ⇒ 答案正确，只是慢。
 * 宁可慢，不能错。
 *
 * <h3>3. 数值怎么比</h3>
 * {@code BigDecimal.equals} 是连标度一起比的：{@code 2.0} 与 {@code 2.00}
 * 是两个值。而 MySQL 里这两者读出来标度可能不同（DECIMAL 列定义 vs 计算结果），
 * 于是"内容没变"被判成"变了"。这里统一 {@code stripTrailingZeros} 再进规范形。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BomFingerprintServiceImpl implements BomFingerprintService {

    /** 规范形版本。改了算法就把版本号 +1 —— 让所有老指纹一次性作废，而不是静默不可比 */
    private static final String SCHEMA = "bomfp1";

    private final BomStructureMapper structureMapper;
    private final BomLineMapper lineMapper;
    private final BomClosureMapper closureMapper;
    private final PartRevisionMapper revisionMapper;
    private final BomWalkSupport walkSupport;

    @Override
    public String of(Long structureId, String viewCode, BomWalkSupport.WalkResult walk) {
        StringBuilder sb = new StringBuilder(256 + walk.nodes().size() * 96);
        sb.append(SCHEMA).append('|')
                .append("structure=").append(structureId).append('|')
                .append("view=").append(esc(viewCode)).append('|')
                .append("nodes=").append(walk.nodeCount()).append('|')
                .append("depth=").append(walk.maxDepth()).append('\n');
        for (BomWalkSupport.WalkNode n : walk.nodes()) {
            sb.append(esc(n.lineNumber())).append('|')
                    .append(n.childPartId()).append('|')
                    .append(n.childRevisionId()).append('|')
                    .append(n.resolvedRevisionId()).append('|')
                    .append(qty(n.quantity())).append('|')
                    .append(esc(n.unit())).append('|')
                    .append(esc(n.findNumber())).append('|')
                    .append(esc(n.referenceDesignatorType())).append('|')
                    .append(Boolean.TRUE.equals(n.optional()) ? 1 : 0).append('|')
                    .append(Boolean.TRUE.equals(n.phantom()) ? 1 : 0).append('|')
                    .append(n.sortOrder() == null ? 0 : n.sortOrder()).append('|')
                    .append(n.depth()).append('|')
                    .append(esc(n.path())).append('|')
                    .append(n.cycle() ? 1 : 0).append('\n');
        }
        return sha256(sb.toString());
    }

    @Override
    public String recompute(Long structureId) {
        BomStructure structure = structureMapper.selectById(structureId);
        if (structure == null) {
            throw BizException.of(ErrorCode.BOM_STRUCTURE_NOT_FOUND, "BOM 结构不存在：" + structureId);
        }
        String fp = of(structureId, structure.getViewCode(),
                walkSupport.walk(structureId, BomWalkSupport.MAX_SAFE_DEPTH));
        BomStructure patch = new BomStructure();
        patch.setId(structureId);
        patch.setContentHash(fp);
        structureMapper.updateById(patch);
        return fp;
    }

    @Override
    public int markDirty(Long structureId) {
        Set<Long> ids = new LinkedHashSet<>();
        ids.add(structureId);
        Long ownPartId = rootPartOf(structureId);
        if (ownPartId != null) {
            // 闭包里"我作为后代出现过"的那些结构 = 内容含我这棵子树的祖先结构
            List<Long> ancestors = closureMapper.structureIdsContaining(ownPartId);
            if (ancestors != null) {
                ids.addAll(ancestors);
            }
        }
        int rows = structureMapper.clearFingerprints(TenantContext.get(), ids);
        log.debug("结构 {} 内容变更：清除 {} 棵结构的指纹（含祖先 {} 棵）",
                structureId, rows, ids.size() - 1);
        return rows;
    }

    @Override
    public int invalidateWherePartUsed(Long partId) {
        if (partId == null) {
            return 0;
        }
        Set<Long> ids = structuresAffectedByNewRevision(partId);
        if (ids.isEmpty()) {
            return 0;
        }
        int rows = structureMapper.clearFingerprints(TenantContext.get(), ids);
        log.info("物料 {} 出现新版本：跟随最新的结构及其祖先共 {} 棵指纹已失效", partId, ids.size());
        return rows;
    }

    @Override
    public Set<Long> structuresAffectedByNewRevision(Long partId) {
        Set<Long> ids = new LinkedHashSet<>();
        if (partId == null) {
            return ids;
        }
        // 1) 直接把这批跟随最新的容器捞出来。只捞 child_revision_id IS NULL 的行，
        //    锁死大版本的行解析结果不变，跟着失效纯属白干活
        List<Long> structureIds = lineMapper.selectStructureIdsFollowingLatest(partId);
        if (structureIds != null) {
            ids.addAll(structureIds);
        }
        // 2) 再往上：这些容器的根物料可能自己又是别人的子件。
        //    只清"直接引用者"会漏一层 —— 引用者的快照里含它自己的整棵子树，
        //    子树里那一枝变了，它同样不再等于发布那一刻
        for (Long sid : new ArrayList<>(ids)) {
            Long p = rootPartOf(sid);
            if (p == null) {
                continue;
            }
            List<Long> ancestors = closureMapper.structureIdsContaining(p);
            if (ancestors != null) {
                ids.addAll(ancestors);
            }
        }
        return ids;
    }

    /** 结构挂的根 revision → 它的 part id。查不到（数据异常）返回 null 而不是抛：失效是尽力而为的事 */
    private Long rootPartOf(Long structureId) {
        BomStructure s = structureMapper.selectOne(Wrappers.<BomStructure>lambdaQuery()
                .select(BomStructure::getParentPartRevisionId)
                .eq(BomStructure::getId, structureId));
        if (s == null || s.getParentPartRevisionId() == null) {
            return null;
        }
        PartRevision rev = revisionMapper.selectOne(Wrappers.<PartRevision>lambdaQuery()
                .select(PartRevision::getPartId)
                .eq(PartRevision::getId, s.getParentPartRevisionId()));
        return rev == null ? null : rev.getPartId();
    }

    /** 数量归一化：2.0 与 2.00 必须落到同一串，否则"没改"被判成"改了" */
    private static String qty(BigDecimal v) {
        if (v == null) {
            return "1";
        }
        return v.stripTrailingZeros().toPlainString();
    }

    /**
     * 转义 {@code |} 与换行。
     *
     * <p>规范形用 {@code |} 分字段、{@code \n} 分行。位号、路径这类自由文本里
     * 出现分隔符会造成撞指纹（两个不同的树算出同一个串） ——
     * 这类撞值的后果正好落在"该判过期却判新鲜"这一侧，是这里最不能犯的错。
     */
    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("|", "\\|").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "计算内容指纹失败：" + e.getMessage());
        }
    }
}
