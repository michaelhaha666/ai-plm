package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.DocIteration;
import com.aiplm.plm.core.domain.DocPartLink;
import com.aiplm.plm.core.domain.DocRefLink;
import com.aiplm.plm.core.domain.DocRevision;
import com.aiplm.plm.core.domain.Folder;
import com.aiplm.plm.core.domain.MdLifecycleState;
import com.aiplm.plm.core.domain.MdLifecycleTemplate;
import com.aiplm.plm.core.domain.MdLifecycleTransition;
import com.aiplm.plm.core.domain.MdNumberRule;
import com.aiplm.plm.core.domain.MdTypeDefinition;
import com.aiplm.plm.core.domain.MdTypePolicy;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.domain.VaultFile;
import com.aiplm.plm.core.job.DocReleasedEvent;
import com.aiplm.plm.core.mapper.DocIterationMapper;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.DocPartLinkMapper;
import com.aiplm.plm.core.mapper.DocRefLinkMapper;
import com.aiplm.plm.core.mapper.DocRevisionMapper;
import com.aiplm.plm.core.mapper.FolderMapper;
import com.aiplm.plm.core.mapper.MdLifecycleStateMapper;
import com.aiplm.plm.core.mapper.MdLifecycleTemplateMapper;
import com.aiplm.plm.core.mapper.MdLifecycleTransitionMapper;
import com.aiplm.plm.core.mapper.MdNumberRuleMapper;
import com.aiplm.plm.core.mapper.MdTypeDefinitionMapper;
import com.aiplm.plm.core.mapper.MdTypePolicyMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.ChangeLockGuard;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.DocService;
import com.aiplm.plm.core.service.FileTextService;
import com.aiplm.plm.core.service.NumberGeneratorService;
import com.aiplm.plm.core.service.VaultFileService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.aiplm.plm.core.service.AuditService.kv;

/** Documents: create, check out, check in, release, revise, and links to parts and other documents. */
@Service
public class DocServiceImpl implements DocService {

    /** 批量操作的单条跳过原因（本类没有 @Slf4j，单独持一个 logger） */
    private static final org.slf4j.Logger LINK_LOG =
            org.slf4j.LoggerFactory.getLogger(DocServiceImpl.class);


    private static final String FIRST_REVISION = "A";
    private static final String PART_VIEW = "DESIGN";
    private static final String DOC = AclTargets.DOC;
    private static final Set<String> LINK_TYPES = Set.of("DESCRIBES", "REFERENCE");
    /** stateCode 会拼进 inSql 子查询，入口先按白名单字符集校验，杜绝注入 */
    private static final Pattern STATE_CODE = Pattern.compile("^[A-Z_]{1,50}$");
    /** 文件名里"像编码"的片段：字母数字开头，至少 4 位，可带 . -（图号常见 XJ-01.02.003）；下划线、空格是分隔符 */
    private static final Pattern CODE_TOKEN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9.\\-]{3,}");
    /** 标题栏里带标签的图号 / 代号 / 零件号（PDF 文字层）。标签与值之间允许冒号与空白 */
    private static final Pattern TB_CODE = Pattern.compile(
            "(图\\s*号|代\\s*号|DWG\\s*NO\\.?|DRAWING\\s*NO\\.?|PART\\s*NO\\.?)\\s*[:：]?\\s*([A-Za-z0-9][A-Za-z0-9.\\-]{2,})",
            Pattern.CASE_INSENSITIVE);
    /** 标题栏里带标签的名称 */
    private static final Pattern TB_NAME = Pattern.compile(
            "(名\\s*称|TITLE)\\s*[:：]?\\s*([^\\s:：|]{2,30})", Pattern.CASE_INSENSITIVE);

    /** 扩展名 → 文档类型编码。只是"建议"，页面上人可改 */
    private static final Set<String> DRAWING_EXT = Set.of("dwg", "dxf", "step", "stp", "igs", "iges", "sldprt",
            "sldasm", "slddrw", "prt", "asm", "catpart", "catproduct", "x_t", "jt", "tif", "tiff");
    private static final Set<String> SPEC_EXT = Set.of("doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md");

    private final DocMapper docMapper;
    private final DocRevisionMapper revisionMapper;
    private final DocIterationMapper iterationMapper;
    private final DocPartLinkMapper linkMapper;
    private final DocRefLinkMapper refLinkMapper;
    private final FolderMapper folderMapper;
    private final MdLifecycleStateMapper stateMapper;
    private final MdLifecycleTransitionMapper transitionMapper;
    private final MdLifecycleTemplateMapper templateMapper;
    private final MdTypeDefinitionMapper typeMapper;
    private final MdTypePolicyMapper typePolicyMapper;
    private final MdNumberRuleMapper numberRuleMapper;
    private final PartMapper partMapper;
    private final PartRevisionMapper partRevisionMapper;
    private final SysUserMapper userMapper;
    private final NumberGeneratorService numberGenerator;
    private final VaultFileService vaultFileService;
    private final AclService aclService;
    private final AuditService auditService;
    private final FileTextService fileTextService;
    /** 变更业务锁（UC-CHG-03）。与 ACL 无关：锁对管理员同样生效 */
    private final ChangeLockGuard changeLockGuard;

    /** 发布闸门（电子签章，UC-DOC-07 AC-4）。@Lazy：签章服务读文档表，避免构造期互相依赖 */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.aiplm.plm.core.service.DocSignatureService docSignatureService;

    /**
     * 领域事件发布器（发布后触发受控发放）。
     * 字段注入而不是塞进构造函数：构造函数已经有 20 个参数，
     * 再加一个会让"哪个位置是哪个依赖"变成必须逐个数的事情。
     */
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher eventPublisher;

    /**
     * 密级服务。用 {@code @Lazy} 注入而不是塞进构造函数：
     * 密级判定要读文档与版本表，而它自己不读 {@code DocService}，
     * 所以这里本来不成环 —— 但显式声明避免将来有人在密级服务里回调这里时
     * 直接炸在启动期（签名服务那一行已经踩过一次同样的坑）。
     */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.aiplm.plm.core.service.DocSecurityService docSecurityService;

    public DocServiceImpl(DocMapper docMapper, DocRevisionMapper revisionMapper, DocIterationMapper iterationMapper,
                          DocPartLinkMapper linkMapper, DocRefLinkMapper refLinkMapper,
                          FolderMapper folderMapper, MdLifecycleStateMapper stateMapper,
                          MdLifecycleTransitionMapper transitionMapper, MdLifecycleTemplateMapper templateMapper,
                          MdTypeDefinitionMapper typeMapper, MdTypePolicyMapper typePolicyMapper,
                          MdNumberRuleMapper numberRuleMapper, PartMapper partMapper,
                          PartRevisionMapper partRevisionMapper, SysUserMapper userMapper,
                          NumberGeneratorService numberGenerator, VaultFileService vaultFileService,
                          AclService aclService, AuditService auditService, FileTextService fileTextService,
                          ChangeLockGuard changeLockGuard) {
        this.fileTextService = fileTextService;
        this.changeLockGuard = changeLockGuard;
        this.docMapper = docMapper;
        this.revisionMapper = revisionMapper;
        this.iterationMapper = iterationMapper;
        this.linkMapper = linkMapper;
        this.refLinkMapper = refLinkMapper;
        this.folderMapper = folderMapper;
        this.stateMapper = stateMapper;
        this.transitionMapper = transitionMapper;
        this.templateMapper = templateMapper;
        this.typeMapper = typeMapper;
        this.typePolicyMapper = typePolicyMapper;
        this.numberRuleMapper = numberRuleMapper;
        this.partMapper = partMapper;
        this.partRevisionMapper = partRevisionMapper;
        this.userMapper = userMapper;
        this.numberGenerator = numberGenerator;
        this.vaultFileService = vaultFileService;
        this.aclService = aclService;
        this.auditService = auditService;
    }

    // ==================================================================
    // 查询
    // ==================================================================

    @Override
    public PageResult<DocVO> page(DocQuery q) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        // 可见性下推到 SQL（理由同 PartServiceImpl#page：放在 LIMIT 之后过滤会让 total 虚高）
        List<Long> granted = null;
        if (!PermBits.has(aclService.containerPermBits(userId), PermBits.READ)) {
            granted = aclService.grantedTargetIds(userId, DOC, PermBits.READ);
            if (granted.isEmpty()) {
                return PageResult.empty(q.current(), q.size());
            }
        }
        String state = q.stateCode();
        if (StringUtils.hasText(state) && !STATE_CODE.matcher(state).matches()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "状态码不合法：" + state);
        }
        String kw = q.keyword() == null ? null : q.keyword().trim();
        LambdaQueryWrapper<Doc> w = Wrappers.<Doc>lambdaQuery()
                .eq(Doc::getTenantId, tenantId)
                .eq(Doc::getDeletedAt, 0L)
                .eq(q.folderId() != null, Doc::getFolderId, q.folderId())
                .eq(q.typeId() != null, Doc::getTypeId, q.typeId())
                .and(StringUtils.hasText(kw), x -> x.like(Doc::getDocNumber, kw).or().like(Doc::getName, kw))
                .inSql(StringUtils.hasText(state), Doc::getId,
                        "SELECT doc_id FROM doc_revision WHERE latest = 1 AND deleted_at = 0 AND tenant_id = "
                                + tenantId + " AND state_code = '" + state + "'")
                .orderByDesc(Doc::getId);
        if (granted != null) {
            w.in(Doc::getId, granted);
        }
        Page<Doc> page = docMapper.selectPage(Page.of(q.current(), q.size()), w);
        List<DocVO> vos = toVOs(page.getRecords());
        return new PageResult<>(page.getTotal(), page.getPages(), page.getCurrent(), page.getSize(), vos);
    }

    @Override
    public DocDetailVO detail(Long docId) {
        aclService.require(UserContext.get(), DOC, docId, PermBits.READ);
        // ★ 详情页也是密级出口：它给出文件名、版本、关联物料、迭代清单 ——
        //   对一份"秘密"图纸来说，"这家公司有这么一份东西、归在哪个产品下"
        //   本身就是受控信息。只拦预览/下载而放行详情，等于把目录先给了出去。
        //   列表页（page）不受此约束：那里只有编码与名称，且 ACL 已经先过了一道。
        docSecurityService.requireReadable(docId);
        return assembleDetail(docId);
    }

    /**
     * 组装详情体，<b>不含任何读门禁</b>。
     *
     * <p>为什么拆出来：密级闸门装在<b>读出口</b>上（详情查询、预览、下载、打印、发放），
     * 而"新建 / 改信息 / 流转状态"这三个写操作末尾也要回一份详情给调用方。
     * 若回显也走闸门，会出现一种谁都看不懂的失败：工程师点了"发布"，
     * 发布本身已经成功落库，却在回显时被判"密级不足"而整体回滚 ——
     * 报错说的是密级，用户做过的动作是发布，两者对不上，排查只会走错方向。
     * 写操作该由 <b>ACL + 生命周期闸门</b>管（这两个已经管了），
     * 不该再让密级在返回值上拦第二次。
     */
    private DocDetailVO assembleDetail(Long docId) {
        long tenantId = TenantContext.get();
        Doc doc = requireDoc(docId, tenantId);
        DocVO header = toVOs(List.of(doc)).get(0);

        List<DocRevision> revisions = revisionMapper.selectList(Wrappers.<DocRevision>lambdaQuery()
                .eq(DocRevision::getDocId, docId).eq(DocRevision::getDeletedAt, 0L));
        Map<Long, String> revLetter = revisions.stream()
                .collect(Collectors.toMap(DocRevision::getId, DocRevision::getRevision));
        List<DocIteration> its = revisions.isEmpty() ? List.of()
                : iterationMapper.selectList(Wrappers.<DocIteration>lambdaQuery()
                        .in(DocIteration::getDocRevisionId, revLetter.keySet())
                        .eq(DocIteration::getDeletedAt, 0L)
                        .orderByDesc(DocIteration::getId));
        Map<Long, VaultFile> files = loadFiles(its.stream().map(DocIteration::getPrimaryFileId).toList());
        Map<Long, String> names = userNames(its.stream()
                .flatMap(i -> java.util.stream.Stream.of(i.getCreatedBy(), i.getCheckedOutBy())).toList());
        List<IterationVO> itVos = new ArrayList<>();
        for (DocIteration it : its) {
            VaultFile f = files.get(it.getPrimaryFileId());
            itVos.add(new IterationVO(it.getId(), revLetter.get(it.getDocRevisionId()), it.getDisplayVersion(),
                    Boolean.TRUE.equals(it.getCheckedOut()), names.get(it.getCheckedOutBy()),
                    it.getPrimaryFileId(), f == null ? null : f.getFileName(), f == null ? null : f.getFileSize(),
                    f == null ? null : f.getContentHash(), it.getRemark(), names.get(it.getCreatedBy()),
                    it.getCreatedAt()));
        }

        List<DocPartLink> links = linkMapper.selectList(Wrappers.<DocPartLink>lambdaQuery()
                .eq(DocPartLink::getDocId, docId).eq(DocPartLink::getDeletedAt, 0L)
                .orderByAsc(DocPartLink::getId));
        DocRevision current = revisions.stream().filter(r -> Boolean.TRUE.equals(r.getLatest())).findFirst()
                .orElse(null);
        List<TransitionVO> transitions = current == null ? List.of() : transitionsFrom(current);
        return new DocDetailVO(header, doc.getDescription(), itVos, toLinkVOs(links), transitions);
    }

    private List<TransitionVO> transitionsFrom(DocRevision rev) {
        Map<String, MdLifecycleState> states = statesOf(rev.getLifecycleTemplateId());
        return transitionMapper.selectList(Wrappers.<MdLifecycleTransition>lambdaQuery()
                        .eq(MdLifecycleTransition::getTemplateId, rev.getLifecycleTemplateId())
                        .eq(MdLifecycleTransition::getFromStateCode, rev.getStateCode())
                        .orderByAsc(MdLifecycleTransition::getId))
                .stream()
                .map(t -> new TransitionVO(t.getToStateCode(),
                        states.containsKey(t.getToStateCode())
                                ? states.get(t.getToStateCode()).getDisplayName() : t.getToStateCode(),
                        t.getTransitionType()))
                .toList();
    }

    // ==================================================================
    // 新建 / 改信息 / 删除
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DocDetailVO create(CreateDocCmd cmd) {
        try (var scope = auditService.scope()) {
            Doc doc = doCreate(cmd);
            audit("CREATE", doc, kv("name", doc.getName(), "typeId", doc.getTypeId(), "fileId", cmd.fileId(),
                    "folderId", doc.getFolderId(), "partId", cmd.partId()));
            // 建完回显不走密级闸门：作者看到的只是他刚刚提交上去的那些字段
            return assembleDetail(doc.getId());
        }
    }

    /** Creates a document with its first revision and iteration in one transaction. */
    private Doc doCreate(CreateDocCmd cmd) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        long bits = cmd.folderId() == null ? aclService.containerPermBits(userId)
                : aclService.resolvePermBits(userId, AclTargets.FOLDER, cmd.folderId());
        if (!PermBits.has(bits, PermBits.CREATE)) {
            throw BizException.of(ErrorCode.ACL_DENIED,
                    "没有新建文档的权限（需要 CREATE，当前 " + PermBits.describe(bits) + "）");
        }
        if (!StringUtils.hasText(cmd.name())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "文档名称不能为空");
        }
        if (cmd.fileId() == null) {
            throw BizException.of(ErrorCode.DOC_FILE_REQUIRED, "请先上传文件再建文档（fileId 为空）");
        }
        VaultFile file = vaultFileService.require(cmd.fileId());
        if (cmd.folderId() != null) {
            requireFolder(cmd.folderId(), tenantId);
        }
        MdTypeDefinition type = requireDocType(cmd.typeId(), tenantId);
        MdTypePolicy policy = typePolicyMapper.selectOne(Wrappers.<MdTypePolicy>lambdaQuery()
                .eq(MdTypePolicy::getTenantId, tenantId).eq(MdTypePolicy::getTypeId, type.getId()));
        MdNumberRule rule = policy == null || policy.getNumberRuleId() == null ? null
                : numberRuleMapper.selectById(policy.getNumberRuleId());
        MdLifecycleTemplate template = policy == null || policy.getLifecycleTemplateId() == null ? null
                : templateMapper.selectById(policy.getLifecycleTemplateId());
        if (rule == null || !Boolean.TRUE.equals(rule.getEnabled()) || template == null) {
            throw BizException.of(ErrorCode.DOC_TYPE_NOT_FOUND,
                    "文档类型 " + type.getTypeCode() + " 未绑定可用的编码规则 / 生命周期模板（md_type_policy）");
        }

        Doc doc = new Doc();
        doc.setTenantId(tenantId);
        doc.setDocNumber(numberGenerator.generate(rule.getRuleCode()));
        doc.setName(cmd.name().trim());
        doc.setTypeId(type.getId());
        doc.setFolderId(cmd.folderId());
        doc.setDocCategory(type.getTypeCode());
        doc.setDescription(cmd.description());
        doc.setDeletedAt(0L);
        doc.setCreatedBy(userId);
        doc.setUpdatedBy(userId);
        docMapper.insert(doc);

        DocRevision rev = new DocRevision();
        rev.setTenantId(tenantId);
        rev.setDocId(doc.getId());
        rev.setRevision(FIRST_REVISION);
        rev.setLifecycleTemplateId(template.getId());
        rev.setStateCode(template.getInitialStateCode());
        rev.setLatest(Boolean.TRUE);
        rev.setDeletedAt(0L);
        rev.setCreatedBy(userId);
        rev.setUpdatedBy(userId);
        revisionMapper.insert(rev);

        DocIteration it = new DocIteration();
        it.setTenantId(tenantId);
        it.setDocRevisionId(rev.getId());
        it.setIteration(1);
        it.setDisplayVersion(FIRST_REVISION + ".1");
        it.setCheckedOut(Boolean.FALSE);
        it.setLatest(Boolean.TRUE);
        it.setPrimaryFileId(file.getId());
        it.setCadNativeName(file.getFileName());
        it.setIsLightweightReady(Boolean.FALSE);
        it.setDeletedAt(0L);
        it.setCreatedBy(userId);
        it.setUpdatedBy(userId);
        iterationMapper.insert(it);
        // ★ 引用计数：上传（storeStream）那一刻已经 +1，那一份引用由"上传者"持有。
        //   建文档 = 把这份引用**接过来**，不能再 retain —— 否则同内容传两次建两个文档会是 4 而不是 2
        //   （verify_doc F1 实测抓到过）。只有检出时复制出的工作副本是"凭空多出的持有者"，才 retain。
        //   契约：每次建文档 / 检入换文件前都要上传一次（页面就是这么做的）；
        //   同一个 fileId 不经上传反复用于多个文档会少计引用 —— 已记入未收口清单。

        // ★ 定级放在版本建好之后：策略判据里带"版本状态"（DOC_SEC_* 的 context 有 state），
        //   版本还没插进去时推出来的结论可能和之后读到的不一致
        String level = docSecurityService.assignOnCreate(doc.getId(), cmd.securityLevelCode());

        if (cmd.partId() != null) {
            doLink(doc, cmd.partId(), cmd.linkType());
        }
        // 自动定级要进审计：半年后问"这份图纸为什么是秘密"，
        // 变更单/密级设置接口都不会有记录 —— 它是建文档那一刻算出来的。
        // ★ 记 SYSTEM 而不是 HUMAN：这个密级是策略算的，不是人挑的。
        //   记成人做的会把"人工操作占比"这个指标撑大，而它恰恰是
        //   "AI 到底替代了多少人工"的唯一分母（docs/21 §8）。
        if (level != null && !org.springframework.util.StringUtils.hasText(cmd.securityLevelCode())) {
            auditService.system("AUTO_SECURITY_LEVEL", AclTargets.DOC, doc.getId(),
                    doc.getDocNumber(), kv("level", level, "source", "POLICY",
                            "docCategory", doc.getDocCategory()));
        }
        return doc;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DocDetailVO updateInfo(Long docId, String name, String description) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            long userId = UserContext.get();
            aclService.require(userId, DOC, docId, PermBits.UPDATE);
            Doc doc = requireDoc(docId, tenantId);
            requireNotFrozen(doc, requireCurrentRevision(doc), "改信息");
            Map<String, Object> before = kv("name", doc.getName(), "description", doc.getDescription());
            Doc patch = new Doc();
            patch.setId(docId);
            if (StringUtils.hasText(name)) {
                patch.setName(name.trim());
            }
            patch.setDescription(description);
            patch.setUpdatedBy(userId);
            docMapper.updateById(patch);
            audit("UPDATE_INFO", doc, kv("before", before, "name", name, "description", description));
            return assembleDetail(docId);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void softDelete(Long docId) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            long userId = UserContext.get();
            aclService.require(userId, DOC, docId, PermBits.DELETE);
            Doc doc = requireDoc(docId, tenantId);
            DocRevision rev = requireCurrentRevision(doc);
            long revCount = revisionMapper.selectCount(Wrappers.<DocRevision>lambdaQuery()
                    .eq(DocRevision::getDocId, docId).eq(DocRevision::getDeletedAt, 0L));
            // 发布过的文档是"别人可能已经按它加工过"的东西，只能归档，不能从库里消失
            if (revCount > 1 || rev.getReleasedAt() != null
                    || !Objects.equals(rev.getStateCode(), templateOf(rev).getInitialStateCode())) {
                throw BizException.of(ErrorCode.OPERATION_REJECTED,
                        "只能删除从未提交审核 / 发布过的文档；其余请走归档");
            }
            if (Boolean.TRUE.equals(requireLatestIteration(rev).getCheckedOut())) {
                throw BizException.of(ErrorCode.DOC_ALREADY_CHECKED_OUT, "文档检出中，请先检入或撤销检出");
            }
            long now = System.currentTimeMillis();
            Doc patch = new Doc();
            patch.setId(docId);
            patch.setDeletedAt(now);
            patch.setUpdatedBy(userId);
            docMapper.updateById(patch);
            linkMapper.update(null, Wrappers.<DocPartLink>lambdaUpdate()
                    .eq(DocPartLink::getDocId, docId).eq(DocPartLink::getDeletedAt, 0L)
                    .set(DocPartLink::getDeletedAt, now).set(DocPartLink::getUpdatedBy, userId));
            audit("DELETE", doc, null);
        }
    }

    // ==================================================================
    // 检出 / 检入 / 撤销
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void checkOut(Long docId, String comment) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            long userId = UserContext.get();
            aclService.require(userId, DOC, docId, PermBits.CHECKOUT);
            Doc doc = requireDoc(docId, tenantId);
            DocRevision rev = requireCurrentRevision(doc);
            DocIteration current = requireLatestIteration(rev);
            requireNotFrozen(doc, rev, "检出");
            // ★ 变更业务锁必须覆盖文档：一张正在走的 ECO 改的就是这套图纸，
            //   允许同时检出等于允许"改的人在改、评估的人按旧版评"。
            //   之前这道门只装在物料上，锁对文档完全没效（UC-CHG-03 AC-1）。
            changeLockGuard.requireNotLocked("DOC_REVISION", rev.getId(), "检出");
            if (Boolean.TRUE.equals(current.getCheckedOut())) {
                throw BizException.of(ErrorCode.DOC_ALREADY_CHECKED_OUT,
                        "该文档已被 " + userName(current.getCheckedOutBy()) + " 检出（" + current.getCheckedOutAt() + "）");
            }
            // 抢锁是 CAS：latest 1→0 只可能成功一次（并发检出恰好一个赢；库里另有 uk_di_latest 兜底）
            int affected = iterationMapper.update(null, Wrappers.<DocIteration>lambdaUpdate()
                    .eq(DocIteration::getId, current.getId())
                    .eq(DocIteration::getLatest, Boolean.TRUE)
                    .eq(DocIteration::getCheckedOut, Boolean.FALSE)
                    .eq(DocIteration::getDeletedAt, 0L)
                    .set(DocIteration::getLatest, Boolean.FALSE)
                    .set(DocIteration::getUpdatedBy, userId));
            if (affected == 0) {
                throw BizException.of(ErrorCode.DOC_ALREADY_CHECKED_OUT, "该文档刚刚被他人检出，请刷新后查看当前检出人");
            }
            int next = current.getIteration() + 1;
            DocIteration working = new DocIteration();
            working.setTenantId(tenantId);
            working.setDocRevisionId(rev.getId());
            working.setIteration(next);
            working.setDisplayVersion(rev.getRevision() + "." + next);
            working.setCheckedOut(Boolean.TRUE);
            working.setCheckedOutBy(userId);
            working.setCheckedOutAt(LocalDateTime.now());
            working.setCheckedOutComment(comment);
            working.setLatest(Boolean.TRUE);
            // 工作副本先沿用上一版的文件；检入时若换文件再改指向。上一版的指向永远不动（AC-2）
            working.setPrimaryFileId(current.getPrimaryFileId());
            working.setCadNativeName(current.getCadNativeName());
            working.setDerivedFromIterationId(current.getId());
            working.setIsLightweightReady(Boolean.FALSE);
            working.setDeletedAt(0L);
            working.setCreatedBy(userId);
            working.setUpdatedBy(userId);
            iterationMapper.insert(working);
            if (working.getPrimaryFileId() != null) {
                vaultFileService.retain(working.getPrimaryFileId());
            }
            audit("CHECKOUT", doc, kv("comment", comment, "version", working.getDisplayVersion()));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void checkIn(Long docId, Long fileId, String remark) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            long userId = UserContext.get();
            aclService.require(userId, DOC, docId, PermBits.CHECKOUT);
            Doc doc = requireDoc(docId, tenantId);
            DocRevision rev = requireCurrentRevision(doc);
            // 冻结判定放在"是否检出"之前：已归档的文档检入，给的是"已归档不可改"而不是"未检出"（UC-DOC-02 AC-3）
            requireNotFrozen(doc, rev, "检入");
            DocIteration working = requireLatestIteration(rev);
            if (!Boolean.TRUE.equals(working.getCheckedOut())) {
                throw BizException.of(ErrorCode.DOC_NOT_CHECKED_OUT, "该文档当前未被检出，无需检入");
            }
            if (!Objects.equals(working.getCheckedOutBy(), userId)) {
                throw BizException.of(ErrorCode.FORBIDDEN,
                        "只能由检出人检入。当前检出人：" + userName(working.getCheckedOutBy()));
            }
            VaultFile newFile = fileId == null ? null : vaultFileService.require(fileId);
            var upd = Wrappers.<DocIteration>lambdaUpdate()
                    .eq(DocIteration::getId, working.getId())
                    .eq(DocIteration::getCheckedOut, Boolean.TRUE)
                    .eq(DocIteration::getCheckedOutBy, userId)
                    .eq(DocIteration::getLatest, Boolean.TRUE)
                    .eq(DocIteration::getDeletedAt, 0L)
                    .set(DocIteration::getCheckedOut, Boolean.FALSE)
                    .set(DocIteration::getCheckedOutAt, null)
                    .set(DocIteration::getCheckedOutComment, null)
                    .set(DocIteration::getRemark, remark)
                    .set(DocIteration::getUpdatedBy, userId);
            boolean replaced = newFile != null && !Objects.equals(newFile.getId(), working.getPrimaryFileId());
            if (replaced) {
                upd.set(DocIteration::getPrimaryFileId, newFile.getId())
                        .set(DocIteration::getCadNativeName, newFile.getFileName())
                        .set(DocIteration::getIsLightweightReady, Boolean.FALSE);
            }
            if (iterationMapper.update(null, upd) == 0) {
                throw BizException.of(ErrorCode.DOC_NOT_CHECKED_OUT, "检出状态已变化（可能已被他人检入），请刷新后重试");
            }
            if (replaced) {
                // 新文件：接过上传那份引用（不 retain）；旧文件：工作副本不再持有它
                if (working.getPrimaryFileId() != null) {
                    vaultFileService.release(working.getPrimaryFileId());
                }
            } else if (newFile != null) {
                // 传上来的内容与工作副本完全相同（去重命中同一 fileId）：上传多出的那份引用没有持有者，退掉
                vaultFileService.release(newFile.getId());
            }
            audit("CHECKIN", doc, kv("version", working.getDisplayVersion(), "remark", remark,
                    "fileReplaced", replaced, "fileId", replaced ? newFile.getId() : working.getPrimaryFileId()));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelCheckOut(Long docId) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            long userId = UserContext.get();
            aclService.require(userId, DOC, docId, PermBits.CHECKOUT);
            Doc doc = requireDoc(docId, tenantId);
            DocRevision rev = requireCurrentRevision(doc);
            DocIteration working = requireLatestIteration(rev);
            if (!Boolean.TRUE.equals(working.getCheckedOut())) {
                throw BizException.of(ErrorCode.DOC_NOT_CHECKED_OUT, "该文档当前未被检出，无需撤销");
            }
            if (!Objects.equals(working.getCheckedOutBy(), userId)) {
                throw BizException.of(ErrorCode.FORBIDDEN,
                        "只能由检出人撤销检出。当前检出人：" + userName(working.getCheckedOutBy()));
            }
            // 顺序同物料：先软删工作副本（释放 uk_di_latest 槽位），再恢复上一版为 latest
            int affected = iterationMapper.update(null, Wrappers.<DocIteration>lambdaUpdate()
                    .eq(DocIteration::getId, working.getId())
                    .eq(DocIteration::getCheckedOut, Boolean.TRUE)
                    .eq(DocIteration::getCheckedOutBy, userId)
                    .eq(DocIteration::getLatest, Boolean.TRUE)
                    .eq(DocIteration::getDeletedAt, 0L)
                    .set(DocIteration::getDeletedAt, System.currentTimeMillis())
                    .set(DocIteration::getLatest, Boolean.FALSE)
                    .set(DocIteration::getCheckedOut, Boolean.FALSE)
                    .set(DocIteration::getUpdatedBy, userId));
            if (affected == 0) {
                throw BizException.of(ErrorCode.DOC_NOT_CHECKED_OUT, "检出状态已变化，请刷新后重试");
            }
            if (working.getDerivedFromIterationId() != null) {
                iterationMapper.update(null, Wrappers.<DocIteration>lambdaUpdate()
                        .eq(DocIteration::getId, working.getDerivedFromIterationId())
                        .eq(DocIteration::getDeletedAt, 0L)
                        .set(DocIteration::getLatest, Boolean.TRUE)
                        .set(DocIteration::getUpdatedBy, userId));
            }
            if (working.getPrimaryFileId() != null) {
                vaultFileService.release(working.getPrimaryFileId());
            }
            audit("UNDO_CHECKOUT", doc, kv("version", working.getDisplayVersion()));
        }
    }

    // ==================================================================
    // 状态流转（UC-DOC-03）
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DocDetailVO changeState(Long docId, String toState, String comment) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            long userId = UserContext.get();
            aclService.require(userId, DOC, docId, PermBits.CHANGE_STATE);
            Doc doc = requireDoc(docId, tenantId);
            DocRevision rev = requireCurrentRevision(doc);
            String from = rev.getStateCode();
            MdLifecycleTransition t = transitionMapper.selectOne(Wrappers.<MdLifecycleTransition>lambdaQuery()
                    .eq(MdLifecycleTransition::getTemplateId, rev.getLifecycleTemplateId())
                    .eq(MdLifecycleTransition::getFromStateCode, from)
                    .eq(MdLifecycleTransition::getToStateCode, toState)
                    .last("LIMIT 1"));
            if (t == null) {
                List<String> allowed = transitionsFrom(rev).stream().map(TransitionVO::toState).toList();
                throw BizException.of(ErrorCode.LIFECYCLE_TRANSITION_DENIED,
                        "不能从 " + from + " 流转到 " + toState + "；当前可走：" + (allowed.isEmpty() ? "（终态，无）" : allowed));
            }
            DocIteration latest = requireLatestIteration(rev);
            if (Boolean.TRUE.equals(latest.getCheckedOut())) {
                // 不然会出现"审核的是 A.2，检出人随后检入改了 A.2 的文件"—— 审的和发的不是同一份
                throw BizException.of(ErrorCode.DOC_ALREADY_CHECKED_OUT,
                        "文档正被 " + userName(latest.getCheckedOutBy()) + " 检出，请先检入再流转状态");
            }
            MdLifecycleState target = statesOf(rev.getLifecycleTemplateId()).get(toState);
            if (target != null && Boolean.TRUE.equals(target.getIsReleased())) {
                // UC-DOC-07 AC-4：DOC_SIGN 开着时，必签位都要有对当前文件有效的签章才放行
                docSignatureService.requireSignedForRelease(rev.getId());
            }
            var upd = Wrappers.<DocRevision>lambdaUpdate()
                    .eq(DocRevision::getId, rev.getId())
                    .eq(DocRevision::getStateCode, from)
                    .set(DocRevision::getStateCode, toState)
                    .set(DocRevision::getUpdatedBy, userId);
            if (target != null && Boolean.TRUE.equals(target.getIsReleased())) {
                upd.set(DocRevision::getReleasedAt, LocalDateTime.now()).set(DocRevision::getReleasedBy, userId);
            }
            if (revisionMapper.update(null, upd) == 0) {
                throw BizException.of(ErrorCode.CONFLICT, "状态已被他人修改，请刷新后重试");
            }
            auditService.human("STATE_CHANGE", DOC, doc.getId(), doc.getDocNumber(),
                    kv("from", from, "to", toState, "version", latest.getDisplayVersion(), "comment", comment));

            // ★ 发布成功 = 该做受控发放了（UC-DOC-05 AC-1）。
            //   发事件而不是在这里直接调发放：发放要按策略展开若干个收件人、
            //   逐个生成受控副本，写几十行；同步做会把"点一下发布"变成一次慢请求，
            //   而失败还会让已经成功的状态流转跟着回滚 ——
            //   "图纸发布了没有"不该取决于通知系统是否健康。
            if (target != null && Boolean.TRUE.equals(target.getIsReleased())) {
                eventPublisher.publishEvent(new DocReleasedEvent(doc.getId(), rev.getId(), toState));
            }
            return assembleDetail(docId);
        }
    }

    // ==================================================================
    // 文档-物料关联
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public LinkVO linkPart(Long docId, Long partId, String linkType) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            aclService.require(UserContext.get(), DOC, docId, PermBits.UPDATE);
            Doc doc = requireDoc(docId, tenantId);
            DocPartLink link = doLink(doc, partId, linkType);
            LinkVO vo = toLinkVOs(List.of(link)).get(0);
            audit("LINK_PART", doc, kv("partNumber", vo.partNumber(), "partRevision", vo.linkedPartRevision(),
                    "linkType", link.getLinkType()));
            return vo;
        }
    }

    /** Links a document to the latest revision of a part; linking the same pair twice is rejected. */
    private DocPartLink doLink(Doc doc, Long partId, String linkType) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        aclService.require(userId, AclTargets.PART, partId, PermBits.READ);
        String type = StringUtils.hasText(linkType) ? linkType.trim().toUpperCase(Locale.ROOT) : "DESCRIBES";
        if (!LINK_TYPES.contains(type)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "关联类型只能是 " + LINK_TYPES + "：" + linkType);
        }
        Part part = partMapper.selectOne(Wrappers.<Part>lambdaQuery()
                .eq(Part::getId, partId).eq(Part::getTenantId, tenantId).eq(Part::getDeletedAt, 0L));
        if (part == null) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND, "物料不存在：" + partId);
        }
        PartRevision pr = latestPartRevision(partId);
        if (pr == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "物料 " + part.getPartNumber() + " 没有当前大版本");
        }
        long dup = linkMapper.selectCount(Wrappers.<DocPartLink>lambdaQuery()
                .eq(DocPartLink::getPartRevisionId, pr.getId()).eq(DocPartLink::getDocId, doc.getId())
                .eq(DocPartLink::getLinkType, type).eq(DocPartLink::getDeletedAt, 0L));
        if (dup > 0) {
            throw BizException.of(ErrorCode.CONFLICT,
                    "文档 " + doc.getDocNumber() + " 已以 " + type + " 关联到 " + part.getPartNumber() + " " + pr.getRevision() + " 版");
        }
        DocPartLink link = new DocPartLink();
        link.setTenantId(tenantId);
        link.setLinkType(type);
        link.setPartRevisionId(pr.getId());
        link.setDocId(doc.getId());
        link.setIsPrimary(Boolean.FALSE);
        link.setDeletedAt(0L);
        link.setCreatedBy(userId);
        link.setUpdatedBy(userId);
        linkMapper.insert(link);
        return link;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unlink(Long linkId) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            DocPartLink link = linkMapper.selectOne(Wrappers.<DocPartLink>lambdaQuery()
                    .eq(DocPartLink::getId, linkId).eq(DocPartLink::getTenantId, tenantId)
                    .eq(DocPartLink::getDeletedAt, 0L));
            if (link == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "关联不存在：" + linkId);
            }
            aclService.require(UserContext.get(), DOC, link.getDocId(), PermBits.UPDATE);
            Doc doc = requireDoc(link.getDocId(), tenantId);
            LinkVO vo = toLinkVOs(List.of(link)).get(0);
            linkMapper.update(null, Wrappers.<DocPartLink>lambdaUpdate()
                    .eq(DocPartLink::getId, linkId).eq(DocPartLink::getDeletedAt, 0L)
                    .set(DocPartLink::getDeletedAt, System.currentTimeMillis())
                    .set(DocPartLink::getUpdatedBy, UserContext.get()));
            audit("UNLINK_PART", doc, kv("partNumber", vo.partNumber(), "partRevision", vo.linkedPartRevision(),
                    "linkType", link.getLinkType()));
        }
    }

    @Override
    public List<LinkVO> linksOfPart(Long partId) {
        long userId = UserContext.get();
        aclService.require(userId, AclTargets.PART, partId, PermBits.READ);
        List<Long> revIds = partRevisionMapper.selectList(Wrappers.<PartRevision>lambdaQuery()
                        .eq(PartRevision::getPartId, partId).eq(PartRevision::getDeletedAt, 0L))
                .stream().map(PartRevision::getId).toList();
        if (revIds.isEmpty()) {
            return List.of();
        }
        List<DocPartLink> links = linkMapper.selectList(Wrappers.<DocPartLink>lambdaQuery()
                .in(DocPartLink::getPartRevisionId, revIds).eq(DocPartLink::getDeletedAt, 0L)
                .orderByAsc(DocPartLink::getId));
        // 物料可读 ≠ 文档可读：只返回当前用户能读的文档
        Map<Long, Long> bits = aclService.resolvePermBitsBatch(userId, DOC,
                links.stream().map(DocPartLink::getDocId).distinct().toList());
        return toLinkVOs(links.stream()
                .filter(l -> PermBits.has(bits.getOrDefault(l.getDocId(), 0L), PermBits.READ)).toList());
    }

    // ==================================================================
    // 批量关联与文档间引用
    // ==================================================================

    /**
     * 一份文档批量关联多个物料。
     *
     * <p>★ <b>已存在的关联跳过，不报错</b>：一次勾选 40 个物料，其中 3 个已经关联过，
     * 若因为那 3 条把整批拒掉，用户只能一个一个试 —— 那是把"幂等"做成了"必须精确"。
     * 但跳过数必须回给前端，否则用户不知道有 3 条没生效（他只会看到"成功了"）。
     *
     * <p>★ 不做"全部先删再插"：那样会丢掉原有的 linkType 与 isPrimary，
     * 且中途失败时会留下一个"关联全没了"的中间态。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public BatchLinkResult linkParts(Long docId, List<Long> partIds, String linkType) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            aclService.require(UserContext.get(), DOC, docId, PermBits.UPDATE);
            Doc doc = requireDoc(docId, tenantId);
            List<Long> ids = partIds == null ? List.of() : partIds.stream().filter(Objects::nonNull).distinct().toList();
            if (ids.isEmpty()) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "没有选择要关联的物料");
            }
            List<DocPartLink> exist = linkMapper.selectList(Wrappers.<DocPartLink>lambdaQuery()
                    .eq(DocPartLink::getDocId, docId).eq(DocPartLink::getDeletedAt, 0L));
            Set<Long> linkedParts = new java.util.HashSet<>();
            for (DocPartLink l : exist) {
                PartRevision r = partRevisionMapper.selectById(l.getPartRevisionId());
                if (r != null) {
                    linkedParts.add(r.getPartId());
                }
            }
            List<LinkVO> created = new java.util.ArrayList<>();
            int skipped = 0;
            for (Long partId : ids) {
                if (linkedParts.contains(partId)) {
                    skipped++;
                    continue;
                }
                created.add(toLinkVOs(List.of(doLink(doc, partId, linkType))).get(0));
            }
            audit("LINK_PART_BATCH", doc, kv("requested", ids.size(), "linked", created.size(),
                    "skipped", skipped, "linkType", linkType));
            return new BatchLinkResult(created.size(), skipped, created);
        }
    }

    /** 批量解除。返回实际解除条数 */
    @Override
    public int unlinkMany(List<Long> linkIds) {
        try (var scope = auditService.scope()) {
            List<Long> ids = linkIds == null ? List.of() : linkIds.stream().filter(Objects::nonNull).distinct().toList();
            if (ids.isEmpty()) {
                return 0;
            }
            int n = 0;
            for (Long id : ids) {
                try {
                    unlink(id);
                    n++;
                } catch (BizException e) {
                    // 单条失败不回滚整批：批量解除里"有一条已经被别人解除了"是常态，
                    // 因为整批失败而让人再来一遍，比少解一条更糟。失败原因逐条打日志。
                    LINK_LOG.warn("[doc] 批量解除跳过一条 linkId={}：{}", id, e.getMessage());
                }
            }
            return n;
        }
    }

    /**
     * 文档间的引用关系（双向）。
     *
     * <p>★ 两个方向都要给：只看"我引用了谁"，回答不了"改这份图纸会影响谁"；
     * 只看"谁引用了我"，回答不了"这份图打开时还缺哪些图"。
     * 它们不是一个列表的正反两面，而是两个独立的问题。
     */
    @Override
    public DocRefsVO refsOfDoc(Long docId) {
        long tenantId = TenantContext.get();
        aclService.require(UserContext.get(), DOC, docId, PermBits.READ);
        Doc doc = requireDoc(docId, tenantId);
        List<Long> revIds = revisionMapper.selectList(Wrappers.<DocRevision>lambdaQuery()
                        .eq(DocRevision::getDocId, docId).eq(DocRevision::getDeletedAt, 0L))
                .stream().map(DocRevision::getId).toList();

        List<RefLinkVO> outgoing = revIds.isEmpty() ? List.of() : toRefVOs(
                refLinkMapper.selectList(Wrappers.<DocRefLink>lambdaQuery()
                        .eq(DocRefLink::getDeletedAt, 0L)
                        .in(DocRefLink::getReferencedByDocRevisionId, revIds)
                        .orderByAsc(DocRefLink::getId)));
        List<RefLinkVO> incoming = toRefVOs(
                refLinkMapper.selectList(Wrappers.<DocRefLink>lambdaQuery()
                        .eq(DocRefLink::getDeletedAt, 0L)
                        .eq(DocRefLink::getReferencesDocId, docId)
                        .orderByAsc(DocRefLink::getId)));
        return new DocRefsVO(doc.getDocNumber(), outgoing, incoming);
    }

    @Override
    public RefLinkVO addRef(Long docId, AddRefCmd cmd) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            aclService.require(UserContext.get(), DOC, docId, PermBits.UPDATE);
            requireDoc(docId, tenantId);
            if (cmd == null || cmd.referencesDocId() == null) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "必须指定被引用的文档");
            }
            if (Objects.equals(cmd.referencesDocId(), docId)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "文档不能引用自己");
            }
            Doc target = requireDoc(cmd.referencesDocId(), tenantId);
            Long byRevId = revisionMapper.selectOne(Wrappers.<DocRevision>lambdaQuery()
                    .eq(DocRevision::getDocId, docId).eq(DocRevision::getDeletedAt, 0L)
                    .orderByDesc(DocRevision::getId).last("LIMIT 1")).getId();
            if (cmd.referencesRevisionId() != null) {
                DocRevision r = revisionMapper.selectOne(Wrappers.<DocRevision>lambdaQuery()
                        .eq(DocRevision::getId, cmd.referencesRevisionId())
                        .eq(DocRevision::getDocId, target.getId())
                        .eq(DocRevision::getDeletedAt, 0L).last("LIMIT 1"));
                if (r == null) {
                    throw BizException.of(ErrorCode.NOT_FOUND, "被引用文档没有这个版本：" + cmd.referencesRevisionId());
                }
            }
            DocRefLink row = new DocRefLink();
            row.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
            row.setTenantId(tenantId);
            row.setReferencedByDocRevisionId(byRevId);
            row.setReferencesDocId(target.getId());
            row.setReferencesRevisionId(cmd.referencesRevisionId());
            row.setReferenceType(StringUtils.hasText(cmd.referenceType())
                    ? cmd.referenceType().trim().toUpperCase(Locale.ROOT) : "DEPENDENCY");
            row.setAsStoredName(cmd.asStoredName());
            row.setDeletedAt(0L);
            refLinkMapper.insert(row);
            audit("ADD_DOC_REF", requireDoc(docId, tenantId), kv("references", target.getDocNumber()));
            return toRefVOs(List.of(row)).get(0);
        }
    }

    @Override
    public void removeRef(Long refId) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            DocRefLink row = refLinkMapper.selectOne(Wrappers.<DocRefLink>lambdaQuery()
                    .eq(DocRefLink::getId, refId).eq(DocRefLink::getDeletedAt, 0L).last("LIMIT 1"));
            if (row == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "引用不存在：" + refId);
            }
            DocRevision by = revisionMapper.selectById(row.getReferencedByDocRevisionId());
            if (by == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "引用关系损坏：找不到引用的来源版本");
            }
            aclService.require(UserContext.get(), DOC, by.getDocId(), PermBits.UPDATE);
            refLinkMapper.update(null, Wrappers.<DocRefLink>lambdaUpdate()
                    .eq(DocRefLink::getId, refId).eq(DocRefLink::getDeletedAt, 0L)
                    .set(DocRefLink::getDeletedAt, System.currentTimeMillis()));
            audit("REMOVE_DOC_REF", requireDoc(by.getDocId(), tenantId), kv("refId", refId));
        }
    }

    /** Converts document references with batch lookups. */
    private List<RefLinkVO> toRefVOs(List<DocRefLink> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<RefLinkVO> out = new java.util.ArrayList<>();
        for (DocRefLink r : rows) {
            Doc d = docMapper.selectById(r.getReferencesDocId());
            String revLabel = null;
            if (r.getReferencesRevisionId() != null) {
                DocRevision rev = revisionMapper.selectById(r.getReferencesRevisionId());
                revLabel = rev == null ? null : rev.getRevision();
            }
            out.add(new RefLinkVO(r.getId(), r.getReferencedByDocRevisionId(), r.getReferencesDocId(),
                    d == null ? null : d.getDocNumber(), d == null ? null : d.getName(),
                    revLabel, r.getReferenceType(), r.getReferencesRevisionId() != null,
                    r.getAsStoredName()));
        }
        return out;
    }

    // ==================================================================
    // 目录
    // ==================================================================

    @Override
    public List<FolderVO> folders() {
        long tenantId = TenantContext.get();
        List<Folder> rows = folderMapper.selectList(Wrappers.<Folder>lambdaQuery()
                .eq(Folder::getTenantId, tenantId).eq(Folder::getDeletedAt, 0L)
                .orderByAsc(Folder::getSortOrder).orderByAsc(Folder::getId));
        rows = visibleFolders(rows);
        Map<Long, Long> counts = new HashMap<>();
        docMapper.selectMaps(Wrappers.<Doc>query()
                        .select("folder_id AS fid", "COUNT(*) AS cnt")
                        .eq("tenant_id", tenantId).eq("deleted_at", 0).isNotNull("folder_id")
                        .groupBy("folder_id"))
                .forEach(m -> counts.put(((Number) m.get("fid")).longValue(), ((Number) m.get("cnt")).longValue()));
        return rows.stream().map(f -> new FolderVO(f.getId(), f.getName(), f.getParentId(), f.getFolderType(),
                f.getSortOrder(), counts.getOrDefault(f.getId(), 0L))).toList();
    }

    /**
     * Folders the user may read. Without a tenant-wide right these are the granted folders, plus the ones
     * above them so that the tree stays connected.
     */
    private List<Folder> visibleFolders(List<Folder> all) {
        long userId = UserContext.get();
        if (PermBits.has(aclService.containerPermBits(userId), PermBits.READ)) {
            return all;
        }
        Set<Long> visible = new HashSet<>(aclService.grantedTargetIds(userId, AclTargets.FOLDER, PermBits.READ));
        if (visible.isEmpty()) {
            aclService.requireDomainPerm(userId, AclTargets.FOLDER, PermBits.READ);
        }
        Map<Long, Long> parents = new HashMap<>();
        all.forEach(f -> parents.put(f.getId(), f.getParentId()));
        for (Long id : List.copyOf(visible)) {
            for (Long up = parents.get(id); up != null && visible.add(up); up = parents.get(up)) {
                // adding is the work
            }
        }
        return all.stream().filter(f -> visible.contains(f.getId())).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FolderVO renameFolder(Long folderId, String name) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            long userId = UserContext.get();
            aclService.require(userId, AclTargets.FOLDER, folderId, PermBits.UPDATE);
            Folder f = requireFolderEntity(folderId, tenantId);
            requireMutable(f);
            if (!StringUtils.hasText(name)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "目录名称不能为空");
            }
            String newName = name.trim();
            long dup = folderMapper.selectCount(Wrappers.<Folder>lambdaQuery()
                    .eq(Folder::getTenantId, tenantId).eq(Folder::getDeletedAt, 0L)
                    .ne(Folder::getId, folderId)
                    .eq(Folder::getName, newName)
                    .isNull(f.getParentId() == null, Folder::getParentId)
                    .eq(f.getParentId() != null, Folder::getParentId, f.getParentId()));
            if (dup > 0) {
                throw BizException.of(ErrorCode.CONFLICT, "同一层级下已有目录「" + newName + "」");
            }
            String old = f.getName();
            f.setName(newName);
            f.setUpdatedBy(userId);
            folderMapper.updateById(f);
            auditService.human("UPDATE", AclTargets.FOLDER, folderId, newName, kv("oldName", old));
            return new FolderVO(f.getId(), f.getName(), f.getParentId(), f.getFolderType(),
                    f.getSortOrder(), 0);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FolderVO moveFolder(Long folderId, Long parentId) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            long userId = UserContext.get();
            aclService.require(userId, AclTargets.FOLDER, folderId, PermBits.UPDATE);
            Folder f = requireFolderEntity(folderId, tenantId);
            requireMutable(f);

            if (parentId != null) {
                if (parentId.equals(folderId)) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, "不能把目录移到它自己下面");
                }
                Folder p = requireFolderEntity(parentId, tenantId);
                requireMutable(p);
                // ★★ 实时防环：沿 parent 链往上走，遇到自己就是环。
                //    读侧检测到环再报错已经晚了 —— 按 parent_id 递归展开的地方
                //    （目录树、归属统计）会先无限递归到栈溢出，
                //    而复现的人只会看到一个 500，看不出是目录被移成了一个圈。
                Long cur = p.getParentId();
                int guard = 0;
                while (cur != null && guard++ < 1000) {
                    if (cur.equals(folderId)) {
                        throw BizException.of(ErrorCode.CONFLICT,
                                "不能把目录移到它自己的子孙下面（会形成环，"
                                        + "之后所有按 parent_id 递归展开的地方都会无限递归）");
                    }
                    Folder up = folderMapper.selectById(cur);
                    cur = up == null ? null : up.getParentId();
                }
                if (guard >= 1000) {
                    throw BizException.of(ErrorCode.CONFLICT,
                            "目录层级过深或已存在环，拒绝移动（请检查现有目录的 parent_id 链）");
                }
            }

            // Subfolders inherit rights, so putting a tree somewhere is as much as creating it there.
            aclService.require(userId, AclTargets.FOLDER, parentId == null ? 0L : parentId, PermBits.CREATE);
            Long oldParent = f.getParentId();
            f.setParentId(parentId);
            f.setUpdatedBy(userId);
            folderMapper.updateById(f);
            auditService.human("MOVE", AclTargets.FOLDER, folderId, f.getName(),
                    kv("oldParentId", oldParent, "newParentId", parentId));
            return new FolderVO(f.getId(), f.getName(), f.getParentId(), f.getFolderType(),
                    f.getSortOrder(), 0);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteFolder(Long folderId) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            long userId = UserContext.get();
            aclService.require(userId, AclTargets.FOLDER, folderId, PermBits.DELETE);
            Folder f = requireFolderEntity(folderId, tenantId);
            requireMutable(f);

            long docs = docMapper.selectCount(Wrappers.<Doc>lambdaQuery()
                    .eq(Doc::getTenantId, tenantId).eq(Doc::getDeletedAt, 0L)
                    .eq(Doc::getFolderId, folderId));
            if (docs > 0) {
                throw BizException.of(ErrorCode.CONFLICT,
                        "目录下还有 " + docs + " 份文档，不能删除。请先把文档移走 —— "
                                + "文档是主数据，删一个目录顺手带走几十份图纸这种事，"
                                + "不该由树控件上的一个删除键触发");
            }
            long kids = folderMapper.selectCount(Wrappers.<Folder>lambdaQuery()
                    .eq(Folder::getTenantId, tenantId).eq(Folder::getDeletedAt, 0L)
                    .eq(Folder::getParentId, folderId));
            if (kids > 0) {
                throw BizException.of(ErrorCode.CONFLICT,
                        "目录下还有 " + kids + " 个子目录，请先删除子目录");
            }
            f.setDeletedAt(System.currentTimeMillis());
            f.setUpdatedBy(userId);
            folderMapper.updateById(f);
            auditService.human("DELETE", AclTargets.FOLDER, folderId, f.getName(),
                    kv("docCount", 0, "childCount", 0));
        }
    }

    /** 系统目录不可改：它是规则识别的落点，动了之后"文件该归到哪"就指向不存在的目录 */
    private void requireMutable(Folder f) {
        if ("SYSTEM".equalsIgnoreCase(f.getFolderType())) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "系统目录不可改名 / 移动 / 删除：「" + f.getName()
                            + "」。它是规则识别（recognize）的落点，动了之后「文件应该归到哪」这条规则就指向一个不存在的目录");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FolderVO createFolder(String name, Long parentId) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            long userId = UserContext.get();
            aclService.require(userId, AclTargets.FOLDER, parentId == null ? 0L : parentId, PermBits.CREATE);
            if (!StringUtils.hasText(name)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "目录名称不能为空");
            }
            if (parentId != null) {
                requireFolder(parentId, tenantId);
            }
            long dup = folderMapper.selectCount(Wrappers.<Folder>lambdaQuery()
                    .eq(Folder::getTenantId, tenantId).eq(Folder::getDeletedAt, 0L)
                    .eq(Folder::getName, name.trim())
                    .isNull(parentId == null, Folder::getParentId)
                    .eq(parentId != null, Folder::getParentId, parentId));
            if (dup > 0) {
                throw BizException.of(ErrorCode.CONFLICT, "同一层级下已有目录「" + name.trim() + "」");
            }
            Folder f = new Folder();
            f.setTenantId(tenantId);
            f.setParentId(parentId);
            f.setName(name.trim());
            f.setFolderType("USER");
            f.setSortOrder(100);
            f.setDeletedAt(0L);
            f.setCreatedBy(userId);
            f.setUpdatedBy(userId);
            folderMapper.insert(f);
            auditService.human("CREATE", AclTargets.FOLDER, f.getId(), f.getName(), kv("parentId", parentId));
            return new FolderVO(f.getId(), f.getName(), parentId, "USER", 100, 0);
        }
    }

    // ==================================================================
    // 版本清单（受控发放 / 打印管控选版用）
    // ==================================================================

    @Override
    public List<RevisionBriefVO> revisions(Long docId) {
        long tenantId = TenantContext.get();
        aclService.require(UserContext.get(), DOC, docId, PermBits.READ);
        requireDoc(docId, tenantId);
        // ★ 只给未删除的版本：发放/打印都锁版本，列出一个已删版本会让用户选中它，
        //   然后在一个不存在的对象上建副本 —— 而"发放成功但副本指向空"是最难排查的一类坏数据。
        List<DocRevision> rows = revisionMapper.selectList(Wrappers.<DocRevision>lambdaQuery()
                .eq(DocRevision::getDocId, docId).eq(DocRevision::getDeletedAt, 0L)
                .orderByDesc(DocRevision::getId));
        return rows.stream()
                .map(r -> new RevisionBriefVO(r.getId(), r.getRevision(), r.getStateCode(),
                        r.getSecurityLevelCode(), r.getLatest(), r.getReleasedAt()))
                .toList();
    }

    // ==================================================================
    // 识别（AI 原生入口：预填，人确认）
    // ==================================================================

    @Override
    public RecognizeVO recognize(Long fileId) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        aclService.requireDomainPerm(userId, DOC, PermBits.READ);
        VaultFile f = vaultFileService.require(fileId);
        String fileName = f.getFileName() == null ? "" : f.getFileName();
        int dot = fileName.lastIndexOf('.');
        String stem = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = vaultFileService.extOf(fileName);
        List<String> notes = new ArrayList<>();

        // 1) 文件名里的编码片段 → 按物料编码 / 图号查真实物料（不猜：查不到就不报）
        Set<String> tokens = new LinkedHashSet<>();
        Matcher m = CODE_TOKEN.matcher(stem);
        while (m.find()) {
            tokens.add(m.group());
        }
        List<PartCandidate> parts = new ArrayList<>();
        Set<String> matchedTokens = new LinkedHashSet<>();
        if (!tokens.isEmpty()) {
            List<Part> hits = partMapper.selectList(Wrappers.<Part>lambdaQuery()
                    .eq(Part::getTenantId, tenantId).eq(Part::getDeletedAt, 0L)
                    .and(x -> x.in(Part::getPartNumber, tokens).or().in(Part::getDrawingNo, tokens))
                    .last("LIMIT 10"));
            Map<Long, Long> bits = aclService.resolvePermBitsBatch(userId, AclTargets.PART,
                    hits.stream().map(Part::getId).toList());
            for (Part p : hits) {
                if (!PermBits.has(bits.getOrDefault(p.getId(), 0L), PermBits.READ)) {
                    continue;
                }
                String by = tokens.contains(p.getPartNumber()) ? "物料编码" : "图号";
                String tok = tokens.contains(p.getPartNumber()) ? p.getPartNumber() : p.getDrawingNo();
                matchedTokens.add(tok);
                parts.add(new PartCandidate(p.getId(), p.getPartNumber(), p.getName(), by));
                notes.add("文件名中的「" + tok + "」命中" + by + " → " + p.getPartNumber() + " " + p.getName());
            }
        }
        // 1b) 文件正文（PDF 文字层 / 纯文本）：标题栏里带标签的图号优先，其次正文里像编码的片段。
        //     同样只认库里真实存在的物料，不猜；扫描件读不到文字时如实说明（图像识别尚未启用）。
        String titleName = null;
        FileTextService.Extracted ex = null;
        try {
            ex = fileTextService.extract(fileId);
        } catch (BizException ignored) {
            // 没有文件读权限 → 只按文件名识别，不因为读正文失败而整个识别失败
        }
        if (ex != null && ex.hasText()) {
            String body = ex.text();
            Set<String> labeled = new LinkedHashSet<>();
            Matcher tm = TB_CODE.matcher(body);
            while (tm.find()) {
                labeled.add(tm.group(2));
            }
            Matcher nm = TB_NAME.matcher(body);
            if (nm.find()) {
                titleName = nm.group(2);
            }
            Set<String> bodyTokens = new LinkedHashSet<>(labeled);
            Matcher bm = CODE_TOKEN.matcher(body.length() > 20000 ? body.substring(0, 20000) : body);
            while (bm.find() && bodyTokens.size() < 300) {
                bodyTokens.add(bm.group());
            }
            bodyTokens.removeAll(matchedTokens);
            Set<Long> already = new LinkedHashSet<>();
            parts.forEach(pc -> already.add(pc.partId()));
            if (!bodyTokens.isEmpty()) {
                List<Part> hits = partMapper.selectList(Wrappers.<Part>lambdaQuery()
                        .eq(Part::getTenantId, tenantId).eq(Part::getDeletedAt, 0L)
                        .and(x -> x.in(Part::getPartNumber, bodyTokens).or().in(Part::getDrawingNo, bodyTokens))
                        .last("LIMIT 10"));
                Map<Long, Long> bits = aclService.resolvePermBitsBatch(userId, AclTargets.PART,
                        hits.stream().map(Part::getId).toList());
                for (Part p : hits) {
                    if (already.contains(p.getId()) || !PermBits.has(bits.getOrDefault(p.getId(), 0L), PermBits.READ)) {
                        continue;
                    }
                    boolean byNumber = bodyTokens.contains(p.getPartNumber());
                    String tok = byNumber ? p.getPartNumber() : p.getDrawingNo();
                    String where = labeled.contains(tok) ? "标题栏" : "正文";
                    parts.add(new PartCandidate(p.getId(), p.getPartNumber(), p.getName(),
                            (byNumber ? "物料编码" : "图号") + "（" + where + "）"));
                    notes.add(ex.note() + "：" + where + "中的「" + tok + "」命中" + (byNumber ? "物料编码" : "图号")
                            + " → " + p.getPartNumber() + " " + p.getName());
                }
            }
            Set<String> hitCodes = new LinkedHashSet<>();
            parts.forEach(pc -> hitCodes.add(pc.partNumber()));
            Set<String> missing = new LinkedHashSet<>(labeled);
            missing.removeAll(hitCodes);
            if (!missing.isEmpty() && parts.stream().noneMatch(pc -> pc.matchedBy().contains("标题栏"))) {
                notes.add("标题栏写的图号 " + missing + " 在库里没有对应物料（可能是新件：先建物料再关联）");
            }
        } else if (ex != null && ex.supported()) {
            notes.add(ex.note());
        }
        if (parts.isEmpty()) {
            notes.add(tokens.isEmpty() ? "文件名中没有像编码的片段，未建议关联物料"
                    : "文件名中的 " + tokens + " 没有命中任何物料编码 / 图号，未建议关联物料");
        }

        // 2) 名称：去掉已命中的编码与分隔符；去完为空就用"物料名 + 类型"
        String name = stem;
        for (String tok : matchedTokens) {
            name = name.replace(tok, " ");
        }
        name = name.replaceAll("[_\\-\\s]+", " ").trim();
        // 文件名去掉编码后啥也不剩（如 "DEMO-1110.pdf"）而标题栏有名称 → 用标题栏的
        if ((name.isEmpty() || name.matches("[0-9.\\s]+")) && titleName != null) {
            name = titleName;
            notes.add("名称取自标题栏「" + titleName + "」");
        }

        // 3) 类型：扩展名决定；PDF 两可 —— 命中了物料按图纸，否则按规格书，并在说明里讲清楚
        String typeCode;
        if (DRAWING_EXT.contains(ext)) {
            typeCode = "DRAWING";
            notes.add("扩展名 ." + ext + " → 工程图纸");
        } else if (SPEC_EXT.contains(ext)) {
            typeCode = "SPEC";
            notes.add("扩展名 ." + ext + " → 规格书");
        } else if ("pdf".equals(ext)) {
            typeCode = parts.isEmpty() ? "SPEC" : "DRAWING";
            notes.add("PDF 可能是图纸也可能是文件：" + (parts.isEmpty() ? "未命中物料，按规格书建议" : "命中了物料，按工程图纸建议"));
        } else {
            typeCode = "SPEC";
            notes.add("扩展名 ." + (ext == null ? "（无）" : ext) + " 未登记，按规格书建议，请确认");
        }
        MdTypeDefinition type = typeMapper.selectOne(Wrappers.<MdTypeDefinition>lambdaQuery()
                .eq(MdTypeDefinition::getTenantId, tenantId).eq(MdTypeDefinition::getTypeCode, typeCode)
                .eq(MdTypeDefinition::getDeletedAt, 0L).last("LIMIT 1"));
        if (!StringUtils.hasText(name)) {
            name = parts.isEmpty() ? stem : parts.get(0).name() + (type == null ? "" : " " + type.getName());
        }

        // 4) 目录：同类型已有文档最多的目录（"大家把这类文件放哪"），没有历史就不建议
        Long folderId = null;
        String folderName = null;
        if (type != null) {
            List<Map<String, Object>> top = docMapper.selectMaps(Wrappers.<Doc>query()
                    .select("folder_id AS fid", "COUNT(*) AS cnt")
                    .eq("tenant_id", tenantId).eq("deleted_at", 0).eq("type_id", type.getId())
                    .isNotNull("folder_id").groupBy("folder_id").orderByDesc("cnt").last("LIMIT 1"));
            if (!top.isEmpty()) {
                folderId = ((Number) top.get(0).get("fid")).longValue();
                Folder fd = folderMapper.selectById(folderId);
                folderName = fd == null ? null : fd.getName();
                notes.add("同类型文档最多放在「" + folderName + "」");
            }
        }
        return new RecognizeVO(fileName, name, type == null ? null : type.getId(),
                type == null ? null : type.getName(), folderId, folderName, parts, notes);
    }

    // ==================================================================
    // 内部
    // ==================================================================

    private void audit(String action, Doc doc, Map<String, Object> after) {
        auditService.human(action, DOC, doc.getId(), doc.getDocNumber(), after);
    }

    private Doc requireDoc(Long docId, long tenantId) {
        if (docId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "文档 id 不能为空");
        }
        Doc doc = docMapper.selectOne(Wrappers.<Doc>lambdaQuery()
                .eq(Doc::getId, docId).eq(Doc::getTenantId, tenantId).eq(Doc::getDeletedAt, 0L));
        if (doc == null) {
            throw BizException.of(ErrorCode.DOC_NOT_FOUND, "文档不存在：" + docId);
        }
        return doc;
    }

    private void requireFolder(Long folderId, long tenantId) {
        requireFolderEntity(folderId, tenantId);
    }

    private Folder requireFolderEntity(Long folderId, long tenantId) {
        Folder f = folderId == null ? null : folderMapper.selectOne(Wrappers.<Folder>lambdaQuery()
                .eq(Folder::getId, folderId).eq(Folder::getTenantId, tenantId)
                .eq(Folder::getDeletedAt, 0L));
        if (f == null) {
            throw BizException.of(ErrorCode.FOLDER_NOT_FOUND, "目录不存在：" + folderId);
        }
        return f;
    }

    private MdTypeDefinition requireDocType(Long typeId, long tenantId) {
        MdTypeDefinition type = typeId == null ? null : typeMapper.selectById(typeId);
        MdTypeDefinition root = type == null || type.getParentId() == null ? null : typeMapper.selectById(type.getParentId());
        if (type == null || !Boolean.TRUE.equals(type.getEnabled()) || !Objects.equals(type.getTenantId(), tenantId)
                || root == null || !"DOCUMENT".equals(root.getTypeCode())) {
            throw BizException.of(ErrorCode.DOC_TYPE_NOT_FOUND, "文档类型不存在、已停用或不是文档类型：" + typeId);
        }
        return type;
    }

    // ------------------------------------------------------------------ 变更执行升版（UC-CHG-04 文档侧）

    @Override
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public DocRevision reviseForChange(Long docRevisionId, Long changeId, String changeNo) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        DocRevision current = docRevisionId == null ? null : revisionMapper.selectById(docRevisionId);
        if (current == null || !Objects.equals(current.getTenantId(), tenantId) || current.getDeletedAt() != 0L) {
            // 与物料侧同一个真实失败点：影响项指向的版本已不存在 —— 抛出去让整批执行回滚
            throw BizException.of(ErrorCode.CHANGE_TARGET_NOT_FOUND,
                    "影响项指向的版本不存在：DOC_REVISION/" + docRevisionId);
        }
        Doc doc = requireDoc(current.getDocId(), tenantId);
        if (!Boolean.TRUE.equals(current.getLatest())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "文档 " + doc.getDocNumber() + " 的 " + current.getRevision()
                    + " 版已不是最新版本，不能再从它升版（评估之后有人先升过了）");
        }
        DocIteration last = requireLatestIteration(current);
        if (Boolean.TRUE.equals(last.getCheckedOut())) {
            // 升版会以"最后一个小版本"为底：有人检出着，那份改动会在检入时落到旧版上，等于丢了
            throw BizException.of(ErrorCode.PARAM_INVALID, "文档 " + doc.getDocNumber() + " 正被检出，先检入再执行变更");
        }
        String nextLetter = nextRevisionLetter(current.getRevision());
        if (nextLetter == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "大版本已到 " + current.getRevision() + "，超出单字母序列");
        }
        // latest 不变式：先降旧，再插新（顺序反了会撞唯一键，同物料侧）
        int dropped = revisionMapper.update(null, Wrappers.<DocRevision>lambdaUpdate()
                .eq(DocRevision::getId, current.getId()).eq(DocRevision::getLatest, Boolean.TRUE)
                .set(DocRevision::getLatest, Boolean.FALSE));
        if (dropped != 1) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "升版时发现最新版本标记已被并发修改，请刷新后重试");
        }
        DocRevision next = new DocRevision();
        next.setTenantId(tenantId);
        next.setDocId(doc.getId());
        next.setRevision(nextLetter);
        next.setSecurityLevelCode(current.getSecurityLevelCode());
        next.setLifecycleTemplateId(current.getLifecycleTemplateId());
        next.setStateCode(current.getStateCode());
        next.setLatest(Boolean.TRUE);
        next.setChangeOrderId(changeId);
        next.setDescription("变更单 " + changeNo + " 升版");
        next.setDeletedAt(0L);
        next.setCreatedBy(userId);
        next.setUpdatedBy(userId);
        revisionMapper.insert(next);

        DocIteration it = new DocIteration();
        it.setTenantId(tenantId);
        it.setDocRevisionId(next.getId());
        it.setIteration(1);
        it.setDisplayVersion(nextLetter + ".1");
        it.setCheckedOut(Boolean.FALSE);
        it.setLatest(Boolean.TRUE);
        // 带着旧版最后一个小版本的文件与标题栏出生：升版不改内容
        it.setPrimaryFileId(last.getPrimaryFileId());
        it.setDerivedFromIterationId(last.getId());
        it.setCadTool(last.getCadTool());
        it.setCadNativeName(last.getCadNativeName());
        it.setSheetSize(last.getSheetSize());
        it.setSheetCount(last.getSheetCount());
        it.setScale(last.getScale());
        it.setAuthor(last.getAuthor());
        it.setMaterial(last.getMaterial());
        it.setWeight(last.getWeight());
        it.setIsLightweightReady(last.getIsLightweightReady());
        it.setRemark("由 " + last.getDisplayVersion() + " 升版");
        it.setDeletedAt(0L);
        it.setCreatedBy(userId);
        it.setUpdatedBy(userId);
        iterationMapper.insert(it);

        // ★ 物料关联不复制：文档层关联（doc_revision_id 为空）本来就跟着文档走；
        //   锁定到某个大版本的关联是**有意锁定**，与 UC-DOC-01 AC-2"不自动跟随"同一语义 ——
        //   要挂到 B 版是人的判断。uk_dpl（物料版本 + 文档 + 类型）也不允许同一对再挂一条。

        auditService.human("CHANGE_REVISE", "DOC_REVISION", next.getId(), doc.getDocNumber(),
                kv("from", current.getRevision(), "to", nextLetter, "changeNo", changeNo));
        return next;
    }

    private static String nextRevisionLetter(String current) {
        if (current == null || current.length() != 1) {
            return null;
        }
        char c = current.charAt(0);
        return c < 'A' || c >= 'Z' ? null : String.valueOf((char) (c + 1));
    }

    private DocRevision requireCurrentRevision(Doc doc) {
        DocRevision rev = revisionMapper.selectOne(Wrappers.<DocRevision>lambdaQuery()
                .eq(DocRevision::getDocId, doc.getId()).eq(DocRevision::getLatest, Boolean.TRUE)
                .eq(DocRevision::getDeletedAt, 0L));
        if (rev == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "文档 " + doc.getDocNumber() + " 没有当前大版本（数据异常）");
        }
        return rev;
    }

    private DocIteration requireLatestIteration(DocRevision rev) {
        DocIteration it = iterationMapper.selectOne(Wrappers.<DocIteration>lambdaQuery()
                .eq(DocIteration::getDocRevisionId, rev.getId()).eq(DocIteration::getLatest, Boolean.TRUE)
                .eq(DocIteration::getDeletedAt, 0L));
        if (it == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "大版本 " + rev.getRevision() + " 下没有当前小版本（数据异常）");
        }
        return it;
    }

    private MdLifecycleTemplate templateOf(DocRevision rev) {
        return templateMapper.selectById(rev.getLifecycleTemplateId());
    }

    private Map<String, MdLifecycleState> statesOf(Long templateId) {
        return stateMapper.selectList(Wrappers.<MdLifecycleState>lambdaQuery()
                        .eq(MdLifecycleState::getTemplateId, templateId))
                .stream().collect(Collectors.toMap(MdLifecycleState::getStateCode, Function.identity(), (a, b) -> a));
    }

    private void requireNotFrozen(Doc doc, DocRevision rev, String what) {
        MdLifecycleState s = statesOf(rev.getLifecycleTemplateId()).get(rev.getStateCode());
        if (s != null && Boolean.TRUE.equals(s.getIsFrozen())) {
            throw BizException.of(ErrorCode.DOC_FROZEN,
                    "文档 " + doc.getDocNumber() + " 处于「" + s.getDisplayName() + "」，不能" + what
                            + (Boolean.TRUE.equals(s.getIsReleased()) ? "；已发布文档的修改请走变更单" : ""));
        }
    }

    private PartRevision latestPartRevision(Long partId) {
        return partRevisionMapper.selectOne(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getPartId, partId).eq(PartRevision::getViewCode, PART_VIEW)
                .eq(PartRevision::getLatest, Boolean.TRUE).eq(PartRevision::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    /** 批量把文档行补成 VO：类型 / 目录 / 当前版本 / 状态 / 文件 / 人名，全部按批取，不在循环里查 */
    private List<DocVO> toVOs(List<Doc> docs) {
        if (docs.isEmpty()) {
            return List.of();
        }
        List<Long> ids = docs.stream().map(Doc::getId).toList();
        Map<Long, DocRevision> revs = revisionMapper.selectList(Wrappers.<DocRevision>lambdaQuery()
                        .in(DocRevision::getDocId, ids).eq(DocRevision::getLatest, Boolean.TRUE)
                        .eq(DocRevision::getDeletedAt, 0L))
                .stream().collect(Collectors.toMap(DocRevision::getDocId, Function.identity(), (a, b) -> a));
        Map<Long, DocIteration> its = revs.isEmpty() ? Map.of()
                : iterationMapper.selectList(Wrappers.<DocIteration>lambdaQuery()
                        .in(DocIteration::getDocRevisionId, revs.values().stream().map(DocRevision::getId).toList())
                        .eq(DocIteration::getLatest, Boolean.TRUE).eq(DocIteration::getDeletedAt, 0L))
                .stream().collect(Collectors.toMap(DocIteration::getDocRevisionId, Function.identity(), (a, b) -> a));
        Map<Long, MdTypeDefinition> types = byId(typeMapper, docs.stream().map(Doc::getTypeId).toList(),
                MdTypeDefinition::getId);
        Map<Long, Folder> folders = byId(folderMapper, docs.stream().map(Doc::getFolderId).toList(), Folder::getId);
        Map<Long, VaultFile> files = loadFiles(its.values().stream().map(DocIteration::getPrimaryFileId).toList());
        Map<String, MdLifecycleState> stateNames = new HashMap<>();
        revs.values().stream().map(DocRevision::getLifecycleTemplateId).distinct()
                .forEach(t -> statesOf(t).forEach((k, v) -> stateNames.put(t + ":" + k, v)));
        List<Long> people = new ArrayList<>();
        docs.forEach(d -> people.add(d.getCreatedBy()));
        its.values().forEach(i -> people.add(i.getCheckedOutBy()));
        Map<Long, String> names = userNames(people);

        List<DocVO> out = new ArrayList<>(docs.size());
        for (Doc d : docs) {
            DocRevision r = revs.get(d.getId());
            DocIteration it = r == null ? null : its.get(r.getId());
            MdTypeDefinition t = types.get(d.getTypeId());
            Folder fd = d.getFolderId() == null ? null : folders.get(d.getFolderId());
            VaultFile f = it == null ? null : files.get(it.getPrimaryFileId());
            MdLifecycleState st = r == null ? null : stateNames.get(r.getLifecycleTemplateId() + ":" + r.getStateCode());
            boolean co = it != null && Boolean.TRUE.equals(it.getCheckedOut());
            out.add(new DocVO(d.getId(), d.getDocNumber(), d.getName(), d.getTypeId(), t == null ? null : t.getName(),
                    d.getDocCategory(), d.getFolderId(), fd == null ? null : fd.getName(),
                    r == null ? null : r.getRevision(), it == null ? null : it.getDisplayVersion(),
                    r == null ? null : r.getStateCode(), st == null ? null : st.getDisplayName(),
                    st != null && Boolean.TRUE.equals(st.getIsFrozen()), co,
                    co ? it.getCheckedOutBy() : null, co ? names.get(it.getCheckedOutBy()) : null,
                    f == null ? null : f.getId(), f == null ? null : f.getFileName(),
                    f == null ? null : f.getFileSize(), d.getSecurityLevelCode(),
                    d.getCreatedAt(), names.get(d.getCreatedBy()), d.getUpdatedAt()));
        }
        return out;
    }

    /** Converts part links with batch lookups. */
    private List<LinkVO> toLinkVOs(List<DocPartLink> links) {
        if (links.isEmpty()) {
            return List.of();
        }
        Map<Long, PartRevision> prs = byId(partRevisionMapper,
                links.stream().map(DocPartLink::getPartRevisionId).toList(), PartRevision::getId);
        Map<Long, Part> parts = byId(partMapper, prs.values().stream().map(PartRevision::getPartId).toList(),
                Part::getId);
        Map<Long, String> latestRev = new HashMap<>();
        if (!parts.isEmpty()) {
            partRevisionMapper.selectList(Wrappers.<PartRevision>lambdaQuery()
                            .in(PartRevision::getPartId, parts.keySet()).eq(PartRevision::getViewCode, PART_VIEW)
                            .eq(PartRevision::getLatest, Boolean.TRUE).eq(PartRevision::getDeletedAt, 0L))
                    .forEach(r -> latestRev.put(r.getPartId(), r.getRevision()));
        }
        Map<Long, Doc> docs = byId(docMapper, links.stream().map(DocPartLink::getDocId).toList(), Doc::getId);
        Map<Long, DocVO> docVos = toVOs(new ArrayList<>(docs.values())).stream()
                .collect(Collectors.toMap(DocVO::id, Function.identity()));
        List<LinkVO> out = new ArrayList<>();
        for (DocPartLink l : links) {
            PartRevision pr = prs.get(l.getPartRevisionId());
            Part p = pr == null ? null : parts.get(pr.getPartId());
            DocVO dv = docVos.get(l.getDocId());
            String latest = p == null ? null : latestRev.get(p.getId());
            out.add(new LinkVO(l.getId(), l.getLinkType(), l.getDocId(), dv == null ? null : dv.docNumber(),
                    dv == null ? null : dv.name(), dv == null ? null : dv.version(),
                    dv == null ? null : dv.stateName(), p == null ? null : p.getId(),
                    p == null ? null : p.getPartNumber(), p == null ? null : p.getName(),
                    pr == null ? null : pr.getRevision(), latest,
                    pr != null && latest != null && !latest.equals(pr.getRevision())));
        }
        return out;
    }

    private Map<Long, VaultFile> loadFiles(Collection<Long> ids) {
        Map<Long, VaultFile> out = new HashMap<>();
        ids.stream().filter(Objects::nonNull).distinct().forEach(id -> {
            try {
                out.put(id, vaultFileService.require(id));
            } catch (BizException ignored) {
                // 文件元数据缺失按"无文件"展示；巡检另有报警，不让一个坏引用拖垮整页
            }
        });
        return out;
    }

    private static <T> Map<Long, T> byId(com.baomidou.mybatisplus.core.mapper.BaseMapper<T> mapper,
                                         Collection<Long> ids, Function<T, Long> key) {
        List<Long> distinct = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        return mapper.selectBatchIds(distinct).stream().collect(Collectors.toMap(key, Function.identity(), (a, b) -> a));
    }

    private Map<Long, String> userNames(Collection<Long> ids) {
        Map<Long, String> out = new LinkedHashMap<>();
        byId(userMapper, ids, SysUser::getId).forEach((id, u) ->
                out.put(id, StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : u.getUsername()));
        return out;
    }

    private String userName(Long id) {
        if (id == null) {
            return null;
        }
        return userNames(List.of(id)).getOrDefault(id, "用户#" + id);
    }
}
