package com.aiplm.plm.core.change;

import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.aiplm.plm.core.domain.ChangeItem;

import java.util.List;

/**
 * 影响项处置策略（UC-CHG-07）。
 *
 * <p><b>★★ 为什么是注册表而不是 switch</b>：UC-CHG-07 AC-6 要求"新增一种处置策略
 * （如降版）＝ 字典加一行 + 执行器注册一个，<b>不改表结构</b>"。
 * switch 做不到这一点 —— 每加一种策略都要改那个 switch 所在的类并整体回归。
 *
 * <p>执行器按 {@link #codes()} 认领策略码，执行器（{@code ChangeService#execute}）
 * 在建 bean 时把 {@code 码 → 处理器} 摊成一张 Map。
 * 于是"字典里有这个策略但没人实现"这类配置缺失，会在执行时以
 * <b>未注册的策略</b>报出来，而不是被 default 分支静默吞掉 ——
 * 后者是最坏的失败方式：用户以为执行了，其实什么都没发生。
 *
 * <p>{@link #supports(String)} 是第二道缝：策略是"怎么处置"，对象类型是"处置谁"。
 * 同一个 REVISE 对物料是升版、对文档是升文档版本 —— 文档版本目前还没有
 * {@code createNextRevision}，所以文档侧的 REVISE 必须<b>明确拒绝</b>而不是跳过。
 */
public interface ImpactStrategy {

    /** 本处理器认领的策略码（与 md_dict(CHANGE_IMPACT_STRATEGY).dict_code 一致） */
    List<String> codes();

    /** 支持的对象类型（PART_REVISION / DOC_REVISION） */
    List<String> supports();

    /** 执行一条影响项。抛出的任何异常都会让整个变更执行<b>事务回滚</b>（UC-CHG-04 AC-3） */
    ImpactOutcome execute(ChangeItem change, ChangeAffectedItem item);
}
