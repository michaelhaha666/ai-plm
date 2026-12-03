package com.aiplm.plm.core.dto;

/**
 * 新建生命周期模板的入参。
 *
 * <p>★ 为什么必须<b>连初始状态一起建</b>（而不是先建空模板、再加状态、最后设初始状态）：
 * {@code md_lifecycle_template.initial_state_code} 在 V1_0 里是
 * {@code NOT NULL} 且**没有默认值**。这不是随手写的 —— 它表达了一条业务规则：
 * <b>一个没有初始状态的模板是不完整的，根本不该存在</b>。
 * 因为对象一创建就要落到某个状态上；模板若没有初始状态，
 * 建出来的对象会出生在一个"不存在"的状态里，此后任何一次流转都会失败，
 * 而且报错完全指向不了病根（病根在配置，不在代码）。
 *
 * <p>所以这里让"建模板"与"建首个状态"成为一个事务里的两步，
 * 彻底消掉"模板存在但没有状态"这个中间态 ——
 * 比"先允许建空模板、再靠校验拦住使用它"更可靠：
 * 前者是不让这个状态出现，后者是出现了再靠记性去挡。
 */
public record CreateLifecycleCmd(
        String templateCode,
        String name,
        String templateRev,
        String description,
        /** 初始状态编码，如 INWORK。必填 —— 见类注释 */
        String initialStateCode,
        /** 初始状态的显示名，如「设计中」；为空则沿用编码 */
        String initialStateName
) {
}
