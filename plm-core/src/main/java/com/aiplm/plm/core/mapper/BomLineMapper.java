package com.aiplm.plm.core.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.aiplm.plm.core.domain.BomLine;
import com.aiplm.plm.core.dto.LineNumberPair;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** Data access for {@code bom_line}. */
public interface BomLineMapper extends BaseMapper<BomLine> {

    /**
     * 取某结构下的最大行号，用于"追加一行"时算出下一个可用行号。
     *
     * <p>为什么要专用 SQL：{@code line_number} 是 <b>VARCHAR</b>（要容得下
     * {@code 10.20.30} 这类派生行号），按字符串取 MAX 会得到 "90" &gt; "100" 的错误结果。
     * 必须 {@code CAST(... AS UNSIGNED)} 之后取最大值。
     *
     * <p>用 {@code MAX(id)} 也不行 —— 雪花 id 是插入顺序，不是行号顺序，
     * 手工插过一个 "05" 之后再用 id 推就会撞上唯一键。
     */
    @Select("SELECT IFNULL(MAX(CAST(line_number AS UNSIGNED)), 0) FROM bom_line "
            + "WHERE structure_id = #{structureId} AND deleted_at = 0")
    int maxLineNumber(@Param("structureId") Long structureId);

    /**
     * 重排行号（10/20/30…）。<b>必须分两步</b>，调用方在同一事务里调用本方法即可。
     *
     * <p>★ 为什么不能一条 CASE 直接写目标值：MySQL 在多行 UPDATE 里<b>逐行</b>检查唯一键，
     * 不是语句结束才查。对调两行（10↔20）时，第一行改成 "20" 那一刻另一行还是 "20"，
     * 直接撞 {@code uk_bom_line_no} → 10003。实测：拖拉排序只要真的改变了次序就必失败，
     * 只有"按原顺序提交"才成功（docs/20 坑 49）。
     *
     * <p>第一步把要改的行停到临时值 {@code '~' + id}（每行唯一，19 位雪花 id + 1 = 20，
     * 恰好是 {@code line_number VARCHAR(20)} 的上限；{@code ~} 不是数字，不会与任何真实行号相撞），
     * 第二步再写目标值。临时值只存在于事务内，别人读不到。
     */
    default int renumberBulk(Long structureId, List<LineNumberPair> pairs) {
        if (pairs == null || pairs.isEmpty()) {
            return 0;
        }
        parkLineNumbers(structureId, pairs);
        return applyLineNumbers(structureId, pairs);
    }

    /** {@link #renumberBulk} 第一步：把要改的行停到 {@code '~' + id} */
    @Update("""
            <script>
            UPDATE bom_line
               SET line_number = CONCAT('~', id)
             WHERE structure_id = #{structureId} AND deleted_at = 0
               AND id IN <foreach collection="pairs" item="p" open="(" separator="," close=")">#{p.id}</foreach>
            </script>
            """)
    int parkLineNumbers(@Param("structureId") Long structureId,
                        @Param("pairs") List<LineNumberPair> pairs);

    /**
     * {@link #renumberBulk} 第二步：一条语句写目标行号。只能经 {@link #renumberBulk} 调用。
     *
     * <p>用 CASE 批量更新而不是循环 {@code updateById}：3000 行的结构逐行更新
     * 是 3000 次往返，重排一次要好几秒 —— 而重排是"插行时夹缝被占满"就会触发的动作，
     * 用户会直接感觉到卡。
     *
     * <p>{@code ELSE line_number} 不能省：CASE 没有 ELSE 时未匹配的行会被置 NULL，
     * 而 {@code line_number} 是 NOT NULL —— 直接报错，且报错信息看不出是这里的问题。
     */
    @Update("""
            <script>
            UPDATE bom_line
               SET line_number = CASE id
                 <foreach collection="pairs" item="p">WHEN #{p.id} THEN #{p.lineNumber} </foreach>
                 ELSE line_number END
             WHERE structure_id = #{structureId} AND deleted_at = 0
            </script>
            """)
    int applyLineNumbers(@Param("structureId") Long structureId,
                         @Param("pairs") List<LineNumberPair> pairs);

    /**
     * 「跟随最新」地引用了某物料的结构 id 列表（E7 用）。
     *
     * <p>限定 {@code child_revision_id IS NULL}：只有这些行会在展开时才决定
     * 解析到哪个大版本，物料一出新版本它们的结果就变了。锁死大版本的行
     * （{@code child_revision_id} 有值）解析结果与新版本无关 ——
     * 这正是"锁定大版本"这个功能存在的意义。
     */
    @Select("SELECT DISTINCT structure_id FROM bom_line "
            + "WHERE child_part_id = #{partId} AND child_revision_id IS NULL AND deleted_at = 0")
    List<Long> selectStructureIdsFollowingLatest(@Param("partId") Long partId);

    /** 取某结构下的最大排序值，用于拖拉排序 */
    @Select("SELECT IFNULL(MAX(sort_order), 0) FROM bom_line "
            + "WHERE structure_id = #{structureId} AND deleted_at = 0")
    int maxSortOrder(@Param("structureId") Long structureId);
}
