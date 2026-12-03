package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.IbaValueVO;
import com.aiplm.plm.core.dto.VersionCompareVO;

import java.util.List;
import java.util.Map;

/**
 * 属性值读写。
 *
 * <p><b>值挂在 {@code PART_ITERATION} 上，不挂 part 也不挂 revision</b> ——
 * 这是"检出→改属性→检入产生 A.2，且 A.1 仍可查可对比"能成立的前提。
 * 若值挂 part，改完就再也回答不了"A.1 当时的材质是什么"。
 */
public interface IbaValueService {

    /** 属性值挂载的对象类型，对应 {@code md_iba_value.entity_type} */
    String ENTITY_TYPE_PART_ITERATION = "PART_ITERATION";

    /**
     * 保存某个小版本的属性值。
     *
     * <p>语义是<b>全量替换</b>该小版本的属性集：传入的键做 upsert，
     * 库里存在但本次没传的键会被删除 —— 否则用户清空一个字段后，
     * 旧值会永远留在库里，检索时还能命中，"已清空"就是假的。
     *
     * @param ownerPartId 该小版本所属的<b>物料 id</b>。
     *
     *                    <p>这个参数不是可有可无的：它会写进
     *                    {@code md_iba_value.owner_id}，而按属性检索正是靠它
     *                    一次 JOIN 就回到 part（见 V1_8 迁移）。**漏写不会报错，
     *                    只会让这批值永远搜不到** —— 所以这里刻意做成显式必填，
     *                    传 null 直接抛异常，而不是默默查一次 iteration→revision→part
     *                    替调用方兜底。让"必须带 owner"在每个调用点上看得见。
     */
    void saveForIteration(Long iterationId, Long ownerPartId, Long typeId, Map<String, Object> values);

    /** 读某个小版本的属性值（按类型字段定义顺序输出，缺失的补空） */
    List<IbaValueVO> loadForIteration(Long iterationId, Long typeId);

    /** 批量读多个小版本，供详情页一次取回全部历史 */
    Map<Long, List<IbaValueVO>> loadForIterations(List<Long> iterationIds, Long typeId);

    /**
     * 把小版本的属性集原样复制到另一个小版本。
     *
     * <p>检出时用它把属性带到"工作副本"上 —— 不复制的话，工作副本会是空属性，
     * 用户"检出后打开一看属性全没了"，这是最容易被当成数据丢失的缺陷。
     *
     * <p>{@code ownerPartId} 与 {@link #saveForIteration} 同理，必填。
     */
    void copyIterationValues(Long fromIterationId, Long toIterationId, Long ownerPartId);

    /** 对比两个小版本的属性差异 */
    VersionCompareVO compare(Long leftIterationId, Long rightIterationId, Long typeId);
}
