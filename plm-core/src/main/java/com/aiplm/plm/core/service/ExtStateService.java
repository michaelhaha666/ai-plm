package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.ExtStateVO;
import com.aiplm.plm.core.dto.SaveExtStateCmd;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 外部状态投影（{@code sys_object_ext_state}）。
 *
 * <p>★ <b>本服务存在的理由是让"两个事实并存"</b>。具体场景：
 * 同一个物料在 PLM 里是「设计停用」，在 ERP 里是「采购停用」。
 * 如果 PLM 用一个 {@code purchase_enabled} 列去接 ERP，那么：
 * <ul>
 *   <li>PLM 自己的「设计停用」与 ERP 的「采购停用」会争抢同一个列 ——
 *       谁后写谁赢，先写的那个事实<b>被静默丢掉</b>；</li>
 *   <li>接第二个域（质量）时又要加列，加到第三个就该重构了。</li>
 * </ul>
 * 所以外部事实一律进本表（每个 owner + 每个域一行），PLM 自己的状态留在 PLM 自己的列里。
 * 两者永远不覆盖。前端把两个来源分别展示，人自己判断 —— 这才是事实该有的样子。
 *
 * <p><b>为什么 {@code stateCode} 是自由字符串而不是枚举</b>：
 * 它的语义由外部域解释（ERP 的 {@code PURCHASE_OBSOLETE} 是什么意思，
 * 由 ERP 说了算，不由 PLM 定义）。PLM 只需要知道两件事：
 * "这个状态叫什么"（原样存）和"它阻不阻断本地业务"（{@code isBlocking}）。
 * 做成枚举的后果是 ERP 每加一个停用类型，我们就要发一次版。
 */
public interface ExtStateService {

    /**
     * 写入/覆盖某对象在某域上的外部状态。
     *
     * <p>语义是 <b>upsert</b>：一个 owner + 一个域只有一条记录
     * （{@code uk_obj_ext_state}）。这符合"外部事实"的性质 ——
     * 事实只有当前值，不需要历史（要历史去 {@code sys_integration_log} 看报文）。
     */
    ExtStateVO upsert(SaveExtStateCmd cmd);

    List<ExtStateVO> listByOwner(String ownerType, Long ownerId);

    /** 批量取：物料列表页一次取全，避免逐行查 */
    Map<Long, List<ExtStateVO>> mapByOwners(String ownerType, Collection<Long> ownerIds);

    /**
     * 哪些对象被外部域"阻断"。
     *
     * <p>闸门（能不能采购、能不能下单）读的是这个，而不是某个具体状态值。
     * 于是外部域新增一个停用类型时，只要在同步时把 {@code isBlocking} 标对，
     * PLM 这边一行代码都不用改。
     *
     * @return ownerId → 阻断它的外部状态（可能多个域各一条）
     */
    Map<Long, List<ExtStateVO>> blockingStates(String ownerType, Collection<Long> ownerIds);

    /** 清掉某对象在某域上的投影（例如外部系统把该记录删了） */
    void delete(String ownerType, Long ownerId, String domainCode);

    void deleteById(Long id);
}
