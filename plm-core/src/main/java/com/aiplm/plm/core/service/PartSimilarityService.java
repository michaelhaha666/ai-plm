package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.core.domain.MdTypeDefinition;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.mapper.MdTypeDefinitionMapper;
import com.aiplm.plm.core.mapper.PartSimilarityMapper;
import com.aiplm.plm.core.security.AclTargets;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 新建物料时的<b>相似件 / 疑似一物多码提示</b>（docs/21 §3.4「输入时实时推荐相似件、提示疑似重复」）。
 *
 * <p>★ 只提示、不拦截。"按分类的查重口径"（编码 / 名称+规格 / 图号）要客户给出才谈得上做成硬规则
 * —— 那是模块注册表里仍为预留的「物料查重规则」。这里给的是通用口径下的相似度，供人判断。
 *
 * <p>★ 确定性代码，不调模型（docs/21 §3.3：能用代码判定的不交给模型）。"同物异名、规格写法不同"
 * 里最常见的几类由归一化解决：全角 / 半角、大小写、空格与标点、乘号写法（× * X → x）。
 *
 * <p>算法：ngram 全文索引（V1_36）按相关度召回至多 {@value #PREFILTER} 行；再在内存里打分 = 名称二元组 Jaccard（0.6）+ 规格词命中率（0.4），同类型 +0.05。
 */
@Service
public class PartSimilarityService {

    private static final int PREFILTER = 300;
    private static final double MIN_SCORE = 0.45;
    /** 归一后名称完全一致 → 疑似重复（不是"相似"） */
    public static final String LEVEL_DUPLICATE = "DUPLICATE";
    public static final String LEVEL_SIMILAR = "SIMILAR";

    private static final Pattern SPEC = Pattern.compile("[a-z]*\\d+(?:[x.]\\d+)*");

    private final PartSimilarityMapper recallMapper;
    private final MdTypeDefinitionMapper typeMapper;
    private final AclService aclService;

    public PartSimilarityService(PartSimilarityMapper recallMapper, MdTypeDefinitionMapper typeMapper,
                                 AclService aclService) {
        this.recallMapper = recallMapper;
        this.typeMapper = typeMapper;
        this.aclService = aclService;
    }

    public record SimilarPartVO(Long id, String partNumber, String name, String typeName, double score,
                                String level, List<String> reasons) {
    }

    /**
     * Finds parts with a similar name: full-text recall first, then scoring by shared n-grams and
     * matching specifications.
     */
    public List<SimilarPartVO> similar(String name, Long typeId, Long excludeId, int limit) {
        if (!StringUtils.hasText(name) || name.trim().length() < 2) {
            return List.of();
        }
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        aclService.requireDomainPerm(userId, AclTargets.PART, PermBits.READ);

        String q = normalize(name);
        Set<String> qSpecs = specs(q);
        Set<String> qGrams = grams(q);

        // ---- 召回：ngram 全文索引按相关度取前 PREFILTER 条（V1_36）----
        // ★ 不用 LIKE '%片段%'：8 万条库上全表扫描 400~900ms 且命中数万行时只能按 id 截断，
        //   真正的重复件会被截掉（verify_ai_file_read S2 / S4 在 8 万条库上实测抓到，小库测不出来）。
        //   全文检索的查询串只做 NFKC / 小写 / 乘号统一，保留空格（避免跨词拼出无意义的二元组）。
        String ftQuery = Normalizer.normalize(name, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replace('×', 'x').replace('*', 'x').replace('✕', 'x').trim();
        List<Part> cands = recallMapper.recall(tenantId, ftQuery, excludeId, PREFILTER);
        if (!PermBits.has(aclService.containerPermBits(userId), PermBits.READ)) {
            Set<Long> granted = new HashSet<>(aclService.grantedTargetIds(userId, AclTargets.PART, PermBits.READ));
            cands = cands.stream().filter(p -> granted.contains(p.getId())).toList();
        }

        // ---- 打分 ----
        Map<Long, MdTypeDefinition> types = cands.isEmpty() ? Map.of()
                : typeMapper.selectBatchIds(cands.stream().map(Part::getTypeId).filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(MdTypeDefinition::getId, Function.identity(), (a, b) -> a));
        List<SimilarPartVO> out = new ArrayList<>();
        for (Part p : cands) {
            String n = normalize(p.getName());
            List<String> reasons = new ArrayList<>();
            if (n.equals(q)) {
                reasons.add("名称归一后完全相同（忽略全半角 / 大小写 / 空格 / 乘号写法）");
                out.add(vo(p, types, 1.0, LEVEL_DUPLICATE, reasons));
                continue;
            }
            double jac = jaccard(qGrams, grams(n));
            double score = jac;
            if (!qSpecs.isEmpty()) {
                Set<String> hit = new LinkedHashSet<>(qSpecs);
                hit.retainAll(specs(n));
                double specRate = (double) hit.size() / qSpecs.size();
                score = 0.6 * jac + 0.4 * specRate;
                if (!hit.isEmpty()) {
                    reasons.add("规格一致：" + String.join("、", hit));
                }
            }
            reasons.add(0, String.format(Locale.ROOT, "名称相似度 %.0f%%", jac * 100));
            if (typeId != null && typeId.equals(p.getTypeId())) {
                score = Math.min(1.0, score + 0.05);
                reasons.add("同类型");
            }
            if (score >= MIN_SCORE) {
                out.add(vo(p, types, Math.round(score * 100) / 100.0, LEVEL_SIMILAR, reasons));
            }
        }
        out.sort(Comparator.comparingDouble(SimilarPartVO::score).reversed());
        return out.size() > limit ? out.subList(0, limit) : out;
    }

    private static SimilarPartVO vo(Part p, Map<Long, MdTypeDefinition> types, double score, String level,
                                    List<String> reasons) {
        MdTypeDefinition t = p.getTypeId() == null ? null : types.get(p.getTypeId());
        return new SimilarPartVO(p.getId(), p.getPartNumber(), p.getName(), t == null ? null : t.getName(), score,
                level, reasons);
    }

    /** 归一化：NFKC（全角→半角）→ 小写 → 乘号统一为 x → 去掉空白与标点（保留字母数字、x、点、中文） */
    public static String normalize(String s) {
        if (s == null) {
            return "";
        }
        String t = Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replace('×', 'x').replace('*', 'x').replace('✕', 'x');
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (Character.isLetterOrDigit(ch) || ch == '.') {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static Set<String> specs(String normalized) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = SPEC.matcher(normalized);
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    private static Set<String> grams(String s) {
        Set<String> g = new HashSet<>();
        if (s.length() == 1) {
            g.add(s);
        }
        for (int i = 0; i + 1 < s.length(); i++) {
            g.add(s.substring(i, i + 2));
        }
        return g;
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        Set<String> inter = new HashSet<>(a);
        inter.retainAll(b);
        Set<String> union = new HashSet<>(a);
        union.addAll(b);
        return (double) inter.size() / union.size();
    }
}
