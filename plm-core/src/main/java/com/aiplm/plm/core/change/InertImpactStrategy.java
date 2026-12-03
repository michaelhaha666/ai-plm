package com.aiplm.plm.core.change;

import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.aiplm.plm.core.domain.ChangeItem;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 不改对象，只留结论（{@code NO_CHANGE} / {@code REDLINE}）。
 *
 * <p>★ 为什么这两条也要当成"策略"实现，而不是让执行器 {@code continue} 跳过：
 *
 * <ol>
 *   <li>UC-CHG-07 AC-7 要求 {@code NO_CHANGE} 执行后 {@code exec_state=SKIPPED}。
 *       跳过不写状态的话，这一行会永远留在 PENDING，
 *       于是 AC-1 的"还有未完成项"永远成立 —— 变更单卡死在一个已经处理完的项上。</li>
 *   <li>{@code REDLINE}（红线标记）与 {@code NO_CHANGE} 的差别是"改了标记但没改版本"，
 *       它是<b>做了事</b>的，所以记 DONE 而不是 SKIPPED。
 *       两者共用一个处理器只是因为动作相同，语义不同必须分开记。</li>
 * </ol>
 */
@Component
public class InertImpactStrategy implements ImpactStrategy {

    @Override
    public List<String> codes() {
        return List.of("NO_CHANGE", "REDLINE");
    }

    @Override
    public List<String> supports() {
        return List.of("PART_REVISION", "DOC_REVISION");
    }

    @Override
    public ImpactOutcome execute(ChangeItem change, ChangeAffectedItem item) {
        boolean redline = "REDLINE".equals(item.getImpactType());
        return new ImpactOutcome(null, null, null,
                redline ? "DONE" : "SKIPPED",
                redline ? "红线标记，不改版本" : "评估后确认不影响，跳过");
    }
}
