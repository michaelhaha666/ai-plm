package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.BomLine;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.BomSubstitute;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.BomDiffVO;
import com.aiplm.plm.core.dto.DiffEntry;
import com.aiplm.plm.core.mapper.BomLineMapper;
import com.aiplm.plm.core.mapper.BomSubstituteMapper;
import com.aiplm.plm.core.service.BomDiffService;
import com.aiplm.plm.core.service.BomStructureService;
import com.aiplm.plm.core.service.PlmLookupService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * BOM 对比。
 *
 * <p>★ <b>对比是读操作，不落表</b>（PRD UC-BOM-06 AC-2）。
 * 这个约束不是洁癖：预计算结果一旦落表，系统里就有了<b>第二份答案</b> ——
 * 一侧 BOM 被改过而缓存没刷，用户看到的差异是上周的；而"这结果什么时候算的"
 * 又无处可问。失效逻辑怎么补都补不全（改行、改替代料、改视图规则、跨的结构辈分……
 * 全是不同的触发点），所以干脆不算预期产物：两侧行各扫一遍、内存里比完就返回。
 * 代价是每次重算，收益是结果永远等于此刻的库 —— 对一个用来做变更决策的东西，
 * 后者比前者重要得多。
 */
@Service
@RequiredArgsConstructor
public class BomDiffServiceImpl implements BomDiffService {

    private final BomLineMapper lineMapper;
    private final BomSubstituteMapper substituteMapper;
    private final BomStructureService structureService;
    private final PlmLookupService lookup;

    @Override
    public BomDiffVO diffStructures(Long fromStructureId, Long toStructureId) {
        if (Objects.equals(fromStructureId, toStructureId)) {
            throw BizException.of(ErrorCode.BOM_DIFF_SAME_STRUCTURE,
                    "两侧是同一棵 BOM（结构 id 相同），无需对比");
        }
        BomStructure from = structureService.require(fromStructureId);
        BomStructure to = structureService.require(toStructureId);
        List<String> notes = new ArrayList<>();

        if (!Objects.equals(from.getViewCode(), to.getViewCode())) {
            // 跨视图对比是有意义的（"制造 BOM 相对设计 BOM 少了哪些件"），
            // 但必须提示，否则用户会以为系统算错了
            notes.add("两侧视图不同（" + from.getViewCode() + " vs " + to.getViewCode()
                    + "）—— 差异里会包含视图规则造成的结构性差别，不只是设计变更");
        }

        List<BomLine> fromLines = loadLines(fromStructureId);
        List<BomLine> toLines = loadLines(toStructureId);

        // 替代件另扫一遍：它挂在 bom_line 上，不进 bom_line 自己的字段，
        // 所以"逐字段比对"永远看不见它的变化 —— 必须单独取、单独比
        Map<Long, List<BomSubstitute>> subs = loadSubstitutes(fromLines, toLines);

        // 一次补齐两侧涉及到的全部主数据。
        // ★ 替代件也必须进来：差异说明里写"新增替代件 #2113…"等于没说 ——
        //   看差异的人要拿这个编码去问采购，而 id 在 PLM 外面没有任何意义。
        List<Long> partIds = new ArrayList<>();
        for (BomLine l : fromLines) {
            partIds.add(l.getChildPartId());
        }
        for (BomLine l : toLines) {
            partIds.add(l.getChildPartId());
        }
        for (List<BomSubstitute> ss : subs.values()) {
            for (BomSubstitute s : ss) {
                partIds.add(s.getSubstitutePartId());
            }
        }
        Map<Long, Part> parts = lookup.partsByIds(partIds);

        Map<String, BomLine> fromByNo = new LinkedHashMap<>();
        for (BomLine l : fromLines) {
            fromByNo.put(nvl(l.getLineNumber()), l);
        }
        Map<String, BomLine> toByNo = new LinkedHashMap<>();
        for (BomLine l : toLines) {
            toByNo.put(nvl(l.getLineNumber()), l);
        }

        List<DiffEntry> entries = new ArrayList<>();

        // ---- 按行号匹配：看图纸的人的口径（"第 20 项改件了"）----
        for (BomLine f : fromLines) {
            String no = nvl(f.getLineNumber());
            BomLine t = toByNo.get(no);
            if (t == null) {
                entries.add(removed(f, parts, "左侧有、右侧无（同结构内比对行号）"));
                continue;
            }
            if (!Objects.equals(f.getChildPartId(), t.getChildPartId())) {
                Part pf = parts.get(f.getChildPartId());
                Part pt = parts.get(t.getChildPartId());
                entries.add(new DiffEntry("CHANGED", "LINE_NO", no, no,
                        t.getChildPartId(), pt == null ? null : pt.getPartNumber(),
                        pt == null ? null : pt.getName(),
                        "childPart",
                        pf == null ? ("#" + f.getChildPartId()) : pf.getPartNumber(),
                        pt == null ? ("#" + t.getChildPartId()) : pt.getPartNumber(),
                        f.getQuantity(), t.getQuantity(),
                        "第 " + no + " 行的子件被换掉了（换件不属于「改一行」，而是结构变更）"));
                continue;
            }
            addFieldDiffs(entries, f, t, parts);
            // 只在"子件没换"时比替代件：子件本身都换了，两侧的替代件说的是两个不同的
            // 原件，比出来的差异只是换件这条变更的回声，报第二次只会让人以为有两处改动
            addSubstituteDiffs(entries, f, t, subs, parts);
        }
        for (BomLine t : toLines) {
            if (!fromByNo.containsKey(nvl(t.getLineNumber()))) {
                entries.add(added(t, parts, "右侧新增"));
            }
        }

        // ---- 按子件匹配：采购/成本的口径（"件 X 的行号变了"）----
        // 只对"两侧都有、但行号不同"的子件补一条位置变更。
        // 不做"按件匹配的增删"——那与按行号的结论重复，会让同一个变化出现两次。
        Map<Long, BomLine> toByPart = new LinkedHashMap<>();
        for (BomLine t : toLines) {
            toByPart.putIfAbsent(t.getChildPartId(), t);
        }
        for (BomLine f : fromLines) {
            BomLine t = toByPart.get(f.getChildPartId());
            if (t == null) {
                continue;
            }
            if (!nvl(f.getLineNumber()).equals(nvl(t.getLineNumber()))) {
                Part p = parts.get(f.getChildPartId());
                entries.add(new DiffEntry("CHANGED", "PART", t.getLineNumber(), t.getLineNumber(),
                        f.getChildPartId(), p == null ? null : p.getPartNumber(),
                        p == null ? null : p.getName(),
                        "lineNumber", nvl(f.getLineNumber()), nvl(t.getLineNumber()),
                        f.getQuantity(), t.getQuantity(),
                        "同一个子件换了位置（按行号口径这会表现为「删一行 + 加一行」，这里额外按子件给一条）"));
            }
        }

        entries.sort(Comparator
                .comparing((DiffEntry e) -> kindOrder(e.changeKind()))
                .thenComparing(e -> nvl(e.lineNumber()))
                .thenComparing(e -> nvl(e.field())));

        return assemble(label(from), label(to), from.getId(), to.getId(), entries, notes);
    }

    @Override
    public BomDiffVO diffRevisions(Long partId, String fromRevision, String toRevision, String viewCode) {
        String view = StringUtils.hasText(viewCode) ? viewCode : PlmLookupService.NATIVE_VIEW;
        BomStructure from = findStructureOfRevision(partId, fromRevision, view);
        BomStructure to = findStructureOfRevision(partId, toRevision, view);
        return diffStructures(from.getId(), to.getId());
    }

    // ------------------------------------------------------------------

    /**
     * Finds the structure of a part revision in the given view, with a readable error when either is
     * missing.
     */
    private BomStructure findStructureOfRevision(Long partId, String revision, String viewCode) {
        Part part = lookup.requirePart(partId);
        if (!StringUtils.hasText(revision)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "版本号不能为空，如 A / B");
        }
        List<PartRevision> all = listRevisionsOf(partId);
        PartRevision target = null;
        for (PartRevision r : all) {
            if (revision.equalsIgnoreCase(r.getRevision()) && viewCode.equalsIgnoreCase(r.getViewCode())) {
                target = r;
                break;
            }
        }
        if (target == null) {
            List<String> have = new ArrayList<>();
            for (PartRevision r : all) {
                have.add(r.getRevision() + "/" + r.getViewCode());
            }
            throw BizException.of(ErrorCode.NOT_FOUND,
                    "物料 " + part.getPartNumber() + " 没有版本 " + revision + "（视图 " + viewCode
                            + "）。现有版本：" + have);
        }
        BomStructure s = structureService.find(target.getId(), viewCode);
        if (s == null) {
            throw BizException.of(ErrorCode.BOM_STRUCTURE_NOT_FOUND,
                    "物料 " + part.getPartNumber() + " 的 " + revision + " 版在视图 " + viewCode
                            + " 下没有 BOM 结构");
        }
        return s;
    }

    /** 取某物料的全部大版本（含各视图），用于"按 A/B 版找结构" */
    private List<PartRevision> listRevisionsOf(Long partId) {
        return lookup.listRevisionsOfPart(partId);
    }

    private List<BomLine> loadLines(Long structureId) {
        return lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getStructureId, structureId)
                .eq(BomLine::getTenantId, TenantContext.get())
                .eq(BomLine::getDeletedAt, 0L)
                .orderByAsc(BomLine::getLineNumber));
    }

    /**
     * 逐字段比对。
     *
     * <p>只比对"会影响下游"的字段：用量、单位、位号、可选件、虚拟件、锁定的大版本。
     * 不比 {@code remark}（备注改了不影响备料，报出来只会淹没真正的变更）与 {@code sortOrder}
     * （排序变化已由"按子件口径的位置变更"体现）。
     */
    private void addFieldDiffs(List<DiffEntry> out, BomLine f, BomLine t, Map<Long, Part> parts) {
        String no = nvl(f.getLineNumber());
        Part p = parts.get(f.getChildPartId());
        String pn = p == null ? null : p.getPartNumber();
        String name = p == null ? null : p.getName();

        if (!bigDecimalEquals(f.getQuantity(), t.getQuantity())) {
            out.add(new DiffEntry("CHANGED", "LINE_NO", no, no, f.getChildPartId(), pn, name,
                    "quantity", str(f.getQuantity()), str(t.getQuantity()),
                    f.getQuantity(), t.getQuantity(), "用量变化"));
        }
        if (!Objects.equals(nvl(f.getUnit()), nvl(t.getUnit()))) {
            out.add(new DiffEntry("CHANGED", "LINE_NO", no, no, f.getChildPartId(), pn, name,
                    "unit", f.getUnit(), t.getUnit(), f.getQuantity(), t.getQuantity(), "单位变化"));
        }
        if (!Objects.equals(nvl(f.getFindNumber()), nvl(t.getFindNumber()))) {
            out.add(new DiffEntry("CHANGED", "LINE_NO", no, no, f.getChildPartId(), pn, name,
                    "findNumber", f.getFindNumber(), t.getFindNumber(),
                    f.getQuantity(), t.getQuantity(), "位号/件号标注变化"));
        }
        if (!Objects.equals(Boolean.TRUE.equals(f.getOptional()), Boolean.TRUE.equals(t.getOptional()))) {
            out.add(new DiffEntry("CHANGED", "LINE_NO", no, no, f.getChildPartId(), pn, name,
                    "optional", str(f.getOptional()), str(t.getOptional()),
                    f.getQuantity(), t.getQuantity(), "可选件标记变化"));
        }
        if (!Objects.equals(f.getChildRevisionId(), t.getChildRevisionId())) {
            out.add(new DiffEntry("CHANGED", "LINE_NO", no, no, f.getChildPartId(), pn, name,
                    "childRevision",
                    f.getChildRevisionId() == null ? "跟随最新" : ("锁定 #" + f.getChildRevisionId()),
                    t.getChildRevisionId() == null ? "跟随最新" : ("锁定 #" + t.getChildRevisionId()),
                    f.getQuantity(), t.getQuantity(),
                    "引用方式变化（跟随最新 ⟷ 锁定大版本）"));
        }
    }

    /**
     * 替代变更（UC-BOM-06 AC-1 四类里的第四类）。
     *
     * <p>为什么必须单列：行上每一个字段都没变、用量也没变，但挂在这行上的替代件
     * 从「甲」变成了「乙」—— 对采购来说备料清单换了一个件，对成本来说单价变了，
     * 而对"逐字段比对"的算法来说这一行<b>完全没动</b>。这是整份 PRD 里唯一一类
     * "必须额外查一张表才看得见"的差异。
     *
     * <p>比对粒度是<b>替代件本身</b>（按 substitutePartId 对齐），不是一个笼统的
     * "替代方案变了"：加一个替代件、去掉一个替代件、改当量、改优先序、停用，
     * 是五种不同的下游动作，合成一条"替代变更"等于让人自己再去库里查。
     */
    private void addSubstituteDiffs(List<DiffEntry> out, BomLine f, BomLine t,
                                    Map<Long, List<BomSubstitute>> subs, Map<Long, Part> parts) {
        List<BomSubstitute> fs = subs.getOrDefault(f.getId(), List.of());
        List<BomSubstitute> ts = subs.getOrDefault(t.getId(), List.of());
        if (fs.isEmpty() && ts.isEmpty()) {
            return;
        }
        String no = nvl(f.getLineNumber());
        Map<Long, BomSubstitute> fBySubPart = new LinkedHashMap<>();
        for (BomSubstitute s : fs) {
            fBySubPart.putIfAbsent(s.getSubstitutePartId(), s);
        }
        Map<Long, BomSubstitute> tBySubPart = new LinkedHashMap<>();
        for (BomSubstitute s : ts) {
            tBySubPart.putIfAbsent(s.getSubstitutePartId(), s);
        }

        // 并集有序遍历：先左后右，保证"同一行内的多条替代差异"聚在一起
        List<Long> union = new ArrayList<>(fBySubPart.keySet());
        for (Long id : tBySubPart.keySet()) {
            if (!union.contains(id)) {
                union.add(id);
            }
        }
        for (Long subPartId : union) {
            BomSubstitute a = fBySubPart.get(subPartId);
            BomSubstitute b = tBySubPart.get(subPartId);
            Part sp = parts.get(subPartId);
            String spn = sp == null ? ("#" + subPartId) : sp.getPartNumber();
            String spName = sp == null ? null : sp.getName();
            if (a != null && b == null) {
                out.add(subEntry(no, subPartId, spn, spName, "substitute", describe(a), null,
                        "第 " + no + " 行不再允许用 " + spn + " 替代（原：" + describe(a) + "）"));
                continue;
            }
            if (a == null && b != null) {
                out.add(subEntry(no, subPartId, spn, spName, "substitute", null, describe(b),
                        "第 " + no + " 行新增替代件 " + spn + "（" + describe(b) + "）"));
                continue;
            }
            if (!Objects.equals(nvl(a.getSubstituteType()), nvl(b.getSubstituteType()))) {
                out.add(subEntry(no, subPartId, spn, spName, "substituteType",
                        a.getSubstituteType(), b.getSubstituteType(), "替代类型变化"));
            }
            if (!bigDecimalEquals(a.getQuantity(), b.getQuantity())) {
                out.add(subEntry(no, subPartId, spn, spName, "substituteQuantity",
                        str(a.getQuantity()), str(b.getQuantity()),
                        "替代当量变化（1 个原件要用几个替代件）"));
            }
            if (!Objects.equals(a.getPriority(), b.getPriority())) {
                out.add(subEntry(no, subPartId, spn, spName, "substitutePriority",
                        str(a.getPriority()), str(b.getPriority()), "替代优先序变化（越小越先）"));
            }
            if (!Objects.equals(Boolean.TRUE.equals(a.getEnabled()), Boolean.TRUE.equals(b.getEnabled()))) {
                out.add(subEntry(no, subPartId, spn, spName, "substituteEnabled",
                        Boolean.TRUE.equals(a.getEnabled()) ? "启用" : "停用",
                        Boolean.TRUE.equals(b.getEnabled()) ? "启用" : "停用",
                        "替代件启用状态变化"));
            }
        }
    }

    private static DiffEntry subEntry(String lineNo, Long subPartId, String subPartNumber,
                                      String subPartName, String field, String oldValue,
                                      String newValue, String note) {
        // matchKey 恒为 LINE_NO：替代关系是挂在这一行上的，离开这一行就不成立
        return new DiffEntry("SUBSTITUTE", "LINE_NO", lineNo, lineNo, subPartId,
                subPartNumber, subPartName, field, oldValue, newValue, null, null, note);
    }

    /** 一条替代配置的摘要：类型 / 当量 / 优先序 / 启用 —— 缺一项就对比不出"改了什么" */
    private static String describe(BomSubstitute s) {
        return nvl(s.getSubstituteType()) + " ×" + (s.getQuantity() == null ? "1" : s.getQuantity().stripTrailingZeros().toPlainString())
                + " 优先" + (s.getPriority() == null ? "?" : s.getPriority())
                + (Boolean.TRUE.equals(s.getEnabled()) ? "" : "（已停用）");
    }

    /**
     * 一次性取两侧全部行的替代件。
     *
     * <p>停用（enabled=0）的也取：把"停用了一个替代件"报出来是这类差异存在的理由之一
     * —— 只比启用中的，会得到"替代件没了"，而真相是"还在，只是不让你用"。
     */
    private Map<Long, List<BomSubstitute>> loadSubstitutes(List<BomLine> fromLines, List<BomLine> toLines) {
        List<Long> lineIds = new ArrayList<>();
        for (BomLine l : fromLines) {
            lineIds.add(l.getId());
        }
        for (BomLine l : toLines) {
            lineIds.add(l.getId());
        }
        Map<Long, List<BomSubstitute>> r = new LinkedHashMap<>();
        if (lineIds.isEmpty()) {
            return r;
        }
        List<BomSubstitute> all = substituteMapper.selectList(Wrappers.<BomSubstitute>lambdaQuery()
                .in(BomSubstitute::getBomLineId, lineIds)
                .eq(BomSubstitute::getTenantId, TenantContext.get())
                .eq(BomSubstitute::getDeletedAt, 0L)
                .orderByAsc(BomSubstitute::getPriority)
                .orderByAsc(BomSubstitute::getId));
        for (BomSubstitute s : all) {
            r.computeIfAbsent(s.getBomLineId(), k -> new ArrayList<>()).add(s);
        }
        return r;
    }

    private DiffEntry added(BomLine t, Map<Long, Part> parts, String note) {
        Part p = parts.get(t.getChildPartId());
        return new DiffEntry("ADDED", "LINE_NO", nvl(t.getLineNumber()), nvl(t.getLineNumber()),
                t.getChildPartId(), p == null ? null : p.getPartNumber(), p == null ? null : p.getName(),
                null, null, null, null, t.getQuantity(), note);
    }

    private DiffEntry removed(BomLine f, Map<Long, Part> parts, String note) {
        Part p = parts.get(f.getChildPartId());
        return new DiffEntry("REMOVED", "LINE_NO", nvl(f.getLineNumber()), nvl(f.getLineNumber()),
                f.getChildPartId(), p == null ? null : p.getPartNumber(), p == null ? null : p.getName(),
                null, null, null, f.getQuantity(), null, note);
    }

    /** Sorts the entries into added, removed, changed and substituted groups. */
    private BomDiffVO assemble(String fromLabel, String toLabel, Long fromId, Long toId,
                               List<DiffEntry> all, List<String> notes) {
        List<DiffEntry> added = new ArrayList<>();
        List<DiffEntry> removed = new ArrayList<>();
        List<DiffEntry> changed = new ArrayList<>();
        List<DiffEntry> substitutions = new ArrayList<>();
        for (DiffEntry e : all) {
            switch (e.changeKind()) {
                case "ADDED" -> added.add(e);
                case "REMOVED" -> removed.add(e);
                case "SUBSTITUTE" -> substitutions.add(e);
                default -> changed.add(e);
            }
        }
        return new BomDiffVO(fromLabel, toLabel, fromId, toId, added, removed, changed, substitutions,
                added.size(), removed.size(), changed.size(), substitutions.size(), Boolean.FALSE, notes);
    }

    private String label(BomStructure s) {
        PartRevision rev = lookup.revisionsByIds(List.of(s.getParentPartRevisionId()))
                .get(s.getParentPartRevisionId());
        Part part = rev == null ? null : lookup.partsByIds(List.of(rev.getPartId())).get(rev.getPartId());
        String pn = part == null ? ("#" + s.getParentPartRevisionId()) : part.getPartNumber();
        return pn + " " + (rev == null ? "?" : rev.getRevision()) + " / " + s.getViewCode();
    }

    // 这里曾经有一对 writeCache / readCache，把对比结果预计算进 bom_diff 表。
    // 已删除 —— 见本类开头的类注释：对比是读操作，落一份可缓存的结果，
    // 代价是多了一个必须及时失效的真相源，而收益（少扫两张表）并不成立。
    // 相应的，bom_diff 表由 sql/V1_47__e29_drop_bom_diff_cache.sql 一并删除。

    private static int kindOrder(String kind) {
        return switch (kind == null ? "" : kind) {
            case "REMOVED" -> 0;
            case "ADDED" -> 1;
            case "SUBSTITUTE" -> 2;
            default -> 3;
        };
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static boolean bigDecimalEquals(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        // 1 与 1.000000 视为相同：直接 equals 会把"只改了小数位写法"报成变更，
        // 而用户会因此不再相信这个对比结果（与 IbaValueServiceImpl 的数值比较同一原则）
        return a.compareTo(b) == 0;
    }
}
