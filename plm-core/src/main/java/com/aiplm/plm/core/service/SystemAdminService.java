package com.aiplm.plm.core.service;

import com.aiplm.plm.common.model.PageResult;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 系统管理：用户 / 组织 / 角色与授权 / 审计查询（registry：用户与组织、角色与权限、审计日志）。
 *
 * <p>在本类之前这些全无接口 —— 加人、改权限只能直接改库，产品无法交付给管理员用。
 *
 * <p>全部操作要 SYS 域 MANAGE_PERM；每次写操作记一条 HUMAN 审计（target_type=SYS）。
 * 权限变更是签字位（docs/21 §3.6 PERM_CHANGE，最高 L2）—— 这里是人工路径，AI 没有对应工具。
 *
 * <p>三条防"把自己锁在门外"的硬规则（违反即拒绝，不给"强制"开关）：
 * <ol>
 *   <li>不能停用 / 锁定自己；</li>
 *   <li>不能让租户里失去最后一个启用的 PLATFORM 角色（ADMIN）持有人；</li>
 *   <li>PLATFORM 角色的授权不可改、不可删（V1_5：改坏了会导致没人能再配权限）。</li>
 * </ol>
 */
public interface SystemAdminService {

    // ---------------- 用户 ----------------

    PageResult<UserVO> pageUsers(long current, long size, String keyword, Long orgId);

    UserVO createUser(CreateUserCmd cmd);

    UserVO updateUser(Long id, UpdateUserCmd cmd);

    /** 整组替换用户的角色 */
    UserVO setUserRoles(Long id, List<Long> roleIds);

    /** 管理员重置口令（不需要原口令）。新口令至少 8 位 */
    void resetPassword(Long id, String newPassword);

    // ---------------- 组织 ----------------

    /** 平铺返回（含 parentId / orgPath），树由前端组装 */
    List<OrgVO> listOrgs();

    OrgVO createOrg(String orgCode, String name, Long parentId, Integer sortOrder);

    OrgVO updateOrg(Long id, String name, Integer sortOrder, Boolean enabled);

    // ---------------- 角色与授权 ----------------

    List<RoleVO> listRoles();

    RoleVO createRole(String roleCode, String name, String description, long permBits);

    RoleVO updateRole(Long id, String name, String description);

    /** 改角色的租户级基线权限（CONTAINER/0 上的 ROLE 授权）。PLATFORM 角色拒绝 */
    RoleVO setRolePerms(Long id, long permBits);

    /** 删角色：PLATFORM 拒绝；仍有用户持有时拒绝（先把人移走，免得一删就让一批人失去权限而不自知） */
    void deleteRole(Long id);

    // ---------------- 审计查询 ----------------

    PageResult<AuditVO> pageAudit(AuditQuery q);

    // ---------------- DTO ----------------

    record CreateUserCmd(String username, String displayName, String email, String phone, Long orgId,
                         String password, List<Long> roleIds) {
    }

    record UpdateUserCmd(String displayName, String email, String phone, Long orgId, Boolean enabled,
                         Boolean locked) {
    }

    record RoleBrief(Long id, String roleCode, String name) {
    }

    record UserVO(Long id, String username, String displayName, String email, String phone, Long orgId,
                  String orgName, Boolean enabled, Boolean locked, List<RoleBrief> roles, LocalDateTime createdAt) {
    }

    record OrgVO(Long id, String orgCode, String name, Long parentId, String orgPath, Integer sortOrder,
                 Boolean enabled, long userCount) {
    }

    record RoleVO(Long id, String roleCode, String name, String roleType, String description, long permBits,
                  List<String> permNames, long userCount) {
    }

    record AuditQuery(long current, long size, String actorType, String targetType, String action,
                      String username, LocalDateTime from, LocalDateTime to, String keyword) {
    }

    record AuditVO(Long id, LocalDateTime createdAt, Long operatorId, String operatorName, String actorType,
                   String aiMode, Long confirmedBy, String confirmedByName, String action, String targetType,
                   Long targetId, String targetName, String result, String errorMessage, String modelRef,
                   Long apiKeyId, String beforeJson, String afterJson, Integer durationMs) {
    }
}
