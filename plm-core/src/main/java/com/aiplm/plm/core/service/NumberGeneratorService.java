package com.aiplm.plm.core.service;

/**
 * 编码取号。全系统唯一允许生成业务编码的入口。
 */
public interface NumberGeneratorService {

    /**
     * 生成一个编码并<b>消耗</b>号段。
     *
     * <p>实现必须在事务内对 {@code md_number_segment} 的行加锁（{@code SELECT ... FOR UPDATE}），
     * 否则并发下必然重号 —— 而编码一旦发出就被下游引用，重号是不可修复的。
     *
     * @param ruleCode 编码规则编码（{@code md_number_rule.rule_code}）
     * @throws com.aiplm.plm.common.exception.BizException 规则不存在 / 段类型无渲染器 / 号段用尽
     */
    String generate(String ruleCode);

    /**
     * 同上，但流水段在 {@code scope} 内各自计数。
     *
     * <p>{@code scope} 是"这条序列是给谁的"：给某个分类、某个产品线、某个客户都行。
     * 没有它，"自制件从 0001 起、标准件从 0001 起"就只能靠建两条规则 + 两套段表，
     * 而客户真正想要的往往只是"各自独立地从 1 开始数"。
     *
     * @param scope 序列隔离键；null = 不隔离（与 {@link #generate(String)} 完全等价）
     */
    String generate(String ruleCode, String scope);
}
