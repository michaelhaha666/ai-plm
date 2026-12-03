package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.MdClassification;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.dto.ClassificationVO;
import com.aiplm.plm.core.dto.PartVO;
import com.aiplm.plm.core.dto.SaveClassificationCmd;
import com.aiplm.plm.core.mapper.MdClassificationMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.ClassificationService;
import com.aiplm.plm.core.service.PartService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * @see ClassificationService 的三条纪律（防环 / 路径重写 / 删除分两种"非空"）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClassificationServiceImpl implements ClassificationService {

    /** 分类树的能力开关。读不受它约束（分类人人要看），写必须过它 */
    private static final String CAP = "MD_CLASSIFICATION";

    /**
     * 向上遍历父链时的硬上限。
     *
     * <p>★ 这不是"分类不可能超过 1000 层"这种乐观假设，而是<b>环已经存在时
     * 不能让线程死循环</b>的兜底。环一旦形成（历史上的 bug、手工改库、导入未校验），
     * 向上走就永远走不到根 —— 没有这道闸门的后果是移动操作把请求线程挂死，
     * 表现出来是"点一下分类就卡住"，而不是"操作被拒绝"。
     */
    private static final int WALK_UP_LIMIT = 1000;

    private final MdClassificationMapper clsMapper;
    private final PartMapper partMapper;
    private final AclService aclService;
    private final CapabilityService capabilityService;
    private final AuditService auditService;
    private final PartService partService;

    // ---------------- 读 ----------------

    @Override
    public List<ClassificationVO> tree() {
        long tenantId = TenantContext.get();
        List<MdClassification> rows = clsMapper.selectList(Wrappers.<MdClassification>lambdaQuery()
                .eq(MdClassification::getTenantId, tenantId)
                .eq(MdClassification::getDeletedAt, 0L)
                .orderByAsc(MdClassification::getSortOrder)
                .orderByAsc(MdClassification::getClsCode));

        Map<Long, Integer> directParts = loadDirectPartCounts(tenantId);
        Map<Long, Integer> childCount = new HashMap<>();
        for (MdClassification c : rows) {
            if (c.getParentId() != null) {
                childCount.merge(c.getParentId(), 1, Integer::sum);
            }
        }

        List<ClassificationVO> out = new ArrayList<>(rows.size());
        for (MdClassification c : rows) {
            // 含子孙的合计 = 所有 path 以本节点 path 为前缀的节点之和。
            // O(n²) 在这里是对的：分类是几十到几百个的量级，
            // 而"每个节点一次 SQL"在这个列表页上是一百次往返 —— 后者才是真问题。
            int withChildren = 0;
            for (MdClassification other : rows) {
                if (other.getClsPath() != null && c.getClsPath() != null
                        && other.getClsPath().startsWith(c.getClsPath())) {
                    withChildren += directParts.getOrDefault(other.getId(), 0);
                }
            }
            out.add(new ClassificationVO(
                    str(c.getId()), str(c.getParentId()), c.getClsCode(), c.getName(),
                    c.getClsPath(), c.getIdentifier(), c.getSortOrder(),
                    directParts.getOrDefault(c.getId(), 0), withChildren,
                    childCount.getOrDefault(c.getId(), 0), depthOf(c.getClsPath())));
        }
        return out;
    }

    @Override
    public ClassificationVO get(Long id) {
        MdClassification c = requireById(id);
        long tenantId = TenantContext.get();
        Map<Long, Integer> directParts = loadDirectPartCounts(tenantId);
        long children = clsMapper.selectCount(Wrappers.<MdClassification>lambdaQuery()
                .eq(MdClassification::getTenantId, tenantId)
                .eq(MdClassification::getParentId, id)
                .eq(MdClassification::getDeletedAt, 0L));
        return new ClassificationVO(
                str(c.getId()), str(c.getParentId()), c.getClsCode(), c.getName(),
                c.getClsPath(), c.getIdentifier(), c.getSortOrder(),
                directParts.getOrDefault(id, 0), directParts.getOrDefault(id, 0),
                (int) children, depthOf(c.getClsPath()));
    }

    // ---------------- 写 ----------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ClassificationVO save(SaveClassificationCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        capabilityService.requireEffective(CAP);

        long tenantId = TenantContext.get();
        MdClassification e;
        boolean isNew = cmd.id() == null || !StringUtils.hasText(cmd.id());
        Long parentId = parseId(cmd.parentId());

        if (isNew) {
            e = new MdClassification();
            e.setTenantId(tenantId);
            e.setDeletedAt(0L);
            e.setCreatedBy(UserContext.get());
        } else {
            e = requireById(parseId(cmd.id()));
        }

        requireCodeUnique(e.getId(), cmd.clsCode());

        MdClassification parent = null;
        if (parentId != null) {
            parent = requireById(parentId);
        }

        if (isNew) {
            e.setClsCode(cmd.clsCode());
            e.setName(cmd.name());
            e.setParentId(parentId);
            e.setIdentifier(cmd.identifier());
            e.setSortOrder(cmd.sortOrder() == null ? 100 : cmd.sortOrder());
            clsMapper.insert(e);
            // path 依赖自增/雪花 id，必须先落库拿到 id 再回写
            e.setClsPath(pathOf(parent) + e.getId() + "/");
            clsMapper.updateById(e);
        } else {
            Long oldParentId = e.getParentId();
            e.setClsCode(cmd.clsCode());
            e.setName(cmd.name());
            e.setIdentifier(cmd.identifier());
            if (cmd.sortOrder() != null) {
                e.setSortOrder(cmd.sortOrder());
            }
            e.setUpdatedBy(UserContext.get());

            if (!Objects.equals(oldParentId, parentId)) {
                // ★ 移动：先防环，再重写整棵子树的路径。顺序不能颠倒 ——
                // 成环的树在重写阶段会递归到栈溢出，那时已经没有可读的错误了。
                assertNoCycle(e.getId(), parentId);
                String oldPath = e.getClsPath();
                String newPath = pathOf(parent) + e.getId() + "/";
                e.setParentId(parentId);
                e.setClsPath(newPath);
                clsMapper.updateById(e);
                rewriteSubtree(tenantId, e.getId(), oldPath, newPath);
            } else {
                clsMapper.updateById(e);
            }
        }

        try (var scope = auditService.scope()) {
            auditService.human(isNew ? "CREATE_CLASSIFICATION" : "UPDATE_CLASSIFICATION",
                    AclTargets.MD, e.getId(), e.getName(),
                    kv("clsCode", e.getClsCode(), "parentId", parentId, "path", e.getClsPath()));
        }
        return get(e.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        capabilityService.requireEffective(CAP);

        long tenantId = TenantContext.get();
        MdClassification e = requireById(id);

        // ★ 先查子分类、再查物料，且两种"非空"给不同的错误码：
        // 用户下一步要做的事完全不同（移走子树 vs 重新归属物料）。
        long children = clsMapper.selectCount(Wrappers.<MdClassification>lambdaQuery()
                .eq(MdClassification::getTenantId, tenantId)
                .eq(MdClassification::getParentId, id)
                .eq(MdClassification::getDeletedAt, 0L));
        if (children > 0) {
            throw BizException.of(ErrorCode.CLS_HAS_CHILDREN,
                    "该分类下还有 " + children + " 个子分类，请先移走或删除它们");
        }
        long parts = partMapper.selectCount(Wrappers.<Part>lambdaQuery()
                .eq(Part::getTenantId, tenantId)
                .eq(Part::getClassificationId, id)
                .eq(Part::getDeletedAt, 0L));
        if (parts > 0) {
            throw BizException.of(ErrorCode.CLS_IN_USE,
                    "该分类下还有 " + parts + " 个物料，请先把它们调整到其他分类");
        }

        long now = System.currentTimeMillis();
        int n = clsMapper.update(null, Wrappers.<MdClassification>lambdaUpdate()
                .eq(MdClassification::getId, id)
                .eq(MdClassification::getTenantId, tenantId)
                .eq(MdClassification::getDeletedAt, 0L)
                .set(MdClassification::getDeletedAt, now));
        if (n == 0) {
            throw BizException.of(ErrorCode.CLS_NOT_FOUND, "分类不存在：" + id);
        }

        try (var scope = auditService.scope()) {
            auditService.human("DELETE_CLASSIFICATION", AclTargets.MD, id, e.getName(),
                    kv("clsCode", e.getClsCode()));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int assign(Long clsId, List<Long> partIds) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        capabilityService.requireEffective(CAP);
        if (partIds == null || partIds.isEmpty()) {
            return 0;
        }
        MdClassification c = requireById(clsId);
        long tenantId = TenantContext.get();

        // 物料必须真实存在且属于本租户 —— 否则"归属调整"会把一批 id 静默写到
        // 一个不存在的分类下，之后按分类切片的所有规则都会漏掉它们。
        for (Long pid : partIds) {
            Part p = partMapper.selectById(pid);
            if (p == null || !Objects.equals(p.getTenantId(), tenantId)
                    || !Objects.equals(p.getDeletedAt(), 0L)) {
                throw BizException.of(ErrorCode.NOT_FOUND, "物料不存在：" + pid);
            }
        }

        int n = partMapper.update(null, Wrappers.<Part>lambdaUpdate()
                .eq(Part::getTenantId, tenantId)
                .eq(Part::getDeletedAt, 0L)
                .in(Part::getId, partIds)
                .set(Part::getClassificationId, clsId));

        try (var scope = auditService.scope()) {
            auditService.human("ASSIGN_CLASSIFICATION", AclTargets.MD, clsId, c.getName(),
                    kv("partIds", partIds, "count", n));
        }
        return n;
    }

    @Override
    public List<PartVO> partsUnder(Long clsId) {
        MdClassification c = requireById(clsId);
        long tenantId = TenantContext.get();
        List<MdClassification> subtree = clsMapper.selectList(Wrappers.<MdClassification>lambdaQuery()
                .eq(MdClassification::getTenantId, tenantId)
                .eq(MdClassification::getDeletedAt, 0L)
                .likeRight(MdClassification::getClsPath, c.getClsPath()));
        List<Long> clsIds = subtree.stream().map(MdClassification::getId).toList();
        List<Part> parts = partMapper.selectList(Wrappers.<Part>lambdaQuery()
                .eq(Part::getTenantId, tenantId)
                .eq(Part::getDeletedAt, 0L)
                .in(Part::getClassificationId, clsIds)
                .orderByAsc(Part::getPartNumber));
        return partService.briefByIds(parts.stream().map(Part::getId).toList());
    }

    // ---------------- 内部 ----------------

    /**
     * 防环：沿新父节点的父链一路向上，撞到自己就是环。
     *
     * <p>★ 这里<b>必须实时递归（这里是循环）而不是依赖读侧检测</b>：
     * 读侧发现环时树已经坏了，遍历它的代码会栈溢出，
     * 而用户看到的只是 500 —— 与三个月前那次移动之间的因果完全断掉。
     */
    private void assertNoCycle(Long selfId, Long newParentId) {
        if (newParentId == null) {
            return;
        }
        if (Objects.equals(selfId, newParentId)) {
            throw BizException.of(ErrorCode.CLS_MOVE_CYCLE,
                    "不能把分类移动到它自己下面");
        }
        Long cursor = newParentId;
        int guard = 0;
        while (cursor != null) {
            if (Objects.equals(cursor, selfId)) {
                throw BizException.of(ErrorCode.CLS_MOVE_CYCLE,
                        "不能把分类移动到它自己的子孙下 —— 目标分类 " + newParentId + " 位于本分类的子树内");
            }
            MdClassification p = clsMapper.selectById(cursor);
            if (p == null || !Objects.equals(p.getDeletedAt(), 0L)) {
                break;
            }
            cursor = p.getParentId();
            if (++guard > WALK_UP_LIMIT) {
                // 数据已成环：不能继续走，也不能假装没事 —— 明确报错让人来修数据
                throw BizException.of(ErrorCode.CLS_MOVE_CYCLE,
                        "分类树疑似已存在环（沿父链向上 " + WALK_UP_LIMIT + " 层仍未到根），请先修复数据");
            }
        }
    }

    /**
     * 重写整棵子树的 {@code cls_path}。
     *
     * <p>漏一个节点的后果不是"这一个分类查不到"，而是<b>它下面的物料从所有
     * "本分类及子分类"的查询里消失</b> —— 而那些查询正是查重、编码、通用件判定的入口。
     */
    private void rewriteSubtree(long tenantId, Long selfId, String oldPath, String newPath) {
        List<MdClassification> desc = clsMapper.selectList(Wrappers.<MdClassification>lambdaQuery()
                .eq(MdClassification::getTenantId, tenantId)
                .eq(MdClassification::getDeletedAt, 0L)
                .likeRight(MdClassification::getClsPath, oldPath));
        for (MdClassification d : desc) {
            if (Objects.equals(d.getId(), selfId) || d.getClsPath() == null) {
                continue;
            }
            if (!d.getClsPath().startsWith(oldPath)) {
                continue;
            }
            d.setClsPath(newPath + d.getClsPath().substring(oldPath.length()));
            clsMapper.updateById(d);
        }
    }

    private void requireCodeUnique(Long selfId, String clsCode) {
        long tenantId = TenantContext.get();
        var q = Wrappers.<MdClassification>lambdaQuery()
                .eq(MdClassification::getTenantId, tenantId)
                .eq(MdClassification::getClsCode, clsCode)
                .eq(MdClassification::getDeletedAt, 0L);
        if (selfId != null) {
            q.ne(MdClassification::getId, selfId);
        }
        if (clsMapper.selectCount(q) > 0) {
            throw BizException.of(ErrorCode.CLS_CODE_DUPLICATED, "分类编码已存在：" + clsCode);
        }
    }

    private MdClassification requireById(Long id) {
        if (id == null) {
            throw BizException.of(ErrorCode.CLS_NOT_FOUND, "分类 id 不能为空");
        }
        MdClassification c = clsMapper.selectById(id);
        long tenantId = TenantContext.get();
        if (c == null || !Objects.equals(c.getTenantId(), tenantId)
                || !Objects.equals(c.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.CLS_NOT_FOUND, "分类不存在：" + id);
        }
        return c;
    }

    private Map<Long, Integer> loadDirectPartCounts(long tenantId) {
        List<Map<String, Object>> rows = clsMapper.countPartsByClassification(tenantId);
        Map<Long, Integer> out = new HashMap<>();
        for (Map<String, Object> r : rows) {
            Object clsId = r.get("cls_id");
            Object cnt = r.get("cnt");
            if (clsId == null) {
                continue;
            }
            out.put(((Number) clsId).longValue(), cnt == null ? 0 : ((Number) cnt).intValue());
        }
        return out;
    }

    private static String pathOf(MdClassification parent) {
        if (parent == null || parent.getClsPath() == null) {
            return "/";
        }
        return parent.getClsPath();
    }

    /** {@code /1001/1002/} → 1（根为 0） */
    private static int depthOf(String path) {
        if (path == null) {
            return 0;
        }
        int slashes = 0;
        for (int i = 0; i < path.length(); i++) {
            if (path.charAt(i) == '/') {
                slashes++;
            }
        }
        return Math.max(0, slashes - 2);
    }

    private static Long parseId(String v) {
        return StringUtils.hasText(v) ? Long.valueOf(v.trim()) : null;
    }

    private static String str(Long v) {
        return v == null ? null : String.valueOf(v);
    }
}
