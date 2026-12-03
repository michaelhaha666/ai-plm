package com.aiplm.plm.core.ai.suggest;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

/**
 * 一类 L1 建议「被人采纳」时做什么（与 L2 的 {@code DraftAction} 对应）。
 *
 * <p>★ 采纳是<b>人的写操作</b>：{@link #adopt} 必须走领域服务（权限、密级、"已发布不可变"在那里），
 * 审计照领域服务原样记 HUMAN —— L1 的定义就是"人选择、人执行"，AI 只给候选。
 * 没有业务写入的建议（如发放对象候选：采纳 = 填进发放对话框）返回 null 即可。
 */
public interface SuggestionHandler {

    /** 必须已登记在 {@code ai_autonomy_policy}，且当前级别 ≥ L1 才允许出建议 */
    String opCode();

    /** 鉴权落点（{@code AclTargets}）与采纳者须具备的权限 —— 看得到建议不等于能采纳 */
    String aclTarget();

    long requiredPerm();

    /**
     * @param targetId  建议针对的对象
     * @param candidate 人选中的那个候选（原样取自 {@code candidates_json}）
     * @return 回执（给前端提示用），可为 null
     */
    Map<String, Object> adopt(Long targetId, JsonNode candidate);
}
