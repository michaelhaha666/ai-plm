package com.aiplm.plm.core.service;

import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.dto.NotifyGroupAdminVO;
import com.aiplm.plm.core.dto.NotifyGroupVO;
import com.aiplm.plm.core.dto.SaveNotifyGroupCmd;

import java.util.List;

/**
 * 通知组解析 —— "该通知谁"由规则实时算出，而不是在每张单据上手填。
 *
 * <p><b>★ 解析在签发那一刻发生</b>：DYNAMIC 组没有名单，CCB 换了人通知自动跟着换。
 * 把解析结果缓存成名单，等于又回到了"一份没人记得改的名单"。
 */
public interface NotifyGroupService {

    /** 启用的通知组（下拉用）；带 changeId 时一并给出针对该单的解析结果 */
    List<NotifyGroupVO> list(Long changeId);

    /**
     * 针对一张变更单解析某个组的收件人。
     *
     * @return 去重后的收件人，{@code reason} 写明命中的规则（"角色 CCB" / "发起人" / "受影响对象负责人"）
     */
    List<Resolved> resolve(Long groupId, ChangeItem change);

    /** 一个解析出来的收件人。只解析到<b>人</b>：要签收的是具体的人，不是部门 */
    record Resolved(Long userId, Long groupId, String reason) {
    }

    // ==================== 维护端（P3 通知组维护页） ====================

    /**
     * 全部通知组（<b>含已停用</b>），带静态成员明细。
     *
     * <p>★ 维护端必须看得见停用的组：看不见就永远启不回来，
     * 而"为什么这个组不生效"会变成一次翻库排查。
     *
     * @param previewChangeId 非空时，对每个组给出<b>针对该单</b>的解析结果（试解析）
     */
    List<NotifyGroupAdminVO> adminList(Long previewChangeId);

    /**
     * 新建 / 修改（{@code cmd.id() == null} 为新建）。{@code members} 整份替换。
     *
     * <p>★ 校验的三条硬规则，每一条都对应一种"看起来配好了、实际一个人也通知不到"：
     * <ol>
     *   <li>DYNAMIC 的规则必须至少命中一条条件（roles / orgs / includeXxx）；</li>
     *   <li>DYNAMIC 规则里写到的角色码 / 组织码必须<b>真实存在</b> —— 拼错一个字母不报错，
     *       只会让这个组永远解析成空；</li>
     *   <li>STATIC 至少 1 个成员。</li>
     * </ol>
     */
    NotifyGroupAdminVO save(SaveNotifyGroupCmd cmd);

    /** 启停。停用的组不能用于签发（{@link #resolve} 会拒），所以这是一个<b>有后果</b>的开关 */
    NotifyGroupAdminVO setEnabled(Long id, boolean enabled);

    /**
     * 删除（软删）。
     *
     * <p>★ 已发出的通知单回执不受影响：回执行存的是<b>解析后的具体的人</b>与 {@code group_id}，
     * 组名仍能按 id 读出来。删组删掉的是"以后还能不能选它"，不是历史。
     */
    void delete(Long id);
}
