package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.domain.SysPlugin;
import com.aiplm.plm.core.dto.CapabilityOverviewVO;
import com.aiplm.plm.core.dto.CapabilityVO;
import com.aiplm.plm.core.dto.PluginVO;
import com.aiplm.plm.core.dto.TableStatVO;
import com.aiplm.plm.core.dto.ToggleCapabilityCmd;
import com.aiplm.plm.core.mapper.SysPluginMapper;
import com.aiplm.plm.core.plugin.PluginRegistry;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.PlatformService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

/**
 * 能力开关与插件登记（P1.5 可扩展内核的管理面）。
 *
 * <p>验收 1/2/3 的考题都在这里：
 * 关闭 DOC_WATERMARK → 策略不生效但配置还在；启用 DOC_SIGN 但无签名插件 →
 * blockedReason 给出可读原因；插一行 md_view → 视图选择器立即出现。
 */
@Slf4j
@RestController
@RequestMapping("/api/admin")
public class AdminExtController {

    private final CapabilityService capabilityService;
    private final PluginRegistry pluginRegistry;
    private final PlatformService platformService;
    private final SysPluginMapper pluginMapper;
    private final AclService aclService;

    public AdminExtController(CapabilityService capabilityService,
                              PluginRegistry pluginRegistry,
                              PlatformService platformService,
                              SysPluginMapper pluginMapper,
                              AclService aclService) {
        this.capabilityService = capabilityService;
        this.pluginRegistry = pluginRegistry;
        this.platformService = platformService;
        this.pluginMapper = pluginMapper;
        this.aclService = aclService;
    }

    @GetMapping("/capabilities")
    public R<List<CapabilityVO>> capabilities() {
        return R.ok(capabilityService.list());
    }

    @GetMapping("/capabilities/overview")
    public R<CapabilityOverviewVO> overview() {
        return R.ok(capabilityService.overview());
    }

    @GetMapping("/capabilities/{capCode}")
    public R<CapabilityVO> capability(@PathVariable String capCode) {
        return R.ok(capabilityService.get(capCode));
    }

    /** 启停能力。RESERVED 语义上不允许开启（开了也不生效，那开关表什么态？） */
    @PostMapping("/capabilities/{capCode}/toggle")
    public R<CapabilityVO> toggle(@PathVariable String capCode,
                                  @Valid @RequestBody ToggleCapabilityCmd cmd) {
        return R.ok(capabilityService.enable(capCode, Boolean.TRUE.equals(cmd.enabled())));
    }

    /**
     * 插件登记表 + 每条的"当前能不能解析出实现"（resolvable）。
     * 不按 pluginType 筛就全量返回 —— 管理页要一屏看全。
     */
    @GetMapping("/plugins")
    public R<List<PluginVO>> plugins() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.READ);
        List<PluginVO> out = pluginRegistry.list(null).stream()
                .map(p -> new PluginVO(
                        p.id(), p.pluginCode(), p.pluginType(), p.name(), p.implRef(),
                        p.resolvable(), p.supportedKeys(),
                        p.supportedKeys() == null || p.supportedKeys().isBlank()
                                ? List.of()
                                : List.of(p.supportedKeys().split("\\s*,\\s*")),
                        p.priority(), p.builtin(), p.enabled(),
                        null, null, p.description()))
                .toList();
        return R.ok(out);
    }

    /**
     * 启停插件。
     *
     * <p>★ 为什么要读 {@code builtin} 而不是无条件放行：内置插件是某个产品能力的
     * <b>默认实现</b>（例如 {@code WM_TEXT} 就是"浏览水印"这条能力的默认渲染器）。
     * 把它停掉不等于关能力 —— 能力的开关在 {@code sys_capability} ——
     * 但实际效果是"水印象是开了却打不出来"，而这种故障排查方向一路跑到 PDFBox 去。
     * 所以：**要关功能请关能力开关，不要停内置插件。**
     *
     * <p>★ 停用时不动 {@code config_json}：插件参数（文案模板、透明度、优先级）
     * 是客户调过的东西，"先关掉看看"是常见操作，关一次就把配置清了没人敢再关。
     */
    @PostMapping("/plugins/{pluginId}/toggle")
    public R<PluginVO> togglePlugin(@PathVariable Long pluginId,
                                    @Valid @RequestBody ToggleCapabilityCmd cmd) {
        SysPlugin p = pluginMapper.selectOne(Wrappers.<SysPlugin>lambdaQuery()
                .eq(SysPlugin::getId, pluginId)
                .eq(SysPlugin::getDeletedAt, 0L));
        if (p == null) {
            throw new BizException(ErrorCode.PLUGIN_NOT_FOUND, "插件不存在：" + pluginId);
        }
        if (Boolean.FALSE.equals(cmd.enabled()) && Boolean.TRUE.equals(p.getBuiltin())) {
            throw new BizException(ErrorCode.PLUGIN_BUILTIN_IMMUTABLE,
                    "内置插件不可停用：" + p.getPluginCode() + "（要关的是能力开关，不是插件）");
        }
        pluginMapper.update(null, Wrappers.<SysPlugin>lambdaUpdate()
                .eq(SysPlugin::getId, pluginId)
                .set(SysPlugin::getEnabled, Boolean.TRUE.equals(cmd.enabled())));
        log.info("插件启停 pluginCode={} enabled={} by={}", p.getPluginCode(),
                Boolean.TRUE.equals(cmd.enabled()), UserContext.get());
        return R.ok(plugins().getData().stream()
                .filter(v -> Objects.equals(v.id(), pluginId))
                .findFirst().orElse(null));
    }

    /**
     * 当前库的业务表清单与规模 —— 模块框架页"数据模型已就位"的证据来源。
     *
     * <p>刻意不做分页：一个 PLM 的业务表在百张量级，一次给全才能让框架页
     * 直接按模块切片；分页反而逼前端为"看全"再写好几次请求。
     *
     * <p>行数为**估算值**（information_schema.table_rows），详情见 {@link TableStatVO}。
     */
    @GetMapping("/platform/tables")
    public R<List<TableStatVO>> tables() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.READ);
        return R.ok(platformService.tables());
    }
}
