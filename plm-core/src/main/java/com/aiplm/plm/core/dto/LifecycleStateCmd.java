package com.aiplm.plm.core.dto;

/**
 * 生命周期状态的新增 / 修改入参（UC：生命周期模板配置）。
 *
 * <p>★ 两个布尔位不是"显示用的标签"，而是<b>行为闸门</b>，会被各域的状态流转读：
 * <ul>
 *   <li>{@code isReleased} —— 进入该状态意味着"已发布"。发布态的对象<b>不可变</b>
 *       （要改只能升版），这是 PLM 最硬的一条规则。它必须来自配置而不是代码里的
 *       {@code "RELEASED".equals(state)}，否则客户新增一个"已归档"的发布态时，
 *       代码不认识它，不可变性就漏了。</li>
 *   <li>{@code isFrozen} —— 进入该状态意味着"冻结"：不能检出修改，但可以继续被引用。
 *       与 isReleased 的区别是<b>冻结还能解冻回去，发布只能升版</b>。</li>
 * </ul>
 */
public record LifecycleStateCmd(
        String stateCode,
        String displayName,
        Boolean isFrozen,
        Boolean isReleased,
        Integer sortOrder
) {
}
