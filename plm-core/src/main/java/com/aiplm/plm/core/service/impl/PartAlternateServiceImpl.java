package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.BomSubstituteGroup;
import com.aiplm.plm.core.domain.BomSubstituteGroupMember;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.dto.AlternateVO;
import com.aiplm.plm.core.dto.SaveAlternateCmd;
import com.aiplm.plm.core.dto.SaveSubstituteCmd;
import com.aiplm.plm.core.dto.SubstituteVO;
import com.aiplm.plm.core.mapper.BomSubstituteGroupMapper;
import com.aiplm.plm.core.mapper.BomSubstituteGroupMemberMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.service.BomSubstituteService;
import com.aiplm.plm.core.service.MdDictService;
import com.aiplm.plm.core.service.PartAlternateService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * @see PartAlternateService —— 管理面，写操作全部委派给 {@link BomSubstituteService}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PartAlternateServiceImpl implements PartAlternateService {

    private static final String DICT_TYPE = "ALTERNATE_TYPE";
    private static final String KIND_GLOBAL = "GLOBAL";

    private final BomSubstituteService substituteService;
    private final BomSubstituteGroupMapper groupMapper;
    private final BomSubstituteGroupMemberMapper memberMapper;
    private final PartMapper partMapper;
    private final MdDictService dictService;
    private final ObjectMapper json = new ObjectMapper();

    @Override
    public List<AlternateVO> list(Long partId) {
        List<AlternateVO> out = new ArrayList<>();
        TypeInfo types = loadTypes();
        // 全局：BomSubstituteService 已按查询起点算好"另一方"
        for (SubstituteVO v : substituteService.listGlobal(partId)) {
            if (v.substitutePartId() == null || Objects.equals(v.substitutePartId(), partId)) {
                continue;
            }
            out.add(fromGlobal(v, types));
        }
        out.addAll(groupAlternates(partId, types));
        return out;
    }

    @Override
    public List<AlternateVO> candidates(Long partId) {
        List<AlternateVO> out = new ArrayList<>();
        for (AlternateVO v : list(partId)) {
            if (!Boolean.TRUE.equals(v.enabled())) {
                continue;
            }
            // 单向替代：只有当查询起点是"旧料"时新料才可作为替代；
            // 反过来的语义是"用旧料顶替新料"，那会把已停产的旧料领回产线。
            if (Boolean.FALSE.equals(v.bidirectional()) && !isForward(partId, v)) {
                continue;
            }
            out.add(v);
        }
        return out;
    }

    @Override
    public AlternateVO save(SaveAlternateCmd cmd) {
        Long a = cmd.oldPartId() == null ? null : Long.valueOf(cmd.oldPartId());
        Long b = cmd.newPartId() == null ? null : Long.valueOf(cmd.newPartId());
        if (a == null || b == null) {
            throw BizException.of(ErrorCode.ALT_SELF, "必须指定两个物料");
        }
        if (Objects.equals(a, b)) {
            throw BizException.of(ErrorCode.ALT_SELF, "不能为物料建立指向自己的替代关系");
        }
        String type = StringUtils.hasText(cmd.alternateType()) ? cmd.alternateType().toUpperCase() : "EQUIVALENT";
        // ★ 写操作只有这一条路径（经 BomSubstituteService），有序对规范化也只在那里发生
        SubstituteVO saved = substituteService.save(new SaveSubstituteCmd(
                KIND_GLOBAL, null, a, b, null, null, null, null,
                type, cmd.alternateQuantity() == null ? BigDecimal.ONE : cmd.alternateQuantity(),
                null, null, cmd.remark(), null));
        return fromGlobal(saved, loadTypes());
    }

    @Override
    public void delete(Long id) {
        substituteService.delete(KIND_GLOBAL, id);
    }

    @Override
    public AlternateVO setEnabled(Long id, boolean enabled) {
        return fromGlobal(substituteService.setEnabled(KIND_GLOBAL, id, enabled), loadTypes());
    }

    // ---------------- 内部 ----------------

    /**
     * 成组替代视角：这个物料所在的每个组里，另一侧的成员都是它的替代。
     *
     * <p>只取 {@code RELEASED} 的组 —— 草稿态的组还在编，
     * 让它参与"我这个件能换什么"的回答，等于把未评审的方案当成可用方案。
     */
    private List<AlternateVO> groupAlternates(Long partId, TypeInfo types) {
        List<BomSubstituteGroupMember> mine = memberMapper.selectList(
                Wrappers.<BomSubstituteGroupMember>lambdaQuery()
                        .eq(BomSubstituteGroupMember::getPartId, partId));
        if (mine.isEmpty()) {
            return List.of();
        }
        List<AlternateVO> out = new ArrayList<>();
        for (BomSubstituteGroupMember m : mine) {
            BomSubstituteGroup g = groupMapper.selectById(m.getGroupId());
            if (g == null || g.getDeletedAt() == null || !g.getDeletedAt().equals(0L)) {
                continue;
            }
            if (!"RELEASED".equalsIgnoreCase(g.getStateCode())) {
                continue;
            }
            String otherSide = "SOURCE".equalsIgnoreCase(m.getMemberSide()) ? "SUBSTITUTE" : "SOURCE";
            for (BomSubstituteGroupMember o : memberMapper.selectList(
                    Wrappers.<BomSubstituteGroupMember>lambdaQuery()
                            .eq(BomSubstituteGroupMember::getGroupId, g.getId())
                            .eq(BomSubstituteGroupMember::getMemberSide, otherSide))) {
                if (o.getPartId() == null || Objects.equals(o.getPartId(), partId)) {
                    continue;
                }
                // 成组的"旧料方"是 SOURCE 侧整体：方向由组的语义决定（整组一起换），
                // 单独拿其中一个成员反着用不成立，所以标单向并把 sourcePartId 指向 SOURCE 侧代表件。
                Long source = "SOURCE".equalsIgnoreCase(m.getMemberSide()) ? partId : o.getPartId();
                out.add(new AlternateVO(
                        str(o.getId()), str(o.getPartId()),
                        partNumber(o.getPartId()), partName(o.getPartId()),
                        null, null,
                        o.getQuantity() == null ? BigDecimal.ONE : o.getQuantity(),
                        Boolean.TRUE,
                        // 成组替代的语义就是"整组一起换"，单独反向使用不成立
                        Boolean.FALSE,
                        str(source),
                        "成组替代：" + g.getName(),
                        "GROUP", g.getGroupCode(), str(g.getParentPartRevisionId())));
            }
        }
        return out;
    }

    private AlternateVO fromGlobal(SubstituteVO v, TypeInfo types) {
        Long other = v.substitutePartId();
        return new AlternateVO(
                str(v.id()), str(other), partNumber(other), partName(other),
                v.substituteType(), types.label(v.substituteType()),
                v.quantity() == null ? BigDecimal.ONE : v.quantity(),
                v.enabled(), types.bidirectional(v.substituteType()),
                str(v.sourcePartId()),
                v.remark(), "GLOBAL", null, null);
    }

    /**
     * 单向替代在当前查询方向上是否可用。
     *
     * <p>判定完全依赖落库的 {@code source_part_id}（被替代方），不靠任何约定或猜测：
     * "用 id 大小推方向"是随机结论，而凭它领料的后果是旧料回流产线。
     *
     * <p>查不到 {@code sourcePartId} 的单向关系（历史数据、手工插的行）<b>不可用</b>而不是可用：
     * 方向不明的替代关系被当成可用，等于让系统替业务做了一次没有依据的决定；
     * 让它不可用，至少会在界面上暴露为"这条关系缺方向信息"，有人会去补。
     */
    private boolean isForward(Long originPartId, AlternateVO v) {
        if (!Boolean.FALSE.equals(v.bidirectional())) {
            return true;
        }
        return v.sourcePartId() != null && v.sourcePartId().equals(String.valueOf(originPartId));
    }

    // ---------------- 字典 ----------------

    /** Loads labels and direction of the alternate types from the dictionary. */
    private TypeInfo loadTypes() {
        Map<String, String> labels = new HashMap<>();
        Map<String, Boolean> bidir = new HashMap<>();
        try {
            for (MdDict d : dictService.listByType(DICT_TYPE)) {
                labels.put(d.getDictCode(), d.getDictLabel());
                if (StringUtils.hasText(d.getExtJson())) {
                    JsonNode n = json.readTree(d.getExtJson());
                    JsonNode b = n.get("bidirectional");
                    // ★ 必须同时接受 true/false、1/0、"true"：
                    //   MySQL 的 JSON_OBJECT('bidirectional', 0) 产出的是**数字 0** 而不是 JSON false，
                    //   而 ext_json 是客户可在字典管理界面里改的，写 0/1 完全正常。
                    //   只认 isBoolean() 的结果：单向替代的"方向"永远读不到，
                    //   于是所有单向关系都被当成可用 —— 旧料会被领回产线，且不报错。
                    if (b != null) {
                        if (b.isBoolean()) {
                            bidir.put(d.getDictCode(), b.asBoolean());
                        } else if (b.isNumber()) {
                            bidir.put(d.getDictCode(), b.asInt() != 0);
                        } else if (b.isTextual()) {
                            bidir.put(d.getDictCode(), Boolean.parseBoolean(b.asText().trim()));
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[ALT] 读取字典 {} 失败，方向信息将缺失：{}", DICT_TYPE, e.getMessage());
        }
        return new TypeInfo(labels, bidir);
    }

    private record TypeInfo(Map<String, String> labels, Map<String, Boolean> bidirectional) {
        String label(String code) {
            return code == null ? null : labels.get(code);
        }

        Boolean bidirectional(String code) {
            return code == null ? null : bidirectional.get(code);
        }
    }

    private String partNumber(Long partId) {
        var p = partId == null ? null : partMapper.selectById(partId);
        return p == null ? null : p.getPartNumber();
    }

    private String partName(Long partId) {
        var p = partId == null ? null : partMapper.selectById(partId);
        return p == null ? null : p.getName();
    }

    private static String str(Long v) {
        return v == null ? null : String.valueOf(v);
    }
}
