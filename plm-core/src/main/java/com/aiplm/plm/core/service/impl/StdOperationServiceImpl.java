package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.domain.MdStdOperation;
import com.aiplm.plm.core.mapper.MdDictMapper;
import com.aiplm.plm.core.mapper.MdStdOperationMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.StdOperationService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * 标准工序库实现。口径见 {@link StdOperationService} 接口注释。
 *
 * <p><b>为什么校验照抄路线工序的那一套</b>（工时范围 / 外协必填单件工时 / 批量 ≥ 1）：
 * 模板是拿来拷进路线的 —— 库里能存、拷出去被闸门拦住的模板，会让"从库插入"
 * 这个功能在用户眼里变成"半成品"。两边口径必须同宽。
 */
@Slf4j
@Service
public class StdOperationServiceImpl implements StdOperationService {

    /** 主数据统一走 MD 域权限 —— 与 IBA / 类型 / 字典 / 站点一致 */
    private static final String T_MD = AclTargets.MD;

    /** 下拉最多给这么多条：标准工序库是"翻着挑"不是"全量铺开" */
    private static final int LIST_LIMIT = 200;

    private final MdStdOperationMapper opMapper;
    private final MdDictMapper dictMapper;
    private final AclService aclService;
    private final AuditService auditService;

    public StdOperationServiceImpl(MdStdOperationMapper opMapper, MdDictMapper dictMapper,
                                   AclService aclService, AuditService auditService) {
        this.opMapper = opMapper;
        this.dictMapper = dictMapper;
        this.aclService = aclService;
        this.auditService = auditService;
    }

    @Override
    public PageResult<StdOpVO> page(long current, long size, String keyword, String opType) {
        aclService.requireDomainPerm(UserContext.get(), T_MD, PermBits.READ);
        long c = Math.max(1, current);
        int s = (int) Math.min(100, Math.max(1, size));
        List<MdStdOperation> rows = select(keyword, opType);
        int from = (int) Math.min(rows.size(), (c - 1) * s);
        int to = Math.min(rows.size(), from + s);
        Map<String, String> labels = dictLabels();
        return new PageResult<>(rows.size(), (rows.size() + s - 1) / s, c, s,
                rows.subList(from, to).stream().map(o -> toVo(o, labels)).collect(Collectors.toList()));
    }

    @Override
    public List<StdOpVO> list(String keyword, String opType) {
        aclService.requireDomainPerm(UserContext.get(), T_MD, PermBits.READ);
        Map<String, String> labels = dictLabels();
        return select(keyword, opType).stream().limit(LIST_LIMIT)
                .map(o -> toVo(o, labels)).collect(Collectors.toList());
    }

    private List<MdStdOperation> select(String keyword, String opType) {
        String kw = StringUtils.hasText(keyword) ? keyword.trim() : null;
        return opMapper.selectList(Wrappers.<MdStdOperation>lambdaQuery()
                .eq(MdStdOperation::getTenantId, TenantContext.get())
                .eq(MdStdOperation::getDeletedAt, 0L)
                .eq(StringUtils.hasText(opType), MdStdOperation::getOpType, opType)
                .and(kw != null, w -> w.like(MdStdOperation::getOpCode, kw)
                        .or().like(MdStdOperation::getOpName, kw))
                .orderByAsc(MdStdOperation::getOpCode));
    }

    @Override
    @Transactional
    public Long create(StdOpCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), T_MD, PermBits.CREATE);
        String code = requireCode(cmd);
        if (countByCode(code) > 0) {
            throw BizException.of(ErrorCode.MD_STD_OP_DUPLICATED, "标准工序编码 " + code + " 已存在");
        }
        MdStdOperation op = new MdStdOperation();
        op.setId(IdWorker.getId());
        op.setTenantId(TenantContext.get());
        op.setOpCode(code);
        apply(op, cmd);
        opMapper.insert(op);
        auditService.human("MD_STD_OP_CREATE", T_MD, op.getId(), code,
                kv("opName", op.getOpName(), "opType", op.getOpType(), "tcMin", tcOf(op)));
        return op.getId();
    }

    @Override
    @Transactional
    public void update(Long id, StdOpCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), T_MD, PermBits.UPDATE);
        MdStdOperation op = load(id);
        // 口径二：编码创建后不可改。传了不一样的编码 = 想改，明确拒绝而不是静默忽略
        if (cmd != null && StringUtils.hasText(cmd.opCode()) && !cmd.opCode().trim().equals(op.getOpCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "标准工序编码不可修改（当前 " + op.getOpCode() + "）；要换编码请新建一条");
        }
        apply(op, cmd);
        op.setUpdatedBy(UserContext.get());
        opMapper.updateById(op);
        auditService.human("MD_STD_OP_UPDATE", T_MD, op.getId(), op.getOpCode(),
                kv("opName", op.getOpName(), "opType", op.getOpType(), "tcMin", tcOf(op)));
    }

    @Override
    @Transactional
    public void remove(Long id) {
        aclService.requireDomainPerm(UserContext.get(), T_MD, PermBits.DELETE);
        MdStdOperation op = load(id);
        op.setDeletedAt(IdWorker.getId());
        op.setUpdatedBy(UserContext.get());
        opMapper.updateById(op);
        auditService.human("MD_STD_OP_DELETE", T_MD, op.getId(), op.getOpCode(), kv());
    }

    @Override
    public MdStdOperation require(Long id) {
        return load(id);
    }

    // ==================================================================
    // 内部
    // ==================================================================

    private MdStdOperation load(Long id) {
        MdStdOperation op = id == null ? null : opMapper.selectById(id);
        if (op == null || !Objects.equals(op.getTenantId(), TenantContext.get()) || op.getDeletedAt() == null
                || op.getDeletedAt() != 0L) {
            throw BizException.of(ErrorCode.MD_STD_OP_NOT_FOUND, "标准工序不存在：" + id);
        }
        return op;
    }

    /** Copies and validates the fields of a standard operation. */
    private void apply(MdStdOperation op, StdOpCmd cmd) {
        if (cmd == null || !StringUtils.hasText(cmd.opName())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "工序名称必填");
        }
        if (cmd.opName() != null) {
            op.setOpName(cmd.opName().trim());
        }
        String type = StringUtils.hasText(cmd.opType()) ? cmd.opType().trim().toUpperCase() : "MACHINING";
        if (!dictLabels().containsKey(type)) {
            throw BizException.of(ErrorCode.MD_STD_OP_TYPE_INVALID,
                    "工序类型 " + type + " 不在字典 PROCESS_OP_TYPE 里");
        }
        op.setOpType(type);
        op.setWorkCenterCode(StringUtils.hasText(cmd.workCenterCode()) ? cmd.workCenterCode().trim() : null);
        BigDecimal te = nz(cmd.setupTimeMin());
        BigDecimal tp = nz(cmd.runTimeMin());
        checkMinutes(te, "准终时间");
        checkMinutes(tp, "单件时间");
        int n = cmd.batchSize() == null ? 1 : cmd.batchSize();
        if (n < 1) {
            throw BizException.of(ErrorCode.PROCESS_TIME_INVALID, "摊派批量必须 ≥ 1（= 不摊派）");
        }
        // 与路线工序同一条硬规则：外协是周期最长环节，模板里就必须把单件时间带上
        if ("OUTSOURCE".equals(type) && tp.compareTo(BigDecimal.ZERO) <= 0) {
            throw BizException.of(ErrorCode.PROCESS_OP_TIME_REQUIRED,
                    "标准工序 " + op.getOpCode() + " 是外协类型，单件时间不能为 0");
        }
        op.setSetupTimeMin(te);
        op.setRunTimeMin(tp);
        op.setBatchSize(n);
        op.setIsKeyOp(Boolean.TRUE.equals(cmd.isKeyOp()));
        op.setIsInspectionOp(Boolean.TRUE.equals(cmd.isInspectionOp()));
        if (cmd.remark() != null) {
            op.setRemark(cmd.remark());
        }
        op.setUpdatedBy(UserContext.get());
    }

    private String requireCode(StdOpCmd cmd) {
        if (cmd == null || !StringUtils.hasText(cmd.opCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "标准工序编码必填");
        }
        return cmd.opCode().trim();
    }

    private long countByCode(String code) {
        Long n = opMapper.selectCount(Wrappers.<MdStdOperation>lambdaQuery()
                .eq(MdStdOperation::getTenantId, TenantContext.get())
                .eq(MdStdOperation::getOpCode, code)
                .eq(MdStdOperation::getDeletedAt, 0L));
        return n == null ? 0 : n;
    }

    private void checkMinutes(BigDecimal v, String what) {
        if (v == null || v.compareTo(BigDecimal.ZERO) < 0 || v.compareTo(new BigDecimal("100000")) > 0
                || v.scale() > 2) {
            throw BizException.of(ErrorCode.PROCESS_TIME_INVALID,
                    what + "必须是 0~100000 分钟内的数，精度不超过 0.01");
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private BigDecimal tcOf(MdStdOperation op) {
        int n = op.getBatchSize() == null || op.getBatchSize() < 1 ? 1 : op.getBatchSize();
        return nz(op.getRunTimeMin()).add(nz(op.getSetupTimeMin())
                .divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP));
    }

    private Map<String, String> dictLabels() {
        return dictMapper.selectList(Wrappers.<MdDict>lambdaQuery()
                        .eq(MdDict::getTenantId, TenantContext.get())
                        .eq(MdDict::getDictType, "PROCESS_OP_TYPE")
                        .eq(MdDict::getDeletedAt, 0L)).stream()
                .collect(Collectors.toMap(MdDict::getDictCode, MdDict::getDictLabel, (a, b) -> a));
    }

    private StdOpVO toVo(MdStdOperation o, Map<String, String> labels) {
        return new StdOpVO(o.getId(), o.getOpCode(), o.getOpName(), o.getOpType(),
                labels.getOrDefault(o.getOpType(), o.getOpType()), o.getWorkCenterCode(),
                o.getSetupTimeMin(), o.getRunTimeMin(), o.getBatchSize(), tcOf(o),
                o.getIsKeyOp(), o.getIsInspectionOp(), o.getRemark());
    }
}
