package com.aiplm.plm.core.service;

import com.aiplm.plm.core.domain.MdLifecycleState;
import com.aiplm.plm.core.domain.MdLifecycleTemplate;
import com.aiplm.plm.core.domain.MdLifecycleTransition;
import com.aiplm.plm.core.dto.LifecycleStateCmd;
import com.aiplm.plm.core.dto.LifecycleTemplateVO;
import com.aiplm.plm.core.dto.LifecycleTransitionCmd;

import java.util.List;

/**
 * 生命周期模板配置（P1，`md_lifecycle_*`）。
 *
 * <p>★★ <b>这套接口存在的唯一理由是"状态机必须能改，且改了必须马上生效"</b>。
 * 各域（物料 / 文档）的状态流转已经在读 {@code md_lifecycle_transition}
 * （见 {@code DocServiceImpl.changeState}），也就是说<b>流转引擎本来就由数据驱动</b>，
 * 缺的只是"谁来维护这份数据"。补上这个接口之后：
 * 客户新增一个状态、加一条流转边，改一行数据即可，全程不发版。
 *
 * <p>反过来说：<b>在补上这个接口之前，"生命周期可配置"是句空话</b> ——
 * 表结构支持、引擎也读它，但没人能在界面上改它，只能靠人去写 SQL。
 * 而"能改 SQL 才能改配置"等于没配置。
 */
public interface MdLifecycleService {

    // ---------- 模板 ----------

    List<MdLifecycleTemplate> listTemplates();

    /** 模板详情：含状态、流转边，以及"有谁在用"（决定能不能删） */
    LifecycleTemplateVO detail(Long templateId);

    /**
     * 新建模板，并<b>同时建好它的初始状态</b>。
     *
     * <p>{@code md_lifecycle_template.initial_state_code} 是 NOT NULL 且无默认值，
     * 所以"先建空模板、后加状态"这条路根本走不通 ——
     * 详见 {@link com.aiplm.plm.core.dto.CreateLifecycleCmd} 的类注释。
     */
    MdLifecycleTemplate createTemplate(com.aiplm.plm.core.dto.CreateLifecycleCmd cmd);

    MdLifecycleTemplate updateTemplate(Long templateId, MdLifecycleTemplate patch);

    /** 删除模板。有对象在用则拒绝（先去改对象，而不是留下一堆孤儿状态机） */
    void deleteTemplate(Long templateId);

    // ---------- 状态 ----------

    List<MdLifecycleState> statesOf(Long templateId);

    MdLifecycleState addState(Long templateId, LifecycleStateCmd cmd);

    MdLifecycleState updateState(Long templateId, Long stateId, LifecycleStateCmd cmd);

    void deleteState(Long templateId, Long stateId);

    // ---------- 流转边 ----------

    List<MdLifecycleTransition> transitionsOf(Long templateId);

    MdLifecycleTransition addTransition(Long templateId, LifecycleTransitionCmd cmd);

    void deleteTransition(Long templateId, Long transitionId);
}
