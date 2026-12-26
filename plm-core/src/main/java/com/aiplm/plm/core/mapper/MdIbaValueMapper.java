package com.aiplm.plm.core.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.aiplm.plm.core.domain.MdIbaValue;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;

/** Data access for {@code md_iba_value}. */
public interface MdIbaValueMapper extends BaseMapper<MdIbaValue> {

    /**
     * 按唯一键 {@code (entity_type, entity_id, iba_code)} 做 upsert。
     *
     * <p>用一条 SQL 而不是"先查再插/改"：后者在并发下会两个线程都查不到、
     * 都去插入，其中一个撞唯一键报错（用户看到的是"系统错误"）。
     * 交给数据库的 ON DUPLICATE KEY 处理才是原子的。
     *
     * <p><b>owner_type / owner_id 也必须在 SET 列表里</b>：只 insert 不 update 的话，
     * 已有值改写时归属信息会停留在旧对象上 —— 值从 A.1 复制到 A.2 时
     * 归属仍是同一个 part 所以看不出问题，但一旦出现"值换了个宿主"就会错，
     * 而这种错不会报错，只会搜不到。
     *
     * <p>注：{@code VALUES(col)} 形式在 MySQL 8.0.20 起被标记为 deprecated
     * （建议用 {@code AS new} 别名语法），但仍然可用。这里保留旧写法是为了
     * 兼容 8.0.19 以下的客户环境 —— 项目现在跑在 8.0.46 上，将来若确定基线 ≥8.0.20
     * 可以换成别名语法消掉告警。
     */
    @Insert("INSERT INTO md_iba_value "
            + "(id, tenant_id, entity_type, entity_id, owner_type, owner_id, iba_code, "
            + " value_json, value_text, value_num) "
            + "VALUES (#{id}, #{tenantId}, #{entityType}, #{entityId}, #{ownerType}, #{ownerId}, "
            + "#{ibaCode}, #{valueJson}, #{valueText}, #{valueNum}) "
            + "ON DUPLICATE KEY UPDATE "
            + "owner_type = VALUES(owner_type), "
            + "owner_id   = VALUES(owner_id), "
            + "value_json = VALUES(value_json), "
            + "value_text = VALUES(value_text), "
            + "value_num  = VALUES(value_num)")
    int upsert(MdIbaValue value);

    /**
     * 按属性文本值检索命中的物料 id。
     *
     * <p><b>这是"按属性检索"的主路径，走覆盖索引 {@code idx_iba_owner_search}
     * (owner_type, iba_code, value_text, owner_id)</b>：三个等值条件 + 投影列，
     * 整条查询在索引内完成，不回表、不 JOIN。
     *
     * <p>之所以能用上这个索引，前提是写入时把 {@code owner_id} 一起写了（见 V1_8）。
     * 这也是为什么 {@code IbaValueServiceImpl} 的每个写入路径都必须带 owner ——
     * 漏一处，那批值就永远搜不到。
     *
     * <p>只认 {@code latest} 的迭代/大版本：一个物料有 A.1/A.2 多个小版本，
     * 检索应当命中"当前版本"，否则同一个物料会因为历史版本被重复命中。
     * 这个过滤条件**不在**索引里（它不在 md_iba_value 上），所以要回 part_iteration
     * 做一次主键查找 —— 只有当命中集里存在被检出的旧版本时才真正发生，
     * 属于少数情况。
     */
    @Select("SELECT DISTINCT v.owner_id "
            + "FROM md_iba_value v "
            + "WHERE v.owner_type = 'PART' AND v.tenant_id = #{tenantId} "
            + "AND v.iba_code = #{ibaCode} AND v.value_text = #{valueText} "
            + "AND EXISTS (SELECT 1 FROM part_iteration i "
            + "            JOIN part_revision r ON r.id = i.part_revision_id "
            + "            WHERE i.id = v.entity_id AND i.deleted_at = 0 AND i.latest = 1 "
            + "              AND r.deleted_at = 0 AND r.latest = 1)")
    List<Long> searchLatestPartIds(@Param("tenantId") Long tenantId,
                                   @Param("ibaCode") String ibaCode,
                                   @Param("valueText") String valueText);

    /** 数值范围检索（走 idx_iba_num 取候选，再按 latest 过滤） */
    @Select("SELECT DISTINCT v.owner_id "
            + "FROM md_iba_value v "
            + "WHERE v.owner_type = 'PART' AND v.tenant_id = #{tenantId} "
            + "AND v.iba_code = #{ibaCode} AND v.value_num BETWEEN #{min} AND #{max} "
            + "AND EXISTS (SELECT 1 FROM part_iteration i "
            + "            JOIN part_revision r ON r.id = i.part_revision_id "
            + "            WHERE i.id = v.entity_id AND i.deleted_at = 0 AND i.latest = 1 "
            + "              AND r.deleted_at = 0 AND r.latest = 1)")
    List<Long> searchLatestPartIdsByNumRange(@Param("tenantId") Long tenantId,
                                             @Param("ibaCode") String ibaCode,
                                             @Param("min") BigDecimal min,
                                             @Param("max") BigDecimal max);
}
