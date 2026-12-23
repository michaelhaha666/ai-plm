package com.aiplm.plm.core.ai.role;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.draft.DraftService;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.SystemAdminService;
import com.aiplm.plm.core.service.SystemAdminService.RoleVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 角色授权建议（docs/21 §3.4「用户与组织 / 角色与权限：AI 根据岗位描述建议角色与授权，管理员确认；权限变更必审计」）。
 *
 * <p>签字位（{@code PERM_CHANGE}，上限 L2）：AI 读岗位描述，在<b>已有角色</b>里挑（不新建角色、不碰权限位），
 * 落成草稿；管理员在审阅队列看到"角色 现在 → 将来、新增了哪些权限"后确认才生效。
 * 管理员角色不进候选、也过不了草稿校验；不能给自己起草（见 {@link PermChangeDraftAction}）。
 */
@Service
public class AiRoleSuggestService {

    public static final String CAP = "AI_ROLE_SUGGEST";
    public static final String PV = "ai-role-suggest@1";
    private static final int MAX_TEXT = 2000;
    private static final Pattern LINE = Pattern.compile("^[\\s\\-*·•\\d.、)）]*([A-Z][A-Z0-9_]{1,31})\\s*[：:]\\s*(.+)$");

    static final String PROMPT = """
            你是 PLM 系统的授权助手。用户消息里是一位员工的岗位描述，以及系统里现有的角色清单（编码、名称、说明、权限）。
            请按「最小权限」原则，从清单里挑出这位员工需要的角色（通常 1 个，最多 3 个），每个一行：
            角色编码：一句话理由（对应岗位描述里的哪项职责）
            规则：角色编码只能照抄清单里的；岗位描述里看不出需要写权限的，只给只读类角色；不要输出别的内容。
            """;

    private final CapabilityService capabilityService;
    private final AclService aclService;
    private final SystemAdminService adminService;
    private final SysUserMapper userMapper;
    private final AiConversationRunner runner;
    private final DraftService draftService;
    private final ObjectMapper objectMapper;

    public AiRoleSuggestService(CapabilityService capabilityService, AclService aclService,
                                SystemAdminService adminService, SysUserMapper userMapper,
                                AiConversationRunner runner, DraftService draftService, ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.aclService = aclService;
        this.adminService = adminService;
        this.userMapper = userMapper;
        this.runner = runner;
        this.draftService = draftService;
        this.objectMapper = objectMapper;
    }

    public record Pick(String roleId, String roleCode, String roleName, String reason) {
    }

    public record Result(String sessionId, boolean degraded, String degradeReason, List<Pick> picks,
                         List<String> blocked, DraftService.DraftVO draft, String modelRef, String promptVersion) {
    }

    /**
     * Suggests roles for a user from a job description. Administrator roles and roles that do not
     * exist are filtered out, and the result is only a draft for an administrator to confirm.
     */
    public Result suggest(Long userId, String jobText) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        if (!StringUtils.hasText(jobText)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "请写一两句岗位描述（负责什么、要改什么数据）");
        }
        if (jobText.length() > MAX_TEXT) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "岗位描述过长（上限 " + MAX_TEXT + " 字）");
        }
        SysUser u = userMapper.selectById(userId);
        if (u == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "用户 " + userId + " 不存在");
        }
        if (userId.equals(UserContext.get())) {
            throw BizException.of(ErrorCode.AI_AUTONOMY_VIOLATION, "不能经 AI 给自己授权（请由另一位管理员处理）");
        }
        // 候选只含非管理员角色：管理员角色连看都不给模型看
        Map<String, RoleVO> byCode = new LinkedHashMap<>();
        for (RoleVO r : adminService.listRoles()) {
            if (!PermChangeDraftAction.isAdminRole(r)) {
                byCode.put(r.roleCode(), r);
            }
        }
        List<Map<String, Object>> roleList = new ArrayList<>();
        byCode.values().forEach(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", r.roleCode());
            m.put("name", r.name());
            m.put("description", r.description());
            m.put("permissions", r.permNames());
            roleList.add(m);
        });
        String sessionId = UUID.randomUUID().toString();
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("job", jobText.trim());
        msg.put("roles", roleList);
        AiConversationRunner.Outcome o = runner.run(new AiConversationRunner.Spec(PROMPT, json(msg), List.of(),
                sessionId, PV, jobText, LlmGateway.LEVEL_INTERNAL, 1, 2000));
        if (o.degradeReason() != null) {
            return new Result(sessionId, true, o.degradeReason() + "。可在用户管理页手工分配角色", List.of(), List.of(), null,
                    o.modelRef(), PV);
        }
        List<Pick> picks = new ArrayList<>();
        List<String> blocked = new ArrayList<>();
        for (String line : o.answer().split("\\R")) {
            Matcher m = LINE.matcher(line.strip());
            if (!m.matches()) {
                continue;
            }
            RoleVO r = byCode.get(m.group(1));
            if (r == null) {
                blocked.add(m.group(1)); // 不存在的角色 / 管理员角色：拦下
                continue;
            }
            if (picks.stream().noneMatch(p -> p.roleCode().equals(r.roleCode())) && picks.size() < 3) {
                picks.add(new Pick(String.valueOf(r.id()), r.roleCode(), r.name(), m.group(2).strip()));
            }
        }
        if (picks.isEmpty()) {
            return new Result(sessionId, true, "模型没有给出可用的角色（" + (blocked.isEmpty() ? "格式不对" : "全被拦下：" + blocked)
                    + "）。可在用户管理页手工分配角色", picks, blocked, null, o.modelRef(), PV);
        }
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("userId", String.valueOf(userId));
        payload.put("username", u.getUsername());
        payload.put("jobText", jobText.trim());
        ArrayNode ids = payload.putArray("roleIds");
        ArrayNode reasons = payload.putArray("reasons");
        for (Pick p : picks) {
            ids.add(p.roleId());
            reasons.add(p.roleName() + "：" + p.reason());
        }
        DraftService.DraftVO vo = draftService.draft(PermChangeDraftAction.OP_CODE, payload,
                new DraftService.DraftContext(sessionId, o.modelRef(), PV, jobText));
        return new Result(sessionId, false, null, picks, blocked, vo, o.modelRef(), PV);
    }

    private String json(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
