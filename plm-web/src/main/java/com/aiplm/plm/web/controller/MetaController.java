package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.CapabilityService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 元信息接口：给部署与联调一个不依赖数据库就能自证"服务活着"的探针。
 * actuator 的 /actuator/health 会连数据库，数据库没起来时它也是 DOWN ——
 * 排查时需要一个纯进程存活探针，就是这里。
 */
@RestController
@RequestMapping("/api/meta")
public class MetaController {

    /**
     * 从 spring.application.name 读，不写死。
     *
     * <p>原先这里是 {@code body.put("app", "ai-plm")} 的字面量。改名时才发现：
     * 配置文件里已经有一份应用名，这里又抄了一份 —— 两份名字不一致时
     * 没有任何东西会报错，只会让"这个服务到底叫什么"在联调时对不上。
     */
    private final String appName;
    private final CapabilityService capabilityService;

    public MetaController(@Value("${spring.application.name:AI_PLM}") String appName,
                          CapabilityService capabilityService) {
        this.appName = appName;
        this.capabilityService = capabilityService;
    }

    @GetMapping("/ping")
    public R<Map<String, Object>> ping() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("app", appName);
        body.put("time", LocalDateTime.now().toString());
        return R.ok(body);
    }

    /**
     * 当前租户下<b>生效中</b>的能力编码集合（给菜单用）。
     *
     * <p><b>为什么单独开一个只读端点，而不是让前端去调管理端的列表接口</b>：
     * 管理端 {@code /api/admin/capabilities} 要管理员权限，而"这个入口该不该出现"
     * 是每个登录用户都要问的。让前端拿不到就按"全部显示"兜底，
     * 结果是能力关了菜单还在 —— 点进去才报错（docs/29 半成品清单 EXT 域）。
     *
     * <p>只回"生效的编码"，不回开关详情：菜单不需要知道成熟度与依赖，
     * 多给一份就多一份"前端自己拼生效条件"的诱惑。
     */
    @GetMapping("/capabilities")
    public R<Map<String, Object>> capabilities() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("effective", new java.util.ArrayList<>(capabilityService.effectiveCodes()));
        return R.ok(body);
    }
}
