package com.aiplm.plm.core.ai;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 幻觉拦截：AI 回答里引用的每个对象编码，必须出自"代码算出来的结果"（AI-D4、docs/21 §6 第 5 条）。
 *
 * <p>约定：模型在回答里把编码写成 {@code [[编码]]}（各场景的系统提示词都要求）。
 * 允许集合（{@code evidence}）由场景给：检索 = 本轮工具结果里出现过的编码；
 * 差异摘要 = 差异计算结果里的编码；反查解释 = 反查结果里的编码。
 * 不在集合里的一律替换为"已拦截"并单列 —— <b>库里存在也不行</b>：
 * "影响项必须是计算结果的子集，多出来的一律视为幻觉"（docs/21 §3.3）。
 *
 * <p>局限（写在这里，别当成没有）：只校验按约定写成 {@code [[ ]]} 的编码；
 * 模型不按约定、裸写编码的，这里看不见。所以场景层要把结构化结果（权威数据）一并返回给前端，
 * 回答文字只是解释。
 */
public final class CitationGuard {

    public static final Pattern CITATION = Pattern.compile("\\[\\[([^\\[\\]\\s]{1,64})]]");

    private CitationGuard() {
    }

    /**
     * @param partNumber 编码（字段名沿用 partNumber 保持接口兼容；kind≠PART 时是文档编号 / 变更单号）
     * @param name       编码对应的名称（来自计算结果，可为 null）
     * @param kind       PART / DOC / CHANGE —— 前端据此决定链到哪个页面
     */
    public record Citation(String partNumber, String name, String kind) {
    }

    public record Verified(String text, List<Citation> citations, List<String> blocked) {
    }

    public static Verified verify(String answer, Map<String, String> evidence) {
        return verify(answer, evidence, Map.of());
    }

    /** @param kinds 编码 → 对象类别；缺省按物料 */
    public static Verified verify(String answer, Map<String, String> evidence, Map<String, String> kinds) {
        List<Citation> citations = new ArrayList<>();
        List<String> blocked = new ArrayList<>();
        if (answer == null) {
            return new Verified(null, citations, blocked);
        }
        Set<String> seen = new LinkedHashSet<>();
        Matcher m = CITATION.matcher(answer);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String code = m.group(1);
            String replacement;
            if (evidence.containsKey(code)) {
                if (seen.add(code)) {
                    citations.add(new Citation(code, evidence.get(code), kinds.getOrDefault(code, "PART")));
                }
                replacement = "[[" + code + "]]";
            } else {
                if (!blocked.contains(code)) {
                    blocked.add(code);
                }
                replacement = "〔已拦截：" + code + " 不在计算结果中〕";
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return new Verified(sb.toString(), citations, blocked);
    }
}
