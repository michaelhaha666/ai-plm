package com.aiplm.plm.core.service;

import com.aiplm.plm.core.domain.MdNumberRule;
import com.aiplm.plm.core.domain.MdNumberSegment;
import com.aiplm.plm.core.dto.NumberRuleVO;

import java.util.List;

/**
 * 编码规则配置（P1，`md_number_rule` + `md_number_segment`）。
 *
 * <p>一条编码规则 = 若干"段"按顺序拼起来：
 * 常量段（CONST）+ 分隔段（SEPARATOR）+ 日期段（YEAR/MONTH/DAY）+ 流水段（SERIAL）。
 * 例如 {@code PART-}{@code 2026}{@code -}{@code 0001}。
 *
 * <p>★ 这里最需要挡住的是<b>流水段的并发</b>：
 * {@code current_value} 是"当前发到几号"，两个请求同时读它、各自 +1 再写回，
 * 就会发出两个一样的编码 —— 而编码是物料的<b>身份证</b>，重号意味着两个不同物料
 * 在系统里是同一个东西，等到 BOM 里出现重号件就晚了。
 * 所以流水段的推进必须由发号服务在事务里用行锁/条件更新完成，
 * <b>本接口只负责配置，不负责发号</b>（发号走 {@code NumberGeneratorService}）。
 *
 * <p>另一个必须挡住的点：一条规则至少要有一个 SERIAL 段，否则它每次都生成同一个编码。
 */
public interface MdNumberRuleService {

    List<MdNumberRule> list();

    /** 规则详情：含它的全部段 */
    NumberRuleVO detail(Long ruleId);

    MdNumberRule create(MdNumberRule rule);

    MdNumberRule update(Long ruleId, MdNumberRule patch);

    /** 删除规则（连它的段一起）。被类型策略引用则拒绝 */
    void delete(Long ruleId);

    // ---------- 段 ----------

    List<MdNumberSegment> segmentsOf(Long ruleId);

    MdNumberSegment addSegment(Long ruleId, MdNumberSegment segment);

    MdNumberSegment updateSegment(Long ruleId, Long segmentId, MdNumberSegment patch);

    void deleteSegment(Long ruleId, Long segmentId);
}
