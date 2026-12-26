package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.core.domain.SysAuditLog;
import com.aiplm.plm.core.mapper.SysAuditLogMapper;
import com.aiplm.plm.core.service.AuditService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Writes audit records for actions of people and of AI. */
@Service
@RequiredArgsConstructor
public class AuditServiceImpl implements AuditService {

    /** 列宽：target_name 255 / error_message 500。超长截断而不是让审计写失败 */
    private static final int TARGET_NAME_MAX = 255;
    private static final int ERROR_MAX = 500;

    private final SysAuditLogMapper auditMapper;
    private final ObjectMapper objectMapper;

    /** 当前线程的作用域深度。0 = 不在作用域内；1 = 最外层；>1 = 嵌套（记录被抑制） */
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    @Override
    public Scope scope() {
        int[] d = DEPTH.get();
        d[0]++;
        return () -> {
            if (--d[0] <= 0) {
                // 归零即清：线程池复用线程时不残留状态
                DEPTH.remove();
            }
        };
    }

    @Override
    public void record(AuditEntry e) {
        if (DEPTH.get()[0] > 1) {
            return;
        }
        SysAuditLog row = new SysAuditLog();
        row.setTenantId(TenantContext.get());
        Long uid = UserContext.get();
        row.setOperatorId(uid);
        row.setCreatedBy(uid);
        row.setActorType(e.actorType() == null ? ACTOR_HUMAN : e.actorType());
        row.setAiMode(e.aiMode());
        row.setConfirmedBy(e.confirmedBy());
        row.setApiKeyId(e.apiKeyId());
        row.setModelRef(e.modelRef());
        row.setPromptVersion(e.promptVersion());
        row.setAutonomyLevel(e.autonomyLevel());
        row.setAiSessionId(e.aiSessionId());
        row.setAction(e.action());
        row.setTargetType(e.targetType());
        row.setTargetId(e.targetId());
        row.setTargetName(cut(e.targetName(), TARGET_NAME_MAX));
        row.setBeforeJson(e.beforeJson());
        row.setAfterJson(e.afterJson());
        row.setResult(e.success() ? "SUCCESS" : "FAIL");
        row.setErrorMessage(cut(e.errorMessage(), ERROR_MAX));
        row.setDurationMs(e.durationMs());
        auditMapper.insert(row);
    }

    @Override
    public void human(String action, String targetType, Long targetId, String targetName, Object after) {
        String json;
        try {
            json = after == null ? null : objectMapper.writeValueAsString(after);
        } catch (JsonProcessingException ex) {
            // 审计写不出来就让操作失败（本类约定：不吞）
            throw new IllegalStateException("审计内容序列化失败：" + ex.getMessage(), ex);
        }
        record(AuditEntry.human(action, targetType, targetId, targetName, null, json));
    }

    @Override
    public void system(String action, String targetType, Long targetId, String targetName, Object after) {
        record(AuditEntry.system(action, targetType, targetId, targetName, null, toJson(after)));
    }

    private String toJson(Object after) {
        try {
            return after == null ? null : objectMapper.writeValueAsString(after);
        } catch (JsonProcessingException ex) {
            // 审计写不出来就让操作失败（本类约定：不吞）
            throw new IllegalStateException("审计内容序列化失败：" + ex.getMessage(), ex);
        }
    }

    @Override
    public List<OperationShare> operationShare(int days) {
        int d = Math.max(1, Math.min(days, 366));
        List<Map<String, Object>> rows = auditMapper.countWritesByModuleAndActor(
                TenantContext.get(), LocalDateTime.now().minusDays(d));
        // module -> [human, ai, system]
        Map<String, long[]> acc = new TreeMap<>();
        for (Map<String, Object> r : rows) {
            String module = String.valueOf(r.get("module"));
            String actor = String.valueOf(r.get("actor"));
            long cnt = ((Number) r.get("cnt")).longValue();
            long[] a = acc.computeIfAbsent(module, k -> new long[3]);
            switch (actor) {
                case ACTOR_AI -> a[1] += cnt;
                case ACTOR_SYSTEM -> a[2] += cnt;
                default -> a[0] += cnt;
            }
        }
        List<OperationShare> out = new ArrayList<>(acc.size());
        for (Map.Entry<String, long[]> en : acc.entrySet()) {
            long[] a = en.getValue();
            long humanAndAi = a[0] + a[1];
            // 分母只取「人 + AI」：系统任务（定时、回收）既不是人工也不是 AI 替代的那部分
            Double share = humanAndAi == 0 ? null : (double) a[0] / humanAndAi;
            out.add(new OperationShare(en.getKey(), a[0], a[1], a[2], share));
        }
        return out;
    }

    private static String cut(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max - 1) + "…";
    }
}
