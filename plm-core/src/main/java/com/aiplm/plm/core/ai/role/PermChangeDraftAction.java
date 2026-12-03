package com.aiplm.plm.core.ai.role;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.draft.DraftAction;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.domain.SysUserRole;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.mapper.SysUserRoleMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.SystemAdminService;
import com.aiplm.plm.core.service.SystemAdminService.RoleVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 角色授权（签字位 {@code PERM_CHANGE}，上限 L2）的执行体：把用户的角色设成草稿里的这一组。
 *
 * <p>三条硬规则，写在代码里而不是提示词里（模型和改草稿的人都绕不过）：
 * <ol>
 *   <li><b>不经 AI 草稿授予管理员角色</b>（{@link #isAdminRole}）—— 最高权限只能由人在用户管理页手工授予；</li>
 *   <li><b>不能给自己授权</b>：草稿目标是确认人本人时拒绝（AI 给自己或他人提权是最高风险，docs/21 §3.6）；</li>
 *   <li>确认人须有系统域授权管理权限（与用户管理页同一闸门）。</li>
 * </ol>
 */
@Component
public class PermChangeDraftAction implements DraftAction {

    public static final String OP_CODE = "PERM_CHANGE";

    private final SystemAdminService adminService;
    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final AclService aclService;

    public PermChangeDraftAction(SystemAdminService adminService, SysUserMapper userMapper,
                                 SysUserRoleMapper userRoleMapper, AclService aclService) {
        this.adminService = adminService;
        this.userMapper = userMapper;
        this.userRoleMapper = userRoleMapper;
        this.aclService = aclService;
    }

    @Override
    public String opCode() {
        return OP_CODE;
    }

    @Override
    public String aclTarget() {
        return AclTargets.SYS;
    }

    @Override
    public long requiredPerm() {
        return PermBits.MANAGE_PERM;
    }

    /** 管理员角色：编码 ADMIN，或权限位等于全集 */
    static boolean isAdminRole(RoleVO r) {
        return "ADMIN".equalsIgnoreCase(r.roleCode()) || (r.permBits() & PermBits.ALL) == PermBits.ALL;
    }

    @Override
    public Prepared prepare(JsonNode payload, String sourceText) {
        Long userId = payload.path("userId").asLong(0);
        SysUser u = userMapper.selectById(userId);
        if (u == null || !Objects.equals(u.getTenantId(), TenantContext.get())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "用户 " + userId + " 不存在");
        }
        if (userId.equals(UserContext.get())) {
            throw BizException.of(ErrorCode.AI_AUTONOMY_VIOLATION, "不能经 AI 草稿给自己授权（请由另一位管理员处理）");
        }
        Map<Long, RoleVO> roles = adminService.listRoles().stream().collect(Collectors.toMap(RoleVO::id, Function.identity()));
        TreeSet<Long> proposed = new TreeSet<>();
        for (JsonNode n : payload.path("roleIds")) {
            Long id = Long.valueOf(n.asText());
            RoleVO r = roles.get(id);
            if (r == null) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "角色 " + id + " 不存在");
            }
            if (isAdminRole(r)) {
                throw BizException.of(ErrorCode.AI_AUTONOMY_VIOLATION, "不经 AI 草稿授予管理员角色「" + r.name() + "」");
            }
            proposed.add(id);
        }
        if (proposed.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "至少要有一个角色");
        }
        TreeSet<Long> current = currentRoles(userId);
        long curBits = 0;
        long newBits = 0;
        for (Long id : current) {
            curBits |= roles.containsKey(id) ? roles.get(id).permBits() : 0;
        }
        for (Long id : proposed) {
            newBits |= roles.get(id).permBits();
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        TreeSet<Long> all = new TreeSet<>(current);
        all.addAll(proposed);
        for (Long id : all) {
            RoleVO r = roles.get(id);
            if (r == null) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("角色", r.name() + "（" + r.roleCode() + "）");
            m.put("变化", current.contains(id) && proposed.contains(id) ? "保留" : proposed.contains(id) ? "新增" : "移除");
            m.put("权限", String.join("、", r.permNames()));
            rows.add(m);
        }
        List<String> lines = new ArrayList<>();
        lines.add("用户 " + u.getUsername() + "（" + u.getDisplayName() + "）的角色设为：" + proposed.stream()
                .map(id -> roles.get(id).name()).collect(Collectors.joining("、")));
        lines.add("容器级权限：" + String.join("、", aclService.permissionNames(curBits)) + " → "
                + String.join("、", aclService.permissionNames(newBits)));
        if ((newBits & ~curBits) != 0) {
            lines.add("★ 新增权限：" + String.join("、", aclService.permissionNames(newBits & ~curBits)) + " —— 权限变更是签字位，确认即由你负责");
        }
        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("lines", lines);
        preview.put("table", Map.of("columns", List.of("角色", "变化", "权限"), "rows", rows));
        Map<String, String> before = new TreeMap<>();
        before.put("roles", current.toString());
        return new Prepared(userId, u.getUsername(), String.join("；", lines), before, preview);
    }

    @Override
    public Map<String, Object> apply(JsonNode payload) {
        Long userId = payload.path("userId").asLong();
        List<Long> ids = new ArrayList<>();
        payload.path("roleIds").forEach(n -> ids.add(Long.valueOf(n.asText())));
        adminService.setUserRoles(userId, ids);
        return Map.of("userId", String.valueOf(userId), "roleCount", ids.size());
    }

    private TreeSet<Long> currentRoles(Long userId) {
        return userRoleMapper.selectList(Wrappers.<SysUserRole>lambdaQuery().eq(SysUserRole::getUserId, userId))
                .stream().map(SysUserRole::getRoleId).collect(Collectors.toCollection(TreeSet::new));
    }
}
