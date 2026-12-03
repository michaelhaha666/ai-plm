package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.ApplyTransformCmd;
import com.aiplm.plm.core.dto.PbomDiffVO;
import com.aiplm.plm.core.dto.ProcessTransformVO;
import com.aiplm.plm.core.service.ProcessTransformService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * EBOM → PBOM 转换（docs/31 UC-PR-05）。
 *
 * <p><b>preview 与 apply 是两个接口，不是一个带 {@code dryRun} 参数的接口</b>：
 * 一个接口两种行为时，前端很容易在"用户点了保存"的分支里误把 dryRun 传成 false，
 * 于是预览按钮成了落库按钮。分开之后，落库只能被显式调用。
 */
@RestController
@RequestMapping("/api/process/transform")
public class ProcessTransformController {

    private final ProcessTransformService service;

    public ProcessTransformController(ProcessTransformService service) {
        this.service = service;
    }

    /** 规则清单（数据驱动，客户可直接改损耗率阈值与包材前缀） */
    @GetMapping("/rules")
    public R<List<ProcessTransformService.RuleVO>> rules() {
        return R.ok(service.rules());
    }

    /** 开关一条规则：改数据即改行为，不需要发版 */
    @PostMapping("/rules/{ruleCode}/toggle")
    public R<ProcessTransformService.RuleVO> toggle(@PathVariable String ruleCode,
                                                    @RequestParam boolean enabled) {
        return R.ok(service.toggle(ruleCode, enabled));
    }

    /** 算候选清单；**不写任何业务表** */
    @GetMapping("/preview")
    public R<ProcessTransformVO> preview(@RequestParam String routeCode,
                                         @RequestParam(required = false) Long structureId) {
        return R.ok(service.preview(routeCode, structureId));
    }

    /** 把确认过的行落成 PBOM 行；返回实际写入条数 */
    @PostMapping("/apply")
    public R<Integer> apply(@RequestParam String routeCode, @RequestBody ApplyTransformCmd cmd) {
        return R.ok(service.apply(routeCode, cmd));
    }

    /** 反向 diff：PBOM 相对源 EBOM 少了什么、多了什么、量变了什么 */
    @GetMapping("/diff")
    public R<PbomDiffVO> diff(@RequestParam String routeCode,
                              @RequestParam(required = false) Long structureId) {
        return R.ok(service.diff(routeCode, structureId));
    }
}
