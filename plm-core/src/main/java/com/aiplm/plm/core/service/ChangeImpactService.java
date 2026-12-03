package com.aiplm.plm.core.service;

import java.util.List;
import java.util.Map;

/**
 * 变更影响分析（registry change-impact）：<b>代码算</b>的那一半，不依赖 AI 能力开关。
 *
 * <p>已评估（人勾进影响项的）与未评估候选（反查出来、还没勾的）<b>分组返回、绝不合并</b> ——
 * 两者在台账上的法律含义相反（见 {@code ImpactAnalysisVO} 的说明）。
 * 风险标记的规则只在这里写一份，影响分析页、导出、AI 逐项解释共用（AI 只在这份结果上写说明）。
 */
public interface ChangeImpactService {

    String GROUP_EVALUATED = "EVALUATED";
    String GROUP_CANDIDATE = "CANDIDATE";

    /**
     * @param seedPartIds 反查种子（物料 id）；为空时取本单已有的物料类影响项
     */
    Analysis analyze(Long changeId, List<Long> seedPartIds);

    /** 导出 xlsx：两个 sheet（已评估 / 未评估候选）+ 首行口径；口径与 {@link #analyze} 完全一致 */
    byte[] export(Long changeId, List<Long> seedPartIds);

    /** 代码判出的一条风险：kind 供程序判断，message 给人看 */
    record Risk(String kind, String message) {
    }

    /**
     * 一项。path 是反查路径（"X ← Y ← Z"），depth：0 = 种子本身、1 = 直接上级、≥2 = 隔代；
     * 已评估项的 depth 为 null（它是人勾进来的，不一定来自反查）。
     */
    record Row(String group, String targetType, Long targetId, String targetCode, String targetName,
               String targetRevision, Integer depth, String impactType, Boolean released, Boolean locked,
               String path, List<Risk> risks) {
    }

    /** riskCounts：每种风险出现几项（看板式小结，前端做筛选用） */
    record Analysis(String changeId, String changeNo, String changeName, String stateCode, List<String> seedCodes,
                    List<Row> rows, int evaluatedCount, int candidateCount, Map<String, Integer> riskCounts,
                    String summary) {
    }

    /**
     * 风险规则（唯一一份）。
     *
     * @param depth    候选的反查层数；已评估项传 null
     * @param released 对象是否已发布（null = 不知道，不判）
     */
    static List<Risk> risks(String group, String targetType, Integer depth, Boolean released, Boolean locked,
                            String impactType) {
        List<Risk> out = new java.util.ArrayList<>();
        boolean doc = "DOC_REVISION".equals(targetType);
        if (GROUP_CANDIDATE.equals(group)) {
            out.add(new Risk("NOT_EVALUATED", "反查算出、但还没勾进影响项：评估后要么纳入、要么明确排除，不能留空"));
        }
        if (Boolean.FALSE.equals(released)) {
            out.add(new Risk("UNRELEASED", (doc ? "文档" : "对象") + "尚未发布：改未发布对象通常意味着流程倒置，评估时可考虑退回"));
        } else if (Boolean.TRUE.equals(released) && depth != null && depth >= 1) {
            out.add(new Risk(doc ? "RELEASED_DOC" : "RELEASED_PARENT",
                    doc ? "描述它的文档已发布：若内容随之变化须升版，并回收旧版受控副本"
                            : "上级已发布：若一起改须升版并走本变更，不能直接修改"));
        }
        if (depth != null && depth >= 2) {
            out.add(new Risk("INDIRECT", "隔代上级（第 " + depth + " 层）：影响经中间件传导，看中间件是否也改了"));
        }
        if (Boolean.TRUE.equals(locked)) {
            out.add(new Risk("LOCKED", "已被本变更单业务锁定：执行前任何人（含管理员）不可检出"));
        }
        if ("OBSOLETE".equals(impactType)) {
            out.add(new Risk("OBSOLETE", "处置为失效：确认它的上级已有替代件，否则上级 BOM 会出现失效件"));
        }
        return out;
    }
}
