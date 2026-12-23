package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.DocRevision;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.domain.SysNotifyGroup;
import com.aiplm.plm.core.domain.SysNotifyGroupMember;
import com.aiplm.plm.core.domain.SysOrg;
import com.aiplm.plm.core.domain.SysRole;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.domain.SysUserRole;
import com.aiplm.plm.core.dto.NotifyGroupAdminVO;
import com.aiplm.plm.core.dto.NotifyGroupVO;
import com.aiplm.plm.core.dto.SaveNotifyGroupCmd;
import com.aiplm.plm.core.mapper.ChangeAffectedItemMapper;
import com.aiplm.plm.core.mapper.ChangeItemMapper;
import com.aiplm.plm.core.mapper.ChangeOrderRequestMapper;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.DocRevisionMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.mapper.SysNotifyGroupMapper;
import com.aiplm.plm.core.mapper.SysNotifyGroupMemberMapper;
import com.aiplm.plm.core.mapper.SysOrgMapper;
import com.aiplm.plm.core.mapper.SysRoleMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.mapper.SysUserRoleMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.NotifyGroupService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 通知组解析。
 *
 * <p><b>★ 只解析到人</b>：ROLE / ORG 在这里一律展开成具体用户。
 * 回执要的是"谁签收了"，一行 ROLE 回执被其中一个人签掉，其余人就再也看不出自己有没有收到。
 *
 * <p><b>★ 同一个人命中多条规则只出一行</b>，{@code reason} 保留<b>第一条</b>命中的规则 ——
 * 回执表没有"命中原因"列，原因只进预览与审计；落库只靠 {@code group_id} 回答"为什么通知了他"。
 */
@Service
@RequiredArgsConstructor
public class NotifyGroupServiceImpl implements NotifyGroupService {

    private final SysNotifyGroupMapper groupMapper;
    private final SysNotifyGroupMemberMapper memberMapper;
    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysRoleMapper roleMapper;
    private final SysOrgMapper orgMapper;
    private final ChangeItemMapper itemMapper;
    private final ChangeOrderRequestMapper orderReqMapper;
    private final ChangeAffectedItemMapper affectedMapper;
    private final PartRevisionMapper partRevisionMapper;
    private final PartMapper partMapper;
    private final DocRevisionMapper docRevisionMapper;
    private final DocMapper docMapper;
    private final AclService aclService;
    private final ObjectMapper objectMapper;

    @Override
    public List<NotifyGroupVO> list(Long changeId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.READ);
        ChangeItem change = changeId == null ? null : itemMapper.selectOne(Wrappers.<ChangeItem>lambdaQuery()
                .eq(ChangeItem::getId, changeId)
                .eq(ChangeItem::getTenantId, TenantContext.get())
                .eq(ChangeItem::getDeletedAt, 0L));
        if (changeId != null && change == null) {
            throw new BizException(ErrorCode.CHANGE_NOT_FOUND, "变更单不存在：" + changeId);
        }
        List<NotifyGroupVO> out = new ArrayList<>();
        for (SysNotifyGroup g : enabledGroups()) {
            List<NotifyGroupVO.Member> members = null;
            if (change != null) {
                List<Resolved> rs = resolve(g, change);
                Map<Long, String> names = names(rs.stream().map(Resolved::userId).toList());
                members = rs.stream().map(r -> new NotifyGroupVO.Member(String.valueOf(r.userId()),
                        names.get(r.userId()), r.reason())).toList();
            }
            String why = change == null ? null : scopeMatch(g, change);
            out.add(new NotifyGroupVO(String.valueOf(g.getId()), g.getGroupCode(), g.getName(), g.getGroupType(),
                    g.getRuleJson(), g.getChannelCode(), g.getDescription(), g.getEnabled(), members,
                    change == null ? null : why != null, why));
        }
        return out;
    }

    @Override
    public List<Resolved> resolve(Long groupId, ChangeItem change) {
        SysNotifyGroup g = groupId == null ? null : groupMapper.selectOne(Wrappers.<SysNotifyGroup>lambdaQuery()
                .eq(SysNotifyGroup::getId, groupId)
                .eq(SysNotifyGroup::getTenantId, TenantContext.get())
                .eq(SysNotifyGroup::getDeletedAt, 0L));
        if (g == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "通知组不存在：" + groupId);
        }
        if (!Boolean.TRUE.equals(g.getEnabled())) {
            // 停用的组静默跳过的话，签发人以为通知了 CCB，实际一个人都没通知到
            throw new BizException(ErrorCode.PARAM_INVALID, "通知组 " + g.getGroupCode() + " 已停用，不能用来签发");
        }
        return resolve(g, change);
    }

    // ==================================================================
    // 维护端
    // ==================================================================

    /**
     * 全部组（含停用）+ 静态成员明细。
     *
     * <p>★ 静态成员的显示名<b>批量查</b>：逐组成员各查一次的话，20 个组 × 3 类对象 = 60 次往返，
     * 而这是一张开页就要画的表。
     */
    @Override
    public List<NotifyGroupAdminVO> adminList(Long previewChangeId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.READ);
        ChangeItem preview = null;
        if (previewChangeId != null) {
            preview = itemMapper.selectOne(Wrappers.<ChangeItem>lambdaQuery()
                    .eq(ChangeItem::getId, previewChangeId)
                    .eq(ChangeItem::getTenantId, TenantContext.get())
                    .eq(ChangeItem::getDeletedAt, 0L));
            if (preview == null) {
                throw new BizException(ErrorCode.CHANGE_NOT_FOUND, "变更单不存在：" + previewChangeId);
            }
        }
        List<SysNotifyGroup> all = groupMapper.selectList(Wrappers.<SysNotifyGroup>lambdaQuery()
                .eq(SysNotifyGroup::getTenantId, TenantContext.get())
                .eq(SysNotifyGroup::getDeletedAt, 0L)
                .orderByAsc(SysNotifyGroup::getGroupCode));
        if (all.isEmpty()) {
            return List.of();
        }
        List<SysNotifyGroupMember> memberRows = memberMapper.selectList(Wrappers.<SysNotifyGroupMember>lambdaQuery()
                .in(SysNotifyGroupMember::getGroupId, all.stream().map(SysNotifyGroup::getId).toList()));
        Map<Long, List<SysNotifyGroupMember>> byGroup = new LinkedHashMap<>();
        for (SysNotifyGroupMember m : memberRows) {
            byGroup.computeIfAbsent(m.getGroupId(), k -> new ArrayList<>()).add(m);
        }
        Map<String, String> labels = memberLabels(memberRows);

        List<NotifyGroupAdminVO> out = new ArrayList<>(all.size());
        for (SysNotifyGroup g : all) {
            List<NotifyGroupAdminVO.Member> ms = byGroup.getOrDefault(g.getId(), List.of()).stream()
                    .map(m -> new NotifyGroupAdminVO.Member(
                            String.valueOf(m.getId()),
                            m.getMemberType() == null ? "USER" : m.getMemberType(),
                            String.valueOf(m.getMemberId()),
                            labels.getOrDefault(m.getMemberType() + ":" + m.getMemberId(),
                                    "已删除#" + m.getMemberId()),
                            m.getChannelCode()))
                    .toList();
            List<NotifyGroupAdminVO.Preview> pv = null;
            if (preview != null) {
                List<Resolved> rs = resolve(g, preview);
                Map<Long, String> names = names(rs.stream().map(Resolved::userId).toList());
                pv = rs.stream()
                        .map(r -> new NotifyGroupAdminVO.Preview(String.valueOf(r.userId()),
                                names.getOrDefault(r.userId(), "用户#" + r.userId()), r.reason()))
                        .toList();
            }
            out.add(new NotifyGroupAdminVO(String.valueOf(g.getId()), g.getGroupCode(), g.getName(),
                    g.getGroupType(), g.getRuleJson(), g.getChannelCode(), g.getDescription(),
                    g.getEnabled(), ms.size(), ms, pv));
        }
        return out;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public NotifyGroupAdminVO save(SaveNotifyGroupCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.UPDATE);
        if (cmd == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "请求体不能为空");
        }
        long tenantId = TenantContext.get();
        String name = trim(cmd.name());
        if (!StringUtils.hasText(name)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "通知组名称不能为空");
        }
        String type = StringUtils.hasText(cmd.groupType()) ? cmd.groupType().trim().toUpperCase() : "STATIC";
        if (!"STATIC".equals(type) && !"DYNAMIC".equals(type)) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "通知组类型只能是 STATIC（固定名单）或 DYNAMIC（规则解析）：" + cmd.groupType());
        }
        boolean dynamic = "DYNAMIC".equals(type);
        String rule = normalizeRule(cmd.ruleJson(), dynamic);
        List<SysNotifyGroupMember> members = normalizeMembers(cmd.members(), dynamic);
        boolean enabled = cmd.enabled() == null || cmd.enabled();

        SysNotifyGroup g;
        if (!StringUtils.hasText(cmd.id())) {
            String code = trim(cmd.groupCode()).toUpperCase();
            if (!StringUtils.hasText(code)) {
                throw new BizException(ErrorCode.PARAM_INVALID,
                        "通知组编码不能为空 —— 它是规则与默认组匹配引用的东西，不能靠 id");
            }
            if (!code.matches("^[A-Z][A-Z0-9_]{1,63}$")) {
                throw new BizException(ErrorCode.PARAM_INVALID,
                        "通知组编码只能是大写字母、数字、下划线，且以字母开头：" + code);
            }
            assertCodeFree(tenantId, code, null);
            g = new SysNotifyGroup();
            g.setTenantId(tenantId);
            g.setGroupCode(code);
            g.setName(name);
            g.setGroupType(type);
            g.setRuleJson(rule);
            g.setChannelCode(trim(cmd.channelCode()));
            g.setDescription(trim(cmd.description()));
            g.setEnabled(enabled);
            g.setCreatedBy(UserContext.get());
            g.setUpdatedBy(UserContext.get());
            g.setDeletedAt(0L);
            groupMapper.insert(g);
        } else {
            g = loadGroup(Long.valueOf(trim(cmd.id())));
            if (StringUtils.hasText(cmd.groupCode())
                    && !cmd.groupCode().trim().equalsIgnoreCase(g.getGroupCode())) {
                // 改编码 = 所有按编码引用的地方静默失效。宁可拒绝，也不留一个"看起来改好了"的系统
                throw new BizException(ErrorCode.NOTIFY_GROUP_CODE_IMMUTABLE,
                        "通知组编码不可修改（" + g.getGroupCode() + " → " + cmd.groupCode().trim()
                                + "）。编码被 rule_json 的角色引用、被默认组匹配（NG_CHANGE_DEFAULT）和运维脚本使用，"
                                + "改了不会报错，只会让引用处静默不命中。要换编码请新建一个组再停用旧的。");
            }
            g.setName(name);
            g.setGroupType(type);
            g.setRuleJson(rule);
            g.setChannelCode(trim(cmd.channelCode()));
            g.setDescription(trim(cmd.description()));
            g.setEnabled(enabled);
            g.setUpdatedBy(UserContext.get());
            groupMapper.updateById(g);

            // 成员整份替换：先物理删（这张表没有 deleted_at，见实体注释），再按提交重建
            memberMapper.delete(Wrappers.<SysNotifyGroupMember>lambdaQuery()
                    .eq(SysNotifyGroupMember::getGroupId, g.getId()));
        }
        for (SysNotifyGroupMember m : members) {
            m.setTenantId(tenantId);
            m.setGroupId(g.getId());
            memberMapper.insert(m);
        }
        return adminList(null).stream()
                .filter(v -> String.valueOf(g.getId()).equals(v.id()))
                .findFirst()
                .orElseThrow(() -> new BizException(ErrorCode.NOTIFY_GROUP_NOT_FOUND, "保存后读不到该通知组：" + g.getId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public NotifyGroupAdminVO setEnabled(Long id, boolean enabled) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.UPDATE);
        SysNotifyGroup g = loadGroup(id);
        g.setEnabled(enabled);
        g.setUpdatedBy(UserContext.get());
        groupMapper.updateById(g);
        return adminList(null).stream()
                .filter(v -> String.valueOf(id).equals(v.id()))
                .findFirst()
                .orElseThrow(() -> new BizException(ErrorCode.NOTIFY_GROUP_NOT_FOUND, "通知组不存在：" + id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.DELETE);
        SysNotifyGroup g = loadGroup(id);
        g.setDeletedAt(System.currentTimeMillis());
        g.setUpdatedBy(UserContext.get());
        groupMapper.updateById(g);
        memberMapper.delete(Wrappers.<SysNotifyGroupMember>lambdaQuery()
                .eq(SysNotifyGroupMember::getGroupId, g.getId()));
    }

    // ==================================================================
    // 内部
    // ==================================================================

    private SysNotifyGroup loadGroup(Long id) {
        SysNotifyGroup g = id == null ? null : groupMapper.selectOne(Wrappers.<SysNotifyGroup>lambdaQuery()
                .eq(SysNotifyGroup::getId, id)
                .eq(SysNotifyGroup::getTenantId, TenantContext.get())
                .eq(SysNotifyGroup::getDeletedAt, 0L));
        if (g == null) {
            throw new BizException(ErrorCode.NOTIFY_GROUP_NOT_FOUND, "通知组不存在：" + id);
        }
        return g;
    }

    /** 唯一键是 (tenant_id, group_code, deleted_at)，所以软删过的同名编码可以重用 —— 这里按同样的口径判 */
    private void assertCodeFree(long tenantId, String code, Long selfId) {
        SysNotifyGroup hit = groupMapper.selectOne(Wrappers.<SysNotifyGroup>lambdaQuery()
                .eq(SysNotifyGroup::getTenantId, tenantId)
                .eq(SysNotifyGroup::getGroupCode, code)
                .eq(SysNotifyGroup::getDeletedAt, 0L));
        if (hit != null && !Objects.equals(hit.getId(), selfId)) {
            throw new BizException(ErrorCode.NOTIFY_GROUP_CODE_DUPLICATED, "通知组编码已存在：" + code);
        }
    }

    /**
     * 校验并<b>规范化</b> DYNAMIC 规则。
     *
     * <p>★ 三条都要查，因为每一条失败的表现都是"组永远解析成空"，而不是报错：
     * 规则为空、规则里没有任何生效条件、规则里写了不存在的角色码/组织码。
     */
    private String normalizeRule(String ruleJson, boolean dynamic) {
        if (!dynamic) {
            return null;
        }
        if (!StringUtils.hasText(ruleJson)) {
            throw new BizException(ErrorCode.NOTIFY_GROUP_RULE_INVALID,
                    "DYNAMIC 组必须给解析规则（roles / orgs / includeAuthor / includeOwner / includeAffectedOwner）");
        }
        JsonNode rule;
        try {
            rule = objectMapper.readTree(ruleJson);
        } catch (Exception e) {
            throw new BizException(ErrorCode.NOTIFY_GROUP_RULE_INVALID, "规则不是合法 JSON：" + e.getMessage());
        }
        if (rule == null || !rule.isObject()) {
            throw new BizException(ErrorCode.NOTIFY_GROUP_RULE_INVALID, "规则必须是一个 JSON 对象");
        }
        List<String> roles = texts(rule.get("roles"));
        List<String> orgs = texts(rule.get("orgs"));
        boolean flags = rule.path("includeAuthor").asBoolean(false)
                || rule.path("includeOwner").asBoolean(false)
                || rule.path("includeAffectedOwner").asBoolean(false);
        if (roles.isEmpty() && orgs.isEmpty() && !flags) {
            throw new BizException(ErrorCode.NOTIFY_GROUP_RULE_INVALID,
                    "规则里没有任何生效条件 —— 这个组会永远解析成 0 个人，而签发人不会收到任何提示");
        }
        if (!roles.isEmpty()) {
            List<SysRole> found = roleMapper.selectList(Wrappers.<SysRole>lambdaQuery()
                    .eq(SysRole::getTenantId, TenantContext.get())
                    .in(SysRole::getRoleCode, roles)
                    .eq(SysRole::getDeletedAt, 0L));
            List<String> missing = roles.stream()
                    .filter(c -> found.stream().noneMatch(r -> c.equalsIgnoreCase(r.getRoleCode())))
                    .toList();
            if (!missing.isEmpty()) {
                // 拼错一个字母不报错，只会让这个组永远解析成空 —— 那是本次维护最想避免的失败形态
                throw new BizException(ErrorCode.NOTIFY_GROUP_RULE_INVALID,
                        "规则里的角色码在系统中不存在：" + String.join("、", missing));
            }
        }
        if (!orgs.isEmpty()) {
            List<SysOrg> found = orgMapper.selectList(Wrappers.<SysOrg>lambdaQuery()
                    .eq(SysOrg::getTenantId, TenantContext.get())
                    .in(SysOrg::getOrgCode, orgs)
                    .eq(SysOrg::getDeletedAt, 0L));
            List<String> missing = orgs.stream()
                    .filter(c -> found.stream().noneMatch(o -> c.equalsIgnoreCase(o.getOrgCode())))
                    .toList();
            if (!missing.isEmpty()) {
                throw new BizException(ErrorCode.NOTIFY_GROUP_RULE_INVALID,
                        "规则里的组织码在系统中不存在：" + String.join("、", missing));
            }
        }
        // 规范化后再存：同一份规则只有一种字符形态，比对与排障才有意义
        return rule.toString();
    }

    /** Removes duplicates and checks member types. Dynamic groups have no stored members. */
    private List<SysNotifyGroupMember> normalizeMembers(List<SaveNotifyGroupCmd.Member> raw, boolean dynamic) {
        if (dynamic) {
            // DYNAMIC 组的成员由规则算出，手填的名单会被忽略 —— 静默忽略比报错更糟，所以显式丢弃并留注释
            return List.of();
        }
        if (raw == null || raw.isEmpty()) {
            throw new BizException(ErrorCode.NOTIFY_GROUP_EMPTY_STATIC,
                    "STATIC 组至少要有一个成员 —— 空名单组等于没建，签发时一个人也通知不到");
        }
        Map<String, SysNotifyGroupMember> uniq = new LinkedHashMap<>();
        for (SaveNotifyGroupCmd.Member m : raw) {
            String type = StringUtils.hasText(m.memberType()) ? m.memberType().trim().toUpperCase() : "USER";
            if (!List.of("USER", "ROLE", "ORG").contains(type)) {
                throw new BizException(ErrorCode.NOTIFY_GROUP_MEMBER_INVALID, "不支持的成员类型：" + type);
            }
            Long mid;
            try {
                mid = Long.valueOf(trim(m.memberId()));
            } catch (Exception e) {
                throw new BizException(ErrorCode.NOTIFY_GROUP_MEMBER_INVALID, "成员 id 不是合法数字：" + m.memberId());
            }
            SysNotifyGroupMember row = new SysNotifyGroupMember();
            row.setMemberType(type);
            row.setMemberId(mid);
            row.setChannelCode(trim(m.channelCode()));
            // 同一个人用两种身份加两遍会在回执里出现两行 —— 唯一键会拦，但先在这里去重能给出人话
            uniq.putIfAbsent(type + ":" + mid, row);
        }
        assertMembersExist(uniq);
        return new ArrayList<>(uniq.values());
    }

    /** Rejects members that do not exist or were deleted. */
    private void assertMembersExist(Map<String, SysNotifyGroupMember> rows) {
        List<Long> userIds = idsOf(rows, "USER");
        List<Long> roleIds = idsOf(rows, "ROLE");
        List<Long> orgIds = idsOf(rows, "ORG");
        if (!userIds.isEmpty()) {
            long alive = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                    .in(SysUser::getId, userIds).eq(SysUser::getDeletedAt, 0L));
            if (alive != userIds.size()) {
                throw new BizException(ErrorCode.NOTIFY_GROUP_MEMBER_INVALID, "有用户成员不存在或已删除：" + userIds);
            }
        }
        if (!roleIds.isEmpty()) {
            long alive = roleMapper.selectCount(Wrappers.<SysRole>lambdaQuery()
                    .in(SysRole::getId, roleIds).eq(SysRole::getDeletedAt, 0L));
            if (alive != roleIds.size()) {
                throw new BizException(ErrorCode.NOTIFY_GROUP_MEMBER_INVALID, "有角色成员不存在或已删除：" + roleIds);
            }
        }
        if (!orgIds.isEmpty()) {
            long alive = orgMapper.selectCount(Wrappers.<SysOrg>lambdaQuery()
                    .in(SysOrg::getId, orgIds).eq(SysOrg::getDeletedAt, 0L));
            if (alive != orgIds.size()) {
                throw new BizException(ErrorCode.NOTIFY_GROUP_MEMBER_INVALID, "有组织成员不存在或已删除：" + orgIds);
            }
        }
    }

    private static List<Long> idsOf(Map<String, SysNotifyGroupMember> rows, String type) {
        return rows.values().stream().filter(r -> type.equals(r.getMemberType()))
                .map(SysNotifyGroupMember::getMemberId).toList();
    }

    /** 成员显示名：三类对象一次一批查完 */
    private Map<String, String> memberLabels(List<SysNotifyGroupMember> rows) {
        Map<String, String> out = new LinkedHashMap<>();
        List<Long> userIds = rows.stream().filter(r -> "USER".equals(r.getMemberType()))
                .map(SysNotifyGroupMember::getMemberId).distinct().toList();
        List<Long> roleIds = rows.stream().filter(r -> "ROLE".equals(r.getMemberType()))
                .map(SysNotifyGroupMember::getMemberId).distinct().toList();
        List<Long> orgIds = rows.stream().filter(r -> "ORG".equals(r.getMemberType()))
                .map(SysNotifyGroupMember::getMemberId).distinct().toList();
        if (!userIds.isEmpty()) {
            for (SysUser u : userMapper.selectBatchIds(userIds)) {
                out.put("USER:" + u.getId(),
                        StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : u.getUsername());
            }
        }
        if (!roleIds.isEmpty()) {
            for (SysRole r : roleMapper.selectBatchIds(roleIds)) {
                out.put("ROLE:" + r.getId(), r.getName());
            }
        }
        if (!orgIds.isEmpty()) {
            for (SysOrg o : orgMapper.selectBatchIds(orgIds)) {
                out.put("ORG:" + o.getId(), o.getName());
            }
        }
        return out;
    }

    private static String trim(String v) {
        return v == null ? null : v.trim();
    }

    /** Expands a group to users, each with the reason for being included. */
    private List<Resolved> resolve(SysNotifyGroup g, ChangeItem change) {
        Map<Long, String> hit = new LinkedHashMap<>();
        if ("STATIC".equalsIgnoreCase(g.getGroupType())) {
            for (SysNotifyGroupMember m : memberMapper.selectList(Wrappers.<SysNotifyGroupMember>lambdaQuery()
                    .eq(SysNotifyGroupMember::getGroupId, g.getId()))) {
                switch (m.getMemberType() == null ? "USER" : m.getMemberType()) {
                    case "ROLE" -> usersOfRoleIds(List.of(m.getMemberId())).forEach(u -> hit.putIfAbsent(u, "名单角色"));
                    case "ORG" -> usersOfOrgIds(List.of(m.getMemberId())).forEach(u -> hit.putIfAbsent(u, "名单组织"));
                    default -> hit.putIfAbsent(m.getMemberId(), "名单成员");
                }
            }
        } else {
            JsonNode rule = parse(g);
            for (String roleCode : texts(rule.get("roles"))) {
                List<Long> roleIds = roleMapper.selectList(Wrappers.<SysRole>lambdaQuery()
                                .eq(SysRole::getTenantId, TenantContext.get())
                                .eq(SysRole::getRoleCode, roleCode)
                                .eq(SysRole::getDeletedAt, 0L))
                        .stream().map(SysRole::getId).toList();
                usersOfRoleIds(roleIds).forEach(u -> hit.putIfAbsent(u, "角色 " + roleCode));
            }
            List<String> orgCodes = texts(rule.get("orgs"));
            if (!orgCodes.isEmpty()) {
                List<Long> orgIds = orgMapper.selectList(Wrappers.<SysOrg>lambdaQuery()
                                .eq(SysOrg::getTenantId, TenantContext.get())
                                .in(SysOrg::getOrgCode, orgCodes)
                                .eq(SysOrg::getDeletedAt, 0L))
                        .stream().map(SysOrg::getId).toList();
                usersOfOrgIds(orgIds).forEach(u -> hit.putIfAbsent(u, "组织"));
            }
            if (change != null) {
                if (rule.path("includeAuthor").asBoolean(false)) {
                    // ★ "发起人"指的是提出变更的人 —— ECO 的 author 是批准 ECR 的那个 CCB，
                    //   所以要回溯到来源 ECR 的发起人，否则真正提出问题的人永远收不到结果
                    putIfPresent(hit, change.getAuthorId(), "发起人");
                    for (Long ecrId : orderReqMapper.ecrIdsOf(change.getId())) {
                        ChangeItem ecr = itemMapper.selectById(ecrId);
                        putIfPresent(hit, ecr == null ? null : ecr.getAuthorId(), "发起人（来源 ECR）");
                    }
                }
                if (rule.path("includeOwner").asBoolean(false)) {
                    putIfPresent(hit, change.getAssigneeId(), "受理人");
                }
                if (rule.path("includeAffectedOwner").asBoolean(false)) {
                    affectedOwners(change.getId()).forEach(u -> hit.putIfAbsent(u, "受影响对象负责人"));
                }
            }
        }
        List<Resolved> out = new ArrayList<>();
        hit.forEach((uid, reason) -> out.add(new Resolved(uid, g.getId(), reason)));
        return out;
    }

    private List<SysNotifyGroup> enabledGroups() {
        return groupMapper.selectList(Wrappers.<SysNotifyGroup>lambdaQuery()
                .eq(SysNotifyGroup::getTenantId, TenantContext.get())
                .eq(SysNotifyGroup::getEnabled, Boolean.TRUE)
                .eq(SysNotifyGroup::getDeletedAt, 0L)
                .orderByAsc(SysNotifyGroup::getId));
    }

    /**
     * 适用范围（V1_43，rule_json.scope）：这个组是否适用于这张变更单。返回命中原因，不适用返回 null。
     *
     * <p>{@code {"always":true}} 任何变更；{@code {"categories":[...]}} 变更类别命中；
     * {@code {"clsPrefixes":[...]}} 任一受影响物料的分类码 / 编码前缀命中（两者都写时须同时满足）。
     * 只是<b>建议</b>：签发页据此预选，人可以改。STATIC 组没有 rule_json，因此没有适用范围。
     * 规则读不出来时按"不适用"处理，不抛 —— 建议是锦上添花，不能让签发页因此打不开。
     */
    private String scopeMatch(SysNotifyGroup g, ChangeItem change) {
        JsonNode scope;
        try {
            scope = StringUtils.hasText(g.getRuleJson())
                    ? objectMapper.readTree(g.getRuleJson()).path("scope") : objectMapper.missingNode();
        } catch (Exception e) {
            return null;
        }
        if (!scope.isObject()) {
            return null;
        }
        if (scope.path("always").asBoolean(false)) {
            return "任何变更都通知";
        }
        List<String> cats = texts(scope.get("categories"));
        List<String> prefixes = texts(scope.get("clsPrefixes"));
        if (cats.isEmpty() && prefixes.isEmpty()) {
            return null;
        }
        List<String> why = new ArrayList<>();
        if (!cats.isEmpty()) {
            if (change.getCategory() == null || !cats.contains(change.getCategory())) {
                return null;
            }
            why.add("变更类别 " + change.getCategory());
        }
        if (!prefixes.isEmpty()) {
            String hit = null;
            for (ChangeAffectedItem a : affectedMapper.selectList(Wrappers.<ChangeAffectedItem>lambdaQuery()
                    .eq(ChangeAffectedItem::getChangeId, change.getId())
                    .eq(ChangeAffectedItem::getTargetType, "PART_REVISION"))) {
                PartRevision r = partRevisionMapper.selectById(a.getTargetId());
                Part p = r == null ? null : partMapper.selectById(r.getPartId());
                if (p == null) {
                    continue;
                }
                for (String pre : prefixes) {
                    if ((p.getClsCode() != null && p.getClsCode().startsWith(pre)) || p.getPartNumber().startsWith(pre)) {
                        hit = p.getPartNumber() + " 属于 " + pre;
                        break;
                    }
                }
                if (hit != null) {
                    break;
                }
            }
            if (hit == null) {
                return null;
            }
            why.add("受影响物料 " + hit);
        }
        return String.join("，", why);
    }

    private JsonNode parse(SysNotifyGroup g) {
        if (!StringUtils.hasText(g.getRuleJson())) {
            // DYNAMIC 组没有规则 = 一个永远解析成空的组；报出来，而不是让签发人以为"组里本来就没人"
            throw new BizException(ErrorCode.PARAM_INVALID, "通知组 " + g.getGroupCode() + " 是 DYNAMIC 但没有 rule_json");
        }
        try {
            return objectMapper.readTree(g.getRuleJson());
        } catch (Exception e) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "通知组 " + g.getGroupCode() + " 的 rule_json 不是合法 JSON：" + e.getMessage());
        }
    }

    private static List<String> texts(JsonNode arr) {
        List<String> out = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            arr.forEach(n -> {
                if (StringUtils.hasText(n.asText())) {
                    out.add(n.asText().trim());
                }
            });
        }
        return out;
    }

    private static void putIfPresent(Map<Long, String> hit, Long userId, String reason) {
        if (userId != null) {
            hit.putIfAbsent(userId, reason);
        }
    }

    private List<Long> usersOfRoleIds(Collection<Long> roleIds) {
        if (roleIds.isEmpty()) {
            return List.of();
        }
        return userRoleMapper.selectList(Wrappers.<SysUserRole>lambdaQuery().in(SysUserRole::getRoleId, roleIds))
                .stream().map(SysUserRole::getUserId).filter(Objects::nonNull).distinct().toList();
    }

    /** 组织含下级：orgPath 是路径枚举，子树一次 LIKE（见 {@link SysOrg}） */
    private List<Long> usersOfOrgIds(Collection<Long> orgIds) {
        if (orgIds.isEmpty()) {
            return List.of();
        }
        List<Long> all = new ArrayList<>(orgIds);
        for (SysOrg o : orgMapper.selectBatchIds(orgIds)) {
            if (StringUtils.hasText(o.getOrgPath())) {
                orgMapper.selectList(Wrappers.<SysOrg>lambdaQuery()
                                .likeRight(SysOrg::getOrgPath, o.getOrgPath())
                                .eq(SysOrg::getDeletedAt, 0L))
                        .forEach(c -> all.add(c.getId()));
            }
        }
        return userMapper.selectList(Wrappers.<SysUser>lambdaQuery()
                        .in(SysUser::getOrgId, all).eq(SysUser::getDeletedAt, 0L))
                .stream().map(SysUser::getId).distinct().toList();
    }

    /** 受影响对象的负责人 = 物料 / 文档的创建人（本项目没有单独的 owner 列） */
    private List<Long> affectedOwners(Long changeId) {
        List<Long> out = new ArrayList<>();
        for (ChangeAffectedItem a : affectedMapper.selectList(Wrappers.<ChangeAffectedItem>lambdaQuery()
                .eq(ChangeAffectedItem::getChangeId, changeId))) {
            if ("PART_REVISION".equals(a.getTargetType())) {
                PartRevision r = partRevisionMapper.selectById(a.getTargetId());
                Part p = r == null ? null : partMapper.selectById(r.getPartId());
                if (p != null && p.getCreatedBy() != null) {
                    out.add(p.getCreatedBy());
                }
            } else if ("DOC_REVISION".equals(a.getTargetType())) {
                DocRevision r = docRevisionMapper.selectById(a.getTargetId());
                Doc d = r == null ? null : docMapper.selectById(r.getDocId());
                if (d != null && d.getCreatedBy() != null) {
                    out.add(d.getCreatedBy());
                }
            }
        }
        return out.stream().distinct().toList();
    }

    private Map<Long, String> names(Collection<Long> ids) {
        Map<Long, String> out = new LinkedHashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        for (SysUser u : userMapper.selectBatchIds(ids)) {
            out.put(u.getId(), StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : u.getUsername());
        }
        return out;
    }
}
