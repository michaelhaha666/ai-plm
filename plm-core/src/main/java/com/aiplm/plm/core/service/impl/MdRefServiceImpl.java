package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.core.domain.MdStage;
import com.aiplm.plm.core.domain.MdUnit;
import com.aiplm.plm.core.dto.StageVO;
import com.aiplm.plm.core.dto.UnitVO;
import com.aiplm.plm.core.mapper.MdStageMapper;
import com.aiplm.plm.core.mapper.MdUnitMapper;
import com.aiplm.plm.core.service.MdRefService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;

/** Read-only reference data for selection lists. */
@Service
public class MdRefServiceImpl implements MdRefService {

    private final MdUnitMapper unitMapper;
    private final MdStageMapper stageMapper;

    public MdRefServiceImpl(MdUnitMapper unitMapper, MdStageMapper stageMapper) {
        this.unitMapper = unitMapper;
        this.stageMapper = stageMapper;
    }

    @Override
    public List<UnitVO> listUnits() {
        return unitMapper.selectList(Wrappers.<MdUnit>lambdaQuery()
                        .eq(MdUnit::getTenantId, TenantContext.get())
                        .eq(MdUnit::getDeletedAt, 0L)
                        .orderByAsc(MdUnit::getSortOrder))
                .stream()
                .map(u -> new UnitVO(
                        u.getId(),
                        u.getUnitCode(),
                        u.getName(),
                        u.getQuantityType(),
                        Boolean.TRUE.equals(u.getIsSi()),
                        u.getBaseUnitCode(),
                        u.getFactor() == null ? BigDecimal.ONE : u.getFactor(),
                        u.getUnitShift() == null ? BigDecimal.ZERO : u.getUnitShift(),
                        u.getSortOrder() == null ? 0 : u.getSortOrder()))
                .toList();
    }

    @Override
    public List<StageVO> listStages() {
        // 只取全局阶段（owner_id IS NULL）。按产品线定制的阶段属于具体产品线的配置，
        // 在"新建物料"这个通用入口里不该出现 —— 否则用户会看到一堆别的产品线的阶段名。
        return stageMapper.selectList(Wrappers.<MdStage>lambdaQuery()
                        .eq(MdStage::getTenantId, TenantContext.get())
                        .eq(MdStage::getDeletedAt, 0L)
                        .isNull(MdStage::getOwnerId)
                        .orderByAsc(MdStage::getSortOrder))
                .stream()
                .map(s -> new StageVO(
                        s.getId(),
                        s.getStageCode(),
                        s.getName(),
                        s.getOwnerId(),
                        s.getOwnerType(),
                        s.getIcon(),
                        s.getColor(),
                        s.getSortOrder() == null ? 0 : s.getSortOrder()))
                .toList();
    }
}
