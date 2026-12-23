package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.MdView;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartIteration;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.mapper.MdViewMapper;
import com.aiplm.plm.core.mapper.PartIterationMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.PlmLookupService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Batch lookups of parts, revisions and views, shared by the BOM services to avoid queries per
 * row.
 */
@Service
@RequiredArgsConstructor
public class PlmLookupServiceImpl implements PlmLookupService {

    private final PartMapper partMapper;
    private final PartRevisionMapper revisionMapper;
    private final PartIterationMapper iterationMapper;
    private final MdViewMapper viewMapper;
    private final CapabilityService capabilityService;

    @Override
    public Part requirePart(Long partId) {
        if (partId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "物料 id 不能为空");
        }
        Part p = partMapper.selectOne(Wrappers.<Part>lambdaQuery()
                .eq(Part::getId, partId)
                .eq(Part::getTenantId, TenantContext.get())
                .eq(Part::getDeletedAt, 0L));
        if (p == null) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND, "物料不存在或已删除：" + partId);
        }
        return p;
    }

    @Override
    public Map<Long, Part> partsByIds(Collection<Long> partIds) {
        if (partIds == null || partIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = partIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<Part> rows = partMapper.selectList(Wrappers.<Part>lambdaQuery()
                .eq(Part::getTenantId, TenantContext.get())
                .eq(Part::getDeletedAt, 0L)
                .in(Part::getId, ids));
        Map<Long, Part> out = new LinkedHashMap<>();
        for (Part p : rows) {
            out.put(p.getId(), p);
        }
        return out;
    }

    @Override
    public PartRevision requireRevision(Long revisionId) {
        if (revisionId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "大版本 id 不能为空");
        }
        PartRevision r = revisionMapper.selectOne(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getId, revisionId)
                .eq(PartRevision::getTenantId, TenantContext.get())
                .eq(PartRevision::getDeletedAt, 0L));
        if (r == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "物料大版本不存在：" + revisionId);
        }
        return r;
    }

    @Override
    public Map<Long, PartRevision> revisionsByIds(Collection<Long> revisionIds) {
        if (revisionIds == null || revisionIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = revisionIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return revisionMapper.selectList(Wrappers.<PartRevision>lambdaQuery()
                        .eq(PartRevision::getTenantId, TenantContext.get())
                        .eq(PartRevision::getDeletedAt, 0L)
                        .in(PartRevision::getId, ids)).stream()
                .collect(Collectors.toMap(PartRevision::getId, r -> r, (a, b) -> a, LinkedHashMap::new));
    }

    @Override
    public PartRevision currentRevisionOrNull(Long partId, String viewCode) {
        if (partId == null) {
            return null;
        }
        return revisionMapper.selectOne(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getTenantId, TenantContext.get())
                .eq(PartRevision::getPartId, partId)
                .eq(PartRevision::getViewCode, StringUtils.hasText(viewCode) ? viewCode : NATIVE_VIEW)
                .eq(PartRevision::getLatest, Boolean.TRUE)
                .eq(PartRevision::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    @Override
    public PartIteration latestIterationOrNull(Long revisionId) {
        if (revisionId == null) {
            return null;
        }
        return iterationMapper.selectOne(Wrappers.<PartIteration>lambdaQuery()
                .eq(PartIteration::getPartRevisionId, revisionId)
                .eq(PartIteration::getLatest, Boolean.TRUE)
                .eq(PartIteration::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    @Override
    public Long resolveLatestRevisionId(Long partId) {
        PartRevision r = currentRevisionOrNull(partId, NATIVE_VIEW);
        return r == null ? null : r.getId();
    }

    @Override
    public MdView viewOrNull(String viewCode) {
        if (!StringUtils.hasText(viewCode)) {
            return null;
        }
        return viewMapper.selectOne(Wrappers.<MdView>lambdaQuery()
                .eq(MdView::getTenantId, TenantContext.get())
                .eq(MdView::getViewCode, viewCode)
                .eq(MdView::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    @Override
    public List<MdView> listViews(boolean onlyAvailable) {
        List<MdView> all = viewMapper.selectList(Wrappers.<MdView>lambdaQuery()
                .eq(MdView::getTenantId, TenantContext.get())
                .eq(MdView::getDeletedAt, 0L)
                .orderByAsc(MdView::getSortOrder));
        if (!onlyAvailable) {
            return all;
        }
        var effective = capabilityService.effectiveCodes();
        List<MdView> out = new ArrayList<>();
        for (MdView v : all) {
            if (isViewAvailable(v, effective)) {
                out.add(v);
            }
        }
        return out;
    }

    @Override
    public List<PartRevision> listRevisionsOfPart(Long partId) {
        if (partId == null) {
            return List.of();
        }
        return revisionMapper.selectList(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getTenantId, TenantContext.get())
                .eq(PartRevision::getPartId, partId)
                .eq(PartRevision::getDeletedAt, 0L)
                .orderByAsc(PartRevision::getViewCode)
                .orderByAsc(PartRevision::getRevision));
    }

    /**
     * 视图可用性：{@code md_view.enabled} 且（未绑能力 或 能力已生效）。
     *
     * <p>把"绑了但未启用的能力"视为不可用，是为了让"工艺视图不显示"这件事
     * 只需要关一个能力开关，而不用去动 {@code md_view} 的数据。
     * 两个开关各管一件事：能力管"这个产品做不做"，md_view 管"这个视图配不配"。
     */
    static boolean isViewAvailable(MdView v, Collection<String> effectiveCaps) {
        if (!Boolean.TRUE.equals(v.getEnabled())) {
            return false;
        }
        String cap = v.getCapabilityCode();
        if (!StringUtils.hasText(cap)) {
            return true;
        }
        return effectiveCaps.contains(cap.trim());
    }
}
