package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.ApplyTransformCmd;
import com.aiplm.plm.core.dto.PbomDiffVO;
import com.aiplm.plm.core.dto.ProcessTransformVO;

import java.util.List;

/**
 * EBOM → PBOM 转换（docs/31 UC-PR-05）与反向 diff。
 *
 * <p><b>三步而不是一步</b>：预览（算候选）→ 确认（人勾选）→ 落库（回传整行）。
 * 这不是为了多两个接口，而是因为这一类操作<b>错了不可逆</b>：
 * 虚拟件被消解掉之后，车间少一件实物，系统不会有任何报错，
 * 一直漏到装配现场才发现 —— 那时只能停工待料。
 */
public interface ProcessTransformService {

    /** 算候选清单。**不写任何业务表** —— 候选落库是结构上的不可能，不是靠自觉。 */
    ProcessTransformVO preview(String routeCode, Long structureId);

    /**
     * 把确认过的行落成 PBOM 行，返回写入条数。
     *
     * @return 实际写入行数（未勾选的行不计）
     */
    int apply(String routeCode, ApplyTransformCmd cmd);

    /** 反向 diff：PBOM 相对源 EBOM 少了什么、多了什么、量变了什么 */
    PbomDiffVO diff(String routeCode, Long structureId);

    /** 规则清单（数据驱动，改 enabled 即改行为） */
    List<RuleVO> rules();

    RuleVO toggle(String ruleCode, boolean enabled);

    record RuleVO(
            Long id,
            String ruleCode,
            String name,
            Integer seq,
            String strategy,
            String whenJson,
            String thenJson,
            String review,
            Boolean enabled,
            String remark
    ) {
    }
}
