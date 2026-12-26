package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.MdNumberRule;
import com.aiplm.plm.core.domain.MdNumberSegment;
import com.aiplm.plm.core.domain.MdTypePolicy;
import com.aiplm.plm.core.dto.NumberRuleVO;
import com.aiplm.plm.core.mapper.MdNumberRuleMapper;
import com.aiplm.plm.core.mapper.MdNumberSegmentMapper;
import com.aiplm.plm.core.mapper.MdTypePolicyMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.MdNumberRuleService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 编码规则配置（P1）。
 *
 * <p>★ <b>本服务只管配置，不管发号</b> —— 这是一条有意的边界。
 * 发号时推进流水段（{@code current_value}）必须加锁：两个请求同时读到 5、
 * 各自算出 6 再写回，就会发出两个一样的编码，而编码是物料的身份证。
 * 那种并发控制属于 {@code NumberGeneratorService} 的事，
 * 放在配置服务里会让"改配置"莫名其妙地卷进事务竞争。
 *
 * <p>配置侧真正要挡的是另一件事：<b>一条规则不能没有流水段</b>。
 * 全是常量段和日期段的规则，每次生成出来的编码一模一样 ——
 * 第二个物料就会撞上第一个的编码，而唯一索引报出来的错是
 * "编码已存在"，完全指向不了"你配的规则没有流水段"。
 *
 * <p>{@code preview} 的意义也在这里：让配的人在保存前就看到
 * "我配出来的编码长这样"，而不是等建物料时才发现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MdNumberRuleServiceImpl implements MdNumberRuleService {

    private final MdNumberRuleMapper ruleMapper;
    private final MdNumberSegmentMapper segmentMapper;
    private final MdTypePolicyMapper typePolicyMapper;
    private final AclService aclService;

    // ==================== 规则 ====================

    @Override
    public List<MdNumberRule> list() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return ruleMapper.selectList(Wrappers.<MdNumberRule>lambdaQuery()
                .eq(MdNumberRule::getTenantId, TenantContext.get())
                .eq(MdNumberRule::getDeletedAt, 0L)
                .orderByAsc(MdNumberRule::getId));
    }

    @Override
    public NumberRuleVO detail(Long ruleId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        MdNumberRule r = requireRule(ruleId);
        List<MdNumberSegment> segs = segmentsOf(ruleId);
        return new NumberRuleVO(r.getId(), r.getRuleCode(), r.getName(), r.getApplicableType(),
                r.getEnabled(), new ArrayList<>(segs), previewOf(segs), usageOf(ruleId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdNumberRule create(MdNumberRule rule) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        if (rule == null || !StringUtils.hasText(rule.getRuleCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "规则编码不能为空");
        }
        Long dup = ruleMapper.selectCount(Wrappers.<MdNumberRule>lambdaQuery()
                .eq(MdNumberRule::getTenantId, tenantId)
                .eq(MdNumberRule::getRuleCode, rule.getRuleCode())
                .eq(MdNumberRule::getDeletedAt, 0L));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.NUMBER_RULE_DUPLICATED, "编码规则编码已存在：" + rule.getRuleCode());
        }
        rule.setId(null);
        rule.setTenantId(tenantId);
        if (rule.getEnabled() == null) {
            rule.setEnabled(Boolean.TRUE);
        }
        rule.setCreatedBy(userId);
        rule.setUpdatedBy(userId);
        rule.setDeletedAt(0L);
        ruleMapper.insert(rule);
        return rule;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdNumberRule update(Long ruleId, MdNumberRule patch) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        MdNumberRule r = requireRule(ruleId);

        if (StringUtils.hasText(patch.getName())) {
            r.setName(patch.getName());
        }
        if (StringUtils.hasText(patch.getApplicableType())) {
            r.setApplicableType(patch.getApplicableType());
        }
        if (patch.getEnabled() != null) {
            r.setEnabled(patch.getEnabled());
        }
        r.setUpdatedBy(UserContext.get());
        ruleMapper.updateById(r);
        return r;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long ruleId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.DELETE);
        requireRule(ruleId);

        Long used = typePolicyMapper.selectCount(Wrappers.<MdTypePolicy>lambdaQuery()
                .eq(MdTypePolicy::getTenantId, TenantContext.get())
                .eq(MdTypePolicy::getNumberRuleId, ruleId));
        if (used != null && used > 0) {
            throw BizException.of(ErrorCode.CONFLICT,
                    "有 " + used + " 个软类型正在使用该编码规则，不能删除。"
                            + "请先在这些类型上改用其他规则，再删除本规则");
        }
        // 段随规则一起消失：留下"属于已删除规则"的段没有任何意义，
        // 而且会在按 rule_id 查询时继续被扫到
        for (MdNumberSegment s : segmentsOf(ruleId)) {
            segmentMapper.deleteById(s.getId());
        }
        MdNumberRule r = requireRule(ruleId);
        r.setDeletedAt(System.currentTimeMillis());
        ruleMapper.updateById(r);
    }

    // ==================== 段 ====================

    @Override
    public List<MdNumberSegment> segmentsOf(Long ruleId) {
        return segmentMapper.selectList(Wrappers.<MdNumberSegment>lambdaQuery()
                .eq(MdNumberSegment::getRuleId, ruleId)
                .orderByAsc(MdNumberSegment::getSortOrder)
                .orderByAsc(MdNumberSegment::getId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdNumberSegment addSegment(Long ruleId, MdNumberSegment segment) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        requireRule(ruleId);

        if (segment == null || !StringUtils.hasText(segment.getSegmentType())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "段类型不能为空");
        }
        String type = segment.getSegmentType().trim().toUpperCase();
        if (!SEGMENT_TYPES.contains(type)) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "不支持的段类型：" + type + "（支持：" + String.join("/", SEGMENT_TYPES) + "）");
        }
        segment.setId(null);
        segment.setRuleId(ruleId);
        segment.setSegmentType(type);
        if (segment.getSortOrder() == null) {
            Integer max = segmentMapper.selectList(Wrappers.<MdNumberSegment>lambdaQuery()
                            .eq(MdNumberSegment::getRuleId, ruleId))
                    .stream().map(MdNumberSegment::getSortOrder)
                    .filter(java.util.Objects::nonNull)
                    .max(Integer::compareTo).orElse(0);
            segment.setSortOrder(max + 10);
        }
        if (segment.getSerialStart() == null) {
            segment.setSerialStart(1L);
        }
        if (segment.getCurrentValue() == null) {
            segment.setCurrentValue(0L);
        }
        if (!StringUtils.hasText(segment.getResetPolicy())) {
            segment.setResetPolicy("NEVER");
        }
        segmentMapper.insert(segment);
        return segment;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdNumberSegment updateSegment(Long ruleId, Long segmentId, MdNumberSegment patch) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        MdNumberSegment s = requireSegment(ruleId, segmentId);

        if (patch.getSortOrder() != null) {
            s.setSortOrder(patch.getSortOrder());
        }
        if (patch.getFixedValue() != null) {
            s.setFixedValue(patch.getFixedValue());
        }
        if (patch.getDateFormat() != null) {
            s.setDateFormat(patch.getDateFormat());
        }
        if (patch.getSerialLength() != null) {
            s.setSerialLength(patch.getSerialLength());
        }
        if (patch.getSerialStart() != null) {
            s.setSerialStart(patch.getSerialStart());
        }
        if (StringUtils.hasText(patch.getResetPolicy())) {
            s.setResetPolicy(patch.getResetPolicy().trim().toUpperCase());
        }
        if (patch.getDescription() != null) {
            s.setDescription(patch.getDescription());
        }
        // ★ currentValue 与 ruleId 不在这里改：
        //   currentValue 是发号的游标，改它等于手动拨号，属于发号服务的事；
        //   ruleId 改了等于把段挪到别的规则上，那是"删除 + 新建"
        segmentMapper.updateById(s);
        return s;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteSegment(Long ruleId, Long segmentId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.DELETE);
        MdNumberSegment s = requireSegment(ruleId, segmentId);
        // ★ 删掉最后一个流水段前先提醒：没有流水段的规则每次都生成同一个编码
        if (isCounter(s)) {
            long left = segmentsOf(ruleId).stream()
                    .filter(MdNumberRuleServiceImpl::isCounter)
                    .filter(x -> !x.getId().equals(segmentId))
                    .count();
            if (left == 0) {
                throw BizException.of(ErrorCode.PARAM_INVALID,
                        "这是本规则最后一个流水段，删掉之后每次都会生成同一个编码。"
                                + "请至少保留一个 SERIAL 或 SEQ_OF_TYPE 段，或者直接删除整条规则");
            }
        }
        segmentMapper.deleteById(s.getId());
    }

    // ==================== 内部 ====================

    private static final List<String> SEGMENT_TYPES =
            List.of("CONST", "SEPARATOR", "YEAR", "MONTH", "DAY", "SERIAL", "SEQ_OF_TYPE", "CLASS_CODE");

    private MdNumberRule requireRule(Long ruleId) {
        MdNumberRule r = ruleMapper.selectOne(Wrappers.<MdNumberRule>lambdaQuery()
                .eq(MdNumberRule::getTenantId, TenantContext.get())
                .eq(MdNumberRule::getId, ruleId)
                .eq(MdNumberRule::getDeletedAt, 0L));
        if (r == null) {
            throw BizException.of(ErrorCode.NUMBER_RULE_NOT_FOUND, "编码规则不存在：" + ruleId);
        }
        return r;
    }

    private MdNumberSegment requireSegment(Long ruleId, Long segmentId) {
        MdNumberSegment s = segmentMapper.selectOne(Wrappers.<MdNumberSegment>lambdaQuery()
                .eq(MdNumberSegment::getRuleId, ruleId)
                .eq(MdNumberSegment::getId, segmentId));
        if (s == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "编码段不存在：" + segmentId);
        }
        return s;
    }

    private long usageOf(Long ruleId) {
        Long c = typePolicyMapper.selectCount(Wrappers.<MdTypePolicy>lambdaQuery()
                .eq(MdTypePolicy::getTenantId, TenantContext.get())
                .eq(MdTypePolicy::getNumberRuleId, ruleId));
        return c == null ? 0 : c;
    }

    private static boolean isCounter(MdNumberSegment s) {
        return "SERIAL".equalsIgnoreCase(s.getSegmentType()) || "SEQ_OF_TYPE".equalsIgnoreCase(s.getSegmentType());
    }

    /** Same defaults as the generator, so that the sample shows what will really be issued. */
    private static DateTimeFormatter pattern(MdNumberSegment s, String defaultPattern) {
        String p = s.getDateFormat();
        return DateTimeFormatter.ofPattern(p == null || p.isBlank() ? defaultPattern : p);
    }

    /**
     * 按当前时间试算一个编码样例。
     *
     * <p>★ 用 {@code currentValue + 1} 表示"下一个会发到几号"，而不是当前值 ——
     * 配置页上的人关心的是"我配完之后会生成什么"，不是"上次生成了什么"。
     */
    private String previewOf(List<MdNumberSegment> segs) {
        if (segs == null || segs.isEmpty()) {
            return "";
        }
        LocalDate today = LocalDate.now();
        StringBuilder sb = new StringBuilder();
        for (MdNumberSegment s : segs) {
            String type = s.getSegmentType() == null ? "" : s.getSegmentType().toUpperCase();
            switch (type) {
                case "CONST" -> sb.append(s.getFixedValue() == null ? "" : s.getFixedValue());
                case "SEPARATOR" -> sb.append(s.getFixedValue() == null ? "-" : s.getFixedValue());
                case "YEAR" -> sb.append(today.format(pattern(s, "yyyy")));
                case "MONTH" -> sb.append(today.format(pattern(s, "yyyyMM")));
                case "DAY" -> sb.append(today.format(pattern(s, "yyyyMMdd")));
                case "SERIAL" -> {
                    long next = (s.getCurrentValue() == null ? 0 : s.getCurrentValue()) + 1;
                    int width = s.getSerialLength() == null || s.getSerialLength() <= 0 ? 1 : s.getSerialLength();
                    sb.append(String.format("%0" + width + "d", next));
                }
                case "SEQ_OF_TYPE" -> {
                    int width = s.getSerialLength() == null || s.getSerialLength() <= 0 ? 1 : s.getSerialLength();
                    sb.append(String.format("%0" + width + "d", s.getSerialStart() == null ? 1L : s.getSerialStart()));
                }
                case "CLASS_CODE" -> sb.append("{分类码}");
                default -> {
                    // 不认识的段类型：宁可把类型名原样拼出来让人看见，
                    // 也不静默跳过 —— 跳过会让样例看起来"正常"，然后配出一条坏规则
                    sb.append("[").append(type).append("]");
                }
            }
        }
        return sb.toString();
    }
}
