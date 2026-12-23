package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.core.domain.SysExternalSystem;
import com.aiplm.plm.core.domain.SysObjectRef;
import com.aiplm.plm.core.domain.SysRefDomain;
import com.aiplm.plm.core.mapper.SysExternalSystemMapper;
import com.aiplm.plm.core.mapper.SysObjectRefMapper;
import com.aiplm.plm.core.mapper.SysRefDomainMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.RefInspectionService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * 引用巡检实现。规则见接口注释。
 *
 * <p>★ 只在"说得清"的时候改状态：200 → SYNCED，404/410 → STALE；超时、500、认证失败一律不动。
 * 反过来，源系统里对象恢复了（之前判 STALE 的又能查到），下一轮巡检把它改回 SYNCED —— 失效不是终态。
 */
@Slf4j
@Service
public class RefInspectionServiceImpl implements RefInspectionService {

    static final String STALE = "STALE";
    static final String SYNCED = "SYNCED";

    private final SysRefDomainMapper domainMapper;
    private final SysObjectRefMapper refMapper;
    private final SysExternalSystemMapper systemMapper;
    private final AclService aclService;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public RefInspectionServiceImpl(SysRefDomainMapper domainMapper, SysObjectRefMapper refMapper,
                                    SysExternalSystemMapper systemMapper, AclService aclService) {
        this.domainMapper = domainMapper;
        this.refMapper = refMapper;
        this.systemMapper = systemMapper;
        this.aclService = aclService;
    }

    @Override
    public List<DomainResultVO> inspectAll() {
        List<DomainResultVO> out = new ArrayList<>();
        for (SysRefDomain d : domainMapper.selectList(Wrappers.<SysRefDomain>lambdaQuery()
                .eq(SysRefDomain::getEnabled, Boolean.TRUE)
                .eq(SysRefDomain::getDeletedAt, 0L)
                .orderByAsc(SysRefDomain::getId))) {
            try {
                TenantContext.set(d.getTenantId());
                out.add(inspect(d));
            } finally {
                TenantContext.clear();
            }
        }
        return out;
    }

    /**
     * Checks all references of one domain against its source system and marks those that no longer
     * exist. Other answers count as unknown and change nothing.
     */
    private DomainResultVO inspect(SysRefDomain d) {
        if (!StringUtils.hasText(d.getSysCode())) {
            return new DomainResultVO(d.getDomainCode(), null, 0, 0, 0, 0, "未登记源系统（人工维护的引用无从回源）");
        }
        SysExternalSystem sys = systemMapper.selectOne(Wrappers.<SysExternalSystem>lambdaQuery()
                .eq(SysExternalSystem::getTenantId, d.getTenantId())
                .eq(SysExternalSystem::getSysCode, d.getSysCode())
                .eq(SysExternalSystem::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (sys == null || !Boolean.TRUE.equals(sys.getEnabled())) {
            return new DomainResultVO(d.getDomainCode(), d.getSysCode(), 0, 0, 0, 0, "源系统未登记或已停用");
        }
        if (!"API".equalsIgnoreCase(sys.getExchangeType())) {
            return new DomainResultVO(d.getDomainCode(), d.getSysCode(), 0, 0, 0, 0, "源系统是文件级交换，无法逐条回源");
        }
        int checked = 0;
        int stale = 0;
        int recovered = 0;
        int unknown = 0;
        LocalDateTime now = LocalDateTime.now();
        for (SysObjectRef r : refMapper.selectList(Wrappers.<SysObjectRef>lambdaQuery()
                .eq(SysObjectRef::getTenantId, d.getTenantId())
                .eq(SysObjectRef::getDomainCode, d.getDomainCode())
                .eq(SysObjectRef::getDeletedAt, 0L))) {
            checked++;
            int status = probe(sys, r);
            if (status == 200) {
                if (!SYNCED.equals(r.getSyncState())) {
                    if (STALE.equals(r.getSyncState())) {
                        recovered++;
                    }
                    setState(r.getId(), SYNCED, now, null);
                } else {
                    setState(r.getId(), SYNCED, now, r.getRemark());
                }
            } else if (status == 404 || status == 410) {
                if (!STALE.equals(r.getSyncState())) {
                    setState(r.getId(), STALE, now, "源系统 " + sys.getSysCode() + " 已无此对象（巡检于 "
                            + now.withNano(0) + "），引用已失效");
                }
                stale++;
            } else {
                unknown++;
            }
        }
        return new DomainResultVO(d.getDomainCode(), d.getSysCode(), checked, stale, recovered, unknown, null);
    }

    /**
     * Asks the source system whether one object exists. Returns the HTTP status, or -1 when the call
     * failed.
     */
    private int probe(SysExternalSystem sys, SysObjectRef r) {
        String url = sys.getBaseUrl().replaceAll("/+$", "") + "/plm/refs/"
                + URLEncoder.encode(r.getRefType(), StandardCharsets.UTF_8) + "/"
                + URLEncoder.encode(r.getRefCode(), StandardCharsets.UTF_8).replace("+", "%20");
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET();
        String secret = sys.getAuthSecret();
        if ("BASIC".equalsIgnoreCase(sys.getAuthType()) && secret != null) {
            b.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                    ((sys.getAuthUsername() == null ? "" : sys.getAuthUsername()) + ":" + secret)
                            .getBytes(StandardCharsets.UTF_8)));
        } else if (secret != null && !"NONE".equalsIgnoreCase(sys.getAuthType())) {
            b.header("Authorization", "Bearer " + secret);
        }
        try {
            return http.send(b.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (Exception e) {
            log.debug("引用巡检回源失败 {} {}：{}", r.getRefType(), r.getRefCode(), e.toString());
            return -1;
        }
    }

    private void setState(Long id, String state, LocalDateTime at, String remark) {
        refMapper.update(null, Wrappers.<SysObjectRef>lambdaUpdate()
                .eq(SysObjectRef::getId, id)
                .set(SysObjectRef::getSyncState, state)
                .set(SysObjectRef::getSyncedAt, at)
                .set(SysObjectRef::getRemark, remark));
    }

    @Override
    public List<StaleRefVO> stale() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return refMapper.selectList(Wrappers.<SysObjectRef>lambdaQuery()
                        .eq(SysObjectRef::getTenantId, TenantContext.get())
                        .eq(SysObjectRef::getSyncState, STALE)
                        .eq(SysObjectRef::getDeletedAt, 0L)
                        .orderByDesc(SysObjectRef::getSyncedAt)
                        .last("LIMIT 500"))
                .stream().map(r -> new StaleRefVO(r.getId(), r.getOwnerType(), r.getOwnerId(), r.getDomainCode(),
                        r.getRefType(), r.getRefCode(), r.getRefName(), r.getRemark(), r.getSyncedAt()))
                .toList();
    }
}
