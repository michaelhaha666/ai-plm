package com.aiplm.plm.core.service.impl;

import java.util.Objects;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.SysOrg;
import com.aiplm.plm.core.domain.SysRole;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.dto.CurrentUserVO;
import com.aiplm.plm.core.dto.LoginCmd;
import com.aiplm.plm.core.dto.LoginResult;
import com.aiplm.plm.core.mapper.SysOrgMapper;
import com.aiplm.plm.core.mapper.SysRoleMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.mapper.SysUserRoleMapper;
import com.aiplm.plm.core.security.JwtTokenService;
import com.aiplm.plm.core.security.LoginUser;
import com.aiplm.plm.core.security.SecurityProperties;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/** Authentication with BCrypt passwords and signed tokens. */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysOrgMapper orgMapper;
    private final JwtTokenService jwtTokenService;
    private final AclService aclService;
    private final SecurityProperties security;

    /**
     * BCrypt 代价因子默认 10。不调高到 12+ 的原因：登录是同步接口，
     * 代价每加 1 就翻倍（10→12 约 4 倍耗时）。PLM 的登录频次低，
     * 但突发并发（全员早上开工）会把线程池打满，10 是安全与可用的平衡点。
     */
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    /** Hash of a random value that no password matches; used to equalise login timing. */
    private final String dummyHash = encoder.encode(java.util.UUID.randomUUID().toString());

    @Override
    public LoginResult login(LoginCmd cmd) {
        if (security.isPublicDemo() && !security.getPublicDemoUsername().equals(cmd.username())) {
            throw BizException.of(ErrorCode.LOGIN_FAILED);
        }
        long tenantId = TenantContext.get();
        SysUser user = userMapper.findByUsername(tenantId, cmd.username());

        // 关键安全约定：用户不存在与口令错误**必须返回同一个错误码**。
        // 区分开就等于给攻击者一个用户名枚举接口 —— 他可以用"密码错"和"用户不存在"
        // 两种回包把租户内的用户名全试出来，为后续撞库缩小范围。
        if (user == null) {
            // Spend the same BCrypt time as for a real account; otherwise the response time
            // alone tells an attacker which usernames exist.
            encoder.matches(cmd.password(), dummyHash);
            log.warn("登录失败（用户不存在）：tenant={} username={}", tenantId, cmd.username());
            throw BizException.of(ErrorCode.LOGIN_FAILED);
        }
        if (!encoder.matches(cmd.password(), user.getPassword())) {
            log.warn("登录失败（口令错误）：tenant={} username={} userId={}",
                    tenantId, cmd.username(), user.getId());
            throw BizException.of(ErrorCode.LOGIN_FAILED);
        }
        // Account status is revealed only to someone who already proved they know the password.
        if (Boolean.TRUE.equals(user.getLocked())) {
            throw BizException.of(ErrorCode.ACCOUNT_LOCKED);
        }
        if (!Boolean.TRUE.equals(user.getEnabled())) {
            throw BizException.of(ErrorCode.ACCOUNT_DISABLED);
        }

        LoginUser principal = new LoginUser(user.getId(), user.getTenantId(),
                user.getUsername(), user.getDisplayName());
        String token = jwtTokenService.issue(principal);
        log.info("登录成功：tenant={} userId={} username={}", tenantId, user.getId(), user.getUsername());
        return LoginResult.of(token, jwtTokenService.ttlSeconds(), buildVO(user));
    }

    @Override
    public void assertActive(Long userId) {
        SysUser user = userId == null ? null : userMapper.selectById(userId);
        if (user == null || !Objects.equals(user.getDeletedAt(), 0L)
                || !Boolean.TRUE.equals(user.getEnabled()) || Boolean.TRUE.equals(user.getLocked())) {
            throw BizException.of(ErrorCode.UNAUTHENTICATED);
        }
    }

    @Override
    public CurrentUserVO currentUser() {
        long userId = UserContext.get();
        SysUser user = userMapper.selectById(userId);
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) {
            throw BizException.of(ErrorCode.USER_NOT_FOUND);
        }
        return buildVO(user);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changePassword(String oldPassword, String newPassword) {
        if (security.isPublicDemo()) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        if (newPassword == null || newPassword.length() < 8) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "新口令至少 8 位");
        }
        SysUser user = userMapper.selectById(UserContext.get());
        if (user == null) {
            throw BizException.of(ErrorCode.USER_NOT_FOUND);
        }
        if (!encoder.matches(oldPassword, user.getPassword())) {
            // 这里可以明确报"原口令不对" —— 因为调用方已经通过令牌证明了身份，
            // 不存在用户名枚举问题，而含糊其辞只会让用户困惑
            throw BizException.of(ErrorCode.LOGIN_FAILED, "原口令不正确");
        }
        // 只更新 password 一列。用 UpdateWrapper 显式 set，而不走 updateById(entity)：
        // 实体上的 password 标了 updateStrategy = NEVER，updateById 不会带上它（这是有意的，
        // 防止改资料时顺手把散列写回去），所以改口令必须显式 set。
        // 另外这里不把散列读到内存再回写 —— 少一次散列在业务层的流转。
        userMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                .eq(SysUser::getId, user.getId())
                .set(SysUser::getPassword, encoder.encode(newPassword))
                .set(SysUser::getUpdatedBy, UserContext.get()));
        log.info("口令已修改：userId={}", user.getId());
    }

    /**
     * Builds the profile with roles and effective permissions that the UI uses to show or hide
     * functions.
     */
    private CurrentUserVO buildVO(SysUser user) {
        List<Long> roleIds = userRoleMapper.findRoleIdsByUserId(user.getId());
        List<String> roleCodes = new ArrayList<>();
        List<String> roleNames = new ArrayList<>();
        if (roleIds != null && !roleIds.isEmpty()) {
            List<SysRole> roles = roleMapper.selectList(Wrappers.<SysRole>lambdaQuery()
                    .in(SysRole::getId, roleIds)
                    .eq(SysRole::getDeletedAt, 0L)
                    .orderByAsc(SysRole::getId));
            for (SysRole r : roles) {
                roleCodes.add(r.getRoleCode());
                roleNames.add(r.getName());
            }
        }

        String orgName = null;
        if (user.getOrgId() != null) {
            SysOrg org = orgMapper.selectById(user.getOrgId());
            orgName = org == null ? null : org.getName();
        }

        // 租户级默认权限：给前端做按钮显隐的基线。对象级权限在各自详情接口里单独给。
        long bits = aclService.containerPermBits(user.getId());
        return new CurrentUserVO(
                user.getId(), user.getUsername(), user.getDisplayName(),
                user.getEmail(), user.getPhone(), user.getOrgId(), orgName,
                user.getClearanceLevel(),
                roleCodes, roleNames,
                aclService.permissionNames(bits), bits);
    }

    /** 供种子数据生成与测试使用：把明文口令编码成 BCrypt 散列 */
    public String encodePassword(String raw) {
        return encoder.encode(raw);
    }

    static {
        // 编译期断言：PermBits.ALL 必须真的覆盖全部位，防止有人加位后忘了更新 ALL
        long expected = PermBits.READ | PermBits.UPDATE | PermBits.DELETE | PermBits.CHECKOUT
                | PermBits.CHANGE_STATE | PermBits.MANAGE_PERM | PermBits.CREATE_REVISION
                | PermBits.CREATE;
        if (PermBits.ALL != expected) {
            throw new IllegalStateException("PermBits.ALL 与实际权限位不一致");
        }
    }
}
