package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.ChangeNotice;
import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.aiplm.plm.core.domain.ChangeNoticeRecipient;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.DocPartLink;
import com.aiplm.plm.core.domain.DocRevision;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.domain.SysNotifyGroup;
import com.aiplm.plm.core.domain.SysRole;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.dto.ChangeNoticeVO;
import com.aiplm.plm.core.dto.SaveNoticeCmd;
import com.aiplm.plm.core.mapper.ChangeAffectedItemMapper;
import com.aiplm.plm.core.mapper.ChangeItemMapper;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.DocPartLinkMapper;
import com.aiplm.plm.core.mapper.DocRevisionMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.mapper.ChangeNoticeMapper;
import com.aiplm.plm.core.mapper.ChangeNoticeRecipientMapper;
import com.aiplm.plm.core.mapper.SysNotifyGroupMapper;
import com.aiplm.plm.core.mapper.SysRoleMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.mapper.SysUserRoleMapper;
import com.aiplm.plm.core.plugin.PluginRegistry;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.ChangeNoticeService;
import com.aiplm.plm.core.service.NotifyGroupService;
import com.aiplm.plm.core.service.NumberGeneratorService;
import com.aiplm.plm.core.spi.NotifyChannelSpi;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * 变更通知单。
 *
 * <p><b>★ 通知单必须挂在 ECO 上，不能挂在 ECR 上</b>：
 * ECR 是"我想改"，ECO 是"已经决定这么改"。
 * 在 ECR 阶段就发通知单，发出去的是一份可能不会发生的变更 ——
 * 而收件人那边已经开始备料了。这是最贵的一种"早通知"。
 *
 * <p><b>★★ 发布失败不回滚整张单</b>（AC-7）：
 * 一条收件人发送失败，失败原因要留在那一行上（FAILED + failReason），
 * 其余照常发出。整单回滚的结果是"什么都没发出去，且没人知道为什么" ——
 * 而部分失败才是现实里最常见的形态（一个账号停用了、一个邮箱写错了）。
 *
 * <p><b>★ 通道降级要说出来</b>（AC-6）：请求邮件但没有可用的 NOTIFY_CHANNEL 实现时，
 * 退回站内签收而不是报错 —— 站内是永远可用的保底通道。
 * 但降级必须进响应的 warnings 和审计：静默降级的结果是签发人以为发了邮件。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChangeNoticeServiceImpl implements ChangeNoticeService {

    private static final String CAP = "CHG_NOTICE";
    private static final String PLUGIN_TYPE = "NOTIFY_CHANNEL";
    private static final String CH_SYSTEM = "SYSTEM";
    /** 需要插件才能真发出去的通道；SYSTEM / PRINT 不需要 */
    private static final Set<String> PLUGIN_CHANNELS = Set.of("EMAIL", "OA");
    private static final Set<String> CHANNELS = Set.of(CH_SYSTEM, "EMAIL", "OA", "PRINT");
    /** RECALL = 受控副本回收通知（ECO 关闭后系统发出，UC-DOC-05 AC-4） */
    private static final Set<String> NOTICE_TYPES = Set.of("EXECUTED", "PENDING", "PLANNED", "RECALL");
    /** EXECUTED（执行通知）只能在 ECO 真的执行之后发：没执行就说"已执行"是一张假通知 */
    private static final Set<String> EXECUTED_STATES = Set.of("IMPLEMENTING", "VERIFYING", "CLOSED");

    private static final String STATE_DRAFT = "DRAFT";
    private static final String STATE_ISSUED = "ISSUED";
    private static final String STATE_PARTIAL = "PARTIAL";
    private static final String STATE_CLOSED = "CLOSED";
    private static final String ACK_PENDING = "PENDING";
    private static final String ACK_SENT = "SENT";
    private static final String ACK_READ = "READ";
    private static final String ACK_ACKED = "ACKED";
    private static final String ACK_FAILED = "FAILED";

    private final ChangeNoticeMapper noticeMapper;
    private final ChangeNoticeRecipientMapper recipientMapper;
    private final ChangeItemMapper itemMapper;
    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysRoleMapper roleMapper;
    private final SysNotifyGroupMapper groupMapper;
    private final NotifyGroupService notifyGroupService;
    private final NumberGeneratorService numberGenerator;
    private final CapabilityService capabilityService;
    private final AclService aclService;
    private final AuditService auditService;
    private final PluginRegistry pluginRegistry;
    private final ObjectMapper objectMapper;
    /** 自动带附件清单用的只读查询（CHANGE → DOC，方向单一，不会成环） */
    private final ChangeAffectedItemMapper affectedItemMapper;
    private final DocPartLinkMapper docLinkMapper;
    private final DocMapper docMapper;
    private final DocRevisionMapper docRevisionMapper;
    private final PartRevisionMapper partRevisionMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChangeNoticeVO create(SaveNoticeCmd cmd) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.CREATE);
        if (cmd == null || !StringUtils.hasText(cmd.effectivityJson())) {
            // ★ 这一条不能只靠 @NotBlank：控制器按 JsonNode 取值，注解不会生效。
            //   生效性摘要是通知单的本质，缺了它这张纸就只是在说"反正改了你自己看着办"。
            throw new BizException(ErrorCode.CHANGE_NOTICE_EFFECTIVITY_REQUIRED,
                    "生效性摘要必填：通知单要回答的是「从什么时候起、从哪一批开始照新版本做」");
        }
        if (!StringUtils.hasText(cmd.title())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "通知单标题不能为空");
        }
        // 两个 JSON 列：不合法的 JSON 到库里才炸是一个 500，而且看不出是哪一列
        requireJson("effectivityJson", cmd.effectivityJson());
        if (StringUtils.hasText(cmd.attachmentJson())) {
            requireJson("attachmentJson", cmd.attachmentJson());
        }

        ChangeItem item = loadChange(parseId(cmd.changeId()));
        if (!"ECO".equalsIgnoreCase(item.getChangeType())) {
            throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED,
                    "通知单只能挂在 ECO 上（当前是 " + item.getChangeType()
                            + "）：在 ECR 阶段就发通知，发出去的是一份可能不会发生的变更");
        }
        String type = StringUtils.hasText(cmd.noticeType()) ? cmd.noticeType().trim().toUpperCase() : "EXECUTED";
        if (!NOTICE_TYPES.contains(type)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "通知类型只能是 " + NOTICE_TYPES + "：" + type);
        }
        if ("EXECUTED".equals(type) && !EXECUTED_STATES.contains(item.getStateCode())) {
            throw new BizException(ErrorCode.CHANGE_TRANSITION_DENIED,
                    item.getChangeNo() + " 当前为 " + item.getStateCode()
                            + "，还没执行 —— 不能发「执行通知」；要提前告知请用 PLANNED（计划执行）");
        }

        List<String> warnings = new ArrayList<>();
        String requested = StringUtils.hasText(cmd.channelCode()) ? cmd.channelCode().trim().toUpperCase() : CH_SYSTEM;
        if (!CHANNELS.contains(requested)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "通知渠道只能是 " + CHANNELS + "：" + requested);
        }
        String channel = effectiveChannel(requested, warnings);

        // ★ 附件清单默认从 ECO 的受影响项带出，不再靠人手抄。
        //   手抄的后果不是"慢"，是"抄漏 + 抄错版本"：通知单发出去车间照着改，
        //   漏的那张图没人去找新版。给了 attachmentJson 就听人的（人工补充优先），
        //   没给才用自动结果 —— 顺序反了会让"人工加一张临时说明"变成不可能。
        String attachmentJson = StringUtils.hasText(cmd.attachmentJson())
                ? cmd.attachmentJson()
                : buildAttachmentJson(item, warnings);

        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        try (var scope = auditService.scope()) {
            ChangeNotice e = new ChangeNotice();
            e.setTenantId(tenantId);
            e.setNoticeNo(numberGenerator.generate("CN_NUMBER"));
            e.setChangeId(item.getId());
            e.setNoticeType(type);
            e.setTitle(cmd.title().trim());
            e.setContent(cmd.content());
            e.setEffectivityJson(cmd.effectivityJson());
            // 通知单自己也留一份：签发人要能看见"这次带出去的是哪几张图、哪个版本"，
            // 否则自动生成就是不可核对的黑箱（收件人那一份只回答"他收到了什么"）
            e.setAttachmentJson(attachmentJson);
            e.setState(STATE_DRAFT);
            e.setChannels(channel);
            e.setCreatedBy(userId);
            e.setCreatedAt(LocalDateTime.now());
            e.setDeletedAt(0L);

            // ★ 收件人两条来源：点名的人（groupId 为空）+ 通知组实时解析（groupId 非空，AC-3）。
            //   同一个人两条都命中只留一行；先放点名的 —— 点名是人做的判断，优先级高于规则。
            Map<String, ChangeNoticeRecipient> rows = new LinkedHashMap<>();
            if (cmd.recipients() != null) {
                for (SaveNoticeCmd.Recipient p : cmd.recipients()) {
                    ChangeNoticeRecipient r = newRecipient(tenantId, channel, attachmentJson);
                    r.setRecipientType(StringUtils.hasText(p.recipientType())
                            ? p.recipientType().trim().toUpperCase() : "USER");
                    r.setRecipientId(parseId(p.recipientId()));
                    r.setRecipientName(p.recipientName());
                    if ("EXTERNAL".equals(r.getRecipientType())) {
                        if (!StringUtils.hasText(r.getRecipientName())) {
                            throw new BizException(ErrorCode.PARAM_INVALID, "外部收件人必须填名称（没有系统账号，名称是唯一的标识）");
                        }
                    } else if (r.getRecipientId() == null) {
                        throw new BizException(ErrorCode.PARAM_INVALID,
                                r.getRecipientType() + " 收件人缺少 recipientId");
                    }
                    rows.putIfAbsent(keyOf(r), r);
                }
            }
            List<String> groupCodes = new ArrayList<>();
            if (cmd.groupIds() != null) {
                for (String g : cmd.groupIds()) {
                    Long gid = parseId(g);
                    if (gid == null) {
                        continue;
                    }
                    for (NotifyGroupService.Resolved res : notifyGroupService.resolve(gid, item)) {
                        ChangeNoticeRecipient r = newRecipient(tenantId, channel, attachmentJson);
                        r.setRecipientType("USER");
                        r.setRecipientId(res.userId());
                        r.setGroupId(res.groupId());
                        rows.putIfAbsent(keyOf(r), r);
                    }
                    SysNotifyGroup grp = groupMapper.selectById(gid);
                    groupCodes.add(grp == null ? String.valueOf(gid) : grp.getGroupCode());
                }
            }
            if (rows.isEmpty()) {
                throw new BizException(ErrorCode.CHANGE_NOTICE_NO_RECIPIENT,
                        "至少要有一个收件人：没有收件人的通知等于没发，而台账上会显示「已通知」"
                                + (groupCodes.isEmpty() ? "" : "（通知组 " + groupCodes + " 解析结果为空）"));
            }

            noticeMapper.insert(e);
            for (ChangeNoticeRecipient r : rows.values()) {
                r.setNoticeId(e.getId());
                recipientMapper.insert(r);
            }

            auditService.human("CHANGE_NOTICE_CREATE", AclTargets.CHANGE, e.getId(), e.getNoticeNo(),
                    kv("changeNo", item.getChangeNo(), "recipients", rows.size(), "groups", groupCodes,
                            "channelRequested", requested, "channel", channel));
            return toVO(e, warnings);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChangeNoticeVO issue(Long noticeId) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.UPDATE);
        long userId = UserContext.get();
        try (var scope = auditService.scope()) {
            ChangeNotice e = loadNotice(noticeId);
            if (!STATE_DRAFT.equals(e.getState())) {
                throw new BizException(ErrorCode.CHANGE_NOTICE_NOT_DRAFT,
                        "通知单当前为 " + e.getState() + "：要改内容就作废重发，台账上要留得下两次");
            }
            List<String> warnings = new ArrayList<>();
            // 建单到发布之间插件可能被停用：发布时再判一次，不可用就降级并说出来
            String channel = effectiveChannel(e.getChannels(), warnings);
            Optional<NotifyChannelSpi> spi = PLUGIN_CHANNELS.contains(channel) ? spiOf(channel) : Optional.empty();

            int sent = 0;
            int failed = 0;
            LocalDateTime now = LocalDateTime.now();
            for (ChangeNoticeRecipient r : recipientMapper.ofNotice(e.getId())) {
                if (!ACK_PENDING.equals(r.getAckState())) {
                    continue;
                }
                r.setChannelCode(channel);
                // ★ 每个收件人各自成败（AC-7）：一个人送不到，不影响其他人
                String fail = deliver(r, channel, spi.orElse(null), e);
                if (fail == null) {
                    r.setAckState(ACK_SENT);
                    r.setSentAt(now);
                    sent++;
                } else {
                    r.setAckState(ACK_FAILED);
                    r.setFailReason(fail.length() > 500 ? fail.substring(0, 500) : fail);
                    failed++;
                }
                recipientMapper.updateById(r);
            }
            e.setChannels(channel);
            e.setIssuedAt(now);
            e.setIssuedBy(userId);
            e.setState(failed > 0 ? STATE_PARTIAL : STATE_ISSUED);
            noticeMapper.updateById(e);

            auditService.human("CHANGE_NOTICE_ISSUE", AclTargets.CHANGE, e.getId(), e.getNoticeNo(),
                    kv("sent", sent, "failed", failed, "channel", channel, "warnings", warnings));
            log.info("通知单发布 noticeNo={} sent={} failed={}", e.getNoticeNo(), sent, failed);
            return toVO(e, warnings);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChangeNoticeVO read(Long recipientId) {
        capabilityService.requireEffective(CAP);
        ChangeNoticeRecipient r = loadMine(recipientId);
        if (ACK_SENT.equals(r.getAckState())) {
            r.setAckState(ACK_READ);
            r.setReadAt(LocalDateTime.now());
            recipientMapper.updateById(r);
        }
        return toVO(loadNotice(r.getNoticeId()), List.of());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChangeNoticeVO ack(Long recipientId) {
        capabilityService.requireEffective(CAP);
        ChangeNoticeRecipient r = loadMine(recipientId);
        if (ACK_FAILED.equals(r.getAckState())) {
            // 发送失败的那一行是"我们没送到"：让人签收它，等于把我们的故障记成了对方已确认
            throw new BizException(ErrorCode.CHANGE_NOTICE_NOT_ISSUED,
                    "这条通知发送失败（" + r.getFailReason() + "），需由签发人重新发出后再签收");
        }
        try (var scope = auditService.scope()) {
            LocalDateTime now = LocalDateTime.now();
            if (!ACK_ACKED.equals(r.getAckState())) {
                if (r.getReadAt() == null) {
                    // 直接点签收也算读过：READ 的时间不能比 ACKED 晚
                    r.setReadAt(now);
                }
                r.setAckState(ACK_ACKED);
                r.setAckAt(now);
                recipientMapper.updateById(r);
            }
            ChangeNotice e = loadNotice(r.getNoticeId());
            refreshState(e);
            auditService.human("CHANGE_NOTICE_ACK", AclTargets.CHANGE, e.getId(), e.getNoticeNo(),
                    kv("recipientId", r.getId(), "state", e.getState()));
            return toVO(e, List.of());
        }
    }

    @Override
    public ChangeNoticeVO get(Long noticeId) {
        capabilityService.requireEffective(CAP);
        ChangeNotice e = loadNotice(noticeId);
        // ★ 收件人自己要能打开通知 —— 他可能根本没有变更域的读权限（车间、供应商对接人）
        if (!isRecipient(e.getId())) {
            aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.READ);
        }
        return toVO(e, List.of());
    }

    @Override
    public List<ChangeNoticeVO> ofChange(Long changeId) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.READ);
        return noticeMapper.ofChange(loadChange(changeId).getId())
                .stream().map(n -> toVO(n, List.of())).toList();
    }

    @Override
    public List<ChangeNoticeVO.RecipientVO> unacked(Long noticeId) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.READ);
        return toVO(loadNotice(noticeId), List.of()).recipients().stream()
                .filter(r -> !ACK_ACKED.equals(r.ackState()))
                .toList();
    }

    @Override
    public List<ChangeNoticeVO> mine() {
        capabilityService.requireEffective(CAP);
        Long userId = UserContext.get();
        if (userId == null) {
            return List.of();
        }
        Map<Long, ChangeNotice> notices = new LinkedHashMap<>();
        for (ChangeNoticeRecipient r : recipientMapper.mine(TenantContext.get(), userId)) {
            notices.computeIfAbsent(r.getNoticeId(), noticeMapper::selectById);
        }
        return notices.values().stream()
                .filter(Objects::nonNull)
                .filter(n -> Long.valueOf(0L).equals(n.getDeletedAt()))
                // 草稿不给收件人看：台账上不能出现"收到了一张还没发的通知"
                .filter(n -> !STATE_DRAFT.equals(n.getState()))
                .map(n -> toVO(n, List.of())).toList();
    }

    // ==================================================================
    // 内部：通道
    // ==================================================================

    /**
     * ★ 渠道依赖挂在<b>渠道</b>上，不挂在能力上（docs/20 坑 69）：
     * 站内签收与纸质线下不需要任何插件，只有邮件 / OA 需要 {@code NOTIFY_CHANNEL}。
     * 不可用时退回 SYSTEM 并把原因写进 warnings（AC-6：不报错，但必须说出来）。
     */
    private String effectiveChannel(String requested, List<String> warnings) {
        String ch = StringUtils.hasText(requested) ? requested.trim().toUpperCase() : CH_SYSTEM;
        if (PLUGIN_CHANNELS.contains(ch) && spiOf(ch).isEmpty()) {
            warnings.add("通知渠道 " + ch + " 没有可用的 NOTIFY_CHANNEL 实现（插件未启用或未登记），"
                    + "本次仅走站内签收；启用对应插件后无需改业务代码即自动多通道");
            return CH_SYSTEM;
        }
        return ch;
    }

    private Optional<NotifyChannelSpi> spiOf(String channel) {
        return pluginRegistry.resolve(PLUGIN_TYPE, channel, NotifyChannelSpi.class)
                .map(PluginRegistry.Resolved::impl);
    }

    /**
     * 把一条通知送到一个收件人。返回 null = 成功，否则返回失败原因（落 fail_reason）。
     *
     * <p>★ 站内通道的"送达"= 收件人确实有一个能登录的账号。
     * 账号停用 / 不存在时照样记 SENT 的话，台账显示"已发出"，而那个人永远看不到。
     */
    private String deliver(ChangeNoticeRecipient r, String channel, NotifyChannelSpi spi, ChangeNotice e) {
        String type = r.getRecipientType();
        if ("EXTERNAL".equals(type)) {
            if ("PRINT".equals(channel)) {
                return null;
            }
            return "外部收件人「" + r.getRecipientName() + "」没有系统账号，" + channel
                    + " 通道送不到 —— 请改用纸质（PRINT）发放";
        }
        if ("USER".equals(type)) {
            SysUser u = userMapper.selectById(r.getRecipientId());
            if (u == null || !Long.valueOf(0L).equals(u.getDeletedAt())) {
                return "用户 #" + r.getRecipientId() + " 不存在或已删除";
            }
            if (!Boolean.TRUE.equals(u.getEnabled())) {
                return "用户 " + u.getUsername() + " 已停用，站内通知送不到";
            }
            if (spi != null) {
                if (!StringUtils.hasText(u.getEmail())) {
                    return "用户 " + u.getUsername() + " 没有登记邮箱";
                }
                try {
                    spi.send(List.of(u.getEmail()),
                            spi.render(e.getContent() == null ? e.getTitle() : e.getContent(),
                                    Map.of("noticeNo", e.getNoticeNo(), "title", e.getTitle())),
                            null);
                } catch (Exception ex) {
                    return channel + " 发送失败：" + ex.getMessage();
                }
            }
            return null;
        }
        if ("ROLE".equals(type)) {
            SysRole role = roleMapper.selectById(r.getRecipientId());
            return role == null ? "角色 #" + r.getRecipientId() + " 不存在" : null;
        }
        // ORG 不展开（要签收的是具体的人）：点名到组织的行只能线下处理
        return "收件人类型 " + type + " 不支持站内签收，请改为点名到人或使用通知组";
    }

    /**
     * 通知单状态随回执推进：全部签收 → CLOSED；有人签了有人没签，或有发送失败 → PARTIAL（AC-5）。
     * 只在已发布之后推进，DRAFT 不动。
     */
    private void refreshState(ChangeNotice e) {
        if (STATE_DRAFT.equals(e.getState())) {
            return;
        }
        List<ChangeNoticeRecipient> rows = recipientMapper.ofNotice(e.getId());
        long acked = rows.stream().filter(r -> ACK_ACKED.equals(r.getAckState())).count();
        String next = acked == rows.size() ? STATE_CLOSED : STATE_PARTIAL;
        if (!next.equals(e.getState())) {
            e.setState(next);
            noticeMapper.updateById(e);
        }
    }

    // ==================================================================
    // 内部：装配
    // ==================================================================

    private ChangeNoticeRecipient newRecipient(long tenantId, String channel, String attachmentJson) {
        ChangeNoticeRecipient r = new ChangeNoticeRecipient();
        r.setTenantId(tenantId);
        r.setChannelCode(channel);
        r.setAckState(ACK_PENDING);
        r.setAttachmentJson(StringUtils.hasText(attachmentJson) ? attachmentJson : null);
        r.setCreatedAt(LocalDateTime.now());
        return r;
    }

    private static String keyOf(ChangeNoticeRecipient r) {
        return r.getRecipientType() + ":" + (r.getRecipientId() != null ? r.getRecipientId() : r.getRecipientName());
    }

    /** Builds the notice view with counts of sent, acknowledged and failed recipients. */
    private ChangeNoticeVO toVO(ChangeNotice e, List<String> warnings) {
        List<ChangeNoticeRecipient> rows = recipientMapper.ofNotice(e.getId());
        ChangeItem item = e.getChangeId() == null ? null : itemMapper.selectById(e.getChangeId());
        int sent = 0;
        int acked = 0;
        int failed = 0;
        List<ChangeNoticeVO.RecipientVO> vos = new ArrayList<>();
        for (ChangeNoticeRecipient r : rows) {
            String s = r.getAckState() == null ? "" : r.getAckState();
            if (ACK_SENT.equals(s) || ACK_READ.equals(s) || ACK_ACKED.equals(s)) {
                sent++;
            }
            if (ACK_ACKED.equals(s)) {
                acked++;
            }
            if (ACK_FAILED.equals(s)) {
                failed++;
            }
            vos.add(new ChangeNoticeVO.RecipientVO(
                    String.valueOf(r.getId()), r.getRecipientType(),
                    r.getRecipientId() == null ? null : String.valueOf(r.getRecipientId()),
                    displayName(r), groupName(r), r.getChannelCode(),
                    r.getAckState(), r.getSentAt(), r.getReadAt(), r.getAckAt(), r.getFailReason(),
                    r.getAttachmentJson()));
        }
        return new ChangeNoticeVO(
                String.valueOf(e.getId()), e.getNoticeNo(),
                e.getChangeId() == null ? null : String.valueOf(e.getChangeId()),
                item == null ? null : item.getChangeNo(),
                e.getNoticeType(), e.getTitle(), e.getContent(), e.getEffectivityJson(),
                // ★ 附件清单要回到响应里：签发人必须能看见"这次发了哪几张图、哪个版本"。
                //   不回的话，自动生成等于黑箱 —— 系统替他抄了一份清单，他却没法核对。
                e.getAttachmentJson(),
                e.getState(), e.getChannels(), e.getIssuedAt(),
                e.getIssuedBy() == null ? null : userName(e.getIssuedBy()),
                rows.size(), sent, acked, failed, vos, e.getCreatedAt(), List.copyOf(warnings));
    }

    private String displayName(ChangeNoticeRecipient r) {
        if (StringUtils.hasText(r.getRecipientName())) {
            return r.getRecipientName();
        }
        if ("USER".equals(r.getRecipientType()) && r.getRecipientId() != null) {
            return userName(r.getRecipientId());
        }
        if ("ROLE".equals(r.getRecipientType()) && r.getRecipientId() != null) {
            SysRole role = roleMapper.selectById(r.getRecipientId());
            return role == null ? null : role.getName();
        }
        return null;
    }

    /** ★ group_id 指的是 sys_notify_group，不是角色 —— 草稿版本在这里查错了表 */
    private String groupName(ChangeNoticeRecipient r) {
        if (r.getGroupId() == null) {
            return null;
        }
        SysNotifyGroup g = groupMapper.selectById(r.getGroupId());
        return g == null ? null : g.getName();
    }

    private String userName(Long id) {
        SysUser u = userMapper.selectById(id);
        if (u == null) {
            return "用户#" + id;
        }
        return StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : u.getUsername();
    }

    // ==================================================================
    // 内部：加载与资格
    // ==================================================================

    /** 加载一条回执并确认是发给当前用户的。是不是我的由服务端判，不是靠前端不显示按钮 */
    private ChangeNoticeRecipient loadMine(Long recipientId) {
        ChangeNoticeRecipient r = recipientId == null ? null : recipientMapper.selectById(recipientId);
        if (r == null || !Objects.equals(r.getTenantId(), TenantContext.get())) {
            throw new BizException(ErrorCode.CHANGE_NOTICE_NOT_FOUND, "回执不存在：" + recipientId);
        }
        ChangeNotice e = loadNotice(r.getNoticeId());
        if (STATE_DRAFT.equals(e.getState())) {
            throw new BizException(ErrorCode.CHANGE_NOTICE_NOT_ISSUED,
                    "通知单尚未发布，不能签收 —— 台账上不能出现「已签收但没发过」");
        }
        if (!isMine(r)) {
            // ★ 签收不做域级 UPDATE 校验（收到通知的人可能没有改变更单的权限），
            //   所以这一道就是唯一的门 —— 别人的回执一律拒绝，管理员也不能代签
            throw new BizException(ErrorCode.FORBIDDEN, "这不是发给你的通知，不能代签");
        }
        return r;
    }

    /** 是不是我的：USER 直比 / ROLE 展开。ORG 不展开 —— 要签收的是具体的人 */
    private boolean isMine(ChangeNoticeRecipient r) {
        Long userId = UserContext.get();
        if (userId == null) {
            return false;
        }
        if ("USER".equals(r.getRecipientType())) {
            return userId.equals(r.getRecipientId());
        }
        if ("ROLE".equals(r.getRecipientType())) {
            return userRoleMapper.findRoleIdsByUserId(userId).contains(r.getRecipientId());
        }
        return false;
    }

    private boolean isRecipient(Long noticeId) {
        return recipientMapper.ofNotice(noticeId).stream().anyMatch(this::isMine);
    }

    private ChangeNotice loadNotice(Long id) {
        if (id == null) {
            throw new BizException(ErrorCode.CHANGE_NOTICE_NOT_FOUND, "变更通知单不存在");
        }
        ChangeNotice e = noticeMapper.selectOne(Wrappers.<ChangeNotice>lambdaQuery()
                .eq(ChangeNotice::getId, id)
                .eq(ChangeNotice::getTenantId, TenantContext.get())
                .eq(ChangeNotice::getDeletedAt, 0L));
        if (e == null) {
            throw new BizException(ErrorCode.CHANGE_NOTICE_NOT_FOUND, "变更通知单不存在：" + id);
        }
        return e;
    }

    private ChangeItem loadChange(Long id) {
        if (id == null) {
            throw new BizException(ErrorCode.CHANGE_NOT_FOUND, "必须指定所属的 ECO");
        }
        ChangeItem item = itemMapper.selectOne(Wrappers.<ChangeItem>lambdaQuery()
                .eq(ChangeItem::getId, id)
                .eq(ChangeItem::getTenantId, TenantContext.get())
                .eq(ChangeItem::getDeletedAt, 0L));
        if (item == null) {
            throw new BizException(ErrorCode.CHANGE_NOT_FOUND, "变更单不存在：" + id);
        }
        return item;
    }

    /**
     * 自动带出附件清单：ECO 受影响项里的文档 + 受影响物料挂着的图纸。
     *
     * <p><b>为什么只带受影响项自己带出来的东西</b>：通知单的附件回答的是
     * 「照着改要用哪些新版文件」。凡是没进这张 ECO 影响清单的文档，
     * 都不该出现在一张变更通知单上 —— 混进来等于替签发人扩大了变更范围，
     * 而收件人会照单执行。
     *
     * <p><b>物料 → 图纸为什么走 {@code doc_part_link}</b>：那是"这个版本用哪版图纸"的唯一真相。
     * 反过来从文档查"谁引用我"要全表扫；而且同一张图也可能挂在多个版本上，
     * 只有链接行写着"挂在哪个版本上"。
     */
    private String buildAttachmentJson(ChangeItem eco, List<String> warnings) {
        long tenantId = TenantContext.get();
        List<ChangeAffectedItem> items = affectedItemMapper.selectList(
                Wrappers.<ChangeAffectedItem>lambdaQuery()
                        .eq(ChangeAffectedItem::getTenantId, tenantId)
                        .eq(ChangeAffectedItem::getChangeId, eco.getId()));
        if (items.isEmpty()) {
            warnings.add("这张 ECO 还没有影响项，附件清单为空 —— 签发前请确认影响面是否已识别");
            return null;
        }
        Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        for (ChangeAffectedItem it : items) {
            String tt = it.getTargetType();
            if ("DOC_REVISION".equalsIgnoreCase(tt)) {
                collectDocRevision(it.getTargetId(), "影响项文档", rows);
            } else if ("PART_REVISION".equalsIgnoreCase(tt)) {
                PartRevision pr = partRevisionMapper.selectById(it.getTargetId());
                if (pr == null) {
                    continue;
                }
                List<DocPartLink> links = docLinkMapper.selectList(Wrappers.<DocPartLink>lambdaQuery()
                        .eq(DocPartLink::getTenantId, tenantId)
                        .eq(DocPartLink::getPartRevisionId, pr.getId()));
                for (DocPartLink link : links) {
                    collectDocRevision(link.getDocRevisionId() == null
                                    ? link.getResolvedRevisionId() : link.getDocRevisionId(),
                            "物料关联图纸", rows);
                }
            }
        }
        if (rows.isEmpty()) {
            warnings.add("受影响项没有挂任何文档，附件清单为空");
            return null;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("auto", Boolean.TRUE);
        payload.put("sourceChange", eco.getChangeNo());
        payload.put("generatedFrom", "ECO 受影响项");
        payload.put("count", rows.size());
        payload.put("items", new ArrayList<>(rows.values()));
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            // 序列化失败是内部错误；但为了不阻塞签发，退回空清单并如实告警
            log.error("附件清单序列化失败，退回空清单", ex);
            warnings.add("附件清单自动生成失败（序列化异常），请手工填写");
            return null;
        }
    }

    /** 按文档版本取一个图号条目；同一张文档在不同影响项里重复出现只留一条 */
    private void collectDocRevision(Long docRevisionId, String source,
                                    Map<String, Map<String, Object>> rows) {
        if (docRevisionId == null) {
            return;
        }
        DocRevision dr = docRevisionMapper.selectById(docRevisionId);
        if (dr == null) {
            return;
        }
        Doc doc = docMapper.selectById(dr.getDocId());
        if (doc == null) {
            return;
        }
        String key = doc.getDocNumber() + "|" + dr.getRevision();
        if (rows.containsKey(key)) {
            return;
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("docNumber", doc.getDocNumber());
        row.put("docName", doc.getName());
        row.put("revision", dr.getRevision());
        row.put("stateCode", dr.getStateCode());
        row.put("source", source);
        rows.put(key, row);
    }

    private void requireJson(String field, String v) {
        try {
            objectMapper.readTree(v);
        } catch (Exception ex) {
            throw new BizException(ErrorCode.PARAM_INVALID, field + " 不是合法 JSON：" + ex.getMessage());
        }
    }

    private static Long parseId(String v) {
        if (!StringUtils.hasText(v)) {
            return null;
        }
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
