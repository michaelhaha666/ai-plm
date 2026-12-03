package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.ChangeOrderRequest;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** ECO-ECR 关联。 */
public interface ChangeOrderRequestMapper extends BaseMapper<ChangeOrderRequest> {

    @Select("SELECT ecr_id FROM change_order_request WHERE eco_id = #{ecoId}")
    List<Long> ecrIdsOf(@Param("ecoId") Long ecoId);

    /**
     * 某个 ECR 已经被哪些 ECO 落实了。
     *
     * <p>重复批准同一个 ECR 会生成第二个 ECO —— 那时"这个 ECR 落实了两次"，
     * 执行阶段就会把同一个对象升两次版。批准前必须查一次这个。
     */
    @Select("SELECT eco_id FROM change_order_request WHERE ecr_id = #{ecrId}")
    List<Long> ecoIdsOf(@Param("ecrId") Long ecrId);
}
