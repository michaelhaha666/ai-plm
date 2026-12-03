package com.aiplm.plm.core.dto;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * 树节点上的行级替代件（展开时随行带出，UC-EFF-02 AC-2）。
 *
 * <p>只带"按当前生效性上下文可用"的那几个：两个替代件在不同日期生效时，按某天展开只出现当天那一个。
 */
public record TreeSubstituteVO(
        Long id,
        Long substitutePartId,
        String substitutePartNumber,
        String substitutePartName,
        String substituteType,
        BigDecimal quantity,
        String unit,
        Integer priority,
        List<EffectivityVO> effectivity
) implements Serializable {
}
