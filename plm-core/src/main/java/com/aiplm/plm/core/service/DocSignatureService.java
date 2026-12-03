package com.aiplm.plm.core.service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 电子签章（UC-DOC-07）。前置：能力 {@code DOC_SIGN} 开启 + 至少一个签名提供者就绪。
 *
 * <p>签的是<b>当前大版本最新小版本的主文件摘要</b>（SHA-256）。文件一换，旧签章校验即 INVALID（AC-3）——
 * 判定不需要提供者参与：摘要对不上就是对不上。
 *
 * <p>签署是签字位（docs/21 §3.6）：只有人工路径，AI 没有签署工具。
 */
public interface DocSignatureService {

    /** 签署面板：各签署位的配置与当前签章、谁会来签（提供者）、能不能发布 */
    SignPanelVO panel(Long docId);

    SignatureVO sign(Long docId, String slotCode, String positionJson);

    /** 重新校验当前大版本的全部签章，回写 verify_state */
    List<SignatureVO> verify(Long docId);

    /** 撤销本人的签章（发布前） */
    SignatureVO revoke(Long signatureId);

    /**
     * 发布闸门（AC-4）：DOC_SIGN 开着时，配置为 {@code requiredForRelease} 的签署位必须都有
     * <b>对当前文件有效</b>的签章，否则抛异常列出缺哪几位。能力关着 = 不设闸门（存量行为不变）。
     */
    void requireSignedForRelease(Long docRevisionId);

    /**
     * 各签署位绑定的角色（管理端配置用）。没有绑定的位**谁也签不了** —— 默认拒绝，
     * 与 ACL 的 {@code CONTAINER/0} 同口径。
     */
    List<SlotRuleVO> slotRules();

    /**
     * 整份替换某个签署位的角色绑定（传空数组 = 该位暂停签署）。
     *
     * <p>为什么是"整份替换"而不是增删两条接口：前端是一次"勾选后保存"的动作，
     * 拆成 add/remove 会让"保存失败了一半"变成很难复现的状态。
     */
    SlotRuleVO saveSlotRule(String slotCode, List<Long> roleIds);

    record SlotVO(String slotCode, String slotName, int order, boolean requiredForRelease, SignatureVO signature,
                  List<String> signerRoles, boolean canSign) {
    }

    record SlotRuleVO(String slotCode, String slotName, int order, List<Long> roleIds, List<String> roleNames,
                      boolean requiredForRelease) {
    }

    record SignatureVO(Long id, String slotCode, Long signerId, String signerName, String pluginCode,
                       String algoCode, String certSerial, String contentDigest, String positionJson,
                       LocalDateTime signedAt, String timestampToken, String verifyState, LocalDateTime verifiedAt,
                       boolean currentFile) {
    }

    record SignPanelVO(boolean capabilityEnabled, String providerCode, String providerProblem, boolean timestampOn,
                       String currentDigest, List<SlotVO> slots, List<String> missingForRelease) {
    }
}
