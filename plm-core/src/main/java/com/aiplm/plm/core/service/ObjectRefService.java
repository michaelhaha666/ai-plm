package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.ObjectRefVO;
import com.aiplm.plm.core.dto.RefDomainVO;
import com.aiplm.plm.core.dto.SaveObjectRefCmd;
import com.aiplm.plm.core.dto.SaveRefDomainCmd;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 跨域引用（引用位化）。{@code sys_ref_domain} 定义"能被谁引用"，{@code sys_object_ref} 存引用实例。
 *
 * <p><b>为什么工艺路线、项目任务、质量单不给 {@code bom_line} / {@code part} 加列</b>：
 * 加第一列时看着最省事，加第二列（项目）时开始别扭，加第三列（质量）时就该重构了 ——
 * 而那时候数据已经进来了，重构要迁移存量。做成"引用位"之后，
 * 接一个新域 = 插一行 {@code sys_ref_domain}，不动任何表结构，
 * 而且这件事是<b>客户自己能做的</b>（或者至少一次配置即可），不用发版。
 *
 * <p>★ <b>{@code refCode} 存业务编码，不存外部主键</b>。
 * 外部系统换库、重装、升级时主键会变；业务编码（工艺路线号、项目号）是稳定的对齐键。
 * 存主键的后果是"对方重装一次，我们的引用全部指空"，且没有任何办法批量修。
 *
 * <p>★ <b>{@code integrationMode} 是划边界的工具，不只是描述</b>。
 * 对接方说"顺便把工艺数据也同步过来"时，指着 {@code REFERENCE} 这一列说明：
 * 本域范围到"存一个引用"为止，要同步数据是另一个域、另一张表、另一个工期。
 * 把范围蔓延挡在数据层面，比在会议纪要里写"本期不含"有效得多。
 */
public interface ObjectRefService {

    /** 全部已登记的域。{@code onlyAvailable=true} 时过滤掉能力未启用的域 */
    /**
     * 登记一个外部引用域（接一个新系统 = 插一行数据，代码不动）。
     *
     * <p>★ 这里要 ACL(MD/UPDATE)：登记域等于给全系统开了一类新的引用位，
     * 它不是"给某个对象加个字段"，而是改变所有对象能挂什么。
     */
    RefDomainVO saveDomain(SaveRefDomainCmd cmd);

    /** 停用/启用域。**停用不删历史引用**（关能力 ≠ 清数据）。 */
    RefDomainVO setDomainEnabled(Long id, boolean enabled);

    /** 删除域：下面还有引用就不许删（删了全是孤儿值）。 */
    void deleteDomain(Long id);

    List<RefDomainVO> listDomains(boolean onlyAvailable);

    /** 某个挂载对象上的全部引用（BOM 行的"工艺路线"tab 用） */
    List<ObjectRefVO> listByOwner(String ownerType, Long ownerId);

    /** 批量：BOM 树一次取全，避免逐行查 */
    Map<Long, List<ObjectRefVO>> mapByOwners(String ownerType, Collection<Long> ownerIds);

    /**
     * 新增一条引用。
     *
     * @throws com.aiplm.plm.common.exception.BizException 域未登记 / 引用类型不在该域的清单里 /
     *        同一对象重复挂同一条引用（{@code uk_obj_ref}）
     *         ★ 验收 4 的"重复挂同一路线被拒"就落在这里
     */
    ObjectRefVO save(SaveObjectRefCmd cmd);

    /** 改一条引用的显示信息（名称/版本/主次/排序）。<b>不允许改 domainCode / refType / refCode</b> —— 那是换了一个引用对象 */
    ObjectRefVO update(Long id, SaveObjectRefCmd cmd);

    void delete(Long id);

    /**
     * 反查：某个外部对象被 PLM 的哪些对象引用。
     *
     * <p>这是"引用位化"带来的直接好处 —— 客户问"这张工艺路线用在哪些件上"，
     * 在一次索引查询里答得出来，而不需要去每张业务表里翻列。
     */
    List<ObjectRefVO> whereUsed(String domainCode, String refCode);

    /**
     * 某对象是否存在指定域的<b>阻断性引用</b>（保留给将来的"必须挂了工艺才能发布"这类闸门）。
     * 现在没有调用方，但接口先立着：闸门要加时，不该再去改服务签名。
     */
    boolean hasRef(String ownerType, Long ownerId, String domainCode);
}
