package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.TransformResultVO;
import com.aiplm.plm.core.dto.TransformViewCmd;
import com.aiplm.plm.core.dto.ViewTransitionVO;
import com.aiplm.plm.core.dto.ViewVO;

import java.util.List;

/**
 * 多视图与视图转换。
 *
 * <p>★ <b>PLM 不定义视图集合，只定义视图机制</b>（docs/12 D1）。
 * {@code md_view} 里插一行就多一个视图（备件视图、装箱视图），
 * 不改代码、不重启。所以这里的接口里<b>没有</b>任何 {@code ViewEnum}。
 *
 * <p>设计 BOM 与制造 BOM 是两棵独立的结构头，天然互不影响。
 * "导出制造 BOM"之所以不会连带改到设计 BOM，是因为它们在 {@code bom_line} 里
 * 根本是两批行 —— 不是靠某个"同步时记得跳过"的约定。
 */
public interface BomViewService {

    /** 全部视图（含不可用的，并给出不可用原因，供管理页与排障用） */
    List<ViewVO> listViews();

    /** 仅可用视图（能力开关生效且已启用），供业务界面的视图选择器用 */
    List<ViewVO> listAvailableViews();

    ViewVO setViewEnabled(Long viewId, boolean enabled);

    /** 从某视图出发可用的转换规则 */
    List<ViewTransitionVO> listTransitions(String fromViewCode);

    /**
     * 执行视图转换（设计 → 制造等）。
     *
     * <p>策略来自 {@code md_view_transition}，<b>不接受调用方指定</b>：
     * 允许绕过"剔除虚拟件"这类已固化的派生规则，多视图就失去意义了
     * （同一父件下两份 BOM 会变成"随便谁都能改的同一份"）。
     */
    TransformResultVO transform(TransformViewCmd cmd);
}
