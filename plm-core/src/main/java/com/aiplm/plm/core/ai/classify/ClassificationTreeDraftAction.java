package com.aiplm.plm.core.ai.classify;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.draft.DraftAction;
import com.aiplm.plm.core.dto.ClassificationVO;
import com.aiplm.plm.core.dto.SaveClassificationCmd;
import com.aiplm.plm.core.mapper.ClassifyQueryMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.ClassificationService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 分类树起草（L2，{@code CLASSIFICATION_TREE_DRAFT}）的执行体。
 *
 * <p>预览给出"每个小类会收进多少件未归类物料"——管理员确认的是一个看得见后果的动作，
 * 而不是"一棵树 + 之后再说"。确认后：建大类 / 小类节点 → 核心词命中的<b>未归类</b>物料归进对应小类
 * （已归类的一件不动：分类是覆盖语义，一棵 AI 起草的树不能把人归好的件重新切一遍）。
 */
@Component
public class ClassificationTreeDraftAction implements DraftAction {

    public static final String OP_CODE = "CLASSIFICATION_TREE_DRAFT";
    private static final int PAGE = 10_000;
    private static final int ASSIGN_BATCH = 500;

    private final ClassificationService classificationService;
    private final ClassifyQueryMapper queryMapper;

    public ClassificationTreeDraftAction(ClassificationService classificationService, ClassifyQueryMapper queryMapper) {
        this.classificationService = classificationService;
        this.queryMapper = queryMapper;
    }

    @Override
    public String opCode() {
        return OP_CODE;
    }

    @Override
    public String aclTarget() {
        return AclTargets.MD;
    }

    @Override
    public long requiredPerm() {
        return PermBits.UPDATE;
    }

    @Override
    public Prepared prepare(JsonNode payload, String sourceText) {
        JsonNode tree = payload.path("tree");
        if (!tree.isArray() || tree.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "分类树为空");
        }
        Set<String> existingRoots = classificationService.tree().stream().filter(c -> c.parentId() == null)
                .map(ClassificationVO::name).collect(Collectors.toSet());
        Map<String, String> termToLeaf = new HashMap<>();
        Map<String, String> before = new TreeMap<>();
        List<String> lines = new ArrayList<>();
        for (JsonNode top : tree) {
            String topName = top.path("name").asText("").trim();
            if (topName.isEmpty() || !top.path("children").isArray() || top.path("children").isEmpty()) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "大类名称为空或没有小类");
            }
            if (existingRoots.contains(topName)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "已存在同名的顶层分类「" + topName + "」，请改名或删除后再确认");
            }
            before.put("root:" + topName, "absent");
            for (JsonNode leaf : top.path("children")) {
                String leafName = leaf.path("name").asText("").trim();
                if (leafName.isEmpty()) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, "「" + topName + "」下有小类名称为空");
                }
                for (JsonNode t : leaf.path("terms")) {
                    String term = t.asText("").trim();
                    if (termToLeaf.put(term, topName + " / " + leafName) != null) {
                        throw BizException.of(ErrorCode.PARAM_INVALID, "核心词「" + term + "」被放进了两个小类");
                    }
                }
            }
        }
        // 覆盖预览：核心词命中多少未归类物料
        Map<String, Integer> perLeaf = new LinkedHashMap<>();
        int covered = 0;
        int total = 0;
        for (Map<String, Object> r : allUnclassified()) {
            total++;
            String leaf = termToLeaf.get(CoreTerm.of(String.valueOf(r.get("name"))));
            if (leaf != null) {
                perLeaf.merge(leaf, 1, Integer::sum);
                covered++;
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (JsonNode top : tree) {
            for (JsonNode leaf : top.path("children")) {
                String key = top.path("name").asText().trim() + " / " + leaf.path("name").asText().trim();
                List<String> ts = new ArrayList<>();
                leaf.path("terms").forEach(t -> ts.add(t.asText()));
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("大类", top.path("name").asText().trim());
                m.put("小类", leaf.path("name").asText().trim());
                m.put("核心词", String.join("、", ts));
                m.put("将归入件数", perLeaf.getOrDefault(key, 0));
                rows.add(m);
            }
        }
        boolean assign = payload.path("assignParts").asBoolean(true);
        lines.add("新建 " + tree.size() + " 个大类、" + rows.size() + " 个小类");
        lines.add(assign ? "确认后把 " + covered + " 件未归类物料（共 " + total + " 件）按核心词归进对应小类；已归类的一件不动"
                : "只建分类节点，不归类物料");
        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("lines", lines);
        preview.put("table", Map.of("columns", List.of("大类", "小类", "核心词", "将归入件数"), "rows", rows));
        return new Prepared(null, "分类树（" + tree.size() + " 个大类）", String.join("；", lines), before, preview);
    }

    @Override
    public Map<String, Object> apply(JsonNode payload) {
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyMMddHHmmss"));
        Map<String, Long> leafIdByTerm = new HashMap<>();
        int roots = 0;
        int leaves = 0;
        int i = 0;
        for (JsonNode top : payload.path("tree")) {
            i++;
            ClassificationVO root = classificationService.save(new SaveClassificationCmd(null,
                    "AI" + stamp + "-" + i, top.path("name").asText().trim(), null, null, i * 10));
            roots++;
            int j = 0;
            for (JsonNode leaf : top.path("children")) {
                j++;
                ClassificationVO l = classificationService.save(new SaveClassificationCmd(null,
                        "AI" + stamp + "-" + i + "-" + j, leaf.path("name").asText().trim(), root.id(), null, j * 10));
                leaves++;
                for (JsonNode t : leaf.path("terms")) {
                    leafIdByTerm.put(t.asText().trim(), Long.valueOf(l.id()));
                }
            }
        }
        int assigned = 0;
        if (payload.path("assignParts").asBoolean(true)) {
            Map<Long, List<Long>> byLeaf = new LinkedHashMap<>();
            for (Map<String, Object> r : allUnclassified()) {
                Long leafId = leafIdByTerm.get(CoreTerm.of(String.valueOf(r.get("name"))));
                if (leafId != null) {
                    byLeaf.computeIfAbsent(leafId, k -> new ArrayList<>()).add(((Number) r.get("id")).longValue());
                }
            }
            for (Map.Entry<Long, List<Long>> e : byLeaf.entrySet()) {
                List<Long> ids = e.getValue();
                for (int k = 0; k < ids.size(); k += ASSIGN_BATCH) {
                    assigned += classificationService.assign(e.getKey(), ids.subList(k, Math.min(ids.size(), k + ASSIGN_BATCH)));
                }
            }
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("roots", roots);
        r.put("leaves", leaves);
        r.put("assigned", assigned);
        return r;
    }

    /** 全部未归类物料（键集分页扫完；只取 id 与名称，9 万件约几 MB） */
    private List<Map<String, Object>> allUnclassified() {
        List<Map<String, Object>> all = new ArrayList<>();
        Long before = null;
        while (true) {
            List<Map<String, Object>> page = queryMapper.unclassifiedPage(TenantContext.get(), before, PAGE);
            all.addAll(page);
            if (page.size() < PAGE) {
                return all;
            }
            before = ((Number) page.get(page.size() - 1).get("id")).longValue();
        }
    }
}
