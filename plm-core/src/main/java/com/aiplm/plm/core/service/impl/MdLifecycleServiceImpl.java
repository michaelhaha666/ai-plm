package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.DocRevision;
import com.aiplm.plm.core.domain.MdLifecycleState;
import com.aiplm.plm.core.domain.MdLifecycleTemplate;
import com.aiplm.plm.core.domain.MdLifecycleTransition;
import com.aiplm.plm.core.domain.MdTypePolicy;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.CreateLifecycleCmd;
import com.aiplm.plm.core.dto.LifecycleStateCmd;
import com.aiplm.plm.core.dto.LifecycleTemplateVO;
import com.aiplm.plm.core.dto.LifecycleTransitionCmd;
import com.aiplm.plm.core.mapper.DocRevisionMapper;
import com.aiplm.plm.core.mapper.MdLifecycleStateMapper;
import com.aiplm.plm.core.mapper.MdLifecycleTemplateMapper;
import com.aiplm.plm.core.mapper.MdLifecycleTransitionMapper;
import com.aiplm.plm.core.mapper.MdTypePolicyMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.MdLifecycleService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 生命周期模板配置（P1 配置四件套之一，也是版本规则 / 物料建号的前置）。
 *
 * <p>★★ 这里最要紧的一条不是 CRUD，而是<b>删除校验</b>。
 *
 * <p>生命周期模板被三个地方引用：{@code part_revision}、{@code doc_revision}、
 * {@code md_type_policy}。删掉模板之后，这些对象会变成"状态机没了、状态还在"的孤儿：
 * 它们的 {@code state_code} 仍然写着某个值，但已经没有任何一行数据能回答
 * "这个值还能不能往下走"。这种数据既查不出错在哪，也修不回来 ——
 * 因为"原来配了什么"已经随模板一起消失了。
 *
 * <p>所以删除前必须先把"有谁在用"摆出来（{@link LifecycleTemplateVO#usageCount()}），
 * 让用户先去改对象，而不是回他一句"删除失败"就完了。
 * ★ 同理，状态也不能随便删：正处在某个状态上的对象，删了它的状态同样是孤儿。
 *
 * <p><b>关于两张子表的形状（动手前必须知道，否则会写出编译不过的代码）</b>：
 * {@code md_lifecycle_state} 与 {@code md_lifecycle_transition} 是 V1_0 里的
 * 两张<b>全局子表</b> —— <em>没有 {@code tenant_id}、没有 {@code deleted_at}</em>，
 * 唯一键分别是 {@code (template_id, state_code)} 与
 * {@code (template_id, from_state_code, to_state_code)}。
 * 所以它们：
 * <ul>
 *   <li><b>不做租户过滤</b> —— 加了会编译不过（实体上没这个字段），而且本来也没这列；</li>
 *   <li><b>删除是物理删除</b> —— 没有软删列可用；这反而更好：删掉的状态可以原样重建，
 *       不会像软删那样"占着唯一键导致同名状态建不回来"。</li>
 * </ul>
 * 只有 {@code md_lifecycle_template}（继承 {@code BaseAuditEntity}）带租户与软删。
 * ★ 这个不对称是既有 schema 的事实，不在这里偷偷"修正"它 —— 改表结构是另一件事，
 * 而且会牵动各域已经跑通的流转查询。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MdLifecycleServiceImpl implements MdLifecycleService {

    private final MdLifecycleTemplateMapper templateMapper;
    private final MdLifecycleStateMapper stateMapper;
    private final MdLifecycleTransitionMapper transitionMapper;
    private final PartRevisionMapper partRevisionMapper;
    private final DocRevisionMapper docRevisionMapper;
    private final MdTypePolicyMapper typePolicyMapper;
    private final AclService aclService;

    // ==================== 模板 ====================

    @Override
    public List<MdLifecycleTemplate> listTemplates() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return templateMapper.selectList(Wrappers.<MdLifecycleTemplate>lambdaQuery()
                .eq(MdLifecycleTemplate::getTenantId, TenantContext.get())
                .eq(MdLifecycleTemplate::getDeletedAt, 0L)
                .orderByAsc(MdLifecycleTemplate::getId));
    }

    @Override
    public LifecycleTemplateVO detail(Long templateId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        MdLifecycleTemplate t = requireTemplate(templateId);
        return new LifecycleTemplateVO(t.getId(), t.getTemplateCode(), t.getName(), t.getTemplateRev(),
                t.getInitialStateCode(), t.getDescription(), t.getIsActive(),
                new ArrayList<>(statesOf(templateId)),
                new ArrayList<>(transitionsOf(templateId)),
                usageOf(templateId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdLifecycleTemplate createTemplate(CreateLifecycleCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        if (cmd == null || !StringUtils.hasText(cmd.templateCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "模板编码不能为空");
        }
        // ★ 初始状态必填：见 CreateLifecycleCmd 的类注释 ——
        //   列是 NOT NULL，且"没有初始状态的模板"会让对象出生在一个走不出去的状态上
        if (!StringUtils.hasText(cmd.initialStateCode())) {
            throw BizException.of(ErrorCode.LIFECYCLE_INITIAL_STATE_INVALID,
                    "初始状态不能为空：对象一创建就要落在某个状态上，"
                            + "没有初始状态的模板会让新建对象出生在一个不存在、且永远无法流转的状态里");
        }
        Long dup = templateMapper.selectCount(Wrappers.<MdLifecycleTemplate>lambdaQuery()
                .eq(MdLifecycleTemplate::getTenantId, tenantId)
                .eq(MdLifecycleTemplate::getTemplateCode, cmd.templateCode())
                .eq(MdLifecycleTemplate::getDeletedAt, 0L));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.LIFECYCLE_TEMPLATE_DUPLICATED,
                    "生命周期模板编码已存在：" + cmd.templateCode());
        }

        MdLifecycleTemplate template = new MdLifecycleTemplate();
        template.setTenantId(tenantId);
        template.setTemplateCode(cmd.templateCode().trim());
        template.setName(StringUtils.hasText(cmd.name()) ? cmd.name().trim() : cmd.templateCode().trim());
        template.setTemplateRev(StringUtils.hasText(cmd.templateRev()) ? cmd.templateRev().trim() : "A");
        template.setDescription(cmd.description());
        template.setInitialStateCode(cmd.initialStateCode().trim());
        template.setIsActive(Boolean.TRUE);
        template.setCreatedBy(userId);
        template.setUpdatedBy(userId);
        template.setDeletedAt(0L);
        templateMapper.insert(template);

        // 初始状态与模板同生共死：同一个事务里建出来，
        // 不存在"模板建好了但状态没建成"的半截状态
        MdLifecycleState first = new MdLifecycleState();
        // ★ MdLifecycleState / MdLifecycleTransition 的 id 是 IdType.INPUT（调用方给），
        //   不像 BaseIdEntity 那样由 MP 自动 ASSIGN_ID —— 不显式赋值会撞上
        //   "Column 'id' cannot be null"。全库统一用 IdWorker 的雪花（见 BomClosureServiceImpl）
        first.setId(IdWorker.getId());
        first.setTemplateId(template.getId());
        first.setStateCode(cmd.initialStateCode().trim());
        first.setDisplayName(StringUtils.hasText(cmd.initialStateName())
                ? cmd.initialStateName().trim() : cmd.initialStateCode().trim());
        first.setIsFrozen(Boolean.FALSE);
        first.setIsReleased(Boolean.FALSE);
        first.setSortOrder(0);
        stateMapper.insert(first);

        return template;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdLifecycleTemplate updateTemplate(Long templateId, MdLifecycleTemplate patch) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        MdLifecycleTemplate t = requireTemplate(templateId);

        if (StringUtils.hasText(patch.getName())) {
            t.setName(patch.getName());
        }
        if (StringUtils.hasText(patch.getDescription())) {
            t.setDescription(patch.getDescription());
        }
        if (StringUtils.hasText(patch.getTemplateRev())) {
            t.setTemplateRev(patch.getTemplateRev());
        }
        if (patch.getIsActive() != null) {
            t.setIsActive(patch.getIsActive());
        }
        // ★ 初始状态是"改配置"里唯一会立刻影响新建对象的一项，必须校验它属于本模板
        if (StringUtils.hasText(patch.getInitialStateCode())
                && !patch.getInitialStateCode().equals(t.getInitialStateCode())) {
            requireState(templateId, patch.getInitialStateCode());
            t.setInitialStateCode(patch.getInitialStateCode());
        }
        t.setUpdatedBy(UserContext.get());
        templateMapper.updateById(t);
        return t;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteTemplate(Long templateId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.DELETE);
        requireTemplate(templateId);

        // ★ 拒绝删除"正在被用"的模板 —— 见类注释：删了就修不回来
        long used = usageOf(templateId);
        if (used > 0) {
            throw BizException.of(ErrorCode.LIFECYCLE_TEMPLATE_IN_USE,
                    "该生命周期模板正被 " + used + " 个对象引用，不能删除。"
                            + "请先把这些对象迁到其他模板，再删除本模板");
        }

        // 模板没了，它下面的状态与流转边必须一起清掉（两张子表无软删列，直接物理删）。
        // 不清的后果：留下一批"属于一个已删除模板"的孤儿行 —— 它们不会被任何查询带上
        // （模板已经查不到），却一直占着 (template_id, state_code) 唯一键。
        for (MdLifecycleTransition tr : transitionsOf(templateId)) {
            transitionMapper.deleteById(tr.getId());
        }
        for (MdLifecycleState s : statesOf(templateId)) {
            stateMapper.deleteById(s.getId());
        }
        MdLifecycleTemplate t = requireTemplate(templateId);
        t.setDeletedAt(System.currentTimeMillis());
        templateMapper.updateById(t);
    }

    // ==================== 状态（无租户、无软删） ====================

    @Override
    public List<MdLifecycleState> statesOf(Long templateId) {
        return stateMapper.selectList(Wrappers.<MdLifecycleState>lambdaQuery()
                .eq(MdLifecycleState::getTemplateId, templateId)
                .orderByAsc(MdLifecycleState::getSortOrder)
                .orderByAsc(MdLifecycleState::getId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdLifecycleState addState(Long templateId, LifecycleStateCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        requireTemplate(templateId);

        if (!StringUtils.hasText(cmd.stateCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "状态编码不能为空");
        }
        if (hasState(templateId, cmd.stateCode())) {
            throw BizException.of(ErrorCode.LIFECYCLE_STATE_DUPLICATED,
                    "该模板下已存在状态：" + cmd.stateCode());
        }

        MdLifecycleState s = new MdLifecycleState();
        s.setId(IdWorker.getId());   // IdType.INPUT：调用方给 id
        s.setTemplateId(templateId);
        s.setStateCode(cmd.stateCode().trim());
        s.setDisplayName(StringUtils.hasText(cmd.displayName()) ? cmd.displayName().trim() : cmd.stateCode().trim());
        // ★ 两个布尔位是**行为闸门**，不是显示标签：
        //   isReleased → 该状态即"已发布"，对象不可变（要改只能升版）；
        //   isFrozen   → 不可检出修改但可以引用，且**能解冻回去**（发布只能升版，这是二者的分界）
        s.setIsFrozen(cmd.isFrozen() != null && cmd.isFrozen());
        s.setIsReleased(cmd.isReleased() != null && cmd.isReleased());
        s.setSortOrder(cmd.sortOrder() == null ? 0 : cmd.sortOrder());
        stateMapper.insert(s);
        return s;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdLifecycleState updateState(Long templateId, Long stateId, LifecycleStateCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        MdLifecycleState s = requireStateRow(templateId, stateId);

        if (StringUtils.hasText(cmd.displayName())) {
            s.setDisplayName(cmd.displayName().trim());
        }
        if (cmd.isFrozen() != null) {
            s.setIsFrozen(cmd.isFrozen());
        }
        if (cmd.isReleased() != null) {
            s.setIsReleased(cmd.isReleased());
        }
        if (cmd.sortOrder() != null) {
            s.setSortOrder(cmd.sortOrder());
        }
        stateMapper.updateById(s);
        return s;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteState(Long templateId, Long stateId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.DELETE);
        MdLifecycleState s = requireStateRow(templateId, stateId);

        // ★ 两个"还在使用"的判断，缺一个都会造孤儿：
        //   ① 正处在该状态上的对象；② 该状态是模板的初始状态（新建对象一出生就在它上面）
        long inUse = objectsInState(templateId, s.getStateCode());
        if (inUse > 0) {
            throw BizException.of(ErrorCode.LIFECYCLE_STATE_IN_USE,
                    "有 " + inUse + " 个对象正处于状态 " + s.getStateCode() + "，不能删除");
        }
        MdLifecycleTemplate t = requireTemplate(templateId);
        if (s.getStateCode().equals(t.getInitialStateCode())) {
            throw BizException.of(ErrorCode.LIFECYCLE_STATE_IN_USE,
                    "该状态是本模板的初始状态，不能删除（新建对象一出生就在这个状态上）");
        }
        // 状态没了，以它为端点（源或目标）的流转边也没意义了，一并清掉
        for (MdLifecycleTransition tr : transitionsOf(templateId)) {
            if (s.getStateCode().equals(tr.getFromStateCode()) || s.getStateCode().equals(tr.getToStateCode())) {
                transitionMapper.deleteById(tr.getId());
            }
        }
        stateMapper.deleteById(s.getId());
    }

    // ==================== 流转边（无租户、无软删） ====================

    @Override
    public List<MdLifecycleTransition> transitionsOf(Long templateId) {
        return transitionMapper.selectList(Wrappers.<MdLifecycleTransition>lambdaQuery()
                .eq(MdLifecycleTransition::getTemplateId, templateId)
                .orderByAsc(MdLifecycleTransition::getId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdLifecycleTransition addTransition(Long templateId, LifecycleTransitionCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        requireTemplate(templateId);

        if (!StringUtils.hasText(cmd.fromStateCode()) || !StringUtils.hasText(cmd.toStateCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "源状态与目标状态都不能为空");
        }
        if (cmd.fromStateCode().equals(cmd.toStateCode())) {
            throw BizException.of(ErrorCode.LIFECYCLE_TRANSITION_INVALID,
                    "源状态与目标状态不能相同（自环没有意义，且会让状态机走不出来）");
        }
        // ★ 两端都必须属于本模板：跨模板的流转边一旦存在，
        //   对象的状态就会跳到另一个状态机的值上去，此后任何校验都失效
        requireState(templateId, cmd.fromStateCode());
        requireState(templateId, cmd.toStateCode());

        Long dup = transitionMapper.selectCount(Wrappers.<MdLifecycleTransition>lambdaQuery()
                .eq(MdLifecycleTransition::getTemplateId, templateId)
                .eq(MdLifecycleTransition::getFromStateCode, cmd.fromStateCode())
                .eq(MdLifecycleTransition::getToStateCode, cmd.toStateCode()));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.LIFECYCLE_TRANSITION_DUPLICATED,
                    "该流转已存在：" + cmd.fromStateCode() + " → " + cmd.toStateCode());
        }

        MdLifecycleTransition tr = new MdLifecycleTransition();
        tr.setId(IdWorker.getId());   // IdType.INPUT：调用方给 id
        tr.setTemplateId(templateId);
        tr.setFromStateCode(cmd.fromStateCode().trim());
        tr.setToStateCode(cmd.toStateCode().trim());
        tr.setTransitionType(StringUtils.hasText(cmd.transitionType()) ? cmd.transitionType().trim() : "PROMOTE");
        tr.setRequiredRoleId(cmd.requiredRoleId());
        tr.setProcessKey(cmd.processKey());
        transitionMapper.insert(tr);
        return tr;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteTransition(Long templateId, Long transitionId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.DELETE);
        MdLifecycleTransition tr = transitionMapper.selectOne(Wrappers.<MdLifecycleTransition>lambdaQuery()
                .eq(MdLifecycleTransition::getTemplateId, templateId)
                .eq(MdLifecycleTransition::getId, transitionId));
        if (tr == null) {
            throw BizException.of(ErrorCode.LIFECYCLE_TRANSITION_NOT_FOUND, "流转边不存在：" + transitionId);
        }
        transitionMapper.deleteById(tr.getId());
    }

    // ==================== 内部：校验与统计 ====================

    private MdLifecycleTemplate requireTemplate(Long templateId) {
        MdLifecycleTemplate t = templateMapper.selectOne(Wrappers.<MdLifecycleTemplate>lambdaQuery()
                .eq(MdLifecycleTemplate::getTenantId, TenantContext.get())
                .eq(MdLifecycleTemplate::getId, templateId)
                .eq(MdLifecycleTemplate::getDeletedAt, 0L));
        if (t == null) {
            throw BizException.of(ErrorCode.LIFECYCLE_TEMPLATE_NOT_FOUND, "生命周期模板不存在：" + templateId);
        }
        return t;
    }

    private boolean hasState(Long templateId, String stateCode) {
        Long n = stateMapper.selectCount(Wrappers.<MdLifecycleState>lambdaQuery()
                .eq(MdLifecycleState::getTemplateId, templateId)
                .eq(MdLifecycleState::getStateCode, stateCode));
        return n != null && n > 0;
    }

    private void requireState(Long templateId, String stateCode) {
        if (!hasState(templateId, stateCode)) {
            throw BizException.of(ErrorCode.LIFECYCLE_TRANSITION_INVALID,
                    "状态 " + stateCode + " 不属于该模板（请先在模板下建这个状态）");
        }
    }

    private MdLifecycleState requireStateRow(Long templateId, Long stateId) {
        MdLifecycleState s = stateMapper.selectOne(Wrappers.<MdLifecycleState>lambdaQuery()
                .eq(MdLifecycleState::getTemplateId, templateId)
                .eq(MdLifecycleState::getId, stateId));
        if (s == null) {
            throw BizException.of(ErrorCode.LIFECYCLE_STATE_NOT_FOUND, "生命周期状态不存在：" + stateId);
        }
        return s;
    }

    /**
     * 模板被多少个对象引用（决定能不能删）。
     *
     * <p>三个来源缺一不可：只查 part_revision 会放过"文档在用"的模板，
     * 只查前两者又会放过"某个软类型把默认模板指到了它"的情况 ——
     * 后者最隐蔽：模板看着没人用，但下一个新建的物料就会用上它。
     */
    private long usageOf(Long templateId) {
        long tenantId = TenantContext.get();
        long n = 0;
        Long c = partRevisionMapper.selectCount(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getTenantId, tenantId)
                .eq(PartRevision::getLifecycleTemplateId, templateId)
                .eq(PartRevision::getDeletedAt, 0L));
        n += c == null ? 0 : c;
        c = docRevisionMapper.selectCount(Wrappers.<DocRevision>lambdaQuery()
                .eq(DocRevision::getTenantId, tenantId)
                .eq(DocRevision::getLifecycleTemplateId, templateId)
                .eq(DocRevision::getDeletedAt, 0L));
        n += c == null ? 0 : c;
        c = typePolicyMapper.selectCount(Wrappers.<MdTypePolicy>lambdaQuery()
                .eq(MdTypePolicy::getTenantId, tenantId)
                .eq(MdTypePolicy::getLifecycleTemplateId, templateId));
        n += c == null ? 0 : c;
        return n;
    }

    /** 正处在该状态上的对象数（决定这个状态能不能删） */
    private long objectsInState(Long templateId, String stateCode) {
        long tenantId = TenantContext.get();
        long n = 0;
        Long c = partRevisionMapper.selectCount(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getTenantId, tenantId)
                .eq(PartRevision::getLifecycleTemplateId, templateId)
                .eq(PartRevision::getStateCode, stateCode)
                .eq(PartRevision::getDeletedAt, 0L));
        n += c == null ? 0 : c;
        c = docRevisionMapper.selectCount(Wrappers.<DocRevision>lambdaQuery()
                .eq(DocRevision::getTenantId, tenantId)
                .eq(DocRevision::getLifecycleTemplateId, templateId)
                .eq(DocRevision::getStateCode, stateCode)
                .eq(DocRevision::getDeletedAt, 0L));
        n += c == null ? 0 : c;
        return n;
    }
}
