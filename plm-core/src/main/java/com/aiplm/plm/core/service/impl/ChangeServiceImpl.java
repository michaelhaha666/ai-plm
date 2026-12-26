package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.ChangeActionLog;
import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.aiplm.plm.core.domain.ChangeIssue;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.job.ChangeExecutedEvent;
import org.springframework.context.ApplicationEventPublisher;
import com.aiplm.plm.core.change.ImpactOutcome;
import com.aiplm.plm.core.change.ImpactStrategy;
import com.aiplm.plm.core.domain.BomLine;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.ChangeOrderRequest;
import com.aiplm.plm.core.domain.ChangeRequestIssue;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.DocPartLink;
import com.aiplm.plm.core.domain.DocRevision;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartIteration;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.domain.SysRole;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.dto.AddAffectedCmd;
import com.aiplm.plm.core.dto.AffectedItemVO;
import com.aiplm.plm.core.dto.AffectedSuggestVO;
import com.aiplm.plm.core.dto.ChangeActionLogVO;
import com.aiplm.plm.core.dto.ChangeDetailVO;
import com.aiplm.plm.core.dto.ChangeExecResultVO;
import com.aiplm.plm.core.dto.ChangeIssueVO;
import com.aiplm.plm.core.dto.ChangeLockVO;
import com.aiplm.plm.core.dto.ChangeLogVO;
import com.aiplm.plm.core.dto.ChangeTransitionCmd;
import com.aiplm.plm.core.dto.ChangeVO;
import com.aiplm.plm.core.dto.CreateEcrCmd;
import com.aiplm.plm.core.dto.CreateIssueCmd;
import com.aiplm.plm.core.dto.CountersignCmd;
import com.aiplm.plm.core.dto.EmergencyCmd;
import com.aiplm.plm.core.dto.EmergencyVO;
import com.aiplm.plm.core.dto.ReplacementVO;
import com.aiplm.plm.core.dto.SaveNoticeCmd;
import com.aiplm.plm.core.dto.UsedByVO;
import com.aiplm.plm.core.dto.VerifyChangeCmd;
import com.aiplm.plm.core.mapper.BomClosureMapper;
import com.aiplm.plm.core.mapper.BomLineMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.ChangeActionLogMapper;
import com.aiplm.plm.core.mapper.ChangeAffectedItemMapper;
import com.aiplm.plm.core.mapper.ChangeIssueMapper;
import com.aiplm.plm.core.mapper.ChangeItemMapper;
import com.aiplm.plm.core.mapper.ChangeOrderRequestMapper;
import com.aiplm.plm.core.mapper.ChangeRequestIssueMapper;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.DocPartLinkMapper;
import com.aiplm.plm.core.mapper.DocRevisionMapper;
import com.aiplm.plm.core.mapper.PartIterationMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.mapper.SysRoleMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.mapper.SysUserRoleMapper;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AttachmentService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.ChangeLockGuard;
import com.aiplm.plm.core.service.ChangeService;
import com.aiplm.plm.core.service.MdDictService;
import com.aiplm.plm.core.service.NumberGeneratorService;
import com.aiplm.plm.core.service.PartService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * 变更域内核实现（UC-CHG-01 / UC-CHG-02）。
 *
 * <p><b>★ 审批链为什么读字典而不是写 switch</b>：
 * {@code APPROVE} 该由谁点、从哪些状态能点、要不要填意见 —— 这三件事在每个客户那里都不一样，
 * 而差异是<b>数据差异</b>不是逻辑差异。写成 switch 之后，加一级会签要改代码、发版、回归；
 * 读字典之后是 INSERT 一行。代价是每次流转多读一张小表，换来的是流程可配置。
 *
 * <p><b>★ 为什么影响项候选不自动落库</b>：见接口注释。这里补充一句工程理由 ——
 * 反查走的是 BOM 闭包，闭包"发布时才重建"，所以编辑态的新引用<b>查不到</b>。
 * 机器给的清单天然不全，让它直接入库等于把一个已知不全的清单当成"评估结论"。
 */
@Service
public class ChangeServiceImpl implements ChangeService {

    /** 能力开关：关闭后变更入口全部拒绝并给出原因，而不是静默返回空列表 */
    private static final String CAP = "CHANGE_CORE";

    private static final String ECR = "ECR";
    private static final String ECO = "ECO";
    private static final String DICT_TRANSITION = "CHANGE_TRANSITION";
    private static final String DICT_STRATEGY = "CHANGE_IMPACT_STRATEGY";
    /** 不迁移状态的动作（补签）—— 有 from 没有 to，不能塞进 CHANGE_TRANSITION */
    private static final String DICT_SPECIAL = "CHANGE_SPECIAL_ACTION";
    /** 紧急快车道能力开关：默认关闭（V1_28），关着时端点明确拒绝而不是当普通变更处理 */
    private static final String CAP_EMERGENCY = "CHANGE_EMERGENCY";
    private static final String CS_NONE = "NONE";
    private static final String CS_PENDING = "PENDING";
    private static final String CS_DONE = "DONE";
    private static final String CS_REJECTED = "REJECTED";
    private static final String ROLE_ADMIN = "ADMIN";
    private static final String ROLE_CCB = "CCB";

    private static final String ACT_IMPLEMENT = "IMPLEMENT";
    private static final String ACT_VERIFY = "VERIFY";
    private static final String ACT_CLOSE = "CLOSE";
    private static final String ACT_REWORK = "REWORK";

    private static final String STRAT_REVISE = "REVISE";
    private static final String STRAT_OBSOLETE = "OBSOLETE";
    private static final String STRAT_RENUMBER = "RENUMBER";
    private static final String STRAT_REDLINE = "REDLINE";

    private static final String T_PART_REVISION = "PART_REVISION";
    private static final String T_DOC_REVISION = "DOC_REVISION";
    private static final Set<String> TARGET_TYPES = Set.of(T_PART_REVISION, T_DOC_REVISION);

    private static final String SRC_AUTO = "AUTO";
    private static final String SRC_MANUAL = "MANUAL";
    private static final String IMPACT_REVISE = "REVISE";
    private static final String EXEC_PENDING = "PENDING";
    private static final String EXEC_DONE = "DONE";

    /** 一次执行最多连带升多少个直接父件：一个标准件被几百个父件引用时全量升没意义 */
    private static final int PARENT_REVISE_LIMIT = 200;

    /** 评估期：只有这几个状态允许增删影响项（执行开始后清单就是证据，不能改） */
    private static final Set<String> EVALUATING_STATES = Set.of("DRAFT", "SUBMITTED", "UNDER_REVIEW");

    /** 反查父件的上限：一个标准件被几百个父件引用时全量展开没有意义 */
    private static final int SUGGEST_PARENT_LIMIT = 200;

    private final ChangeItemMapper itemMapper;
    private final ChangeIssueMapper issueMapper;
    private final ChangeRequestIssueMapper reqIssueMapper;
    private final ChangeOrderRequestMapper orderReqMapper;
    private final ChangeAffectedItemMapper affectedMapper;
    private final ChangeActionLogMapper logMapper;
    private final PartMapper partMapper;
    private final PartRevisionMapper partRevisionMapper;
    private final DocMapper docMapper;
    private final DocRevisionMapper docRevisionMapper;
    private final DocPartLinkMapper docPartLinkMapper;
    private final BomClosureMapper closureMapper;
    private final BomStructureMapper structureMapper;
    private final BomLineMapper lineMapper;
    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysRoleMapper roleMapper;
    private final NumberGeneratorService numberGenerator;
    private final CapabilityService capabilityService;
    private final MdDictService mdDictService;
    private final AuditService auditService;
    private final AclService aclService;
    private final ObjectMapper objectMapper;
    private final PartService partService;
    private final PartIterationMapper iterationMapper;
    private final ChangeLockGuard lockGuard;

    /**
     * 领域事件发布器（执行完成后触发变更通知单的自动生成）。
     * 字段注入而不是加进下面那个已经 28 个参数的构造函数 ——
     * 再加一个参数只会让"哪个位置是哪个依赖"必须逐个数。
     */
    @org.springframework.beans.factory.annotation.Autowired
    private ApplicationEventPublisher eventPublisher;

    /**
     * 处置策略注册表（UC-CHG-07 AC-6）。
     *
     * <p>键是策略码、值是执行器，由 Spring 把所有 {@link ImpactStrategy} 实现类收集起来摊平。
     * 新增一种处置策略 = 写一个实现类 + 字典加一行，<b>本类一个字都不用改</b>。
     */
    private final Map<String, ImpactStrategy> strategies;

    /**
     * UC-DOC-05 AC-4：ECO 关闭后回收被取代旧版的受控副本、并发回收通知。
     * 字段注入 + @Lazy：发放服务与通知服务都不依赖本类，但构造器参数已经很长，且避免将来出现环。
     */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.aiplm.plm.core.service.DocDistributionService distributionService;

    /** ECO 关闭后把仍是发布态的受影响对象下发 ERP（UC-CHG-05 AC-3）；入队永不抛，不影响关闭 */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.aiplm.plm.core.service.IntegrationService integrationService;

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.aiplm.plm.core.service.ChangeNoticeService noticeService;

    /** ECO 关闭后刷新受影响的已发布 BOM 快照（派生数据，不是重新发布） */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.aiplm.plm.core.service.BomSnapshotService snapshotService;

    /**
     * UC-CHG-01 AC-2：建问题时同事务落证据附件。
     *
     * <p>@Lazy 是必需的而不是随手加的：附件服务要判"这个问题对当前用户可见"，
     * 判据只能问本类（{@link #requireVisibleIssue}），因此两边互相依赖。
     * 一侧延迟初始化即可解开，且不影响同事务（代理在调用时才解析真实 Bean）。
     */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.aiplm.plm.core.service.AttachmentService attachmentService;

    /** 一次 ECO 关闭最多自动刷新的结构数；更多的留在实时展开（慢，但答案正确） */
    static final int SNAPSHOT_REFRESH_LIMIT = 200;
    static final String ACT_SNAPSHOT_REFRESH = "SNAPSHOT_REFRESH";
    private static final org.slf4j.Logger SNAPSHOT_LOG = org.slf4j.LoggerFactory.getLogger(ChangeServiceImpl.class);

    public ChangeServiceImpl(ChangeItemMapper itemMapper, ChangeIssueMapper issueMapper,
                             ChangeRequestIssueMapper reqIssueMapper, ChangeOrderRequestMapper orderReqMapper,
                             ChangeAffectedItemMapper affectedMapper, ChangeActionLogMapper logMapper,
                             PartMapper partMapper, PartRevisionMapper partRevisionMapper,
                             DocMapper docMapper, DocRevisionMapper docRevisionMapper,
                             DocPartLinkMapper docPartLinkMapper, BomClosureMapper closureMapper,
                             BomStructureMapper structureMapper, BomLineMapper lineMapper,
                             SysUserMapper userMapper, SysUserRoleMapper userRoleMapper, SysRoleMapper roleMapper,
                             NumberGeneratorService numberGenerator, CapabilityService capabilityService,
                             MdDictService mdDictService, AuditService auditService, AclService aclService,
                             ObjectMapper objectMapper, PartService partService,
                             PartIterationMapper iterationMapper, ChangeLockGuard lockGuard,
                             List<ImpactStrategy> strategyBeans) {
        this.itemMapper = itemMapper;
        this.issueMapper = issueMapper;
        this.reqIssueMapper = reqIssueMapper;
        this.orderReqMapper = orderReqMapper;
        this.affectedMapper = affectedMapper;
        this.logMapper = logMapper;
        this.partMapper = partMapper;
        this.partRevisionMapper = partRevisionMapper;
        this.docMapper = docMapper;
        this.docRevisionMapper = docRevisionMapper;
        this.docPartLinkMapper = docPartLinkMapper;
        this.closureMapper = closureMapper;
        this.structureMapper = structureMapper;
        this.lineMapper = lineMapper;
        this.userMapper = userMapper;
        this.userRoleMapper = userRoleMapper;
        this.roleMapper = roleMapper;
        this.numberGenerator = numberGenerator;
        this.capabilityService = capabilityService;
        this.mdDictService = mdDictService;
        this.auditService = auditService;
        this.aclService = aclService;
        this.objectMapper = objectMapper;
        this.partService = partService;
        this.iterationMapper = iterationMapper;
        this.lockGuard = lockGuard;
        Map<String, ImpactStrategy> reg = new HashMap<>();
        for (ImpactStrategy s : strategyBeans) {
            for (String c : s.codes()) {
                // 同一个策略码被两个执行器认领 = 配置冲突。
                // 静默覆盖的话，先加载的那个永远不执行，而它做没做过没人知道。
                ImpactStrategy prev = reg.put(c, s);
                if (prev != null) {
                    throw new IllegalStateException("处置策略 " + c + " 被两个执行器认领："
                            + prev.getClass().getSimpleName() + " / " + s.getClass().getSimpleName());
                }
            }
        }
        this.strategies = Map.copyOf(reg);
    }

    // ==================================================================
    // UC-CHG-01 变更问题
    // ==================================================================

    @Override
    public PageResult<ChangeIssueVO> pageIssues(long current, long size, String keyword, String stateCode) {
        capabilityService.requireEffective(CAP);
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        requireRead();

        LambdaQueryWrapper<ChangeIssue> q = Wrappers.<ChangeIssue>lambdaQuery()
                .eq(ChangeIssue::getTenantId, tenantId)
                .eq(ChangeIssue::getDeletedAt, 0L);
        if (StringUtils.hasText(stateCode)) {
            q.eq(ChangeIssue::getStateCode, stateCode);
        }
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            q.and(w -> w.like(ChangeIssue::getTitle, kw).or().like(ChangeIssue::getIssueNo, kw));
        }
        // AC-3：CCB / ADMIN 看全部，其余只看自己提交的。下推到 SQL，避免 total 虚高
        if (!isPrivileged(userId)) {
            q.eq(ChangeIssue::getCreatedBy, userId);
        }
        q.orderByDesc(ChangeIssue::getId);

        IPage<ChangeIssue> ip = issueMapper.selectPage(new Page<>(current, size), q);
        List<ChangeIssue> rows = ip.getRecords();
        Map<Long, String> names = displayNames(rows.stream().map(ChangeIssue::getCreatedBy).filter(Objects::nonNull).toList());
        Map<Long, List<String>> ecrNos = ecrNosOfIssues(rows.stream().map(ChangeIssue::getId).toList());
        List<ChangeIssueVO> vos = rows.stream()
                .map(i -> new ChangeIssueVO(i.getId(), i.getIssueNo(), i.getTitle(), i.getDescription(),
                        i.getSourceType(), i.getSourceRef(), i.getInitiator(), i.getSeverity(), i.getStateCode(),
                        i.getCreatedBy(), names.get(i.getCreatedBy()),
                        ecrNos.getOrDefault(i.getId(), List.of()), i.getCreatedAt()))
                .toList();
        return new PageResult<>(ip.getTotal(), ip.getPages(), ip.getCurrent(), ip.getSize(), vos);
    }

    @Override
    public ChangeIssue requireVisibleIssue(Long issueId) {
        requireRead();
        if (issueId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "问题 id 不能为空");
        }
        ChangeIssue issue = issueMapper.selectOne(Wrappers.<ChangeIssue>lambdaQuery()
                .eq(ChangeIssue::getId, issueId)
                .eq(ChangeIssue::getTenantId, TenantContext.get())
                .eq(ChangeIssue::getDeletedAt, 0L));
        if (issue == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "变更问题不存在：" + issueId);
        }
        // 与 pageIssues 同一套口径：CCB / ADMIN 看全部，其余只看自己提交的
        if (!isPrivileged(UserContext.get()) && !Objects.equals(issue.getCreatedBy(), UserContext.get())) {
            // ★ 不可见时按"不存在"报，而不是报"无权"：
            //   报"无权"等于替对方确认了"这个问题存在"，编号与标题之外的信息也跟着泄露了一点点。
            throw BizException.of(ErrorCode.NOT_FOUND, "变更问题不存在：" + issueId);
        }
        return issue;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChangeIssueVO createIssue(CreateIssueCmd cmd) {
        capabilityService.requireEffective(CAP);
        requireCreate();
        if (cmd == null || !StringUtils.hasText(cmd.title())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "问题的标题不能为空");
        }
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        try (var scope = auditService.scope()) {
            ChangeIssue issue = new ChangeIssue();
            issue.setTenantId(tenantId);
            issue.setIssueNo(numberGenerator.generate("CHANGE_ISSUE"));
            issue.setTitle(cmd.title().trim());
            issue.setDescription(cmd.description());
            issue.setSourceType(cmd.sourceType());
            issue.setSourceRef(cmd.sourceRef());
            issue.setInitiator(cmd.initiator());
            issue.setSeverity(StringUtils.hasText(cmd.severity()) ? cmd.severity() : "MEDIUM");
            issue.setStateCode("OPEN");
            issue.setCreatedBy(userId);
            issue.setDeletedAt(0L);
            issueMapper.insert(issue);

            // AC-2：证据附件必须和问题在同一事务里落库。
            //   分成"先建问题、再调附件接口"两步的话，第二步失败会留下一个
            //   没有证据、却已经进入流程的问题 —— 而证据恰恰是 CCB 决定要不要受理的依据。
            List<Long> fileIds = cmd.fileIds() == null ? List.of()
                    : cmd.fileIds().stream().filter(Objects::nonNull).toList();
            for (Long fileId : fileIds) {
                // 走 AttachmentService 而不是直接写表：附件的归属校验、文件存在性、
                // 审计都在那里，直接写表会绕过"这个文件到底存不存在"的判定
                attachmentService.attach(AttachmentService.OWNER_CHANGE_ISSUE, issue.getId(), fileId,
                        cmd.evidencePurpose() == null ? "EVIDENCE" : cmd.evidencePurpose());
            }
            auditService.human("CHANGE_ISSUE_CREATE", "CHANGE_ISSUE", issue.getId(), issue.getIssueNo(),
                    kv("title", issue.getTitle(), "sourceType", issue.getSourceType(), "severity", issue.getSeverity(),
                            "fileCount", fileIds.size()));
            return new ChangeIssueVO(issue.getId(), issue.getIssueNo(), issue.getTitle(), issue.getDescription(),
                    issue.getSourceType(), issue.getSourceRef(), issue.getInitiator(), issue.getSeverity(),
                    issue.getStateCode(), userId, null, List.of(), null);
        }
    }

    // ==================================================================
    // UC-CHG-02 变更申请
    // ==================================================================

    @Override
    public PageResult<ChangeVO> pageChanges(long current, long size, String changeType, String keyword, String stateCode) {
        capabilityService.requireEffective(CAP);
        requireRead();
        long tenantId = TenantContext.get();

        LambdaQueryWrapper<ChangeItem> q = Wrappers.<ChangeItem>lambdaQuery()
                .eq(ChangeItem::getTenantId, tenantId)
                .eq(ChangeItem::getDeletedAt, 0L);
        if (StringUtils.hasText(changeType)) {
            q.eq(ChangeItem::getChangeType, changeType.trim().toUpperCase());
        }
        if (StringUtils.hasText(stateCode)) {
            q.eq(ChangeItem::getStateCode, stateCode);
        }
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            q.and(w -> w.like(ChangeItem::getName, kw).or().like(ChangeItem::getChangeNo, kw));
        }
        q.orderByDesc(ChangeItem::getId);

        IPage<ChangeItem> ip = itemMapper.selectPage(new Page<>(current, size), q);
        List<ChangeItem> rows = ip.getRecords();
        Map<Long, int[]> stats = affectedStats(rows.stream().map(ChangeItem::getId).toList());
        List<ChangeVO> vos = rows.stream()
                .map(i -> {
                    int[] s = stats.getOrDefault(i.getId(), new int[]{0, 0});
                    return toVO(i, names(i.getAuthorId(), i.getAssigneeId()), s[0], s[1]);
                })
                .toList();
        return new PageResult<>(ip.getTotal(), ip.getPages(), ip.getCurrent(), ip.getSize(), vos);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChangeVO createEcr(CreateEcrCmd cmd) {
        capabilityService.requireEffective(CAP);
        requireCreate();
        if (cmd == null || !StringUtils.hasText(cmd.name())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "变更申请的名称不能为空");
        }
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        try (var scope = auditService.scope()) {
            ChangeItem ecr = new ChangeItem();
            ecr.setTenantId(tenantId);
            ecr.setChangeNo(numberGenerator.generate("ECR_NUMBER"));
            ecr.setChangeType(ECR);
            ecr.setName(cmd.name().trim());
            ecr.setDescription(cmd.description());
            ecr.setCategory(cmd.category());
            ecr.setPriority(StringUtils.hasText(cmd.priority()) ? cmd.priority() : "MEDIUM");
            ecr.setStateCode("DRAFT");
            ecr.setAuthorId(userId);
            ecr.setMilestoneCode(cmd.milestoneCode());
            ecr.setTargetDate(cmd.targetDate());
            ecr.setCreatedBy(userId);
            ecr.setUpdatedBy(userId);
            ecr.setDeletedAt(0L);
            itemMapper.insert(ecr);

            List<Long> issueIds = cmd.issueIds() == null ? List.of() : cmd.issueIds().stream().filter(Objects::nonNull).toList();
            for (Long issueId : issueIds) {
                if (reqIssueMapper.exists(Wrappers.<ChangeRequestIssue>lambdaQuery()
                        .eq(ChangeRequestIssue::getEcrId, ecr.getId())
                        .eq(ChangeRequestIssue::getIssueId, issueId))) {
                    throw new BizException(ErrorCode.CHANGE_ISSUE_ALREADY_LINKED, "问题 " + issueId + " 已在该申请中");
                }
                ChangeRequestIssue link = new ChangeRequestIssue();
                link.setTenantId(tenantId);
                link.setEcrId(ecr.getId());
                link.setIssueId(issueId);
                reqIssueMapper.insert(link);
            }

            writeLog(ecr.getId(), null, "CREATE", null, "DRAFT", null, null,
                    kv("issues", issueIds.size(), "seedParts", cmd.seedPartIds() == null ? 0 : cmd.seedPartIds().size()));
            auditService.human("CHANGE_ECR_CREATE", "CHANGE", ecr.getId(), ecr.getChangeNo(),
                    kv("name", ecr.getName(), "category", ecr.getCategory(), "issueIds", issueIds));
            return toVO(ecr, new NamePair(null, null), 0, 0);
        }
    }

    @Override
    public ChangeDetailVO detail(Long id) {
        capabilityService.requireEffective(CAP);
        requireRead();
        return buildDetail(loadItem(id));
    }

    @Override
    public List<AffectedSuggestVO> suggestAffected(Long changeId, List<Long> seedPartIds) {
        capabilityService.requireEffective(CAP);
        requireRead();
        long tenantId = TenantContext.get();
        ChangeItem item = loadItem(changeId);
        if (seedPartIds == null || seedPartIds.isEmpty()) {
            return List.of();
        }

        // 已在清单里的不再提示（否则用户看到"添加"按钮却被告知重复）
        Set<String> existing = affectedMapper.selectList(Wrappers.<ChangeAffectedItem>lambdaQuery()
                        .eq(ChangeAffectedItem::getChangeId, item.getId()))
                .stream().map(a -> a.getTargetType() + ":" + a.getTargetId()).collect(Collectors.toSet());

        List<AffectedSuggestVO> out = new ArrayList<>();
        Set<String> seen = new HashSet<>(existing);
        for (Long partId : seedPartIds.stream().filter(Objects::nonNull).distinct().toList()) {
            Part part = partMapper.selectById(partId);
            if (part == null || !Objects.equals(0L, part.getDeletedAt())) {
                throw new BizException(ErrorCode.CHANGE_TARGET_NOT_FOUND, "物料 " + partId + " 不存在");
            }
            PartRevision rev = latestPartRevision(partId);
            if (rev == null) {
                continue;
            }
            String key = T_PART_REVISION + ":" + rev.getId();
            if (seen.add(key)) {
                out.add(new AffectedSuggestVO(T_PART_REVISION, rev.getId(), part.getPartNumber(), part.getName(),
                        rev.getRevision(), 0, "变更对象本身（种子）", rev.getReleasedAt() != null));
            }

            // 边一：BOM 闭包反查父件
            for (UsedByVO u : closureMapper.reverseLookup(tenantId, partId, SUGGEST_PARENT_LIMIT)) {
                PartRevision pr = latestPartRevision(u.getAncestorPartId());
                if (pr == null) {
                    continue;
                }
                String k = T_PART_REVISION + ":" + pr.getId();
                if (!seen.add(k)) {
                    continue;
                }
                StringBuilder reason = new StringBuilder("BOM 反查：父件 ").append(u.getAncestorPartNumber());
                if (StringUtils.hasText(u.getViewCode())) {
                    reason.append("（").append(u.getViewCode()).append(" 视图");
                    if (StringUtils.hasText(u.getStateCode())) {
                        reason.append("，").append(u.getStateCode());
                    }
                    reason.append("）");
                }
                reason.append("，层级 ").append(u.getDepth() == null ? 1 : u.getDepth());
                if (StringUtils.hasText(u.getPathLine())) {
                    reason.append("，行号路径 ").append(u.getPathLine());
                }
                out.add(new AffectedSuggestVO(T_PART_REVISION, pr.getId(), u.getAncestorPartNumber(),
                        u.getAncestorPartName(), pr.getRevision(), u.getDepth() == null ? 1 : u.getDepth(),
                        reason.toString(), pr.getReleasedAt() != null));
            }

            // 边二：文档引用反查
            for (DocPartLink link : docPartLinkMapper.selectList(Wrappers.<DocPartLink>lambdaQuery()
                    .eq(DocPartLink::getTenantId, tenantId)
                    .eq(DocPartLink::getDeletedAt, 0L)
                    .in(DocPartLink::getPartRevisionId, revisionIdsOf(partId)))) {
                Doc doc = docMapper.selectById(link.getDocId());
                DocRevision dr = doc == null ? null : latestDocRevision(link.getDocId());
                if (dr == null) {
                    continue;
                }
                String k = T_DOC_REVISION + ":" + dr.getId();
                if (!seen.add(k)) {
                    continue;
                }
                out.add(new AffectedSuggestVO(T_DOC_REVISION, dr.getId(), doc.getDocNumber(), doc.getName(),
                        dr.getRevision(), 1, "文档引用：" + doc.getDocNumber() + "（" + link.getLinkType() + "）",
                        dr.getReleasedAt() != null));
            }
        }
        return out;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<AffectedItemVO> addAffected(Long changeId, List<AddAffectedCmd> items) {
        capabilityService.requireEffective(CAP);
        requireWrite();
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        ChangeItem item = loadItem(changeId);
        if (!EVALUATING_STATES.contains(item.getStateCode())) {
            throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED,
                    "变更单已处于 " + item.getStateCode() + "，影响项清单已作为评估结论冻结，不能再增删");
        }
        try (var scope = auditService.scope()) {
            List<ChangeAffectedItem> inserted = new ArrayList<>();
            for (AddAffectedCmd c : items) {
                if (c == null || c.targetId() == null) {
                    continue;
                }
                String type = StringUtils.hasText(c.targetType()) ? c.targetType().trim().toUpperCase() : T_PART_REVISION;
                if (!TARGET_TYPES.contains(type)) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "不支持的影响项类型：" + type + "（当前支持 PART_REVISION / DOC_REVISION）");
                }
                if (affectedMapper.exists(Wrappers.<ChangeAffectedItem>lambdaQuery()
                        .eq(ChangeAffectedItem::getChangeId, item.getId())
                        .eq(ChangeAffectedItem::getTargetType, type)
                        .eq(ChangeAffectedItem::getTargetId, c.targetId()))) {
                    continue; // 已存在则跳过：批量勾选中重复勾选不应报错
                }
                TargetInfo info = targetInfo(type, c.targetId());
                if (info == null) {
                    throw new BizException(ErrorCode.CHANGE_TARGET_NOT_FOUND, "影响项指向的对象不存在：" + type + "/" + c.targetId());
                }
                ChangeAffectedItem a = new ChangeAffectedItem();
                a.setTenantId(tenantId);
                a.setChangeId(item.getId());
                a.setTargetType(type);
                a.setTargetId(c.targetId());
                a.setTargetRevision(info.revision());
                a.setImpactType(StringUtils.hasText(c.impactType()) ? c.impactType() : IMPACT_REVISE);
                a.setSource(SRC_AUTO.equals(c.source()) ? SRC_AUTO : SRC_MANUAL);
                a.setImpactReason(c.impactReason());
                a.setExecState(EXEC_PENDING);
                a.setSortOrder(inserted.size() + 1);
                affectedMapper.insert(a);
                inserted.add(a);
            }
            if (!inserted.isEmpty()) {
                writeLog(item.getId(), null, "ADD_AFFECTED", null, null, null, null,
                        kv("count", inserted.size(), "targets", inserted.stream()
                                .map(a -> a.getTargetType() + "/" + a.getTargetId()).toList()));
                auditService.human("CHANGE_AFFECTED_ADD", "CHANGE", item.getId(), item.getChangeNo(),
                        kv("count", inserted.size()));
            }
            return toAffectedVOs(inserted);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeAffected(Long changeId, Long itemId) {
        capabilityService.requireEffective(CAP);
        requireWrite();
        ChangeItem item = loadItem(changeId);
        if (!EVALUATING_STATES.contains(item.getStateCode())) {
            throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED,
                    "变更单已处于 " + item.getStateCode() + "，影响项清单已冻结");
        }
        ChangeAffectedItem a = affectedMapper.selectById(itemId);
        if (a == null || !a.getChangeId().equals(changeId)) {
            throw new BizException(ErrorCode.CHANGE_AFFECTED_NOT_FOUND, "影响项不存在");
        }
        try (var scope = auditService.scope()) {
            affectedMapper.deleteById(itemId);
            auditService.human("CHANGE_AFFECTED_REMOVE", "CHANGE", item.getId(), item.getChangeNo(),
                    kv("targetType", a.getTargetType(), "targetId", a.getTargetId()));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChangeDetailVO transition(Long id, ChangeTransitionCmd cmd) {
        capabilityService.requireEffective(CAP);
        requireWrite();
        if (cmd == null || !StringUtils.hasText(cmd.action())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "动作不能为空");
        }
        long userId = UserContext.get();
        String action = cmd.action().trim().toUpperCase();

        try (var scope = auditService.scope()) {
            if (ACT_IMPLEMENT.equals(action)) {
                // Implementing means revising the affected objects. Moving only the state would let an ECO
                // be verified and closed without a single object having changed.
                throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED, "执行变更请使用「执行」操作，不能只改状态");
            }
            ChangeItem item = loadItemForUpdate(id);
            TransitionRule rule = ruleOf(action);
            String from = item.getStateCode();
            if (!rule.from().contains(from)) {
                throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED,
                        "变更单当前为 " + from + "，不允许执行 " + action + "（允许的来源状态：" + rule.from() + "）");
            }
            if (rule.needComment() && !StringUtils.hasText(cmd.comment())) {
                throw new BizException(ErrorCode.CHANGE_COMMENT_REQUIRED,
                        action + " 必须填写意见 —— 没有理由的驳回/取消在审计上等于没发生过");
            }
            if (rule.role() != null && !hasRole(userId, rule.role())) {
                throw new BizException(ErrorCode.CHANGE_ROLE_REQUIRED,
                        action + " 需要 " + rule.role() + " 角色；当前用户不具备");
            }
            // ★ 两条路都能关单（/transition CLOSE 与 /verify pass=true）：补签闸门必须两边都守，
            //   只守一边 = 换个按钮就绕过去了
            if ("CLOSED".equals(rule.to())) {
                requireNoCountersignDebt(item);
            }

            // UC-CHG-02 AC-1：无影响项的变更单无法执行，批准前必须拦住
            String generatedEcoNo = null;
            if ("APPROVE".equals(action) && ECR.equals(item.getChangeType())) {
                if (affectedMapper.countOf(item.getId()) == 0L) {
                    throw new BizException(ErrorCode.CHANGE_NO_AFFECTED_ITEM,
                            "该变更申请还没有任何影响项：无影响项的变更单无法执行，请先完成影响评估");
                }
                if (!orderReqMapper.ecoIdsOf(item.getId()).isEmpty()) {
                    throw new BizException(ErrorCode.CONFLICT, "该 ECR 已经生成过 ECO，不能重复批准");
                }
                generatedEcoNo = generateEco(item, userId).getChangeNo();
            }

            item.setStateCode(rule.to());
            item.setUpdatedBy(userId);
            LocalDateTime now = LocalDateTime.now();
            switch (rule.to()) {
                case "SUBMITTED" -> item.setSubmittedAt(now);
                case "APPROVED" -> {
                    item.setApprovedAt(now);
                    item.setApprovedBy(userId);
                }
                case "CLOSED" -> item.setClosedAt(now);
                default -> {
                    // 其余状态不写时间戳：没有对应的列，也不该硬造一个
                }
            }
            itemMapper.updateById(item);

            // UC-CHG-03 AC-3：取消则全部解锁。
            // ★ 锁跟着变更单的生命周期走 —— 单子没了锁还留着，
            //   用户就永远改不了那个零件，而且查不出是谁锁的（单据已经取消了）。
            // Closing releases the locks too, exactly as verify(pass) does.
            if ("CANCELLED".equals(rule.to()) || "CLOSED".equals(rule.to())) {
                int unlocked = affectedMapper.unlockAll(item.getId());
                if (unlocked > 0) {
                    writeLog(item.getId(), null, "UNLOCK", null, null, null, null,
                            kv("count", unlocked, "by", action));
                }
            }

            writeLog(item.getId(), null, action, from, rule.to(), null, null,
                    kv("comment", cmd.comment(), "generatedEco", generatedEcoNo));
            if ("CLOSED".equals(rule.to()) && ECO.equals(item.getChangeType())) {
                recallSupersededCopies(item);
                integrationService.enqueueChangeClose(item.getId());
                refreshSnapshotsAfterCommit(item);
            }
            auditService.human("CHANGE_" + action, "CHANGE", item.getId(), item.getChangeNo(),
                    kv("from", from, "to", rule.to(), "comment", cmd.comment(), "generatedEco", generatedEcoNo));
            return buildDetail(item);
        }
    }

    // ==================================================================
    // UC-CHG-03 业务锁
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int lockAffected(Long changeId) {
        capabilityService.requireEffective(CAP);
        requireWrite();
        long userId = UserContext.get();
        try (var scope = auditService.scope()) {
            ChangeItem item = loadItem(changeId);
            requireRole(userId, ROLE_CCB);
            if (isOver(item.getStateCode())) {
                throw new BizException(ErrorCode.CHANGE_NOT_IMPLEMENTABLE,
                        "变更单已处于 " + item.getStateCode() + "，不能再上锁");
            }
            List<ChangeAffectedItem> rows = itemsOf(changeId);
            // AC-2：对象已被他人检出 → 拒绝锁定。
            // 锁住一个正被改的版本，那个人的改动会在检入时消失 ——
            // 而他会以为是自己没保存。宁可挡住并让他先去催检入。
            List<String> busy = new ArrayList<>();
            for (ChangeAffectedItem a : rows) {
                if (T_PART_REVISION.equals(a.getTargetType()) && partRevisionCheckedOut(a.getTargetId())) {
                    busy.add(targetCode(a) + "（正被他人检出）");
                }
            }
            if (!busy.isEmpty()) {
                throw new BizException(ErrorCode.CHANGE_LOCKED,
                        "以下对象已被他人检出，无法锁定：" + String.join("、", busy) + "。请先催其检入");
            }
            int n = affectedMapper.lockAll(changeId, userId, LocalDateTime.now());
            writeLog(changeId, null, "LOCK", item.getStateCode(), item.getStateCode(), null, null,
                    kv("count", n));
            auditService.human("CHANGE_LOCK", "CHANGE", item.getId(), item.getChangeNo(), kv("count", n));
            return n;
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int unlockAffected(Long changeId) {
        capabilityService.requireEffective(CAP);
        requireWrite();
        long userId = UserContext.get();
        try (var scope = auditService.scope()) {
            ChangeItem item = loadItem(changeId);
            requireRole(userId, ROLE_CCB);
            int n = affectedMapper.unlockAll(changeId);
            writeLog(changeId, null, "UNLOCK", item.getStateCode(), item.getStateCode(), null, null,
                    kv("count", n));
            auditService.human("CHANGE_UNLOCK", "CHANGE", item.getId(), item.getChangeNo(), kv("count", n));
            return n;
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AffectedItemVO markAffectedDone(Long changeId, Long itemId) {
        capabilityService.requireEffective(CAP);
        requireWrite();
        long userId = UserContext.get();
        try (var scope = auditService.scope()) {
            ChangeItem item = loadItem(changeId);
            ChangeAffectedItem a = affectedMapper.selectById(itemId);
            if (a == null || !Objects.equals(a.getChangeId(), item.getId())) {
                throw new BizException(ErrorCode.CHANGE_AFFECTED_NOT_FOUND, "影响项不存在：" + itemId);
            }
            // 只有"需要改内容"的项才谈得上改完：给 NO_CHANGE 标已完成是自相矛盾
            if (!strategyNeedsWork(strategyOf(a))) {
                throw new BizException(ErrorCode.PARAM_INVALID,
                        strategyOf(a) + " 策略不需要改内容，无需标记完成");
            }
            a.setExecState(EXEC_DONE);
            a.setExecBy(userId);
            affectedMapper.updateById(a);
            writeLog(changeId, a.getId(), "CONTENT_DONE", null, null, a.getTargetType(), a.getTargetId(),
                    kv("target", targetCode(a)));
            return toAffectedVO(a);
        }
    }

    @Override
    public List<ChangeLockVO> locksOf(String targetType, Long targetId) {
        capabilityService.requireEffective(CAP);
        requireRead();
        return lockGuard.locksOf(targetType, targetId);
    }

    // ==================================================================
    // 处置策略清单（策略配置页）
    // ==================================================================

    /**
     * 字典里的策略码与代码里的执行器并排给出，缺口一目了然。
     *
     * <p>★ 这两份清单本来就会不一致，而且<b>不一致时不报错</b>：字典加一行很容易，
     * 执行器没写的时候，要等执行到该项才抛"未注册的策略"。在那之前下拉框照常显示、
     * 评估照常提交，没人知道这一项会炸。所以缺口要在配置页上列出来，而不是等执行时才发现。
     *
     * <p>取字典用 {@code listAllByType} 而不是 {@code listByType}：
     * <b>已停用的策略也要列出来</b> —— 停用了的策略如果还有历史影响项在用，
     * 维护端看不见它就永远启用不回来，而那些影响项会一直执行失败。
     */
    @Override
    public List<StrategyView> strategies() {
        Map<String, com.aiplm.plm.core.domain.MdDict> dict = new java.util.LinkedHashMap<>();
        for (com.aiplm.plm.core.domain.MdDict d : mdDictService.listAllByType(DICT_STRATEGY)) {
            dict.put(d.getDictCode(), d);
        }
        List<StrategyView> out = new java.util.ArrayList<>();
        for (com.aiplm.plm.core.domain.MdDict d : dict.values()) {
            ImpactStrategy impl = strategies.get(d.getDictCode());
            out.add(new StrategyView(d.getDictCode(), d.getDictLabel(),
                    Boolean.TRUE.equals(d.getEnabled()), impl != null,
                    impl == null ? List.of() : impl.supports(),
                    impl == null ? null : impl.getClass().getSimpleName(),
                    d.getId(), d.getSortOrder()));
        }
        // 只注册了、字典里没写的一并列出：那种策略执行时永远选不到，
        // 但排障时"代码里有这个执行器"是很有用的线索 —— 多数情况是字典行被误删了。
        for (Map.Entry<String, ImpactStrategy> e : strategies.entrySet()) {
            if (dict.containsKey(e.getKey())) {
                continue;
            }
            out.add(new StrategyView(e.getKey(), "(字典里没有这一条)", false, true,
                    e.getValue().supports(), e.getValue().getClass().getSimpleName(), null, null));
        }
        return out;
    }

    // ==================================================================
    // UC-CHG-04 批量执行
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChangeExecResultVO execute(Long changeId) {
        capabilityService.requireEffective(CAP);
        requireWrite();
        long userId = UserContext.get();

        try (var scope = auditService.scope()) {
            ChangeItem item = loadItemForUpdate(changeId);
            // 只有 ECO 能执行：ECR 是"要不要改"，ECO 才是"改"。
            // 允许对 ECR 直接执行等于跳过"由谁批准改"这一步。
            if (!ECO.equals(item.getChangeType())) {
                throw new BizException(ErrorCode.CHANGE_NOT_IMPLEMENTABLE,
                        "只有变更单（ECO）能执行，" + item.getChangeNo() + " 是 " + item.getChangeType());
            }
            TransitionRule rule = ruleOf(ACT_IMPLEMENT);
            requireRole(userId, rule.role());
            if (!rule.from().contains(item.getStateCode())) {
                throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED,
                        "变更单当前为 " + item.getStateCode() + "，不能执行（允许的来源状态：" + rule.from() + "）");
            }

            // AC-1：还有"需要改内容"的项没改完 → 拒绝，并把是哪些项列出来。
            // ★ 只数需要改内容的策略（字典 createsRevision=true 且 createsNewPart≠true）：
            //   NO_CHANGE / OBSOLETE 这些本来就不用改内容，
            //   一并数进去的话，变更单会被一个"根本不需要改"的项永远卡住。
            List<ChangeAffectedItem> rows = itemsOf(changeId);
            List<String> unfinished = rows.stream()
                    .filter(a -> strategyNeedsWork(a.getImpactType()))
                    .filter(a -> !EXEC_DONE.equals(a.getExecState()))
                    .map(this::targetCode)
                    .toList();
            if (!unfinished.isEmpty()) {
                throw new BizException(ErrorCode.CHANGE_HAS_PENDING_ITEMS,
                        "以下影响项的内容还没改完，不能执行：" + String.join("、", unfinished)
                                + "。请逐个检出 → 修改 → 检入后再执行");
            }

            // 执行前先上锁：执行过程中对象必须独占，否则改到一半被人检出就白改了
            affectedMapper.lockAll(changeId, userId, LocalDateTime.now());

            // ★ 加锁之后必须<b>重新读一遍</b>影响项再逐项 updateById。
            //   用加锁前读出来的实体去 updateById，会把 locked 覆盖回 0 ——
            //   表现是"刚上的锁在执行的瞬间就自己没了"，
            //   于是验证阶段"退回后仍锁着"这条保证形同虚设。
            //   这类"读—改—写"覆盖别人的写，是加了新字段之后最容易冒出来的一种。
            rows = itemsOf(changeId);

            List<String> revised = new ArrayList<>();
            List<String> obsolete = new ArrayList<>();
            List<String> renumbered = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            Set<Long> revisedParts = new LinkedHashSet<>();
            int carried = 0;

            List<ChangeAffectedItem> todo = rows.stream()
                    .filter(a -> a.getExecAt() == null)
                    .toList();
            for (ChangeAffectedItem a : todo) {
                String code = strategyOf(a);
                ImpactStrategy strategy = strategies.get(code);
                if (strategy == null) {
                    // ★ 字典里有这条策略但没人实现 —— 必须炸，不能被当成"跳过"。
                    //   静默跳过的后果是用户以为执行了，验证时才发现什么都没动。
                    throw new BizException(ErrorCode.CHANGE_STRATEGY_NOT_REGISTERED,
                            "处置策略 " + code + " 没有对应的执行器（字典里有、代码里没有）");
                }
                if (!strategy.supports().contains(a.getTargetType())) {
                    throw new BizException(ErrorCode.CHANGE_STRATEGY_UNSUPPORTED,
                            "策略 " + code + " 不支持对象类型 " + a.getTargetType() + "（本轮文档版本不支持升版）");
                }

                String execFrom = a.getTargetRevision();
                ImpactOutcome out = strategy.execute(item, a);
                String label = out.applyTo(a, a.getTargetRevision());
                a.setExecAt(LocalDateTime.now());
                a.setExecBy(userId);
                affectedMapper.updateById(a);

                // AC-5：「谁在何时把谁从 A.3 升到 B.1」——from/to 必须是**版本标签**。
                //   此前这两列恒为 null，日志里只剩一句"策略=REVISE"，
                //   于是"这个件是被哪次执行升上去的"只能靠猜（docs/29 半成品清单 CHG 域）。
                writeLog(changeId, a.getId(), "EXECUTE", execFrom, out.newLabel(),
                        a.getTargetType(), a.getTargetId(),
                        kv("strategy", code, "label", label, "note", out.note(),
                                "newRevisionId", out.newRevisionId(), "newTargetId", out.newTargetId()));

                switch (code) {
                    case STRAT_REVISE -> {
                        revised.add(targetCode(a) + " " + label);
                        collectPartOf(a, revisedParts);
                        // 把 BOM 带到新版本：父件升版后没有 BOM，反查（依赖闭包）会整个断掉
                        // ★ 只有物料版本有 BOM：文档升版的 newRevisionId 是文档版本 id，
                        //   拿去 carryBom 会把它当成物料版本去找结构（查不到时无害，碰巧撞号时就错挂了 BOM）
                        if (out.newRevisionId() != null && T_PART_REVISION.equals(a.getTargetType())) {
                            carried += carryBom(a.getTargetId(), out.newRevisionId(), userId);
                        }
                    }
                    case STRAT_OBSOLETE -> obsolete.add(targetCode(a) + " " + label);
                    case STRAT_RENUMBER -> renumbered.add(out.note());
                    default -> {
                        if (STRAT_REDLINE.equals(code)) {
                            skipped.add(targetCode(a) + "（红线标记）");
                        } else {
                            skipped.add(targetCode(a) + "（确认不影响）");
                        }
                    }
                }
            }

            // AC-2：反查闭包，子件被改 ⇒ 父件一并升版。
            // ★ 父件单独成列返回：它是系统算出来的连带影响，不是用户评估过的项。
            //   混进 revised 里会让用户以为自己评估过这些父件 ——
            //   而"清单上写着"在追责时等于"人确认过"。
            List<String> parentRevised = new ArrayList<>();
            Set<Long> listedParts = partIdsOf(rows);
            // ★ 只向上传播一层（AC-2 要的正是"3 个父件也升版"），不递归到祖父件：
            //   更深层的祖先由 E7 的内容指纹标成"快照已过期"让用户自己处理，
            //   而不是替他把整棵树上上下下全升一遍 ——
            //   后者会让一次小改动连带升掉半棵树，没人能审得过来。
            for (Long partId : List.copyOf(revisedParts)) {
                for (UsedByVO u : closureMapper.reverseLookup(TenantContext.get(), partId, PARENT_REVISE_LIMIT)) {
                    Long ancestorId = u.getAncestorPartId();
                    if (ancestorId == null || revisedParts.contains(ancestorId) || listedParts.contains(ancestorId)) {
                        continue;
                    }
                    PartRevision prev = latestPartRevision(ancestorId);
                    if (prev == null) {
                        continue;
                    }
                    PartRevision next = partService.reviseForChange(ancestorId, item.getId(), item.getChangeNo());
                    revisedParts.add(ancestorId);
                    String pc = u.getAncestorPartNumber() == null
                            ? String.valueOf(ancestorId) : u.getAncestorPartNumber();
                    parentRevised.add(pc + " " + prev.getRevision() + " → " + next.getRevision());
                    carried += carryBom(prev.getId(), next.getId(), userId);
                    auditService.human("CHANGE_REVISE", "PART_REVISION", next.getId(), pc,
                            kv("from", prev.getRevision(), "to", next.getRevision(),
                                    "by", "父件连带升版", "changeNo", item.getChangeNo()));
                }
            }

            // 状态：APPROVED → IMPLEMENTING → VERIFYING
            String from = item.getStateCode();
            // UC-CHG-05 AC-5：快车道上的 ECO 在补签之前执行 —— 记下这个事实。
            // ★ 只置 1 不回 0：它记的是"这件事已经发生了"，补签之后也不能抹掉
            boolean beforeSign = Boolean.TRUE.equals(item.getEmergency())
                    && CS_PENDING.equals(item.getCountersignState());
            if (beforeSign) {
                item.setExecutedBeforeSign(Boolean.TRUE);
            }
            item.setStateCode(rule.to());
            item.setUpdatedBy(userId);
            itemMapper.updateById(item);
            writeLog(changeId, null, ACT_IMPLEMENT, from, rule.to(), null, null,
                    kv("revised", revised.size(), "obsolete", obsolete.size(),
                            "renumbered", renumbered.size(), "skipped", skipped.size(),
                            "parentRevised", parentRevised.size(), "bomCarried", carried,
                            "executedBeforeSign", beforeSign));
            auditService.human("CHANGE_" + ACT_IMPLEMENT, "CHANGE", item.getId(), item.getChangeNo(),
                    kv("from", from, "to", rule.to(), "revised", revised.size(),
                            "parentRevised", parentRevised.size(), "bomCarried", carried));

            TransitionRule vr = ruleOf(ACT_VERIFY);
            item.setStateCode(vr.to());
            item.setUpdatedBy(userId);
            itemMapper.updateById(item);
            writeLog(changeId, null, ACT_VERIFY, rule.to(), vr.to(), null, null, Map.of());

            // ★ 执行完成 = 该发通知了（UC-CHG-06 AC-1）。
            //   发事件而不是在这里直接建通知单：通知要展开收件人、逐条投递，
            //   单条失败不能影响其他人 —— 这些语义与"批量执行要么全成要么全不成"
            //   正好相反，放进本事务会把"某封邮件超时"变成"整张 ECO 回滚"。
            //   AFTER_COMMIT 保证：先落库，再通知；通知出问题也不会牵动执行结果。
            eventPublisher.publishEvent(new ChangeExecutedEvent(item.getId(), item.getChangeNo()));

            return new ChangeExecResultVO(item.getId(), item.getChangeNo(), item.getStateCode(),
                    List.copyOf(revised), List.copyOf(obsolete), List.copyOf(renumbered),
                    List.copyOf(skipped), List.copyOf(parentRevised));
        }
    }

    // ==================================================================
    // UC-CHG-05 验证与关闭
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChangeDetailVO verify(Long changeId, VerifyChangeCmd cmd) {
        capabilityService.requireEffective(CAP);
        requireWrite();
        long userId = UserContext.get();
        if (cmd == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "验证请求不能为空");
        }
        boolean pass = Boolean.TRUE.equals(cmd.pass());
        try (var scope = auditService.scope()) {
            ChangeItem item = loadItemForUpdate(changeId);
            String action = pass ? ACT_CLOSE : ACT_REWORK;
            TransitionRule rule = ruleOf(action);
            String from = item.getStateCode();
            if (!rule.from().contains(from)) {
                throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED,
                        "变更单当前为 " + from + "，不能执行 " + action);
            }
            requireRole(userId, rule.role());
            if (pass) {
                requireNoCountersignDebt(item);
            }
            if (rule.needComment() && !StringUtils.hasText(cmd.comment())) {
                throw new BizException(ErrorCode.CHANGE_COMMENT_REQUIRED,
                        "验证不通过必须填写退回原因 —— 不说清为什么退回，执行的人无从改起");
            }

            item.setStateCode(rule.to());
            item.setUpdatedBy(userId);
            if (pass) {
                item.setClosedAt(LocalDateTime.now());
            }
            itemMapper.updateById(item);

            // AC-1：验证通过 ⇒ 解锁全部对象。
            // ★ 解锁放在这里而不是执行完成时：执行完还要验证，
            //   验证没过还得接着改，这时候放开让人改等于把独占保证撕了。
            int unlocked = pass ? affectedMapper.unlockAll(changeId) : 0;
            writeLog(changeId, null, action, from, rule.to(), null, null,
                    kv("passed", pass, "comment", cmd.comment(), "unlocked", unlocked));
            if (pass && ECO.equals(item.getChangeType())) {
                recallSupersededCopies(item);
                integrationService.enqueueChangeClose(item.getId());
                refreshSnapshotsAfterCommit(item);
            }
            auditService.human("CHANGE_" + action, "CHANGE", item.getId(), item.getChangeNo(),
                    kv("from", from, "to", rule.to(), "comment", cmd.comment(), "unlocked", unlocked));
            return buildDetail(item);
        }
    }

    /**
     * ECO 关闭（验证通过）后：本单升版 / 失效 / 变号过的物料，凡是"跟随最新"用到它们的已发布结构（含祖先）
     * 在执行时指纹被清成 NULL、读取退回实时展开 —— 这里把它们的快照按现在的内容重算回来。
     *
     * <p>★ 放在<b>提交之后</b>做（afterCommit）：刷新是派生数据，失败也不该让已经验证通过的关闭回滚；
     * 每棵结构独立事务（见 {@link com.aiplm.plm.core.service.BomSnapshotService#refreshAfterChange}）。
     * 结果写进本单的执行日志（动作 SNAPSHOT_REFRESH）与系统审计，没有可刷的就不写，免得日志里全是空记录。
     */
    private void refreshSnapshotsAfterCommit(ChangeItem item) {
        List<ChangeAffectedItem> done = affectedMapper.selectList(Wrappers.<ChangeAffectedItem>lambdaQuery()
                .eq(ChangeAffectedItem::getChangeId, item.getId())
                .eq(ChangeAffectedItem::getTargetType, T_PART_REVISION)
                .eq(ChangeAffectedItem::getExecState, EXEC_DONE));
        Set<Long> revIds = new LinkedHashSet<>();
        for (ChangeAffectedItem a : done) {
            revIds.add(a.getTargetId());
            if (a.getNewTargetId() != null) {
                revIds.add(a.getNewTargetId());
            }
        }
        revIds.remove(null);
        if (revIds.isEmpty()) {
            return;
        }
        Set<Long> partIds = partRevisionMapper.selectBatchIds(revIds).stream().map(PartRevision::getPartId)
                .filter(Objects::nonNull).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        Long changeId = item.getId();
        String changeNo = item.getChangeNo();
        Runnable job = () -> {
            try {
                com.aiplm.plm.core.service.BomSnapshotService.RefreshResult r =
                        snapshotService.refreshAfterChange(partIds, SNAPSHOT_REFRESH_LIMIT);
                if (r.candidates() == 0) {
                    return;
                }
                Map<String, Object> detail = kv("candidates", r.candidates(), "refreshed", r.refreshed(),
                        "skippedCycle", r.skippedCycle(), "skippedOverLimit", r.skippedOverLimit(), "failed", r.failed(),
                        "structureIds", r.refreshedIds().stream().map(String::valueOf).toList());
                writeLog(changeId, null, ACT_SNAPSHOT_REFRESH, null, null, null, null, detail);
                auditService.record(new AuditService.AuditEntry(AuditService.ACTOR_SYSTEM, null, "BOM_SNAPSHOT_REFRESH",
                        AclTargets.CHANGE, changeId, changeNo, null, objectMapper.writeValueAsString(detail),
                        r.failed() == 0, r.failed() == 0 ? null : r.failed() + " 棵刷新失败（留在实时展开）",
                        null, null, null, null, null, null, null));
            } catch (Exception e) {
                SNAPSHOT_LOG.warn("ECO {} 关闭后刷新 BOM 快照出错（不影响关闭；受影响的 BOM 留在实时展开）：{}", changeNo, e.getMessage());
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            job.run();
                        }
                    });
        } else {
            job.run();
        }
    }

    @Override
    public ReplacementVO replacementOf(String targetType, Long targetId) {
        capabilityService.requireEffective(CAP);
        requireRead();
        ChangeAffectedItem a = affectedMapper.selectOne(Wrappers.<ChangeAffectedItem>lambdaQuery()
                .eq(ChangeAffectedItem::getTenantId, TenantContext.get())
                .eq(ChangeAffectedItem::getTargetType, targetType)
                .eq(ChangeAffectedItem::getTargetId, targetId)
                .eq(ChangeAffectedItem::getImpactType, STRAT_RENUMBER)
                .isNotNull(ChangeAffectedItem::getNewTargetId)
                .orderByDesc(ChangeAffectedItem::getId)
                .last("LIMIT 1"));
        if (a == null) {
            return null;
        }
        ChangeItem item = itemMapper.selectById(a.getChangeId());
        PartRevision nr = partRevisionMapper.selectById(a.getNewTargetId());
        Part np = nr == null ? null : partMapper.selectById(nr.getPartId());
        return new ReplacementVO(a.getTargetId(), oldPartNumber(a.getTargetId()), a.getNewTargetId(),
                np == null ? null : np.getPartNumber(),
                item == null ? null : item.getId(),
                item == null ? null : item.getChangeNo());
    }

    @Override
    public List<String> allowedActions(String stateCode) {
        capabilityService.requireEffective(CAP);
        requireRead();
        long userId = UserContext.get();
        if (!StringUtils.hasText(stateCode)) {
            return List.of();
        }
        return mdDictService.listByType(DICT_TRANSITION).stream()
                .map(this::parseRule)
                .filter(Objects::nonNull)
                .filter(r -> r.from().contains(stateCode))
                .filter(r -> r.role() == null || hasRole(userId, r.role()))
                .map(TransitionRule::action)
                .toList();
    }

    // ==================================================================
    // UC-CHG-05 AC-5 紧急快车道（先执行后补签）
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChangeDetailVO emergency(Long ecrId, EmergencyCmd cmd) {
        capabilityService.requireEffective(CAP);
        // ★ 关着就明确拒绝（不用 requireEffective 的通用文案）：
        //   默认关闭是设计，用户要知道"这是开关没开"而不是"系统坏了"
        if (!capabilityService.isEffective(CAP_EMERGENCY)) {
            throw new BizException(ErrorCode.EMERGENCY_DISABLED,
                    "紧急快车道未启用（能力开关 CHANGE_EMERGENCY 默认关闭）：需管理员在能力开关里显式打开");
        }
        requireWrite();
        if (cmd == null || !StringUtils.hasText(cmd.reason())) {
            throw new BizException(ErrorCode.EMERGENCY_REASON_REQUIRED,
                    "走紧急快车道必须填理由 —— 「紧急」不能是一个无需解释的状态");
        }
        long userId = UserContext.get();
        try (var scope = auditService.scope()) {
            ChangeItem ecr = loadItemForUpdate(ecrId);
            if (!ECR.equals(ecr.getChangeType())) {
                throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED,
                        "快车道只能从变更申请（ECR）进入：它省掉的是评审，ECO 已经批准过了");
            }
            if (!EVALUATING_STATES.contains(ecr.getStateCode())) {
                throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED,
                        ecr.getChangeNo() + " 当前为 " + ecr.getStateCode() + "，不在评估期，不能走快车道");
            }
            // 谁能批准走快车道 = 谁能批准 ECR（与审批链同源，改口径改字典不改代码）
            requireRole(userId, ruleOf("APPROVE").role());
            if (affectedMapper.countOf(ecr.getId()) == 0L) {
                throw new BizException(ErrorCode.CHANGE_NO_AFFECTED_ITEM,
                        "快车道同样需要影响项：省掉的是等评审，不是想清楚改什么");
            }
            if (!orderReqMapper.ecoIdsOf(ecr.getId()).isEmpty()) {
                throw new BizException(ErrorCode.CONFLICT, "该 ECR 已经生成过 ECO，不能再走快车道");
            }

            LocalDateTime now = LocalDateTime.now();
            String reason = cmd.reason().trim();
            String from = ecr.getStateCode();
            ecr.setEmergency(Boolean.TRUE);
            ecr.setEmergencyReason(reason);
            ecr.setEmergencyBy(userId);
            ecr.setEmergencyAt(now);
            ecr.setStateCode("APPROVED");
            ecr.setApprovedAt(now);
            ecr.setApprovedBy(userId);
            ecr.setUpdatedBy(userId);
            itemMapper.updateById(ecr);

            ChangeItem eco = generateEco(ecr, userId);
            eco.setEmergency(Boolean.TRUE);
            eco.setEmergencyReason(reason);
            eco.setEmergencyBy(userId);
            eco.setEmergencyAt(now);
            // ★ 欠账从"绕过评审"那一刻就开始记，而不是等执行：
            //   哪怕最后没执行，"有人绕过了评审"这件事也要有人复核
            eco.setCountersignState(CS_PENDING);
            itemMapper.updateById(eco);

            writeLog(ecr.getId(), null, "EMERGENCY", from, "APPROVED", null, null,
                    kv("reason", reason, "generatedEco", eco.getChangeNo()));
            writeLog(eco.getId(), null, "EMERGENCY", null, eco.getStateCode(), null, null,
                    kv("reason", reason, "fromEcr", ecr.getChangeNo(), "countersign", CS_PENDING));
            auditService.human("CHANGE_EMERGENCY", "CHANGE", ecr.getId(), ecr.getChangeNo(),
                    kv("from", from, "to", "APPROVED", "reason", reason, "generatedEco", eco.getChangeNo()));
            return buildDetail(ecr);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChangeDetailVO countersign(Long ecoId, CountersignCmd cmd) {
        capabilityService.requireEffective(CAP);
        requireWrite();
        // ★ 补签不看 CHANGE_EMERGENCY 开关：开关关了之后，已经欠下的账照样要能补上
        if (cmd == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "补签请求不能为空");
        }
        long userId = UserContext.get();
        try (var scope = auditService.scope()) {
            ChangeItem item = loadItemForUpdate(ecoId);
            if (!CS_PENDING.equals(item.getCountersignState())) {
                throw new BizException(ErrorCode.COUNTERSIGN_NOT_PENDING,
                        item.getChangeNo() + " 没有待补签的记录（当前 " + item.getCountersignState() + "）");
            }
            TransitionRule rule = specialRuleOf("COUNTERSIGN");
            if (!rule.from().contains(item.getStateCode())) {
                throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED,
                        "变更单当前为 " + item.getStateCode() + "，不能补签（允许的状态：" + rule.from() + "）");
            }
            if (rule.role() != null && !hasRole(userId, rule.role())) {
                throw new BizException(ErrorCode.COUNTERSIGN_ROLE_REQUIRED,
                        "补签需要 " + rule.role() + " 角色；当前用户不具备");
            }
            if (Objects.equals(userId, item.getEmergencyBy())) {
                // ★ 自己给自己补签 = 没人复核过。管理员也一样：这条不是权限，是"四眼原则"
                throw new BizException(ErrorCode.COUNTERSIGN_ROLE_REQUIRED,
                        "补签人不能是批准走快车道的人 —— 自己给自己补签，等于没人复核过");
            }
            if (rule.needComment() && !StringUtils.hasText(cmd.comment())) {
                throw new BizException(ErrorCode.CHANGE_COMMENT_REQUIRED,
                        "补签必须填写意见 —— 没理由的补签在台账上无法解释");
            }
            boolean pass = !Boolean.FALSE.equals(cmd.pass());
            String result = pass ? CS_DONE : CS_REJECTED;
            item.setCountersignState(result);
            item.setCountersignedBy(userId);
            item.setCountersignedAt(LocalDateTime.now());
            item.setCountersignComment(cmd.comment());
            item.setUpdatedBy(userId);
            itemMapper.updateById(item);

            // 状态不变：from == to，是"不迁移状态的动作"。
            // ★ 否决（REJECTED）也不阻塞关单：执行已经发生、撤销不了，否决记下的是"复核认为不该这么走"
            writeLog(item.getId(), null, "COUNTERSIGN", item.getStateCode(), item.getStateCode(), null, null,
                    kv("result", result, "comment", cmd.comment(),
                            "executedBeforeSign", Boolean.TRUE.equals(item.getExecutedBeforeSign())));
            auditService.human("CHANGE_COUNTERSIGN", "CHANGE", item.getId(), item.getChangeNo(),
                    kv("result", result, "comment", cmd.comment()));
            return buildDetail(item);
        }
    }

    @Override
    public List<ChangeVO> pendingCountersign() {
        capabilityService.requireEffective(CAP);
        requireRead();
        List<ChangeItem> rows = itemMapper.pendingCountersign(TenantContext.get());
        Map<Long, int[]> stats = affectedStats(rows.stream().map(ChangeItem::getId).toList());
        return rows.stream().map(i -> {
            int[] st = stats.getOrDefault(i.getId(), new int[]{0, 0});
            return toVO(i, names(i.getAuthorId(), i.getAssigneeId()), st[0], st[1]);
        }).toList();
    }

    // ==================================================================
    // UC-CHG-04 AC-5 执行日志
    // ==================================================================

    @Override
    public List<ChangeLogVO> logs(Long changeId) {
        capabilityService.requireEffective(CAP);
        requireRead();
        ChangeItem item = loadItem(changeId);
        List<ChangeActionLog> rows = logMapper.timeline(item.getId());
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, String> ops = displayNames(rows.stream().map(ChangeActionLog::getOperatorId).toList());
        return rows.stream().map(r -> toLogVO(r, item.getChangeNo(), item.getName(), ops)).toList();
    }

    /**
     * 跨单检索。
     *
     * <p>★ 关键字先落到 change_item 上取 id 集合，再回日志表过滤：
     * 这样"按单号检索"不会退化成把全库日志捞出来再在内存里 find ——
     * 变更日志是全库增长最快的表之一，内存过滤在上线半年后就是一次 OOM。
     *
     * <p>★ 关键字命中 0 张单时<b>直接返回空页</b>，不要拼 {@code IN ()} ——
     * 空集合进 IN 在部分 MySQL 版本上是语法错，在另一些版本上是全表扫，两种都不是我们想要的。
     */
    @Override
    public PageResult<ChangeLogVO> pageLogs(long current, long size, String keyword, String action,
                                            Long operatorId, String from, String to) {
        capabilityService.requireEffective(CAP);
        requireRead();
        long tenantId = TenantContext.get();
        long pageNo = Math.max(current, 1);
        long pageSize = Math.min(Math.max(size, 1), 200);

        List<Long> scoped = null;
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            scoped = itemMapper.selectList(Wrappers.<ChangeItem>lambdaQuery()
                            .eq(ChangeItem::getTenantId, tenantId)
                            .eq(ChangeItem::getDeletedAt, 0L)
                            .and(w -> w.like(ChangeItem::getChangeNo, kw).or().like(ChangeItem::getName, kw)))
                    .stream().map(ChangeItem::getId).toList();
            if (scoped.isEmpty()) {
                return PageResult.empty(pageNo, pageSize);
            }
        }

        LocalDateTime fromAt = parseDayStart(from);
        LocalDateTime toAt = parseDayEnd(to);
        // 先只取 id + 排序键做分页，再按当前页的 id 回表 —— 否则 count 与数据两遍都要扫大表
        com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<ChangeActionLog> q =
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<>();
        q.select("id").eq("tenant_id", tenantId);
        if (StringUtils.hasText(action)) {
            q.eq("action", action.trim());
        }
        if (operatorId != null) {
            q.eq("operator_id", operatorId);
        }
        if (scoped != null) {
            q.in("change_id", scoped);
        }
        if (fromAt != null) {
            q.ge("operated_at", fromAt);
        }
        if (toAt != null) {
            q.le("operated_at", toAt);
        }
        long total = logMapper.selectCount(q);
        if (total == 0) {
            return PageResult.empty(pageNo, pageSize);
        }
        q.orderByDesc("operated_at").orderByDesc("id");
        q.last("LIMIT " + pageSize + " OFFSET " + (pageNo - 1) * pageSize);
        List<Long> ids = logMapper.selectList(q).stream().map(ChangeActionLog::getId).toList();
        if (ids.isEmpty()) {
            return new PageResult<>(total, pagesOf(total, pageSize), pageNo, pageSize, List.of());
        }
        List<ChangeActionLog> rows = logMapper.selectBatchIds(ids);
        // selectBatchIds 不保证顺序，而这是"按时间"的列表 —— 顺序错了比不分页更难看
        Map<Long, Integer> order = new java.util.HashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            order.put(ids.get(i), i);
        }
        rows.sort(java.util.Comparator.comparingInt(r -> order.getOrDefault(r.getId(), Integer.MAX_VALUE)));

        Map<Long, String> ops = displayNames(rows.stream().map(ChangeActionLog::getOperatorId).toList());
        Map<Long, ChangeItem> heads = new java.util.HashMap<>();
        itemMapper.selectBatchIds(rows.stream().map(ChangeActionLog::getChangeId).distinct().toList())
                .forEach(i -> heads.put(i.getId(), i));
        List<ChangeLogVO> out = new ArrayList<>(rows.size());
        for (ChangeActionLog r : rows) {
            ChangeItem h = heads.get(r.getChangeId());
            out.add(toLogVO(r, h == null ? null : h.getChangeNo(), h == null ? null : h.getName(), ops));
        }
        return new PageResult<>(total, pagesOf(total, pageSize), pageNo, pageSize, out);
    }

    private static long pagesOf(long total, long size) {
        return size <= 0 ? 0 : (total + size - 1) / size;
    }

    /** Converts one action log row. */
    private ChangeLogVO toLogVO(ChangeActionLog r, String changeNo, String changeTitle, Map<Long, String> ops) {
        Long op = r.getOperatorId();
        return new ChangeLogVO(
                String.valueOf(r.getId()),
                String.valueOf(r.getChangeId()),
                changeNo,
                changeTitle,
                r.getAffectedItemId() == null ? null : String.valueOf(r.getAffectedItemId()),
                r.getAction(),
                r.getFromState(),
                r.getToState(),
                r.getTargetType(),
                r.getTargetId() == null ? null : String.valueOf(r.getTargetId()),
                r.getDetailJson(),
                op == null ? null : String.valueOf(op),
                // ★ 操作人已离职 / 被硬删时宁可显示 id，也不要显示空白：
                //   一条「blank 把状态从 DRAFT 推到 APPROVED」的日志比没有日志更让人不安
                op == null ? null : ops.getOrDefault(op, "用户#" + op),
                r.getOperatedAt());
    }

    /** 只认 {@code yyyy-MM-dd}；也容忍前端漏传时间部分（{@code 2026-10-22T00:00}） */
    private static LocalDateTime parseDayStart(String v) {
        if (!StringUtils.hasText(v)) {
            return null;
        }
        return parseLoose(v.trim(), false);
    }

    /** 「截止到某天」按<b>当天结束</b>算：选了 10-22 却查不到 10-22 当天的记录，是最容易被当成 bug 的行为 */
    private static LocalDateTime parseDayEnd(String v) {
        if (!StringUtils.hasText(v)) {
            return null;
        }
        LocalDateTime t = parseLoose(v.trim(), true);
        return t == null ? null : (t.toLocalTime().equals(java.time.LocalTime.MIDNIGHT)
                ? t.plusDays(1).minusNanos(1_000_000) : t);
    }

    private static LocalDateTime parseLoose(String v, boolean endOfDay) {
        try {
            if (v.length() <= 10) {
                java.time.LocalDate d = java.time.LocalDate.parse(v);
                return endOfDay ? d.atTime(23, 59, 59, 999_000_000) : d.atStartOfDay();
            }
            return LocalDateTime.parse(v.length() == 16 ? v + ":00" : v);
        } catch (Exception e) {
            // 日期格式错不报错、直接忽略条件会让"筛了但没筛"看不出来；这里明确拒绝
            throw new BizException(ErrorCode.PARAM_INVALID, "日期格式应为 yyyy-MM-dd：" + v);
        }
    }

    /**
     * ECO 关闭 → 被取代（升版 / 失效）的文档旧版已发出的受控副本标「待回收」，并给收件人发站内回收通知（UC-DOC-05 AC-4）。
     *
     * <p>★ 只在<b>关闭</b>时做，不在执行时做：执行完还要验证，验证不通过退回重做时旧版仍是现行版，
     *    那时就叫人交回图纸是错的。
     * <p>★ 通知是尽力而为：通知单能力关着 / 没有可签收的人时，回收标记照样落库，
     *    失败原因写进执行日志 —— 不能因为发不出通知，就让"该回收"这件事没有记录。
     */
    private void recallSupersededCopies(ChangeItem item) {
        List<SaveNoticeCmd.Recipient> recipients = new ArrayList<>();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        List<String> lines = new ArrayList<>();
        int marked = 0;
        for (ChangeAffectedItem a : itemsOf(item.getId())) {
            if (!T_DOC_REVISION.equals(a.getTargetType()) || a.getExecAt() == null) {
                continue;
            }
            boolean superseded = (STRAT_REVISE.equals(a.getImpactType()) && a.getNewRevisionId() != null)
                    || STRAT_OBSOLETE.equals(a.getImpactType());
            if (!superseded) {
                continue;
            }
            String label = a.getOldLabel() != null && a.getNewLabel() != null
                    ? a.getOldLabel() + " → " + a.getNewLabel() : a.getImpactType();
            String reason = item.getChangeNo() + " 已关闭：" + targetCode(a) + " " + label + "，旧版受控副本请交回";
            List<com.aiplm.plm.core.dto.DistTargetVO> copies =
                    distributionService.markSupersededForRecall(a.getTargetId(), reason);
            if (copies.isEmpty()) {
                continue;
            }
            marked += copies.size();
            lines.add(targetCode(a) + " " + label + "：待回收副本 "
                    + copies.stream().map(com.aiplm.plm.core.dto.DistTargetVO::copyNo).toList());
            for (com.aiplm.plm.core.dto.DistTargetVO c : copies) {
                String key = c.granteeType() + ":" + (c.granteeId() != null ? c.granteeId() : c.granteeName());
                if (!seen.add(key)) {
                    continue;
                }
                if ("USER".equals(c.granteeType()) || "ROLE".equals(c.granteeType())) {
                    recipients.add(new SaveNoticeCmd.Recipient(c.granteeType(), c.granteeId(), null));
                } else if ("EXTERNAL".equals(c.granteeType())) {
                    recipients.add(new SaveNoticeCmd.Recipient("EXTERNAL", null, c.granteeName()));
                }
            }
        }
        if (marked == 0) {
            return;
        }
        String noticeNo = null;
        String failure = null;
        // ★ 先判"发得出去吗"，不靠 try/catch：通知服务的方法自带事务，在里面抛业务异常会把**外层**
        //   关单事务标成 rollback-only —— catch 住了也没用，提交时整个关单会一起失败。
        if (recipients.isEmpty()) {
            failure = "待回收副本的收件人都是组织 / 部门，站内无法逐人签收，请线下通知";
        } else if (!capabilityService.isEffective("CHG_NOTICE")) {
            failure = "通知单能力（CHG_NOTICE）未启用，回收通知未发出，请线下通知";
        } else if (!aclService.can(UserContext.get(), AclTargets.CHANGE, 0L, PermBits.CREATE)) {
            failure = "关单人没有建通知单的权限，回收通知未发出，请文档管理员线下通知";
        } else {
            {
                com.aiplm.plm.core.dto.ChangeNoticeVO n = noticeService.create(new SaveNoticeCmd(
                        String.valueOf(item.getId()), "RECALL",
                        "回收通知：" + item.getChangeNo() + " 取代的旧版受控图纸",
                        String.join("\n", lines) + "\n请将上述旧版受控副本交回文档管理员。",
                        "{\"recall\": true, \"changeNo\": \"" + item.getChangeNo() + "\"}",
                        null, recipients, "SYSTEM", null));
                noticeService.issue(Long.valueOf(n.id()));
                noticeNo = n.noticeNo();
            }
        }
        writeLog(item.getId(), null, "RECALL_MARK", item.getStateCode(), item.getStateCode(), null, null,
                kv("copies", marked, "notice", noticeNo, "noticeFailure", failure));
    }

    /** 关单前的补签闸门（AC-5：补签未完成时 ECO 保持 VERIFYING 不可关闭） */
    private void requireNoCountersignDebt(ChangeItem item) {
        if (CS_PENDING.equals(item.getCountersignState())) {
            throw new BizException(ErrorCode.EMERGENCY_COUNTERSIGN_PENDING,
                    item.getChangeNo() + " 是紧急变更，补签尚未完成，不能关闭 —— 请由另一位 CCB 补签后再关");
        }
    }

    /** CHANGE_SPECIAL_ACTION 的规则：形状与审批链相同，但没有 to（不迁移状态） */
    private TransitionRule specialRuleOf(String action) {
        MdDict d = mdDictService.listByType(DICT_SPECIAL).stream()
                .filter(x -> action.equalsIgnoreCase(x.getDictCode()))
                .findFirst()
                .orElseThrow(() -> new BizException(ErrorCode.COUNTERSIGN_ACTION_NOT_CONFIGURED,
                        "动作 " + action + " 未登记（md_dict CHANGE_SPECIAL_ACTION）"));
        try {
            JsonNode n = objectMapper.readTree(d.getExtJson());
            List<String> from = new ArrayList<>();
            n.path("from").forEach(x -> from.add(x.asText()));
            JsonNode r = n.path("requiredRole");
            String role = r.isMissingNode() || r.isNull() ? null : r.asText();
            return new TransitionRule(d.getDictCode(), from, null, role, n.path("needComment").asBoolean(false));
        } catch (Exception e) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "特殊动作 " + d.getDictCode() + " 的 ext_json 不是合法 JSON：" + e.getMessage());
        }
    }

    /** Emergency data of a change, or null for a normal one. */
    private EmergencyVO emergencyOf(ChangeItem i) {
        if (!Boolean.TRUE.equals(i.getEmergency())) {
            return null;
        }
        List<Long> ids = new ArrayList<>();
        if (i.getEmergencyBy() != null) {
            ids.add(i.getEmergencyBy());
        }
        if (i.getCountersignedBy() != null) {
            ids.add(i.getCountersignedBy());
        }
        // ★ displayNames 可能返回 Map.of()：对它 get(null) 会 NPE，未补签时 countersignedBy 恰恰是 null
        Map<Long, String> n = displayNames(ids);
        String byName = i.getEmergencyBy() == null ? null : n.get(i.getEmergencyBy());
        String csName = i.getCountersignedBy() == null ? null : n.get(i.getCountersignedBy());
        return new EmergencyVO(i.getEmergencyReason(), i.getEmergencyBy(), byName,
                i.getEmergencyAt(), Boolean.TRUE.equals(i.getExecutedBeforeSign()),
                i.getCountersignState() == null ? CS_NONE : i.getCountersignState(),
                i.getCountersignedBy(), csName,
                i.getCountersignedAt(), i.getCountersignComment());
    }

    // ==================================================================
    // 内部：状态机
    // ==================================================================

    /** 一条审批链规则。来自 md_dict(CHANGE_TRANSITION) 的 ext_json */
    private record TransitionRule(String action, List<String> from, String to, String role, boolean needComment) {
    }

    private TransitionRule ruleOf(String action) {
        TransitionRule rule = mdDictService.listByType(DICT_TRANSITION).stream()
                .map(this::parseRule)
                .filter(Objects::nonNull)
                .filter(r -> r.action().equalsIgnoreCase(action))
                .findFirst()
                .orElse(null);
        if (rule == null) {
            throw new BizException(ErrorCode.CHANGE_TRANSITION_NOT_CONFIGURED,
                    "动作 " + action + " 未在审批链中登记（md_dict CHANGE_TRANSITION）");
        }
        return rule;
    }

    /**
     * 解析一条字典行成规则。
     *
     * <p>解析失败<b>不吞</b>：返回 null 会让该动作"不存在"，
     * 于是一条配错的规则表现为"这个按钮点了没反应"，而不是"这条规则配错了"。
     * 这里选择抛错 —— 配置错误必须在被点的那一刻炸出来。
     */
    private TransitionRule parseRule(MdDict d) {
        if (d.getExtJson() == null || d.getExtJson().isBlank()) {
            return null;
        }
        try {
            JsonNode n = objectMapper.readTree(d.getExtJson());
            List<String> from = new ArrayList<>();
            JsonNode f = n.get("from");
            if (f != null && f.isArray()) {
                for (JsonNode x : f) {
                    from.add(x.asText());
                }
            }
            String to = n.path("to").asText(null);
            if (to == null) {
                return null;
            }
            String role = n.path("requiredRole").isNull() ? null : n.path("requiredRole").asText();
            return new TransitionRule(d.getDictCode(), from, to, role, n.path("needComment").asBoolean(false));
        } catch (Exception e) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "审批链规则 " + d.getDictCode() + " 的 ext_json 不是合法 JSON：" + e.getMessage());
        }
    }

    /** ECR 批准后生成 ECO —— 三段式的接缝（UC-CHG-02 AC-2） */
    private ChangeItem generateEco(ChangeItem ecr, long userId) {
        ChangeItem eco = new ChangeItem();
        eco.setTenantId(ecr.getTenantId());
        eco.setChangeNo(numberGenerator.generate("ECO_NUMBER"));
        eco.setChangeType(ECO);
        eco.setName("由 " + ecr.getChangeNo() + " 生成：" + ecr.getName());
        eco.setDescription(ecr.getDescription());
        eco.setCategory(ecr.getCategory());
        eco.setPriority(ecr.getPriority());
        eco.setStateCode("DRAFT");
        eco.setAuthorId(userId);
        eco.setOwnerOrgId(ecr.getOwnerOrgId());
        eco.setContainerId(ecr.getContainerId());
        eco.setMilestoneCode(ecr.getMilestoneCode());
        eco.setTargetDate(ecr.getTargetDate());
        eco.setCreatedBy(userId);
        eco.setUpdatedBy(userId);
        eco.setDeletedAt(0L);
        // ★ ECO 出生即 APPROVED，不再单独审批一次。
        //   ECR 的 CCB 批准<b>就是</b>它的执行授权 —— 再让 CCB 批一遍同一个内容，
        //   只会让审批变成走过场（而走过场的审批比没有审批更危险：它提供了"已审批"的假象）。
        //   谁批准了 ECR 就记在 ECO 的 approved_by 上，"这个 ECO 凭什么能执行"始终可追溯。
        eco.setStateCode("APPROVED");
        eco.setApprovedBy(userId);
        eco.setApprovedAt(LocalDateTime.now());
        itemMapper.insert(eco);

        ChangeOrderRequest link = new ChangeOrderRequest();
        link.setTenantId(ecr.getTenantId());
        link.setEcoId(eco.getId());
        link.setEcrId(ecr.getId());
        orderReqMapper.insert(link);

        // 影响项**复制**而不是共用：ECR 那份是"评估结论"（批准后冻结，是证据），
        // ECO 这份是"执行清单"（要逐项回填 exec_state / new_revision_id）。
        // 共用一份的话，执行过程会把评估结论就地改写 ——
        // 于是"批准时评估了哪些项"这个问题在执行之后就答不出来了。
        List<ChangeAffectedItem> src = affectedMapper.selectList(Wrappers.<ChangeAffectedItem>lambdaQuery()
                .eq(ChangeAffectedItem::getChangeId, ecr.getId())
                .orderByAsc(ChangeAffectedItem::getSortOrder)
                .orderByAsc(ChangeAffectedItem::getId));
        for (ChangeAffectedItem s : src) {
            ChangeAffectedItem a = new ChangeAffectedItem();
            a.setTenantId(eco.getTenantId());
            a.setChangeId(eco.getId());
            a.setTargetType(s.getTargetType());
            a.setTargetId(s.getTargetId());
            a.setTargetRevision(s.getTargetRevision());
            a.setImpactType(s.getImpactType());
            a.setSource(s.getSource());
            a.setImpactReason(s.getImpactReason());
            // 执行相关的列一律重置：新清单还没执行过
            a.setExecState(EXEC_PENDING);
            a.setLocked(Boolean.FALSE);
            a.setSortOrder(s.getSortOrder());
            affectedMapper.insert(a);
        }

        writeLog(eco.getId(), null, "CREATE", null, "APPROVED", null, null,
                kv("fromEcr", ecr.getChangeNo(), "affected", src.size()));
        return eco;
    }

    // ==================================================================
    // 内部：装配与查询
    // ==================================================================

    /** Builds the detail view with affected items, links, logs and warnings. */
    private ChangeDetailVO buildDetail(ChangeItem item) {
        List<ChangeAffectedItem> affected = affectedMapper.selectList(Wrappers.<ChangeAffectedItem>lambdaQuery()
                .eq(ChangeAffectedItem::getChangeId, item.getId())
                .orderByAsc(ChangeAffectedItem::getSortOrder)
                .orderByAsc(ChangeAffectedItem::getId));
        List<AffectedItemVO> affectedVOs = toAffectedVOs(affected);
        List<String> warnings = new ArrayList<>();
        for (AffectedItemVO v : affectedVOs) {
            if (Boolean.FALSE.equals(v.released())) {
                warnings.add("影响项 " + v.targetCode() + " 尚未发布 —— 改一个从未发布过的对象通常说明流程倒置（AC-4）");
            }
        }

        List<ChangeIssueVO> issues = new ArrayList<>();
        List<String> sourceEcrNos = new ArrayList<>();
        String generatedEcoNo = null;
        Long generatedEcoId = null;
        if (ECR.equals(item.getChangeType())) {
            List<Long> issueIds = reqIssueMapper.issueIdsOf(item.getId());
            if (!issueIds.isEmpty()) {
                List<ChangeIssue> is = issueMapper.selectList(Wrappers.<ChangeIssue>lambdaQuery()
                        .in(ChangeIssue::getId, issueIds).eq(ChangeIssue::getDeletedAt, 0L));
                Map<Long, String> names = displayNames(is.stream().map(ChangeIssue::getCreatedBy).filter(Objects::nonNull).toList());
                Map<Long, List<String>> ecrNos = ecrNosOfIssues(issueIds);
                for (ChangeIssue i : is) {
                    issues.add(new ChangeIssueVO(i.getId(), i.getIssueNo(), i.getTitle(), i.getDescription(),
                            i.getSourceType(), i.getSourceRef(), i.getInitiator(), i.getSeverity(), i.getStateCode(),
                            i.getCreatedBy(), names.get(i.getCreatedBy()), ecrNos.getOrDefault(i.getId(), List.of()),
                            i.getCreatedAt()));
                }
            }
            List<Long> ecoIds = orderReqMapper.ecoIdsOf(item.getId());
            if (!ecoIds.isEmpty()) {
                ChangeItem eco = itemMapper.selectById(ecoIds.get(0));
                generatedEcoNo = eco == null ? null : eco.getChangeNo();
                // id 一并给出：只有编号的话，用户批准后还得回列表里按编号人肉找执行单，
                // 而"找不到刚生成的单子"会让人以为批准失败了。
                generatedEcoId = eco == null ? null : eco.getId();
            }
        } else {
            for (Long ecrId : orderReqMapper.ecrIdsOf(item.getId())) {
                ChangeItem ecr = itemMapper.selectById(ecrId);
                if (ecr != null) {
                    sourceEcrNos.add(ecr.getChangeNo());
                }
            }
        }

        List<ChangeActionLog> logs = logMapper.timeline(item.getId());
        Map<Long, String> opNames = displayNames(logs.stream().map(ChangeActionLog::getOperatorId).filter(Objects::nonNull).toList());
        List<ChangeActionLogVO> timeline = logs.stream().map(l -> new ChangeActionLogVO(l.getId(), l.getAction(),
                l.getFromState(), l.getToState(), l.getTargetType(), l.getTargetId(), l.getDetailJson(),
                l.getOperatorId(), opNames.get(l.getOperatorId()), l.getOperatedAt())).toList();

        ChangeVO header = toVO(item, names(item.getAuthorId(), item.getAssigneeId()),
                affected.size(), (int) affected.stream().filter(a -> EXEC_PENDING.equals(a.getExecState())).count());
        if (CS_PENDING.equals(item.getCountersignState())) {
            warnings.add("★ 紧急变更待补签：已走快车道，补签完成前不能关闭");
        }
        return new ChangeDetailVO(header, issues, sourceEcrNos, generatedEcoNo, generatedEcoId,
                affectedVOs, timeline, warnings, emergencyOf(item));
    }

    private ChangeVO toVO(ChangeItem i, NamePair names, int affectedCount, int pendingCount) {
        return new ChangeVO(i.getId(), i.getChangeNo(), i.getChangeType(), i.getName(), i.getDescription(),
                i.getPriority(), i.getCategory(), i.getStateCode(), i.getAuthorId(), names.author(),
                i.getAssigneeId(), names.assignee(), i.getMilestoneCode(), i.getTargetDate(),
                i.getSubmittedAt(), i.getApprovedAt(), i.getClosedAt(), affectedCount, pendingCount, i.getCreatedAt(), i.getAiDraftId() != null);
    }

    private record NamePair(String author, String assignee) {
    }

    private NamePair names(Long authorId, Long assigneeId) {
        // Stream.of 而不是 List.of：后者不接受 null 元素，而发起人/受理人都可能为空
        Map<Long, String> m = displayNames(Stream.of(authorId, assigneeId).filter(Objects::nonNull).toList());
        return new NamePair(m.get(authorId), m.get(assigneeId));
    }

    /** Converts affected items with batch lookups for each target type. */
    private List<AffectedItemVO> toAffectedVOs(List<ChangeAffectedItem> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> prIds = rows.stream().filter(r -> T_PART_REVISION.equals(r.getTargetType()))
                .map(ChangeAffectedItem::getTargetId).toList();
        List<Long> drIds = rows.stream().filter(r -> T_DOC_REVISION.equals(r.getTargetType()))
                .map(ChangeAffectedItem::getTargetId).toList();
        Map<Long, TargetInfo> prInfo = partRevisionInfo(prIds);
        Map<Long, TargetInfo> drInfo = docRevisionInfo(drIds);

        List<AffectedItemVO> out = new ArrayList<>();
        for (ChangeAffectedItem a : rows) {
            TargetInfo info = T_DOC_REVISION.equals(a.getTargetType()) ? drInfo.get(a.getTargetId()) : prInfo.get(a.getTargetId());
            String warning = (info != null && Boolean.FALSE.equals(info.released()))
                    ? "该对象尚未发布" : null;
            out.add(toAffectedVO(a, info, warning));
        }
        return out;
    }

    private AffectedItemVO toAffectedVO(ChangeAffectedItem a) {
        TargetInfo info = T_DOC_REVISION.equals(a.getTargetType())
                ? docRevisionInfo(List.of(a.getTargetId())).get(a.getTargetId())
                : partRevisionInfo(List.of(a.getTargetId())).get(a.getTargetId());
        String warning = (info != null && Boolean.FALSE.equals(info.released())) ? "该对象尚未发布" : null;
        return toAffectedVO(a, info, warning);
    }

    private AffectedItemVO toAffectedVO(ChangeAffectedItem a, TargetInfo info, String warning) {
        return new AffectedItemVO(a.getId(), a.getTargetType(), a.getTargetId(),
                info == null ? null : info.code(), info == null ? null : info.name(),
                a.getTargetRevision(), a.getImpactType(), a.getSource(), a.getImpactReason(),
                a.getExecState(), info == null ? null : info.released(), warning,
                a.getLocked(), a.getOldLabel(), a.getNewLabel(), newNumberOf(a));
    }

    /**
     * 把旧版本的 BOM 结构（含全部行）带到新版本。
     *
     * <p>★ 不做这一步，"零件升了 BOM 还是 A"就不是比喻而是字面事实：
     * {@code bom_structure} 挂在 {@code parent_part_revision_id} 上，
     * 父件升到 B 版而 B 版没有 BOM 结构 —— 于是 BOM 反查（依赖闭包，闭包按结构建）
     * 会在下一个变更里<b>整个查不到</b>，而没人知道为什么。
     * PRD 主流程第 3 步"同步更新相关 BOM 行"要的就是这件事。
     *
     * <p>复制过来的是<b>草稿</b>（INWORK、published_at 清空）：
     * 新版本还没发布过，把它标成已发布等于替用户签了字。
     * 闭包也不在这里重建 —— 闭包"发布时才全量重建"是 E7 的设计，照做即可。
     *
     * <p>{@code resolved_revision_id} 一律清空：复制过来的行指向的是旧解析结果，
     * 留着会让"跟随最新"的行继续解析到旧版本 —— 那正是这次变更要修掉的事。
     */
    private int carryBom(Long fromRevisionId, Long toRevisionId, long userId) {
        if (fromRevisionId == null || toRevisionId == null) {
            return 0;
        }
        List<BomStructure> structs = structureMapper.selectList(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getParentPartRevisionId, fromRevisionId)
                .eq(BomStructure::getDeletedAt, 0L));
        int n = 0;
        for (BomStructure s : structs) {
            BomStructure ns = new BomStructure();
            ns.setTenantId(s.getTenantId());
            ns.setParentPartRevisionId(toRevisionId);
            ns.setViewCode(s.getViewCode());
            ns.setStateCode("INWORK");
            ns.setSource("CHANGE_COPY");
            ns.setSourceRef("由 " + s.getId() + " 随变更复制");
            ns.setNodeCount(0);
            ns.setMaxDepth(0);
            ns.setDeletedAt(0L);
            ns.setCreatedBy(userId);
            ns.setUpdatedBy(userId);
            structureMapper.insert(ns);

            for (BomLine l : lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                    .eq(BomLine::getStructureId, s.getId())
                    .eq(BomLine::getDeletedAt, 0L)
                    .orderByAsc(BomLine::getSortOrder))) {
                BomLine nl = new BomLine();
                nl.setTenantId(l.getTenantId());
                nl.setStructureId(ns.getId());
                nl.setLineNumber(l.getLineNumber());
                nl.setChildPartId(l.getChildPartId());
                nl.setChildRevisionId(l.getChildRevisionId());
                nl.setResolvedRevisionId(null);
                nl.setQuantity(l.getQuantity());
                nl.setUnit(l.getUnit());
                nl.setFindNumber(l.getFindNumber());
                nl.setReferenceDesignatorType(l.getReferenceDesignatorType());
                nl.setOptional(l.getOptional());
                nl.setPhantom(l.getPhantom());
                nl.setSortOrder(l.getSortOrder());
                nl.setRemark(l.getRemark());
                nl.setUnitCost(l.getUnitCost());
                nl.setDeletedAt(0L);
                nl.setCreatedBy(userId);
                nl.setUpdatedBy(userId);
                lineMapper.insert(nl);
            }
            n++;
        }
        return n;
    }

    /** 变号产生的新编码：从 new_target_id 反查新件的编码，不另存一列（那会与主数据不一致） */
    private String newNumberOf(ChangeAffectedItem a) {
        if (a.getNewTargetId() == null) {
            return null;
        }
        PartRevision r = partRevisionMapper.selectById(a.getNewTargetId());
        if (r == null) {
            return null;
        }
        Part p = partMapper.selectById(r.getPartId());
        return p == null ? null : p.getPartNumber();
    }

    /** 影响项指向对象的基本信息（批量查，避免 20 行影响项触发 40 条 SQL） */
    private record TargetInfo(String code, String name, String revision, Boolean released) {
    }

    private TargetInfo targetInfo(String type, Long id) {
        return T_DOC_REVISION.equals(type)
                ? docRevisionInfo(List.of(id)).get(id)
                : partRevisionInfo(List.of(id)).get(id);
    }

    /** Code, name and state of part revisions by id. */
    private Map<Long, TargetInfo> partRevisionInfo(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        List<PartRevision> revs = partRevisionMapper.selectList(Wrappers.<PartRevision>lambdaQuery()
                .in(PartRevision::getId, ids).eq(PartRevision::getDeletedAt, 0L));
        if (revs.isEmpty()) {
            return Map.of();
        }
        List<Long> partIds = revs.stream().map(PartRevision::getPartId).distinct().toList();
        Map<Long, Part> parts = partMapper.selectList(Wrappers.<Part>lambdaQuery()
                        .in(Part::getId, partIds).eq(Part::getDeletedAt, 0L))
                .stream().collect(Collectors.toMap(Part::getId, Function.identity(), (a, b) -> a));
        Map<Long, TargetInfo> out = new LinkedHashMap<>();
        for (PartRevision r : revs) {
            Part p = parts.get(r.getPartId());
            out.put(r.getId(), new TargetInfo(p == null ? null : p.getPartNumber(), p == null ? null : p.getName(),
                    r.getRevision(), r.getReleasedAt() != null));
        }
        return out;
    }

    /** Code, name and state of document revisions by id. */
    private Map<Long, TargetInfo> docRevisionInfo(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        List<DocRevision> revs = docRevisionMapper.selectList(Wrappers.<DocRevision>lambdaQuery()
                .in(DocRevision::getId, ids).eq(DocRevision::getDeletedAt, 0L));
        if (revs.isEmpty()) {
            return Map.of();
        }
        List<Long> docIds = revs.stream().map(DocRevision::getDocId).distinct().toList();
        Map<Long, Doc> docs = docMapper.selectList(Wrappers.<Doc>lambdaQuery()
                        .in(Doc::getId, docIds).eq(Doc::getDeletedAt, 0L))
                .stream().collect(Collectors.toMap(Doc::getId, Function.identity(), (a, b) -> a));
        Map<Long, TargetInfo> out = new LinkedHashMap<>();
        for (DocRevision r : revs) {
            Doc d = docs.get(r.getDocId());
            out.put(r.getId(), new TargetInfo(d == null ? null : d.getDocNumber(), d == null ? null : d.getName(),
                    r.getRevision(), r.getReleasedAt() != null));
        }
        return out;
    }

    /**
     * 一个变更单的影响项总数（[0]）与未处置数（[1]）。
     *
     * <p>一次 GROUP BY 取全部：列表页 20 行逐个 count 就是 40 条 SQL，
     * 而这两列是列表上唯一能看出"批准了却是空单"的地方，不能省。
     */
    private Map<Long, int[]> affectedStats(Collection<Long> changeIds) {
        List<Long> ids = changeIds == null ? List.of() : changeIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, int[]> out = new HashMap<>();
        for (Map<String, Object> row : affectedMapper.countByChangeIds(ids)) {
            Object cid = row.get("changeId");
            if (cid == null) {
                continue;
            }
            out.put(((Number) cid).longValue(), new int[]{toInt(row.get("cnt")), toInt(row.get("pending"))});
        }
        return out;
    }

    private static int toInt(Object v) {
        return v instanceof Number n ? n.intValue() : 0;
    }

    private Map<Long, String> displayNames(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        List<Long> uniq = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (uniq.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectList(Wrappers.<SysUser>lambdaQuery().in(SysUser::getId, uniq))
                // ★ toMap 的值不能为 null：没填显示名的用户（导入的、脚本建的）会让整个详情页 NPE
                .stream().collect(Collectors.toMap(SysUser::getId,
                        u -> StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : u.getUsername(),
                        (a, b) -> a));
    }

    /** ECR numbers that reference each issue. */
    private Map<Long, List<String>> ecrNosOfIssues(Collection<Long> issueIds) {
        if (issueIds == null || issueIds.isEmpty()) {
            return Map.of();
        }
        List<ChangeRequestIssue> links = reqIssueMapper.selectList(Wrappers.<ChangeRequestIssue>lambdaQuery()
                .in(ChangeRequestIssue::getIssueId, issueIds));
        if (links.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> nos = changeNos(links.stream().map(ChangeRequestIssue::getEcrId).distinct().toList());
        Map<Long, List<String>> out = new LinkedHashMap<>();
        for (ChangeRequestIssue l : links) {
            String no = nos.get(l.getEcrId());
            if (no != null) {
                out.computeIfAbsent(l.getIssueId(), k -> new ArrayList<>()).add(no);
            }
        }
        return out;
    }

    private Map<Long, String> changeNos(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        return itemMapper.selectList(Wrappers.<ChangeItem>lambdaQuery().in(ChangeItem::getId, ids))
                .stream().collect(Collectors.toMap(ChangeItem::getId, ChangeItem::getChangeNo, (a, b) -> a));
    }

    private List<Long> revisionIdsOf(Long partId) {
        return partRevisionMapper.selectList(Wrappers.<PartRevision>lambdaQuery()
                        .eq(PartRevision::getPartId, partId).eq(PartRevision::getDeletedAt, 0L))
                .stream().map(PartRevision::getId).toList();
    }

    // ==================================================================
    // 内部：执行期
    // ==================================================================

    private List<ChangeAffectedItem> itemsOf(Long changeId) {
        return affectedMapper.selectList(Wrappers.<ChangeAffectedItem>lambdaQuery()
                .eq(ChangeAffectedItem::getChangeId, changeId)
                .orderByAsc(ChangeAffectedItem::getSortOrder)
                .orderByAsc(ChangeAffectedItem::getId));
    }

    /** 影响项当前用的处置策略；没指定时按"升版"处理（与表默认值一致） */
    private String strategyOf(ChangeAffectedItem a) {
        return StringUtils.hasText(a.getImpactType()) ? a.getImpactType().trim().toUpperCase() : STRAT_REVISE;
    }

    /**
     * 这个策略要不要先"改内容"（UC-CHG-04 AC-1 的门槛）。
     *
     * <p>★ 判据读字典而不是写死 {@code REVISE}：变号是"建新件"不是"改旧件"，
     * 失效是"判死"也不是"改内容"。写死 REVISE 的结果是
     * 一个根本不需要改内容的项把整张单卡住，而这恰恰是最容易被人骂的那种卡。
     */
    private boolean strategyNeedsWork(String code) {
        return mdDictService.listByType(DICT_STRATEGY).stream()
                .filter(d -> code.equalsIgnoreCase(d.getDictCode()))
                .findFirst()
                .map(d -> {
                    try {
                        JsonNode n = objectMapper.readTree(d.getExtJson());
                        return n.path("createsRevision").asBoolean(false)
                                && !n.path("createsNewPart").asBoolean(false);
                    } catch (Exception e) {
                        // 解析不了就按"需要改内容"处理 —— 这是保守的一侧：
                        // 放行一个其实要改的项，会造成"没改就升版"；
                        // 卡住一个其实不用改的项，用户还能在字典里修好它。
                        return true;
                    }
                })
                .orElse(true);
    }

    private void collectPartOf(ChangeAffectedItem a, Set<Long> into) {
        if (!T_PART_REVISION.equals(a.getTargetType())) {
            return;
        }
        PartRevision r = partRevisionMapper.selectById(a.getTargetId());
        if (r != null && r.getPartId() != null) {
            into.add(r.getPartId());
        }
    }

    /** 清单里已经出现过的 part id（这些件由用户自己决定怎么处置，不再连带升版） */
    private Set<Long> partIdsOf(List<ChangeAffectedItem> rows) {
        Set<Long> out = new LinkedHashSet<>();
        for (ChangeAffectedItem a : rows) {
            if (!T_PART_REVISION.equals(a.getTargetType())) {
                continue;
            }
            PartRevision r = partRevisionMapper.selectById(a.getTargetId());
            if (r != null && r.getPartId() != null) {
                out.add(r.getPartId());
            }
        }
        return out;
    }

    /** 这个大版本下有没有正在检出中的迭代（UC-CHG-03 AC-2） */
    private boolean partRevisionCheckedOut(Long revisionId) {
        if (revisionId == null) {
            return false;
        }
        Long n = iterationMapper.selectCount(Wrappers.<PartIteration>lambdaQuery()
                .eq(PartIteration::getPartRevisionId, revisionId)
                .eq(PartIteration::getCheckedOut, Boolean.TRUE)
                .eq(PartIteration::getDeletedAt, 0L));
        return n != null && n > 0;
    }

    private String oldPartNumber(Long revisionId) {
        PartRevision r = revisionId == null ? null : partRevisionMapper.selectById(revisionId);
        if (r == null) {
            return null;
        }
        Part p = partMapper.selectById(r.getPartId());
        return p == null ? null : p.getPartNumber();
    }

    /** 影响项指向什么（给人看的名字，报错与日志都用它） */
    private String targetCode(ChangeAffectedItem a) {
        if (T_PART_REVISION.equals(a.getTargetType())) {
            PartRevision r = partRevisionMapper.selectById(a.getTargetId());
            if (r == null) {
                return T_PART_REVISION + "/" + a.getTargetId();
            }
            Part p = partMapper.selectById(r.getPartId());
            return (p == null ? String.valueOf(r.getPartId()) : p.getPartNumber()) + " " + r.getRevision();
        }
        if (T_DOC_REVISION.equals(a.getTargetType())) {
            DocRevision dr = docRevisionMapper.selectById(a.getTargetId());
            if (dr == null) {
                return T_DOC_REVISION + "/" + a.getTargetId();
            }
            Doc d = docMapper.selectById(dr.getDocId());
            return (d == null ? String.valueOf(dr.getDocId()) : d.getDocNumber()) + " " + dr.getRevision();
        }
        return a.getTargetType() + "/" + a.getTargetId();
    }

    private void requireRole(long userId, String roleCode) {
        if (roleCode != null && !hasRole(userId, roleCode)) {
            throw new BizException(ErrorCode.CHANGE_ROLE_REQUIRED,
                    "该操作需要 " + roleCode + " 角色；当前用户不具备");
        }
    }

    private static boolean isOver(String stateCode) {
        return "CLOSED".equals(stateCode) || "CANCELLED".equals(stateCode) || "REJECTED".equals(stateCode);
    }

    private PartRevision latestPartRevision(Long partId) {
        return partRevisionMapper.selectOne(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getPartId, partId)
                .eq(PartRevision::getLatest, Boolean.TRUE)
                .eq(PartRevision::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    private DocRevision latestDocRevision(Long docId) {
        return docRevisionMapper.selectOne(Wrappers.<DocRevision>lambdaQuery()
                .eq(DocRevision::getDocId, docId)
                .eq(DocRevision::getLatest, Boolean.TRUE)
                .eq(DocRevision::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    private ChangeItem loadItem(Long id) {
        return loadItem(id, false);
    }

    /**
     * Loads the change and locks its row until the transaction ends. Every method that checks the state
     * and then moves it must use this: with a plain read, two concurrent approvals both see SUBMITTED
     * and each of them creates an ECO.
     */
    private ChangeItem loadItemForUpdate(Long id) {
        return loadItem(id, true);
    }

    private ChangeItem loadItem(Long id, boolean forUpdate) {
        if (id == null) {
            throw new BizException(ErrorCode.CHANGE_NOT_FOUND, "变更单不存在");
        }
        long tenantId = TenantContext.get();
        ChangeItem item = itemMapper.selectOne(Wrappers.<ChangeItem>lambdaQuery()
                .eq(ChangeItem::getId, id)
                .eq(ChangeItem::getTenantId, tenantId)
                .eq(ChangeItem::getDeletedAt, 0L)
                .last(forUpdate, "FOR UPDATE"));
        if (item == null) {
            throw new BizException(ErrorCode.CHANGE_NOT_FOUND, "变更单不存在：" + id);
        }
        return item;
    }

    /** Appends one row to the change log. */
    private void writeLog(Long changeId, Long affectedItemId, String action, String fromState, String toState,
                          String targetType, Long targetId, Map<String, Object> detail) {
        long tenantId = TenantContext.get();
        ChangeActionLog log = new ChangeActionLog();
        log.setTenantId(tenantId);
        log.setChangeId(changeId);
        log.setAffectedItemId(affectedItemId);
        log.setAction(action);
        log.setFromState(fromState);
        log.setToState(toState);
        log.setTargetType(targetType);
        log.setTargetId(targetId);
        log.setOperatorId(UserContext.get());
        if (detail != null && !detail.isEmpty()) {
            try {
                log.setDetailJson(objectMapper.writeValueAsString(detail));
            } catch (Exception e) {
                // 明细序列化失败不该让业务动作失败：留空，但动作本身已经发生，必须留下这条日志
                log.setDetailJson(null);
            }
        }
        logMapper.insert(log);
    }

    // ==================================================================
    // 内部：资格
    // ==================================================================

    /**
     * 域级鉴权：能不能进变更模块 / 动变更数据。
     *
     * <p><b>为什么这里只判域级，不判对象级</b>：变更单的可见性由<b>角色</b>决定
     * （CCB 看全部、其他人看自己的，见 {@link #isPrivileged}），不是按对象授权 ——
     * 给"某个 ECO 单独授权给某人看"是对象级条目将来可以做的事，插一行即可，
     * 这里的调用点不用改（{@code AclTargets#CHANGE} 的注释写明了这一点）。
     *
     * <p><b>与"谁能批"是两套判定，不要合并</b>：
     * 这里是"能不能进变更模块"（容器基线，工程师就有），
     * "能不能点批准"是审批链字典里的 {@code requiredRole}（CCB 才有）。
     * 合成一套的后果是：给某人开"能看变更单"的权限时，顺手给了他批准资格。
     */
    private void requireRead() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.READ);
    }

    /** 改影响项 / 走审批链 —— 参与变更流程，但不含"批准"（那个由角色管） */
    private void requireWrite() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.UPDATE);
    }

    /** 建问题 / 建 ECR —— 与改分开：外协可以提问题，但不该改别人的评估结论 */
    private void requireCreate() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.CREATE);
    }

    /** CCB / ADMIN 是"看得全、批得动"的两类人 */
    private boolean isPrivileged(long userId) {
        return hasRole(userId, "CCB") || hasRole(userId, ROLE_ADMIN);
    }

    /**
     * 用户是否具备某角色（ADMIN 恒为 true —— 管理员不能被流程锁在门外）。
     *
     * <p>这里<b>不</b>用 ACL：审批资格是<b>角色</b>语义（"你是 CCB 吗"），
     * 不是对象权限语义（"你能改这个对象吗"）。混用会让"给某人临时加一个对象的读权限"
     * 意外赋予他批准变更的资格。
     */
    private boolean hasRole(long userId, String roleCode) {
        Set<String> codes = roleCodesOf(userId);
        return codes.contains(ROLE_ADMIN) || codes.contains(roleCode);
    }

    private Set<String> roleCodesOf(long userId) {
        List<Long> roleIds = userRoleMapper.findRoleIdsByUserId(userId);
        if (roleIds == null || roleIds.isEmpty()) {
            return Set.of();
        }
        return roleMapper.selectList(Wrappers.<SysRole>lambdaQuery()
                        .in(SysRole::getId, roleIds).eq(SysRole::getDeletedAt, 0L))
                .stream().map(SysRole::getRoleCode).collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
