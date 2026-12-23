package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.MdLifecycleState;
import com.aiplm.plm.core.domain.MdLifecycleTransition;
import com.aiplm.plm.core.domain.MdStdOperation;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.domain.ProcessBomLine;
import com.aiplm.plm.core.domain.ProcessOperation;
import com.aiplm.plm.core.domain.ProcessRoute;
import com.aiplm.plm.core.domain.ProcessStep;
import com.aiplm.plm.core.dto.ProcessRouteCmd;
import com.aiplm.plm.core.dto.ProcessRouteVO;
import com.aiplm.plm.core.enums.LifecycleState;
import com.aiplm.plm.core.mapper.MdLifecycleStateMapper;
import com.aiplm.plm.core.mapper.MdLifecycleTransitionMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.mapper.ProcessBomLineMapper;
import com.aiplm.plm.core.mapper.ProcessOperationMapper;
import com.aiplm.plm.core.mapper.ProcessRouteMapper;
import com.aiplm.plm.core.mapper.ProcessStepMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.IntegrationService;
import com.aiplm.plm.core.service.NumberGeneratorService;
import com.aiplm.plm.core.service.PlmLookupService;
import com.aiplm.plm.core.service.ProcessRouteService;
import com.aiplm.plm.core.service.StdOperationService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * 工艺路线实现。设计说明见接口；这里只记实现上必须解释的几件事。
 *
 * <ol>
 *   <li><b>Tc 只算不存</b>：{@code Tc = Tp + Te / n}，在 VO 里算。
 *       存下来的话，"改了批量忘了改 Tc"会长期存在于库里而没人发现 ——
 *       这类错不是崩溃，是每个月排产都少算一点。</li>
 *   <li><b>可编辑性在每一个写方法里各判一次</b>，不在 Controller 里统一判：
 *       工序、工步、PBOM 行属于哪条路线是从<b>数据库</b>查出来的，
 *       只在入口判一次等于"相信客户端传对了路线"，而客户端完全可能传另一条已发布的路线编码。</li>
 *   <li><b>软删用单调时间戳</b>：{@code deleted_at} 进唯一索引，
 *       同一毫秒内删两行同键数据会撞唯一约束（导入重跑时真的会撞）。
 *       这里用进程内单调递增，保证"删完立刻重建同一个工序号"不会失败。</li>
 *   <li><b>发布不写两套状态机</b>：状态流转查 {@code md_lifecycle_transition}（模板 3003）。
 *       客户要加一道会签，加一行数据即可，不用改这里。</li>
 * </ol>
 */
@Slf4j
@Service
public class ProcessRouteServiceImpl implements ProcessRouteService {

    /** 工艺生命周期模板：形状复用 S5，实例独立 */
    private static final long TEMPLATE_ID = 3003L;
    private static final String T = AclTargets.PROCESS;
    private static final BigDecimal MAX_MINUTES = new BigDecimal("100000");
    private static final AtomicLong DELETE_TICK = new AtomicLong();

    private final ProcessRouteMapper routeMapper;
    private final ProcessOperationMapper opMapper;
    private final ProcessStepMapper stepMapper;
    private final ProcessBomLineMapper lineMapper;
    private final PartRevisionMapper revisionMapper;
    private final MdLifecycleTransitionMapper transitionMapper;
    private final MdLifecycleStateMapper stateMapper;
    private final NumberGeneratorService numberGenerator;
    private final PlmLookupService lookup;
    private final AclService aclService;
    private final AuditService auditService;
    private final IntegrationService integrationService;
    private final StdOperationService stdOperationService;

    public ProcessRouteServiceImpl(ProcessRouteMapper routeMapper,
                                   ProcessOperationMapper opMapper,
                                   ProcessStepMapper stepMapper,
                                   ProcessBomLineMapper lineMapper,
                                   PartRevisionMapper revisionMapper,
                                   MdLifecycleTransitionMapper transitionMapper,
                                   MdLifecycleStateMapper stateMapper,
                                   NumberGeneratorService numberGenerator,
                                   PlmLookupService lookup,
                                   AclService aclService,
                                   AuditService auditService,
                                   IntegrationService integrationService,
                                   StdOperationService stdOperationService) {
        this.routeMapper = routeMapper;
        this.opMapper = opMapper;
        this.stepMapper = stepMapper;
        this.lineMapper = lineMapper;
        this.revisionMapper = revisionMapper;
        this.transitionMapper = transitionMapper;
        this.stateMapper = stateMapper;
        this.numberGenerator = numberGenerator;
        this.lookup = lookup;
        this.aclService = aclService;
        this.auditService = auditService;
        this.integrationService = integrationService;
        this.stdOperationService = stdOperationService;
    }

    // ==================================================================
    // 路线
    // ==================================================================

    @Override
    @Transactional
    public ProcessRouteVO create(ProcessRouteCmd.Create cmd) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.CREATE);
        if (cmd == null || cmd.partRevisionId() == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "必须指定物料大版本（partRevisionId）");
        }
        PartRevision rev = lookup.requireRevision(cmd.partRevisionId());
        Part part = lookup.requirePart(rev.getPartId());

        String routeType = upper(cmd.routeType(), "MAIN");
        // ★ 空站点用 '*'，不用 NULL：NULL 在唯一索引里互不相等，
        //   "一个版本一条主线"这条规则会静默失效（docs/20 坑 137）。
        String siteCode = StringUtils.hasText(cmd.siteCode()) ? cmd.siteCode().trim() : "*";

        Long dup = routeMapper.selectCount(Wrappers.<ProcessRoute>lambdaQuery()
                .eq(ProcessRoute::getTenantId, TenantContext.get())
                .eq(ProcessRoute::getPartRevisionId, rev.getId())
                .eq(ProcessRoute::getRouteType, routeType)
                .eq(ProcessRoute::getSiteCode, siteCode)
                .eq(ProcessRoute::getDeletedAt, 0L));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.PROCESS_ROUTE_DUPLICATED,
                    "物料 " + part.getPartNumber() + " " + rev.getRevision() + " 版已有 "
                            + routeType + " 路线（站点 " + siteCode + "）");
        }

        ProcessRoute r = new ProcessRoute();
        r.setId(IdWorker.getId());
        r.setTenantId(TenantContext.get());
        r.setPartId(part.getId());
        r.setPartRevisionId(rev.getId());
        r.setRouteCode(StringUtils.hasText(cmd.routeCode())
                ? cmd.routeCode().trim()
                : numberGenerator.generate("PROCESS_ROUTE_NO"));
        r.setRouteName(StringUtils.hasText(cmd.routeName())
                ? cmd.routeName().trim()
                : part.getPartNumber() + " " + rev.getRevision() + " 版工艺路线");
        r.setRouteType(routeType);
        r.setSiteCode(siteCode);
        r.setStateCode(LifecycleState.INWORK);
        r.setLifecycleTemplateId(TEMPLATE_ID);
        r.setVersionLabel("R1");
        r.setSourceEbomStructureId(cmd.sourceEbomStructureId());
        r.setRemark(cmd.remark());
        r.setDeletedAt(0L);
        r.setCreatedBy(UserContext.get());
        r.setUpdatedBy(UserContext.get());
        routeMapper.insert(r);

        auditService.human("PROCESS_ROUTE_CREATE", T, r.getId(), r.getRouteCode(),
                kv("part", part.getPartNumber(), "revision", rev.getRevision(),
                        "routeType", routeType, "siteCode", siteCode));
        return detail(r.getRouteCode());
    }

    @Override
    @Transactional
    public ProcessRouteVO update(String routeCode, ProcessRouteCmd.Update cmd) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessRoute r = requireRoute(routeCode);
        assertEditable(r);
        if (cmd != null) {
            if (StringUtils.hasText(cmd.routeName())) {
                r.setRouteName(cmd.routeName().trim());
            }
            if (cmd.remark() != null) {
                r.setRemark(cmd.remark());
            }
        }
        r.setUpdatedBy(UserContext.get());
        routeMapper.updateById(r);
        auditService.human("PROCESS_ROUTE_UPDATE", T, r.getId(), r.getRouteCode(), kv("remark", r.getRemark()));
        return detail(r.getRouteCode());
    }

    @Override
    @Transactional
    public void delete(String routeCode) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.DELETE);
        ProcessRoute r = requireRoute(routeCode);
        assertEditable(r);
        long del = nextDeleteStamp();
        r.setDeletedAt(del);
        r.setUpdatedBy(UserContext.get());
        routeMapper.updateById(r);
        // 级联：工序 → 工步 / PBOM 行，全部软删（不留孤儿）
        for (ProcessOperation op : opsOf(r.getId())) {
            cascadeDeleteOperation(op.getId(), del);
        }
        auditService.human("PROCESS_ROUTE_DELETE", T, r.getId(), r.getRouteCode(), kv("deletedAt", del));
    }

    @Override
    public PageResult<ProcessRouteVO> page(long current, long size, String keyword, String stateCode,
                                           String routeType, Long partId) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.READ);
        Page<ProcessRoute> p = new Page<>(Math.max(1, current), Math.min(200, Math.max(1, size)));
        routeMapper.selectPage(p, Wrappers.<ProcessRoute>lambdaQuery()
                .eq(ProcessRoute::getTenantId, TenantContext.get())
                .eq(ProcessRoute::getDeletedAt, 0L)
                .eq(partId != null, ProcessRoute::getPartId, partId)
                .eq(StringUtils.hasText(stateCode), ProcessRoute::getStateCode, upper(stateCode, null))
                .eq(StringUtils.hasText(routeType), ProcessRoute::getRouteType, upper(routeType, null))
                .and(StringUtils.hasText(keyword), w -> w
                        .like(ProcessRoute::getRouteCode, keyword).or()
                        .like(ProcessRoute::getRouteName, keyword))
                .orderByDesc(ProcessRoute::getCreatedAt));
        List<ProcessRouteVO> vos = p.getRecords().stream().map(r -> toVo(r, List.of(), List.of(), List.of())).toList();
        return new PageResult<>(p.getTotal(), p.getPages(), p.getCurrent(), p.getSize(), vos);
    }

    @Override
    public ProcessRouteVO detail(String routeCode) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.READ);
        ProcessRoute r = requireRoute(routeCode);
        List<ProcessOperation> ops = opsOf(r.getId());
        List<ProcessStep> steps = stepMapper.selectList(Wrappers.<ProcessStep>lambdaQuery()
                .eq(ProcessStep::getTenantId, r.getTenantId())
                .eq(ProcessStep::getDeletedAt, 0L)
                .in(!ops.isEmpty(), ProcessStep::getOperationId, ids(ops))
                .orderByAsc(ProcessStep::getStepNo));
        List<ProcessBomLine> lines = lineMapper.selectList(Wrappers.<ProcessBomLine>lambdaQuery()
                .eq(ProcessBomLine::getTenantId, r.getTenantId())
                .eq(ProcessBomLine::getRouteId, r.getId())
                .eq(ProcessBomLine::getDeletedAt, 0L)
                .orderByAsc(ProcessBomLine::getLineNumber));
        return toVo(r, ops, steps, lines);
    }

    @Override
    @Transactional
    public ProcessRouteVO transition(String routeCode, String toState) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.CHANGE_STATE);
        ProcessRoute r = requireRoute(routeCode);
        String to = toState == null ? "" : toState.trim().toUpperCase();
        if (to.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "必须指定目标状态（toState）");
        }
        if (to.equalsIgnoreCase(r.getStateCode())) {
            throw BizException.of(ErrorCode.PROCESS_TRANSITION_INVALID,
                    "路线已处于 " + to + " 状态");
        }
        Long allowed = transitionMapper.selectCount(Wrappers.<MdLifecycleTransition>lambdaQuery()
                .eq(MdLifecycleTransition::getTemplateId, TEMPLATE_ID)
                .eq(MdLifecycleTransition::getFromStateCode, r.getStateCode())
                .eq(MdLifecycleTransition::getToStateCode, to));
        if (allowed == null || allowed == 0) {
            throw BizException.of(ErrorCode.PROCESS_TRANSITION_INVALID,
                    "模板 3003 不允许 " + r.getStateCode() + " → " + to);
        }
        if (LifecycleState.RELEASED.equals(to)) {
            Long opCount = opMapper.selectCount(Wrappers.<ProcessOperation>lambdaQuery()
                    .eq(ProcessOperation::getRouteId, r.getId())
                    .eq(ProcessOperation::getDeletedAt, 0L));
            if (opCount == null || opCount == 0) {
                throw BizException.of(ErrorCode.PROCESS_PUBLISH_INCOMPLETE,
                        "路线 " + routeCode + " 没有任何工序，发布出去对车间没有意义");
            }
            r.setPublishedAt(LocalDateTime.now());
        }
        r.setStateCode(to);
        if (LifecycleState.RELEASED.equals(to)) {
            r.setContentHash(contentHash(r));
        }
        r.setUpdatedBy(UserContext.get());
        routeMapper.updateById(r);
        if (LifecycleState.RELEASED.equals(to)) {
            // 下发是"发布"的副作用，失败不能把发布本身弄回滚（与 BOM 发布同一套纪律）
            integrationService.enqueueProcessRoute(r.getId());
        }
        auditService.human("PROCESS_ROUTE_" + to, T, r.getId(), r.getRouteCode(),
                kv("from", "…", "to", to, "contentHash", r.getContentHash()));
        return detail(r.getRouteCode());
    }

    // ==================================================================
    // 工序
    // ==================================================================

    @Override
    @Transactional
    public ProcessRouteVO.OperationVO addOperation(String routeCode, ProcessRouteCmd.SaveOperation cmd) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessRoute r = requireRoute(routeCode);
        assertEditable(r);
        if (cmd == null || !StringUtils.hasText(cmd.opNo()) || !StringUtils.hasText(cmd.opName())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "工序号与工序名称必填");
        }
        String opNo = cmd.opNo().trim();
        Long dup = opMapper.selectCount(Wrappers.<ProcessOperation>lambdaQuery()
                .eq(ProcessOperation::getRouteId, r.getId())
                .eq(ProcessOperation::getOpNo, opNo)
                .eq(ProcessOperation::getDeletedAt, 0L));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.PROCESS_OP_NO_DUPLICATED,
                    "路线 " + routeCode + " 下已有工序号 " + opNo);
        }
        ProcessOperation op = new ProcessOperation();
        op.setId(IdWorker.getId());
        op.setTenantId(r.getTenantId());
        op.setRouteId(r.getId());
        op.setOpNo(opNo);
        applyOperation(op, cmd, r);
        opMapper.insert(op);
        auditService.human("PROCESS_OP_CREATE", T, r.getId(), r.getRouteCode() + "/" + opNo,
                kv("opName", op.getOpName(), "opType", op.getOpType(), "tcMin", tcOf(op)));
        return toOpVo(op, List.of(), List.of(), Map.of(), Map.of());
    }

    /**
     * 从标准工序库插入：值拷贝（不存模板 id，见 StdOperationService 口径）。
     * 追溯写进 remark 前缀 —— 库里的模板以后怎么改，都不影响这道已落进受控路线的工序。
     */
    @Override
    @Transactional
    public ProcessRouteVO.OperationVO addOperationFromStd(String routeCode, Long stdOpId, String opNo) {
        MdStdOperation std = stdOperationService.require(stdOpId);
        String no = StringUtils.hasText(opNo) ? opNo.trim() : nextOpNo(routeCode);
        String trace = "来自标准工序 " + std.getOpCode();
        String remark = StringUtils.hasText(std.getRemark()) ? trace + "；" + std.getRemark() : trace;
        return addOperation(routeCode, new ProcessRouteCmd.SaveOperation(
                no, std.getOpName(), std.getOpType(), std.getWorkCenterCode(),
                std.getSetupTimeMin(), std.getRunTimeMin(), std.getBatchSize(),
                std.getIsKeyOp(), std.getIsInspectionOp(), null, null, remark));
    }

    /** 自动分配工序号：当前最大号 + 10（空路线从 10 起），保持"留间隔便于插站"的惯例 */
    private String nextOpNo(String routeCode) {
        ProcessRoute r = requireRoute(routeCode);
        List<ProcessOperation> ops = opMapper.selectList(Wrappers.<ProcessOperation>lambdaQuery()
                .eq(ProcessOperation::getRouteId, r.getId())
                .eq(ProcessOperation::getDeletedAt, 0L));
        int max = ops.stream()
                .map(o -> {
                    try {
                        return Integer.parseInt(o.getOpNo().trim());
                    } catch (NumberFormatException e) {
                        return 0;
                    }
                })
                .filter(n -> n > 0)
                .max(Integer::compare)
                .orElse(0);
        return String.valueOf(max + 10);
    }

    @Override
    @Transactional
    public ProcessRouteVO.OperationVO updateOperation(String routeCode, Long operationId,
                                                      ProcessRouteCmd.SaveOperation cmd) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessRoute r = requireRoute(routeCode);
        assertEditable(r);
        ProcessOperation op = requireOp(r.getId(), operationId);
        if (cmd != null && StringUtils.hasText(cmd.opNo()) && !cmd.opNo().trim().equals(op.getOpNo())) {
            Long dup = opMapper.selectCount(Wrappers.<ProcessOperation>lambdaQuery()
                    .eq(ProcessOperation::getRouteId, r.getId())
                    .eq(ProcessOperation::getOpNo, cmd.opNo().trim())
                    .eq(ProcessOperation::getDeletedAt, 0L)
                    .ne(ProcessOperation::getId, op.getId()));
            if (dup != null && dup > 0) {
                throw BizException.of(ErrorCode.PROCESS_OP_NO_DUPLICATED,
                        "路线 " + routeCode + " 下已有工序号 " + cmd.opNo().trim());
            }
            op.setOpNo(cmd.opNo().trim());
        }
        applyOperation(op, cmd, r);
        op.setUpdatedBy(UserContext.get());
        opMapper.updateById(op);
        auditService.human("PROCESS_OP_UPDATE", T, r.getId(), r.getRouteCode() + "/" + op.getOpNo(),
                kv("opName", op.getOpName(), "tcMin", tcOf(op)));
        return toOpVo(op, List.of(), List.of(), Map.of(), Map.of());
    }

    @Override
    @Transactional
    public void deleteOperation(String routeCode, Long operationId) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessRoute r = requireRoute(routeCode);
        assertEditable(r);
        ProcessOperation op = requireOp(r.getId(), operationId);
        long del = nextDeleteStamp();
        cascadeDeleteOperation(op.getId(), del);
        auditService.human("PROCESS_OP_DELETE", T, r.getId(), r.getRouteCode() + "/" + op.getOpNo(),
                kv("operationId", op.getId()));
    }

    // ==================================================================
    // 工步
    // ==================================================================

    @Override
    @Transactional
    public ProcessRouteVO.StepVO addStep(String routeCode, Long operationId, ProcessRouteCmd.SaveStep cmd) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessRoute r = requireRoute(routeCode);
        assertEditable(r);
        ProcessOperation op = requireOp(r.getId(), operationId);
        if (cmd == null || !StringUtils.hasText(cmd.stepNo())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "工步号必填");
        }
        ProcessStep s = new ProcessStep();
        s.setId(IdWorker.getId());
        s.setTenantId(r.getTenantId());
        s.setOperationId(op.getId());
        s.setStepNo(cmd.stepNo().trim());
        applyStep(s, cmd);
        s.setDeletedAt(0L);
        s.setCreatedBy(UserContext.get());
        s.setUpdatedBy(UserContext.get());
        try {
            stepMapper.insert(s);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "工序 " + op.getOpNo() + " 下已有工步号 " + cmd.stepNo().trim());
        }
        auditService.human("PROCESS_STEP_CREATE", T, r.getId(),
                r.getRouteCode() + "/" + op.getOpNo() + "/" + s.getStepNo(), kv("tool", s.getToolCode()));
        return toStepVo(s);
    }

    @Override
    @Transactional
    public ProcessRouteVO.StepVO updateStep(String routeCode, Long stepId, ProcessRouteCmd.SaveStep cmd) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessRoute r = requireRoute(routeCode);
        assertEditable(r);
        ProcessStep s = stepMapper.selectById(stepId);
        if (s == null || !Long.valueOf(0L).equals(s.getDeletedAt())) {
            throw BizException.of(ErrorCode.PROCESS_STEP_NOT_FOUND, "工步 id=" + stepId);
        }
        ProcessOperation op = requireOp(r.getId(), s.getOperationId());
        applyStep(s, cmd);
        if (cmd != null && StringUtils.hasText(cmd.stepNo())) {
            s.setStepNo(cmd.stepNo().trim());
        }
        s.setUpdatedBy(UserContext.get());
        stepMapper.updateById(s);
        auditService.human("PROCESS_STEP_UPDATE", T, r.getId(),
                r.getRouteCode() + "/" + op.getOpNo() + "/" + s.getStepNo(), kv("stepId", stepId));
        return toStepVo(s);
    }

    @Override
    @Transactional
    public void deleteStep(String routeCode, Long stepId) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessRoute r = requireRoute(routeCode);
        assertEditable(r);
        ProcessStep s = stepMapper.selectById(stepId);
        if (s == null || !Long.valueOf(0L).equals(s.getDeletedAt())) {
            throw BizException.of(ErrorCode.PROCESS_STEP_NOT_FOUND, "工步 id=" + stepId);
        }
        requireOp(r.getId(), s.getOperationId());
        s.setDeletedAt(nextDeleteStamp());
        stepMapper.updateById(s);
        auditService.human("PROCESS_STEP_DELETE", T, r.getId(), r.getRouteCode(), kv("stepId", stepId));
    }

    // ==================================================================
    // PBOM 行
    // ==================================================================

    @Override
    @Transactional
    public ProcessRouteVO.LineVO addLine(String routeCode, ProcessRouteCmd.SaveLine cmd) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessRoute r = requireRoute(routeCode);
        assertEditable(r);
        if (cmd == null || cmd.operationId() == null || cmd.childPartId() == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "必须指定工序（operationId）与子件（childPartId）");
        }
        ProcessOperation op = requireOp(r.getId(), cmd.operationId());
        PartRevision childRev = requireReleasedChild(cmd.childPartId(), cmd.childRevisionId());

        ProcessBomLine line = new ProcessBomLine();
        line.setId(IdWorker.getId());
        line.setTenantId(r.getTenantId());
        line.setRouteId(r.getId());
        line.setOperationId(op.getId());
        line.setLineNumber(StringUtils.hasText(cmd.lineNumber()) ? cmd.lineNumber().trim() : nextLineNo(op.getId()));
        applyLine(line, cmd, childRev);
        line.setDeletedAt(0L);
        line.setCreatedBy(UserContext.get());
        line.setUpdatedBy(UserContext.get());
        try {
            lineMapper.insert(line);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "工序 " + op.getOpNo() + " 下已有行号 " + line.getLineNumber());
        }
        auditService.human("PROCESS_PBOM_ADD", T, r.getId(), r.getRouteCode() + "/" + op.getOpNo(),
                kv("line", line.getLineNumber(), "child", childRev.getPartId(),
                        "qty", line.getQuantity(), "scrapRate", line.getScrapRate(), "role", line.getItemRole()));
        return lineVoOf(line);
    }

    @Override
    @Transactional
    public ProcessRouteVO.LineVO updateLine(String routeCode, Long lineId, ProcessRouteCmd.SaveLine cmd) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessRoute r = requireRoute(routeCode);
        assertEditable(r);
        ProcessBomLine line = lineMapper.selectById(lineId);
        if (line == null || !Long.valueOf(0L).equals(line.getDeletedAt())
                || !r.getId().equals(line.getRouteId())) {
            throw BizException.of(ErrorCode.PROCESS_LINE_NOT_FOUND, "PBOM 行 id=" + lineId);
        }
        if (cmd != null && cmd.operationId() != null && !cmd.operationId().equals(line.getOperationId())) {
            requireOp(r.getId(), cmd.operationId());
            line.setOperationId(cmd.operationId());
        }
        if (cmd != null && cmd.childPartId() != null && !cmd.childPartId().equals(line.getChildPartId())) {
            PartRevision childRev = requireReleasedChild(cmd.childPartId(), cmd.childRevisionId());
            applyLine(line, cmd, childRev);
        } else {
            applyLine(line, cmd, null);
        }
        line.setUpdatedBy(UserContext.get());
        lineMapper.updateById(line);
        auditService.human("PROCESS_PBOM_UPDATE", T, r.getId(), r.getRouteCode(), kv("lineId", lineId));
        return lineVoOf(line);
    }

    @Override
    @Transactional
    public void deleteLine(String routeCode, Long lineId) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessRoute r = requireRoute(routeCode);
        assertEditable(r);
        ProcessBomLine line = lineMapper.selectById(lineId);
        if (line == null || !Long.valueOf(0L).equals(line.getDeletedAt())
                || !r.getId().equals(line.getRouteId())) {
            throw BizException.of(ErrorCode.PROCESS_LINE_NOT_FOUND, "PBOM 行 id=" + lineId);
        }
        line.setDeletedAt(nextDeleteStamp());
        lineMapper.updateById(line);
        auditService.human("PROCESS_PBOM_DELETE", T, r.getId(), r.getRouteCode(), kv("lineId", lineId));
    }

    /**
     * 可流转目标列表。
     *
     * <p>为什么不顺手返回"全部状态再让前端挑"：那样前端就得自己判"从当前状态出发哪条边存在"，
     *     等于把状态机搬进前端。这里直接按 {@code from_state_code} 查，前端拿到的就是可点的。
     *
     * <p>返回的 toStateName 取自 {@code md_lifecycle_state.display_name} ——
     *     状态中文名是数据，不是前端常量；客户把「审批中」改成「工艺会签中」，界面自动跟着变。
     */
    @Override
    public List<TransitionOption> transitions(String stateCode) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.READ);
        List<MdLifecycleTransition> edges = transitionMapper.selectList(
                Wrappers.<MdLifecycleTransition>lambdaQuery()
                        .eq(MdLifecycleTransition::getTemplateId, TEMPLATE_ID)
                        .eq(StringUtils.hasText(stateCode),
                                MdLifecycleTransition::getFromStateCode, upper(stateCode, null)));
        if (edges.isEmpty()) {
            return List.of();
        }
        Map<String, String> names = stateMapper.selectList(Wrappers.<MdLifecycleState>lambdaQuery()
                        .eq(MdLifecycleState::getTemplateId, TEMPLATE_ID))
                .stream()
                .collect(java.util.stream.Collectors.toMap(MdLifecycleState::getStateCode,
                        s -> s.getDisplayName() == null ? s.getStateCode() : s.getDisplayName(),
                        (a, b) -> a));
        return edges.stream()
                .map(e -> new TransitionOption(
                        e.getFromStateCode(),
                        names.getOrDefault(e.getFromStateCode(), e.getFromStateCode()),
                        e.getToStateCode(),
                        names.getOrDefault(e.getToStateCode(), e.getToStateCode()),
                        e.getTransitionType()))
                .sorted(Comparator.comparing(TransitionOption::toState))
                .toList();
    }

    /**
     * 候选版本列表。
     *
     * <p>★ 只对<b>「已发布」</b>的零件建工艺（口径：工艺策划的依据是定稿图纸）。
     *    草案阶段就排工艺，等于让车间按一张还会改的图准备工装 ——
     *    而图纸一改，那些准备工作的成本已经沉没了。
     *    所以这里不是"查全部版本"，而是"查可以排工艺的版本"。
     */
    @Override
    public List<RevisionOption> revisionOptions(String keyword, int limit) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.READ);
        int size = Math.min(200, Math.max(1, limit));
        LambdaQueryWrapper<PartRevision> w = Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getTenantId, TenantContext.get())
                .eq(PartRevision::getDeletedAt, 0L)
                .eq(PartRevision::getStateCode, LifecycleState.RELEASED)
                .orderByDesc(PartRevision::getCreatedAt);
        List<PartRevision> revs = revisionMapper.selectList(w).stream().limit(size).toList();
        if (revs.isEmpty()) {
            return List.of();
        }
        Set<Long> pids = new LinkedHashSet<>();
        revs.forEach(r -> pids.add(r.getPartId()));
        Map<Long, Part> parts = lookup.partsByIds(new ArrayList<>(pids));

        // 已建过路线的版本（任意类型）标出来，避免用户撞唯一键后才知道
        List<ProcessRoute> existing = routeMapper.selectList(Wrappers.<ProcessRoute>lambdaQuery()
                .eq(ProcessRoute::getTenantId, TenantContext.get())
                .eq(ProcessRoute::getDeletedAt, 0L)
                .in(ProcessRoute::getPartRevisionId, revs.stream().map(PartRevision::getId).toList()));
        Set<Long> withRoute = existing.stream().map(ProcessRoute::getPartRevisionId)
                .collect(java.util.stream.Collectors.toSet());

        // 关键字在物料编码 / 名称上过滤（版本层面的模糊匹配没有业务意义）
        String kw = keyword == null ? "" : keyword.trim().toLowerCase();
        return revs.stream()
                .filter(r -> {
                    if (kw.isEmpty()) return true;
                    Part p = parts.get(r.getPartId());
                    if (p == null) return false;
                    return String.valueOf(p.getPartNumber()).toLowerCase().contains(kw)
                            || String.valueOf(p.getName()).toLowerCase().contains(kw);
                })
                .map(r -> {
                    Part p = parts.get(r.getPartId());
                    return new RevisionOption(
                            r.getId(),
                            r.getPartId(),
                            p == null ? null : p.getPartNumber(),
                            p == null ? null : p.getName(),
                            r.getRevision(),
                            r.getStateCode(),
                            withRoute.contains(r.getId()));
                })
                .toList();
    }

    @Override
    public List<ProcessRouteVO.LineVO> lines(String routeCode) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.READ);
        ProcessRoute r = requireRoute(routeCode);
        List<ProcessBomLine> rows = lineMapper.selectList(Wrappers.<ProcessBomLine>lambdaQuery()
                .eq(ProcessBomLine::getRouteId, r.getId())
                .eq(ProcessBomLine::getDeletedAt, 0L)
                .orderByAsc(ProcessBomLine::getOperationId)
                .orderByAsc(ProcessBomLine::getLineNumber));
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<Long> partIds = new LinkedHashSet<>();
        Set<Long> revIds = new LinkedHashSet<>();
        rows.forEach(x -> {
            partIds.add(x.getChildPartId());
            if (x.getChildRevisionId() != null) {
                revIds.add(x.getChildRevisionId());
            }
        });
        Map<Long, Part> parts = lookup.partsByIds(new ArrayList<>(partIds));
        Map<Long, PartRevision> revs = revIds.isEmpty() ? Map.of()
                : revisionMapper.selectBatchIds(revIds).stream()
                .collect(java.util.stream.Collectors.toMap(PartRevision::getId, x -> x));
        return toLineVo(rows, parts, revs);
    }

    // ==================================================================
    // 内部
    // ==================================================================

    private ProcessRoute requireRoute(String routeCode) {
        if (!StringUtils.hasText(routeCode)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "路线编码不能为空");
        }
        ProcessRoute r = routeMapper.selectOne(Wrappers.<ProcessRoute>lambdaQuery()
                .eq(ProcessRoute::getTenantId, TenantContext.get())
                .eq(ProcessRoute::getRouteCode, routeCode.trim())
                .eq(ProcessRoute::getDeletedAt, 0L));
        if (r == null) {
            throw BizException.of(ErrorCode.PROCESS_ROUTE_NOT_FOUND, "路线编码 " + routeCode);
        }
        return r;
    }

    private ProcessOperation requireOp(Long routeId, Long operationId) {
        ProcessOperation op = operationId == null ? null : opMapper.selectById(operationId);
        if (op == null || !Long.valueOf(0L).equals(op.getDeletedAt()) || !routeId.equals(op.getRouteId())) {
            throw BizException.of(ErrorCode.PROCESS_OP_NOT_FOUND, "工序 id=" + operationId);
        }
        return op;
    }

    /**
     * 闸门：只有「编制中」可改结构。
     *
     * <p>审核中也不行 —— 审核看的那份内容如果在审的过程中被改，
     * 批准的就是另一份东西了（与文档域对待 UNDER_REVIEW 的态度一致）。
     */
    private void assertEditable(ProcessRoute r) {
        if (!LifecycleState.INWORK.equalsIgnoreCase(r.getStateCode())) {
            throw BizException.of(ErrorCode.PROCESS_ROUTE_STATE_LOCKED,
                    "路线 " + r.getRouteCode() + " 当前状态为 " + r.getStateCode()
                            + "，只有「编制中（INWORK）」可以修改结构");
        }
    }

    /** Copies the given fields to an operation and validates them; fields left out stay unchanged. */
    private void applyOperation(ProcessOperation op, ProcessRouteCmd.SaveOperation cmd, ProcessRoute r) {
        if (cmd.opName() != null) {
            op.setOpName(cmd.opName().trim());
        }
        String type = upper(cmd.opType(), op.getOpType() == null ? "MACHINING" : op.getOpType());
        op.setOpType(type);
        if (cmd.workCenterCode() != null) {
            op.setWorkCenterCode(trimToNull(cmd.workCenterCode()));
        }
        BigDecimal te = cmd.setupTimeMin() == null ? nz(op.getSetupTimeMin()) : cmd.setupTimeMin();
        BigDecimal tp = cmd.runTimeMin() == null ? nz(op.getRunTimeMin()) : cmd.runTimeMin();
        checkMinutes(te, "准终时间");
        checkMinutes(tp, "单件时间");
        int n = cmd.batchSize() == null ? (op.getBatchSize() == null ? 1 : op.getBatchSize()) : cmd.batchSize();
        if (n < 1) {
            throw BizException.of(ErrorCode.PROCESS_TIME_INVALID, "摊派批量必须 ≥ 1（= 不摊派）");
        }
        // ★ 外协不填工时直接拒绝：外协是整个周期里最长的一段，
        //   空着会让排产凭空少几天，且没有任何报错提示。
        if ("OUTSOURCE".equals(type) && tp.compareTo(BigDecimal.ZERO) <= 0) {
            throw BizException.of(ErrorCode.PROCESS_OP_TIME_REQUIRED,
                    "工序 " + op.getOpNo() + " 是外协工序，单件时间不能为 0");
        }
        op.setSetupTimeMin(te);
        op.setRunTimeMin(tp);
        op.setBatchSize(n);
        op.setIsKeyOp(cmd.isKeyOp() != null ? cmd.isKeyOp() : Boolean.TRUE.equals(op.getIsKeyOp()));
        op.setIsInspectionOp(cmd.isInspectionOp() != null
                ? cmd.isInspectionOp() : Boolean.TRUE.equals(op.getIsInspectionOp()));
        if (cmd.sourcePartId() != null) {
            lookup.requirePart(cmd.sourcePartId());
            op.setSourcePartId(cmd.sourcePartId());
        }
        if (cmd.outPartId() != null) {
            lookup.requirePart(cmd.outPartId());
            op.setOutPartId(cmd.outPartId());
        }
        if (cmd.remark() != null) {
            op.setRemark(cmd.remark());
        }
        op.setUpdatedBy(UserContext.get());
    }

    /** Copies the given fields to a step. */
    private void applyStep(ProcessStep s, ProcessRouteCmd.SaveStep cmd) {
        if (cmd == null) {
            return;
        }
        if (cmd.stepText() != null) {
            s.setStepText(cmd.stepText());
        }
        if (cmd.paramJson() != null) {
            s.setParamJson(trimToNull(cmd.paramJson()));
        }
        if (cmd.toolCode() != null) {
            // 只存引用，不校验存在性 —— 工装库在 MES（口径 8）
            s.setToolCode(trimToNull(cmd.toolCode()));
        }
        if (cmd.gaugeCode() != null) {
            s.setGaugeCode(trimToNull(cmd.gaugeCode()));
        }
        s.setUpdatedBy(UserContext.get());
    }

    /** Copies the given fields to a material line and validates the quantity. */
    private void applyLine(ProcessBomLine line, ProcessRouteCmd.SaveLine cmd, PartRevision childRev) {
        if (cmd == null) {
            return;
        }
        if (childRev != null) {
            line.setChildPartId(childRev.getPartId());
            line.setChildRevisionId(childRev.getId());
        }
        if (cmd.quantity() != null) {
            if (cmd.quantity().compareTo(BigDecimal.ZERO) <= 0) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "用量必须大于 0");
            }
            line.setQuantity(cmd.quantity());
        } else if (line.getQuantity() == null) {
            line.setQuantity(BigDecimal.ONE);
        }
        if (cmd.unit() != null) {
            line.setUnit(trimToNull(cmd.unit()));
        }
        if (cmd.scrapRate() != null) {
            if (cmd.scrapRate().compareTo(BigDecimal.ZERO) < 0
                    || cmd.scrapRate().compareTo(BigDecimal.ONE) >= 0) {
                throw BizException.of(ErrorCode.PROCESS_SCRAP_RATE_INVALID,
                        "损耗率必须在 [0, 1) 内，收到 " + cmd.scrapRate());
            }
            line.setScrapRate(cmd.scrapRate());
        } else if (line.getScrapRate() == null) {
            line.setScrapRate(BigDecimal.ZERO);
        }
        if (cmd.itemRole() != null) {
            line.setItemRole(upper(cmd.itemRole(), "NORMAL"));
        } else if (line.getItemRole() == null) {
            line.setItemRole("NORMAL");
        }
        if (cmd.findNumber() != null) {
            line.setFindNumber(trimToNull(cmd.findNumber()));
        }
        if (cmd.remark() != null) {
            line.setRemark(cmd.remark());
        }
        line.setUpdatedBy(UserContext.get());
    }

    private PartRevision requireReleasedChild(Long childPartId, Long childRevisionId) {
        Part child = lookup.requirePart(childPartId);
        Long revId = childRevisionId != null ? childRevisionId : lookup.resolveLatestRevisionId(child.getId());
        if (revId == null) {
            throw BizException.of(ErrorCode.PROCESS_LINE_CHILD_NOT_RELEASED,
                    "子件 " + child.getPartNumber() + " 没有任何版本");
        }
        PartRevision rev = lookup.requireRevision(revId);
        if (!LifecycleState.RELEASED.equalsIgnoreCase(rev.getStateCode())) {
            throw BizException.of(ErrorCode.PROCESS_LINE_CHILD_NOT_RELEASED,
                    "子件 " + child.getPartNumber() + " 当前状态为 " + rev.getStateCode()
                            + "，只有已发布（RELEASED）的物料能挂进 PBOM（闸门表「可进 BOM」）");
        }
        return rev;
    }

    private void checkMinutes(BigDecimal v, String label) {
        if (v == null) {
            return;
        }
        if (v.compareTo(BigDecimal.ZERO) < 0 || v.compareTo(MAX_MINUTES) > 0 || v.scale() > 2) {
            throw BizException.of(ErrorCode.PROCESS_TIME_INVALID,
                    label + " 必须在 0~100000 分钟内且精度不超过 0.01，收到 " + v);
        }
    }

    /** Soft-deletes an operation together with its steps and material lines. */
    private void cascadeDeleteOperation(Long operationId, long del) {
        ProcessOperation op = opMapper.selectById(operationId);
        if (op != null) {
            op.setDeletedAt(del);
            opMapper.updateById(op);
        }
        for (ProcessStep s : stepMapper.selectList(Wrappers.<ProcessStep>lambdaQuery()
                .eq(ProcessStep::getOperationId, operationId)
                .eq(ProcessStep::getDeletedAt, 0L))) {
            s.setDeletedAt(del);
            stepMapper.updateById(s);
        }
        for (ProcessBomLine l : lineMapper.selectList(Wrappers.<ProcessBomLine>lambdaQuery()
                .eq(ProcessBomLine::getOperationId, operationId)
                .eq(ProcessBomLine::getDeletedAt, 0L))) {
            l.setDeletedAt(del);
            lineMapper.updateById(l);
        }
    }

    private String nextLineNo(Long operationId) {
        List<ProcessBomLine> rows = lineMapper.selectList(Wrappers.<ProcessBomLine>lambdaQuery()
                .eq(ProcessBomLine::getOperationId, operationId)
                .eq(ProcessBomLine::getDeletedAt, 0L));
        int max = 0;
        for (ProcessBomLine l : rows) {
            try {
                max = Math.max(max, Integer.parseInt(l.getLineNumber()));
            } catch (NumberFormatException ignored) {
                // 非数字行号（客户历史数据）不参与自增，从 10 起
            }
        }
        return String.valueOf(max == 0 ? 10 : max + 10);
    }

    private List<ProcessOperation> opsOf(Long routeId) {
        return opMapper.selectList(Wrappers.<ProcessOperation>lambdaQuery()
                .eq(ProcessOperation::getRouteId, routeId)
                .eq(ProcessOperation::getDeletedAt, 0L)
                .orderByAsc(ProcessOperation::getOpNo));
    }

    private static List<Long> ids(List<ProcessOperation> ops) {
        return ops.stream().map(ProcessOperation::getId).toList();
    }

    /**
     * 单件累计工时 Tc = Tp + Te / n。
     *
     * <p>只在读的时候算 —— 库里没有这一列，"改了批量忘了改 Tc"这种脏数据
     * 在结构上就不可能出现。
     */
    static BigDecimal tcOf(ProcessOperation op) {
        BigDecimal tp = nz(op.getRunTimeMin());
        BigDecimal te = nz(op.getSetupTimeMin());
        int n = op.getBatchSize() == null || op.getBatchSize() < 1 ? 1 : op.getBatchSize();
        return tp.add(te.divide(BigDecimal.valueOf(n), 6, RoundingMode.HALF_UP))
                .setScale(2, RoundingMode.HALF_UP);
    }

    /** Builds the route view with operations, steps and materials nested. */
    private ProcessRouteVO toVo(ProcessRoute r, List<ProcessOperation> ops, List<ProcessStep> steps,
                                List<ProcessBomLine> lines) {
        Part part = null;
        PartRevision rev = null;
        try {
            rev = revisionMapper.selectById(r.getPartRevisionId());
            part = lookup.requirePart(r.getPartId());
        } catch (RuntimeException e) {
            log.debug("工艺路线 {} 的物料信息读取失败：{}", r.getRouteCode(), e.getMessage());
        }
        Map<Long, List<ProcessStep>> stepMap = new HashMap<>();
        steps.forEach(s -> stepMap.computeIfAbsent(s.getOperationId(), k -> new ArrayList<>()).add(s));
        Map<Long, List<ProcessBomLine>> lineMap = new HashMap<>();
        lines.forEach(l -> lineMap.computeIfAbsent(l.getOperationId(), k -> new ArrayList<>()).add(l));

        Set<Long> partIds = new LinkedHashSet<>();
        Set<Long> revIds = new LinkedHashSet<>();
        lines.forEach(l -> {
            partIds.add(l.getChildPartId());
            if (l.getChildRevisionId() != null) {
                revIds.add(l.getChildRevisionId());
            }
        });
        ops.forEach(o -> {
            if (o.getSourcePartId() != null) {
                partIds.add(o.getSourcePartId());
            }
            if (o.getOutPartId() != null) {
                partIds.add(o.getOutPartId());
            }
        });
        Map<Long, Part> parts = partIds.isEmpty() ? Map.of() : lookup.partsByIds(new ArrayList<>(partIds));
        Map<Long, PartRevision> revs = revIds.isEmpty() ? Map.of()
                : revisionMapper.selectBatchIds(revIds).stream()
                .collect(java.util.stream.Collectors.toMap(PartRevision::getId, x -> x));

        List<ProcessRouteVO.OperationVO> opVos = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (ProcessOperation op : ops) {
            List<ProcessStep> ss = stepMap.getOrDefault(op.getId(), List.of()).stream()
                    .sorted(Comparator.comparing(ProcessStep::getStepNo,
                            Comparator.comparingInt(ProcessRouteServiceImpl::stepOrder)))
                    .toList();
            List<ProcessBomLine> ls = lineMap.getOrDefault(op.getId(), List.of()).stream()
                    .sorted(Comparator.comparing(ProcessBomLine::getLineNumber,
                            Comparator.comparingInt(ProcessRouteServiceImpl::lineOrder)))
                    .toList();
            total = total.add(tcOf(op));
            opVos.add(toOpVo(op, ss, ls, parts, revs));
        }
        return new ProcessRouteVO(r.getId(), r.getRouteCode(), r.getRouteName(), r.getRouteType(),
                r.getSiteCode(), r.getStateCode(), r.getVersionLabel(),
                r.getPartId(), part == null ? null : part.getPartNumber(), part == null ? null : part.getName(),
                r.getPartRevisionId(), rev == null ? null : rev.getRevision(),
                r.getSourceEbomStructureId(), r.getContentHash(), r.getPublishedAt(), r.getRemark(),
                opVos.size(), total, opVos);
    }

    private ProcessRouteVO.StepVO toStepVo(ProcessStep s) {
        return new ProcessRouteVO.StepVO(s.getId(), s.getStepNo(), s.getStepText(),
                s.getParamJson(), s.getToolCode(), s.getGaugeCode());
    }

    private ProcessRouteVO.OperationVO toOpVo(ProcessOperation op, List<ProcessStep> ss, List<ProcessBomLine> ls,
                                              Map<Long, Part> parts, Map<Long, PartRevision> revs) {
        Part src = op.getSourcePartId() == null ? null : parts.get(op.getSourcePartId());
        Part out = op.getOutPartId() == null ? null : parts.get(op.getOutPartId());
        return new ProcessRouteVO.OperationVO(
                op.getId(), op.getOpNo(), op.getOpName(), op.getOpType(), op.getWorkCenterCode(),
                op.getSetupTimeMin(), op.getRunTimeMin(), op.getBatchSize(), tcOf(op),
                op.getIsKeyOp(), op.getIsInspectionOp(),
                op.getSourcePartId(), src == null ? null : src.getPartNumber(),
                op.getOutPartId(), out == null ? null : out.getPartNumber(),
                op.getRemark(),
                ss.stream().map(this::toStepVo).toList(),
                toLineVo(ls, parts, revs));
    }

    /** 单行回显：只取这一行的子件信息，不打整条路线的查询 */
    private ProcessRouteVO.LineVO lineVoOf(ProcessBomLine line) {
        Part child = null;
        PartRevision childRev = null;
        try {
            child = lookup.requirePart(line.getChildPartId());
            if (line.getChildRevisionId() != null) {
                childRev = revisionMapper.selectById(line.getChildRevisionId());
            }
        } catch (RuntimeException e) {
            log.debug("PBOM 行 {} 的子件信息读取失败：{}", line.getId(), e.getMessage());
        }
        return new ProcessRouteVO.LineVO(line.getId(), line.getLineNumber(), line.getChildPartId(),
                child == null ? null : child.getPartNumber(), child == null ? null : child.getName(),
                line.getChildRevisionId(), childRev == null ? null : childRev.getRevision(),
                line.getQuantity(), line.getUnit(), line.getScrapRate(), line.getItemRole(),
                line.getFindNumber(), line.getSourceLineNumber());
    }

    private List<ProcessRouteVO.LineVO> toLineVo(List<ProcessBomLine> rows, Map<Long, Part> parts,
                                                 Map<Long, PartRevision> revs) {
        List<ProcessRouteVO.LineVO> out = new ArrayList<>(rows.size());
        for (ProcessBomLine l : rows) {
            Part child = parts.get(l.getChildPartId());
            PartRevision childRev = l.getChildRevisionId() == null ? null : revs.get(l.getChildRevisionId());
            out.add(new ProcessRouteVO.LineVO(l.getId(), l.getLineNumber(), l.getChildPartId(),
                    child == null ? null : child.getPartNumber(),
                    child == null ? null : child.getName(),
                    l.getChildRevisionId(), childRev == null ? null : childRev.getRevision(),
                    l.getQuantity(), l.getUnit(), l.getScrapRate(), l.getItemRole(),
                    l.getFindNumber(), l.getSourceLineNumber()));
        }
        return out;
    }

    /** 发布指纹：路线表头 + 工序 + PBOM 行（工步参数不进指纹，改工步文本不该触发重发） */
    private String contentHash(ProcessRoute r) {
        StringBuilder sb = new StringBuilder();
        sb.append(r.getRouteCode()).append('|').append(r.getRouteType()).append('|').append(r.getSiteCode())
                .append('|').append(r.getVersionLabel()).append('\n');
        for (ProcessOperation op : opsOf(r.getId())) {
            sb.append(op.getOpNo()).append('|').append(op.getOpName()).append('|').append(op.getOpType())
                    .append('|').append(nz(op.getSetupTimeMin())).append('|').append(nz(op.getRunTimeMin()))
                    .append('|').append(op.getBatchSize()).append('|').append(op.getWorkCenterCode())
                    .append('\n');
        }
        for (ProcessBomLine l : lineMapper.selectList(Wrappers.<ProcessBomLine>lambdaQuery()
                .eq(ProcessBomLine::getRouteId, r.getId())
                .eq(ProcessBomLine::getDeletedAt, 0L)
                .orderByAsc(ProcessBomLine::getOperationId).orderByAsc(ProcessBomLine::getLineNumber))) {
            sb.append(l.getOperationId()).append('|').append(l.getLineNumber()).append('|')
                    .append(l.getChildPartId()).append('|').append(l.getQuantity()).append('|')
                    .append(l.getScrapRate()).append('|').append(l.getItemRole()).append('\n');
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : d) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 软删时间戳：进程内单调递增，避免"删完立刻重建同一工序号"撞唯一约束 */
    private static long nextDeleteStamp() {
        long now = System.currentTimeMillis();
        return DELETE_TICK.updateAndGet(prev -> Math.max(now, prev + 1));
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String trimToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private static String upper(String s, String dft) {
        return StringUtils.hasText(s) ? s.trim().toUpperCase() : dft;
    }

    /** 行号/工步号是字符串，排序要按数值（"10" < "20"，但字符串比较会给出 "100" < "20"） */
    private static int stepOrder(String s) {
        try {
            return Integer.parseInt(s);
        } catch (RuntimeException e) {
            return Integer.MAX_VALUE;
        }
    }

    private static int lineOrder(String s) {
        return stepOrder(s);
    }
}
