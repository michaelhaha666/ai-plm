package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 创建发放单。
 *
 * <p>★ <b>发放目标在创建时就定好，而不是先建单再往里加</b>：
 * 发放单一旦发出就产生受控副本编号（要印在封面上），
 * 事后追加意味着"同一批发放里有的副本是先印好的、有的是后印的"，
 * 而编号是连着的 —— 台账上会出现"为什么 3 号副本比 2 号晚两天"。
 * 真要追加，就再开一张单，这在台账上说得清。
 */
public record SaveDistributionCmd(
        /** AUTO=发布触发 / MANUAL=人工发起 */
        String triggerType,
        /** 字典 DIST_CHANNEL；缺省 SYSTEM */
        String channelCode,
        String changeId,
        String remark,
        @NotEmpty(message = "至少要指定一个发放对象")
        List<Target> targets
) {
    public record Target(
            @NotNull(message = "发放目标必须指定具体版本")
            String docRevisionId,
            /** USER / ROLE / ORG / EXTERNAL */
            String granteeType,
            String granteeId,
            /** EXTERNAL 时必填：没有账号也要能如实记录发给谁 */
            String granteeName,
            /** 不填则由系统按单号+序号生成 */
            String copyNo
    ) {
    }
}
