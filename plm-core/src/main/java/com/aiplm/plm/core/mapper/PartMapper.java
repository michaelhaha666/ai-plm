package com.aiplm.plm.core.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.aiplm.plm.core.domain.Part;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** Data access for {@code part}. */
public interface PartMapper extends BaseMapper<Part> {

    /** Locking read: sees numbers committed after this transaction took its snapshot. */
    @Select("SELECT COUNT(*) FROM part WHERE tenant_id = #{tenantId} AND part_number = #{number} AND deleted_at = 0 FOR SHARE")
    int countNumberLocked(@Param("tenantId") long tenantId, @Param("number") String number);

    /**
     * 按 IBA 属性检索物料 —— <b>专用 SQL，不走 QueryWrapper</b>。
     *
     * <p><b>为什么必须专用</b>：用 QueryWrapper 只能写成相关子查询
     * （{@code EXISTS (... AND r.part_id = part.id)}），而 MySQL 面对这种形状
     * 会挑"从 part 往外逐行探测"的计划 —— 10 万条物料就是 10.0 万次循环，
     * 实测 2145ms。换成 {@code IN (子查询)} 一样（MySQL 会把它改写成
     * FirstMatch 半连接，仍是同一个方向），加 JOIN_ORDER / FORCE INDEX 提示
     * 能压到 809ms 但执行计划就押在版本行为上了。
     *
     * <p>这里显式写成「派生表 JOIN」：内层先把命中的 owner_id 收敛成一张
     * 带 DISTINCT 的派生物化表，外层再按主键 1:1 关联 part。
     * 驱动方向因此是确定的 —— 索引优先，实测命中 2.5 万条时 count 249ms。
     *
     * <p>内层的 {@code EXISTS} 不能省：一个物料有 A.1/A.2 多个小版本，
     * 每个小版本各存一份属性值。少了它，"材质=45"会把当前材质已是 40Cr
     * 但历史版本是 45 的件也捞出来 —— 用户看到的是"搜出来的件材质不对"。
     *
     * <p>派生表里的 {@code DISTINCT owner_id} 保证 t 与 part 是 1:1，
     * 因而外层不需要 DISTINCT，MP 自动生成的 COUNT 也是对的。
     */
    @Select("""
            <script>
            SELECT p.* FROM part p
            JOIN (
                SELECT DISTINCT v.owner_id AS pid
                  FROM md_iba_value v
                 WHERE v.tenant_id = #{tenantId}
                   AND v.owner_type = 'PART'
                   AND v.iba_code = #{ibaCode}
                   AND v.value_text = #{valueText}
                   AND EXISTS (SELECT 1 FROM part_iteration i
                               JOIN part_revision r ON r.id = i.part_revision_id
                               WHERE i.id = v.entity_id
                                 AND i.deleted_at = 0 AND i.latest = 1
                                 AND r.deleted_at = 0 AND r.latest = 1)
            ) t ON t.pid = p.id
            WHERE p.tenant_id = #{tenantId}
              AND p.deleted_at = 0
            <if test="typeId != null">
                AND p.type_id = #{typeId}
            </if>
            <if test="keyword != null and keyword != ''">
                AND (p.part_number LIKE CONCAT('%', #{keyword}, '%')
                     OR p.name LIKE CONCAT('%', #{keyword}, '%')
                     OR p.drawing_no LIKE CONCAT('%', #{keyword}, '%')
                     OR p.prod_drawing_no LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="grantedIds != null and grantedIds.size() > 0">
                AND p.id IN
                <foreach collection="grantedIds" item="gid" open="(" separator="," close=")">#{gid}</foreach>
            </if>
            ORDER BY p.id DESC
            </script>
            """)
    IPage<Part> searchByIba(IPage<Part> page,
                            @Param("tenantId") Long tenantId,
                            @Param("ibaCode") String ibaCode,
                            @Param("valueText") String valueText,
                            @Param("typeId") Long typeId,
                            @Param("keyword") String keyword,
                            @Param("grantedIds") List<Long> grantedIds);
}
