package com.aiplm.plm.core.service;

import com.aiplm.plm.core.domain.MdVersionRule;

import java.util.List;

/**
 * 版本规则配置（P1，`md_version_rule`）。
 *
 * <p>它回答的是 PLM 里最容易扯皮的一个问题：<b>这次改动算不算升大版本？</b>
 * 答案来自客户自己的工程规范，所以必须是配置而不是代码 ——
 * 详见 {@link MdVersionRule} 的类注释。
 *
 * <p>★ 有一条硬约束必须在服务层守住：{@code sequenceJson} 必须是<b>合法 JSON</b>。
 * 存进去一个坏 JSON，读的一方解析失败时往往只能吞掉异常返回"没有序列"，
 * 于是下一次升版静默失败 —— 用户以为升了，其实没升。
 * 所以写的时候就校验（{@code VERSION_RULE_SEQUENCE_INVALID}），
 * 而不是等读的时候祈祷。
 */
public interface MdVersionRuleService {

    List<MdVersionRule> list();

    MdVersionRule detail(Long ruleId);

    MdVersionRule create(MdVersionRule rule);

    MdVersionRule update(Long ruleId, MdVersionRule patch);

    /** 删除规则。被类型策略（md_type_policy.version_rule_id）引用则拒绝 */
    void delete(Long ruleId);
}
