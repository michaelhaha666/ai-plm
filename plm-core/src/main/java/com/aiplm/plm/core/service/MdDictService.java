package com.aiplm.plm.core.service;

import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.dto.DictTypeVO;

import java.util.List;
import java.util.Map;

/**
 * 字典查询。前端所有下拉框的数据来源。
 *
 * <p>AI 助手也依赖这里的"探字典"能力 —— 没有它，模型遇到自由文本字段只能靠语义猜，
 * 猜不到就会谎报"没有这个件"（见 docs/03 第 6 条）。
 */
public interface MdDictService {

    /** 按类型取启用的字典项，按 sort_order 排 */
    List<MdDict> listByType(String dictType);

    /** 一次取多类，避免前端逐类请求 */
    Map<String, List<MdDict>> listByTypes(List<String> dictTypes);

    // ---------- 维护端（P1） ----------

    /**
     * 所有字典类型的清单（含每类项数、系统内置项数）。
     *
     * <p>★ 配置页的左边栏必须有它：字典类型本身<b>没有登记表</b>，
     * 类型是 {@code md_dict.dict_type} 上自然长出来的。不让用户看见"现在有哪些类"，
     * 他就只能记住类型编码再手输 —— 而手输错的后果是造出一个永远空的新类。
     */
    List<DictTypeVO> listTypes();

    /**
     * 某类型下的全部项（含已停用的 —— 配置页要能把它启用回来）。
     * Has no permission check, because other services call it for users without rights on master data.
     */
    List<MdDict> listAllByType(String dictType);

    MdDict create(MdDict item);

    /**
     * 改一项。
     *
     * <p>★ <b>{@code dictType} 与 {@code dictCode} 不可通过本接口修改。</b>
     * code 会被写进业务行的列值（{@code part.source_type} 之类），
     * 改了就是孤儿值：老数据里的 code 指向一个不再存在的字典项，
     * 而界面上只会显示空白或裸 code，没人知道它曾经叫什么。
     * 要换 code 就"删掉旧的 + 建一条新的"，语义清楚、可审计。
     *
     * <p>系统内置项只能改 {@code dictLabel} 与 {@code sortOrder}：
     * 停用一条 {@code CHANGE_TRANSITION} 等于把审批链上的一节拆掉。
     */
    MdDict update(Long id, MdDict patch);

    void delete(Long id);

    /** 批量改排序。一次提交整类的顺序，避免逐行保存导致的中间态 */
    void reorder(String dictType, List<Long> idsInOrder);
}
