package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.AttachmentVO;

import java.util.List;

/**
 * 通用附件（UC-CHG-01 AC-2：变更问题的证据附件）。
 *
 * <p><b>为什么"通用"却先只开放一种 owner</b>：
 * {@code attachment} 表在 V1_0 就写好了 {@code owner_type}，本意就是挂任何对象。
 * 但每开放一种 owner，就要同时定三件事：谁能看、谁能传、删了算谁的。
 * 这三件事没定就开放，等于给系统开了一个"往任意对象上挂任意文件"的后门。
 * 所以当前白名单只有 {@value #OWNER_CHANGE_ISSUE}；要挂物料或文档时，
 * 先在 {@code AttachmentServiceImpl#requireOwner} 里补上对应的判据，再往下走。
 */
public interface AttachmentService {

    /** 变更问题（{@code change_issue}） */
    String OWNER_CHANGE_ISSUE = "CHANGE_ISSUE";

    /** 某对象的附件清单（按 sort_order、id 升序） */
    List<AttachmentVO> list(String ownerType, Long ownerId);

    /**
     * 挂一个文件上去。
     *
     * @param purpose 用途标签（EVIDENCE 证据 / REPORT 报告 / PHOTO 现场照片 …），可空
     */
    AttachmentVO attach(String ownerType, Long ownerId, Long fileId, String purpose);

    /**
     * 摘掉一个附件（软删）。
     *
     * <p><b>不减 {@code vault_file.ref_count}</b>：一份物理文件可能同时挂在
     * 文档迭代与附件上，附件摘掉不等于没人引用了；回收由 vault 自己的清理任务
     * 按"是否还有人指向它"判定，这里抢着减会把仍在用的文件变成孤儿。
     */
    void detach(String ownerType, Long ownerId, Long attachmentId);
}
