package com.aiplm.plm.core.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.aiplm.plm.core.domain.BomStructure;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;

/** Data access for {@code bom_structure}. */
public interface BomStructureMapper extends BaseMapper<BomStructure> {

    /**
     * 把一批结构的**内容指纹**清成 NULL（E7）。
     *
     * <p>NULL 对 {@code isStale} 意味着"不敢证明新鲜" ⇒ 退回实时展开。
     * 所以这里宁可<b>清空</b>也不留旧值：留着旧值等于拿"上一次算出来的指纹"
     * 去证明"现在还新鲜"，而这个证明在内容已经改过的情况下是假的。
     *
     * <p>为什么是一条 UPDATE ... IN 而不是逐个 {@code updateById}：
     * 祖先失效一次可能波及几十棵结构（同一批通用件被很多产品用），
     * 逐条写会把一次操作放大成几十次往返。
     *
     * <p>{@code deleted_at = 0} 不能省 —— 软删结构不该被这条语句碰到，
     * 而且它是所有 BOM 表 WHERE 的既有约定。
     */
    @Update("""
            <script>
            UPDATE bom_structure
               SET content_hash = NULL
             WHERE tenant_id = #{tenantId}
               AND deleted_at = 0
               AND id IN
               <foreach collection="ids" item="id" open="(" separator="," close=")">
                   #{id}
               </foreach>
            </script>
            """)
    int clearFingerprints(@Param("tenantId") Long tenantId, @Param("ids") Collection<Long> ids);
}
