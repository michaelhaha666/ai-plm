package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.SystemAdminService;
import com.aiplm.plm.core.service.SystemAdminService.AuditQuery;
import com.aiplm.plm.core.service.SystemAdminService.AuditVO;
import com.aiplm.plm.core.service.SystemAdminService.CreateUserCmd;
import com.aiplm.plm.core.service.SystemAdminService.OrgVO;
import com.aiplm.plm.core.service.SystemAdminService.RoleVO;
import com.aiplm.plm.core.service.SystemAdminService.UpdateUserCmd;
import com.aiplm.plm.core.service.SystemAdminService.UserVO;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.format.annotation.DateTimeFormat;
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
import java.util.ArrayList;
import java.util.List;

/**
 * 系统管理：用户 / 组织 / 角色与授权 / 审计查询。全部要 SYS 域 MANAGE_PERM（服务层判）。
 *
 * <p>★ 所有 id 入参按字符串收再转 Long：前端雪花 ID 恒为字符串（docs/20 坑 11），
 * JSON 里的 id 数组若被前端误转成 number，在这里也只会是"精度已丢的数"，所以统一按文本解析。
 */
@RestController
@RequestMapping("/api/admin")
public class SystemAdminController {

    private final SystemAdminService service;

    public SystemAdminController(SystemAdminService service) {
        this.service = service;
    }

    // ---------------- 用户 ----------------

    @GetMapping("/users")
    public R<PageResult<UserVO>> users(@RequestParam(defaultValue = "1") long current,
                                       @RequestParam(defaultValue = "20") long size,
                                       @RequestParam(required = false) String keyword,
                                       @RequestParam(required = false) Long orgId) {
        return R.ok(service.pageUsers(current, size, keyword, orgId));
    }

    @PostMapping("/users")
    public R<UserVO> createUser(@RequestBody JsonNode b) {
        return R.ok(service.createUser(new CreateUserCmd(text(b, "username"), text(b, "displayName"), text(b, "email"),
                text(b, "phone"), id(b, "orgId"), text(b, "password"), ids(b, "roleIds"))));
    }

    @PutMapping("/users/{id}")
    public R<UserVO> updateUser(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.updateUser(id, new UpdateUserCmd(text(b, "displayName"), text(b, "email"),
                text(b, "phone"), id(b, "orgId"), bool(b, "enabled"), bool(b, "locked"))));
    }

    @PutMapping("/users/{id}/roles")
    public R<UserVO> setRoles(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.setUserRoles(id, ids(b, "roleIds")));
    }

    @PostMapping("/users/{id}/reset-password")
    public R<Void> resetPassword(@PathVariable Long id, @RequestBody JsonNode b) {
        service.resetPassword(id, text(b, "newPassword"));
        return R.ok();
    }

    // ---------------- 组织 ----------------

    @GetMapping("/orgs")
    public R<List<OrgVO>> orgs() {
        return R.ok(service.listOrgs());
    }

    @PostMapping("/orgs")
    public R<OrgVO> createOrg(@RequestBody JsonNode b) {
        return R.ok(service.createOrg(text(b, "orgCode"), text(b, "name"), id(b, "parentId"),
                b.hasNonNull("sortOrder") ? b.path("sortOrder").asInt() : null));
    }

    @PutMapping("/orgs/{id}")
    public R<OrgVO> updateOrg(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.updateOrg(id, text(b, "name"),
                b.hasNonNull("sortOrder") ? b.path("sortOrder").asInt() : null, bool(b, "enabled")));
    }

    // ---------------- 角色 ----------------

    @GetMapping("/roles")
    public R<List<RoleVO>> roles() {
        return R.ok(service.listRoles());
    }

    @PostMapping("/roles")
    public R<RoleVO> createRole(@RequestBody JsonNode b) {
        return R.ok(service.createRole(text(b, "roleCode"), text(b, "name"), text(b, "description"),
                b.path("permBits").asLong(0)));
    }

    @PutMapping("/roles/{id}")
    public R<RoleVO> updateRole(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.updateRole(id, text(b, "name"), text(b, "description")));
    }

    @PutMapping("/roles/{id}/perms")
    public R<RoleVO> setPerms(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.setRolePerms(id, b.path("permBits").asLong(-1)));
    }

    @DeleteMapping("/roles/{id}")
    public R<Void> deleteRole(@PathVariable Long id) {
        service.deleteRole(id);
        return R.ok();
    }

    // ---------------- 审计 ----------------

    @GetMapping("/audit")
    public R<PageResult<AuditVO>> audit(@RequestParam(defaultValue = "1") long current,
                                        @RequestParam(defaultValue = "50") long size,
                                        @RequestParam(required = false) String actorType,
                                        @RequestParam(required = false) String targetType,
                                        @RequestParam(required = false) String action,
                                        @RequestParam(required = false) String username,
                                        @RequestParam(required = false)
                                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
                                        @RequestParam(required = false)
                                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
                                        @RequestParam(required = false) String keyword) {
        return R.ok(service.pageAudit(new AuditQuery(current, size, actorType, targetType, action, username,
                from, to, keyword)));
    }

    // ---------------- 解析 ----------------

    private static String text(JsonNode b, String f) {
        JsonNode v = b == null ? null : b.get(f);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static Long id(JsonNode b, String f) {
        String s = text(b, f);
        return s == null || s.isBlank() ? null : Long.valueOf(s.trim());
    }

    private static Boolean bool(JsonNode b, String f) {
        JsonNode v = b == null ? null : b.get(f);
        return v == null || v.isNull() ? null : v.asBoolean();
    }

    private static List<Long> ids(JsonNode b, String f) {
        List<Long> out = new ArrayList<>();
        JsonNode arr = b == null ? null : b.get(f);
        if (arr != null && arr.isArray()) {
            arr.forEach(n -> out.add(Long.valueOf(n.asText().trim())));
        }
        return out;
    }
}
