package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.MdProdSite;
import com.aiplm.plm.core.domain.ProcessRoute;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.MdProdSiteMapper;
import com.aiplm.plm.core.mapper.ProcessRouteMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.MdProdSiteService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * 站点 / 产线主数据实现。
 *
 * <p><b>删除为什么是"先查引用"而不是"物理删 + 让外键报错"</b>：
 * 系统刻意不建物理外键（`docs/12`），所以删掉一个正在被引用的站点<b>不会有任何报错</b>——
 * 那些 MBOM 变体只会静静地指向一个不存在的维度，展开时"少了点什么"却说不出为什么。
 * 于是"能不能删"必须在服务层自己回答，而且要在<b>界面上提前显示</b>（见 SiteNode.usageCount）。
 */
@Slf4j
@Service
public class MdProdSiteServiceImpl implements MdProdSiteService {

    /** 主数据统一走 MD 域权限 —— 与 IBA / 类型 / 字典一致 */
    private static final String T_MD = AclTargets.MD;

    private final MdProdSiteMapper siteMapper;
    private final BomStructureMapper structureMapper;
    private final ProcessRouteMapper routeMapper;
    private final AclService aclService;
    private final AuditService auditService;

    public MdProdSiteServiceImpl(MdProdSiteMapper siteMapper,
                                 BomStructureMapper structureMapper,
                                 ProcessRouteMapper routeMapper,
                                 AclService aclService,
                                 AuditService auditService) {
        this.siteMapper = siteMapper;
        this.structureMapper = structureMapper;
        this.routeMapper = routeMapper;
        this.auditService = auditService;
        this.aclService = aclService;
    }

    // ==================================================================
    // 清单
    // ==================================================================

    @Override
    public List<SiteNode> tree(boolean onlyEnabled) {
        aclService.requireDomainPerm(UserContext.get(), T_MD, PermBits.READ);
        List<MdProdSite> all = siteMapper.selectList(Wrappers.<MdProdSite>lambdaQuery()
                .eq(MdProdSite::getTenantId, TenantContext.get())
                .eq(MdProdSite::getDeletedAt, 0L)
                .eq(onlyEnabled, MdProdSite::getEnabled, 1)
                .orderByAsc(MdProdSite::getSortOrder)
                .orderByAsc(MdProdSite::getSiteCode));
        Map<String, Long> usage = usageCounts();
        return buildTree(all, usage);
    }

    // ==================================================================
    // 写操作
    // ==================================================================

    @Override
    @Transactional
    public Long create(SiteCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), T_MD, PermBits.CREATE);
        String code = requireCode(cmd);
        String kind = requireKind(cmd);
        String parent = normalizeParent(cmd, kind);

        if (countByCode(code) > 0) {
            throw BizException.of(ErrorCode.MD_SITE_DUPLICATED, "编码 " + code + " 已存在");
        }

        MdProdSite s = new MdProdSite();
        s.setId(IdWorker.getId());
        s.setTenantId(TenantContext.get());
        s.setSiteCode(code);
        s.setSiteName(blankToNull(cmd == null ? null : cmd.siteName()));
        s.setKind(kind);
        s.setParentCode(parent);
        s.setSortOrder(cmd == null || cmd.sortOrder() == null ? 100 : cmd.sortOrder());
        s.setEnabled(cmd == null || cmd.enabled() == null ? Boolean.TRUE : cmd.enabled());
        s.setRemark(blankToNull(cmd == null ? null : cmd.remark()));
        s.setDeletedAt(0L);
        s.setCreatedBy(UserContext.get());
        s.setUpdatedBy(UserContext.get());
        siteMapper.insert(s);

        auditService.human("MD_SITE_CREATE", T_MD, s.getId(), code,
                kv("kind", kind, "parent", parent, "name", String.valueOf(s.getSiteName())));
        return s.getId();
    }

    /**
     * 更新。<b>siteCode 不可改</b>。
     *
     * <p>★ 为什么连"传进来但和原来一样"也允许、而"不一样"直接拒绝（而不是静默忽略）：
     * 静默忽略会让人以为改成功了，而实际上引用它的结构还挂着旧编码 ——
     * 这类"以为改了其实没改"比报错难查得多。
     */
    @Override
    @Transactional
    public void update(Long id, SiteCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), T_MD, PermBits.UPDATE);
        MdProdSite s = require(id);
        if (cmd == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "缺少更新内容");
        }
        if (StringUtils.hasText(cmd.siteCode()) && !cmd.siteCode().trim().equals(s.getSiteCode())) {
            throw BizException.of(ErrorCode.MD_SITE_NOT_MODIFIABLE,
                    "站点/产线编码不可修改（" + s.getSiteCode() + " → " + cmd.siteCode().trim()
                            + "）。要换编码请停用旧的并新建一条");
        }
        String kind = StringUtils.hasText(cmd.kind()) ? requireKind(cmd) : s.getKind();
        String parent = StringUtils.hasText(cmd.parentCode())
                ? normalizeParent(cmd, kind)
                : s.getParentCode();

        // ★ 审计只有 5 参（action/targetType/targetId/targetName/after），没有 before 位。
        //   所以变更前后都塞进 after —— 审计要看的是"改了什么"，不是"落库了什么"。
        Map<String, Object> before = kv("code", s.getSiteCode(), "name", String.valueOf(s.getSiteName()),
                "kind", s.getKind(), "parent", s.getParentCode(),
                "enabled", String.valueOf(s.getEnabled()), "sort", String.valueOf(s.getSortOrder()));

        s.setSiteName(blankToNull(cmd.siteName()) != null ? cmd.siteName().trim() : s.getSiteName());
        s.setKind(kind);
        s.setParentCode(parent);
        if (cmd.sortOrder() != null) {
            s.setSortOrder(cmd.sortOrder());
        }
        if (cmd.enabled() != null) {
            s.setEnabled(cmd.enabled());
        }
        if (StringUtils.hasText(cmd.remark())) {
            s.setRemark(cmd.remark().trim());
        }
        s.setUpdatedBy(UserContext.get());
        siteMapper.updateById(s);

        Map<String, Object> after = kv("code", s.getSiteCode(), "name", String.valueOf(s.getSiteName()),
                "kind", s.getKind(), "parent", s.getParentCode(),
                "enabled", String.valueOf(s.getEnabled()), "sort", String.valueOf(s.getSortOrder()));
        auditService.human("MD_SITE_UPDATE", T_MD, s.getId(), s.getSiteCode(),
                kv("before", before, "after", after));
    }

    @Override
    @Transactional
    public void remove(Long id) {
        aclService.requireDomainPerm(UserContext.get(), T_MD, PermBits.DELETE);
        MdProdSite s = require(id);

        if (KIND_SITE.equals(s.getKind())) {
            long kids = siteMapper.selectCount(Wrappers.<MdProdSite>lambdaQuery()
                    .eq(MdProdSite::getTenantId, s.getTenantId())
                    .eq(MdProdSite::getParentCode, s.getSiteCode())
                    .eq(MdProdSite::getDeletedAt, 0L));
            if (kids > 0) {
                throw BizException.of(ErrorCode.MD_SITE_HAS_CHILDREN,
                        "站点 " + s.getSiteCode() + " 下仍有 " + kids + " 条产线，请先处理");
            }
        }

        long used = usageCounts().getOrDefault(s.getSiteCode(), 0L);
        if (used > 0) {
            throw BizException.of(ErrorCode.MD_SITE_IN_USE,
                    "站点/产线 " + s.getSiteCode() + " 已被 " + used
                            + " 条 MBOM 变体或工艺路线引用，不能删除。请改用「停用」");
        }

        // ★ 软删：deleted_at 进唯一键，所以删掉之后同一个 site_code 还能重新建一条
        s.setDeletedAt(System.currentTimeMillis());
        s.setUpdatedBy(UserContext.get());
        siteMapper.updateById(s);
        auditService.human("MD_SITE_DELETE", T_MD, s.getId(), s.getSiteCode(),
                kv("code", s.getSiteCode(), "kind", String.valueOf(s.getKind())));
    }

    @Override
    @Transactional
    public void toggle(Long id, boolean enabled) {
        aclService.requireDomainPerm(UserContext.get(), T_MD, PermBits.UPDATE);
        MdProdSite s = require(id);
        s.setEnabled(enabled);
        s.setUpdatedBy(UserContext.get());
        siteMapper.updateById(s);
        auditService.human("MD_SITE_TOGGLE", T_MD, s.getId(), s.getSiteCode(),
                kv("enabled", String.valueOf(enabled)));
    }

    // ==================================================================
    // 内部
    // ==================================================================

    /**
     * 各维度被引用了多少次。
     *
     * <p>★ 为什么<b>整表扫一遍在内存里数</b>而不是 group by：
     * 这里要的是"每个 code 被用了几次"，而 code 同时出现在两个不同的列上
     * （{@code bom_structure.site_code} 与 {@code line_code}），
     * SQL 侧得写两条 group by 再 union 一次；而结构头的数量级是"几百~几千"，
     * 全量取两列（不取行内容）比写那条 union 更不容易错，也更好读。
     * <b>数据量涨到需要改的时候，会表现为"这个页面打开慢"，而不是"算错了"</b> —— 这是个可观测的失效。
     */
    private Map<String, Long> usageCounts() {
        Map<String, Long> usage = new HashMap<>();
        List<BomStructure> structs = structureMapper.selectList(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getTenantId, TenantContext.get())
                .eq(BomStructure::getDeletedAt, 0L)
                .select(BomStructure::getSiteCode, BomStructure::getLineCode));
        for (BomStructure s : structs) {
            bump(usage, s.getSiteCode());
            bump(usage, s.getLineCode());
        }
        List<ProcessRoute> routes = routeMapper.selectList(Wrappers.<ProcessRoute>lambdaQuery()
                .eq(ProcessRoute::getTenantId, TenantContext.get())
                .eq(ProcessRoute::getDeletedAt, 0L)
                .select(ProcessRoute::getSiteCode));
        for (ProcessRoute r : routes) {
            bump(usage, r.getSiteCode());
        }
        return usage;
    }

    private static void bump(Map<String, Long> usage, String code) {
        if (!StringUtils.hasText(code)) {
            return;
        }
        String c = code.trim();
        if (GENERIC.equals(c)) {
            return;                       // 保留值不算"被引用"，它本来就到处都是
        }
        usage.merge(c, 1L, Long::sum);
    }

    /** Builds the site tree with its lines. Lines whose site is missing are still listed. */
    private List<SiteNode> buildTree(List<MdProdSite> all, Map<String, Long> usage) {
        Map<String, List<MdProdSite>> linesByParent = new HashMap<>();
        List<MdProdSite> sites = new ArrayList<>();
        for (MdProdSite s : all) {
            if (KIND_LINE.equals(s.getKind())) {
                linesByParent.computeIfAbsent(s.getParentCode(), k -> new ArrayList<>()).add(s);
            } else {
                sites.add(s);
            }
        }
        List<SiteNode> out = new ArrayList<>();
        for (MdProdSite s : sites) {
            List<SiteNode> kids = linesByParent.getOrDefault(s.getSiteCode(), List.of())
                    .stream().map(l -> toNode(l, usage, List.of())).toList();
            out.add(toNode(s, usage, kids));
        }
        // 兜底：parentCode 指到不存在站点的孤儿产线也要能看见，否则它永远改不了
        for (MdProdSite l : all) {
            if (KIND_LINE.equals(l.getKind())
                    && sites.stream().noneMatch(s -> s.getSiteCode().equals(l.getParentCode()))) {
                out.add(toNode(l, usage, List.of()));
            }
        }
        return out;
    }

    private static SiteNode toNode(MdProdSite s, Map<String, Long> usage, List<SiteNode> kids) {
        return new SiteNode(s.getId(), s.getSiteCode(), s.getSiteName(), s.getKind(),
                s.getParentCode(), s.getEnabled(), s.getSortOrder(), s.getRemark(),
                usage.getOrDefault(s.getSiteCode(), 0L), kids);
    }

    private MdProdSite require(Long id) {
        if (id == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "缺少 id");
        }
        MdProdSite s = siteMapper.selectById(id);
        if (s == null || (s.getDeletedAt() != null && s.getDeletedAt() > 0L)) {
            throw BizException.of(ErrorCode.MD_SITE_NOT_FOUND, "站点/产线 id=" + id);
        }
        return s;
    }

    private static String requireCode(SiteCmd cmd) {
        if (cmd == null || !StringUtils.hasText(cmd.siteCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "站点/产线编码不能为空");
        }
        String code = cmd.siteCode().trim();
        // ★ 拒绝 '*'：它是"通用"的身份，落库成普通行就变成可改名的普通数据了
        if (GENERIC.equals(code)) {
            throw BizException.of(ErrorCode.MD_SITE_CODE_RESERVED,
                    "编码 '*' 是系统保留的「通用」值，不能作为站点/产线编码");
        }
        return code;
    }

    private static String requireKind(SiteCmd cmd) {
        String kind = cmd.kind() == null ? "" : cmd.kind().trim().toUpperCase();
        if (!KIND_SITE.equals(kind) && !KIND_LINE.equals(kind)) {
            throw BizException.of(ErrorCode.MD_SITE_KIND_INVALID, "kind=" + cmd.kind());
        }
        return kind;
    }

    /**
     * 归一化上级编码。
     *
     * <p><b>为什么要在这里校验而不是只靠数据库</b>：系统不建物理外键（`docs/12`），
     * 所以"产线挂到了不存在的站点上"这类脏数据不会被数据库拦住。
     * 它不会报错，只会让"某站点下的产线"这个下拉永远少一项 ——
     * 而排查时会去查下拉逻辑，不会想到是主数据本身写坏了。
     */
    private String normalizeParent(SiteCmd cmd, String kind) {
        String raw = cmd == null ? null : cmd.parentCode();
        if (!StringUtils.hasText(raw)) {
            return KIND_SITE.equals(kind) ? GENERIC : null;
        }
        String p = raw.trim();
        if (GENERIC.equals(p)) {
            if (KIND_LINE.equals(kind)) {
                throw BizException.of(ErrorCode.MD_SITE_PARENT_INVALID,
                        "产线必须挂在具体站点下，不能直接挂在 '*' 下");
            }
            return GENERIC;
        }
        if (KIND_SITE.equals(kind)) {
            throw BizException.of(ErrorCode.MD_SITE_PARENT_INVALID,
                    "站点只能挂在顶层 '*' 下，不能挂在 " + p + " 下");
        }
        long n = countByCode(p);
        if (n == 0) {
            throw BizException.of(ErrorCode.MD_SITE_PARENT_INVALID,
                    "上级站点 " + p + " 不存在");
        }
        return p;
    }

    private long countByCode(String code) {
        return siteMapper.selectCount(Wrappers.<MdProdSite>lambdaQuery()
                .eq(MdProdSite::getTenantId, TenantContext.get())
                .eq(MdProdSite::getSiteCode, code)
                .eq(MdProdSite::getDeletedAt, 0L));
    }

    private static String blankToNull(String v) {
        return StringUtils.hasText(v) ? v.trim() : null;
    }
}
