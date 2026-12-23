package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.MdNumberRule;
import com.aiplm.plm.core.domain.MdNumberSegment;
import com.aiplm.plm.core.enums.SegmentType;
import com.aiplm.plm.core.mapper.MdNumberRuleMapper;
import com.aiplm.plm.core.mapper.MdNumberSegmentMapper;
import com.aiplm.plm.core.service.NumberGeneratorService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 编码取号实现。
 *
 * <p><b>并发正确性</b>：整个 {@link #generate} 在一个事务里，SERIAL 段用
 * {@code SELECT ... FOR UPDATE} 锁行到事务提交。这是全项目唯一必须用悲观锁的地方 ——
 * 取号频率不高（每天几十上百次），行锁的代价可以忽略；而重号的代价是不可逆的。
 */
@Service
public class NumberGeneratorServiceImpl implements NumberGeneratorService {

    /**
     * {@code md_number_segment.reset_key} 的列宽（见迁移 V1_53）。
     *
     * <p>它原本是 VARCHAR(20)，只装得下"2026"这种周期键。加了"按分类隔离序列"
     * （scope = {@code CLS:<19 位 id>}）之后，一个键就是 28 字符 —— 于是"带分类新建物料"
     * 会撞上 MySQL 的 {@code Data truncation}，而页面上只显示"系统内部错误"。
     */
    private static final int MAX_RESET_KEY_LEN = 128;


    private final MdNumberRuleMapper ruleMapper;
    private final MdNumberSegmentMapper segmentMapper;

    public NumberGeneratorServiceImpl(MdNumberRuleMapper ruleMapper,
                                      MdNumberSegmentMapper segmentMapper) {
        this.ruleMapper = ruleMapper;
        this.segmentMapper = segmentMapper;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String generate(String ruleCode) {
        return generate(ruleCode, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String generate(String ruleCode, String scope) {
        MdNumberRule rule = ruleMapper.selectOne(Wrappers.<MdNumberRule>lambdaQuery()
                .eq(MdNumberRule::getTenantId, TenantContext.get())
                .eq(MdNumberRule::getRuleCode, ruleCode)
                .eq(MdNumberRule::getEnabled, Boolean.TRUE)
                .eq(MdNumberRule::getDeletedAt, 0L));

        if (rule == null) {
            throw BizException.of(ErrorCode.PART_NUMBER_RULE_MISSING,
                    "编码规则不存在或未启用：" + ruleCode);
        }

        List<MdNumberSegment> segments = segmentMapper.selectList(
                Wrappers.<MdNumberSegment>lambdaQuery()
                        .eq(MdNumberSegment::getRuleId, rule.getId())
                        .orderByAsc(MdNumberSegment::getSortOrder));

        if (segments.isEmpty()) {
            throw BizException.of(ErrorCode.PART_NUMBER_RULE_MISSING,
                    "编码规则 " + ruleCode + " 没有定义任何段");
        }

        // ★ scope 是"这次给谁编号"，必须显式往下传给流水段。
        //   取号是稀有的、慢的、要加锁的操作，用 ThreadLocal 传会在异步/嵌套调用里丢，
        //   而丢了的后果是"分错了序列" —— 编号看着正常，语义却错了。
        StringBuilder number = new StringBuilder();
        for (MdNumberSegment segment : segments) {
            number.append(render(segment, scope));
        }
        return number.toString();
    }

    /** Renders one segment of a number rule. */
    private String render(MdNumberSegment segment, String scope) {
        String type = segment.getSegmentType();
        if (type == null) {
            throw unsupported(segment);
        }
        return switch (type) {
            case SegmentType.CONST, SegmentType.SEPARATOR ->
                    segment.getFixedValue() == null ? "" : segment.getFixedValue();
            case SegmentType.YEAR -> formatDate(segment, "yyyy");
            case SegmentType.MONTH -> formatDate(segment, "yyyyMM");
            case SegmentType.DAY -> formatDate(segment, "yyyyMMdd");
            // A plain serial is shared by all classes. Passing the scope here would restart it at 1 for
            // every classified part and collide with numbers already in use.
            case SegmentType.SERIAL -> nextSerial(segment, null);
            case SegmentType.SEQ_OF_TYPE -> nextSerial(segment, scope);
            default -> throw unsupported(segment);
        };
    }

    private String formatDate(MdNumberSegment segment, String defaultPattern) {
        String pattern = segment.getDateFormat();
        if (pattern == null || pattern.isBlank()) {
            pattern = defaultPattern;
        }
        return DateTimeFormatter.ofPattern(pattern).format(LocalDate.now());
    }

    /**
     * 取下一个流水号。必须在事务内调用。
     *
     * <p>顺序是"先锁 → 读 → 判断是否跨周期 → 写"，任何一步颠倒都会重号或跳号。
     *
     * @param scope 序列隔离键（{@code SegmentType.SEQ_OF_TYPE} 用）。
     *              它和周期键一起拼进 {@code reset_key}：
     *              「2026|CLS:12」与「2026|CLS:13」是两个互不干扰的序列，
     *              而跨月时 {resetKey} 前缀变了，两个序列同时归零 ——
     *              这正是"每月各自从 1 开始"与"每类各自从 1 开始"叠在一起时该有的样子。
     */
    private String nextSerial(MdNumberSegment segment, String scope) {
        Long locked = segmentMapper.lockCurrentValue(segment.getId());
        if (locked == null) {
            throw BizException.of(ErrorCode.PART_NUMBER_SEGMENT_EXHAUSTED,
                    "编码段不存在：id=" + segment.getId());
        }

        long start = segment.getSerialStart() == null ? 1L : segment.getSerialStart();
        String periodKey = currentPeriodKey(segment.getResetPolicy());
        String domainKey = StringUtils.hasText(scope) ? periodKey + "|" + scope : periodKey;
        // ★ 超长要在这里炸，不能留给 MySQL 抛 "Data too long for column 'reset_key'"。
        //   后者是 DataIntegrityViolationException，落到页面上是"系统内部错误 10004"，
        //   而真实原因只是"序列隔离键拼长了"—— 排查方向会整个跑偏。
        //   128 = 迁移 V1_53 后的列宽；分类 id 是 19 位雪花号，正常拼出来 30 字符以内。
        if (domainKey != null && domainKey.length() > MAX_RESET_KEY_LEN) {
            throw BizException.of(ErrorCode.PART_NUMBER_SEGMENT_EXHAUSTED,
                    "编码段的周期键过长（" + domainKey.length() + " > " + MAX_RESET_KEY_LEN
                            + "）：scope=" + scope + "。" + "请缩短分类标识或调整 reset 策略");
        }
        long next;

        // Read the key under the lock: the segment was loaded before it, so two requests arriving at the
        // start of a period would both see the old key, both reset, and both return the first number.
        if (domainKey != null && !domainKey.equals(segmentMapper.lockResetKey(segment.getId()))) {
            // 跨周期（跨年/跨月/跨日）重置回起点
            next = start;
            segmentMapper.resetCurrentValue(segment.getId(), next, domainKey);
        } else {
            // 老数据 current_value 可能小于起点（规则改过），这里兜底到起点而不是回退
            next = Math.max(locked, start - 1L) + 1L;
            segmentMapper.updateCurrentValue(segment.getId(), next);
        }

        Integer width = segment.getSerialLength();
        return (width == null || width <= 0)
                ? String.valueOf(next)
                : String.format("%0" + width + "d", next);
    }

    /** 返回当前周期标识；NEVER 策略返回 null 表示永不重置 */
    private String currentPeriodKey(String resetPolicy) {
        if (resetPolicy == null) {
            return null;
        }
        LocalDate today = LocalDate.now();
        return switch (resetPolicy) {
            case "YEARLY" -> String.valueOf(today.getYear());
            case "MONTHLY" -> String.format("%04d%02d", today.getYear(), today.getMonthValue());
            case "DAILY" -> today.format(DateTimeFormatter.BASIC_ISO_DATE);
            default -> null;
        };
    }

    private BizException unsupported(MdNumberSegment segment) {
        return BizException.of(ErrorCode.NUMBER_SEGMENT_UNSUPPORTED,
                "编码段类型 " + segment.getSegmentType() + " 没有对应的渲染器"
                        + "（md_number_segment.id=" + segment.getId() + "）；"
                        + "新增段类型需要注册渲染器，不能靠枚举兜底");
    }
}
