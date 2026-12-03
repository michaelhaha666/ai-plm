package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.cluster.ClusterLockService;
import com.aiplm.plm.core.service.AclService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 集群任务锁的运维视图（只读）。
 *
 * <p><b>为什么需要这个端点</b>：加锁之后，"定时任务不跑了"这个故障多了一种新的可能原因 ——
 * <b>锁被一个已经死掉但租约还没过期的实例占着</b>。没有这个视图时，运维只能
 * 从"预览一直不出现"往下猜，或者去连数据库手查 {@code sys_cluster_lock}。
 * 有它就能一眼看到：谁持有、租约还剩多久、{@code renew_at} 是否还在更新。
 *
 * <p><b>为什么只读、不提供"强制解锁"</b>：强制解锁会制造比它解决的问题更大的风险 ——
 * 运维看到"锁被占用"就解锁，而那个实例可能正真的在跑（长任务）。
 * 正确做法是等租约到期；如果确实需要紧急恢复，应该有明确的人为判断
 * （直接改库并留记录），而不是页面上的一个按钮。
 *
 * <p>权限用 MD 域的 UPDATE（与"系统管理"一致）：这一页能看出系统的运行节奏与实例数，
 * 属于运维信息，不该对所有登录用户开放。
 */
@RestController
@RequestMapping("/api/cluster")
public class ClusterLockController {

    private final ClusterLockService clusterLock;
    private final AclService aclService;

    public ClusterLockController(ClusterLockService clusterLock, AclService aclService) {
        this.clusterLock = clusterLock;
        this.aclService = aclService;
    }

    @GetMapping("/locks")
    public R<LockView> locks() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        List<ClusterLockService.LockHolder> rows = clusterLock.list();
        long expired = rows.stream().filter(ClusterLockService.LockHolder::expired).count();
        return R.ok(new LockView(clusterLock.instanceId(), rows.size(), expired, rows));
    }

    /**
     * @param instanceId     本实例标识（排障第一问："这条租约是我们自己吗"）
     * @param total          已登记的周期任务数
     * @param expiredCount   其中当前<b>没有</b>实例持有的数量。>0 不代表故障
     *                       （任务间隔可能比租约长），但**全部 >0** 通常是"没有实例在跑定时任务"
     * @param locks          明细
     */
    public record LockView(String instanceId, long total, long expiredCount,
                           List<ClusterLockService.LockHolder> locks) {
    }
}
