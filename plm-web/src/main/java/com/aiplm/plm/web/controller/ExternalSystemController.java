package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.ExternalSystemVO;
import com.aiplm.plm.core.service.ExternalSystemService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 外部系统注册（ERP / APS / MES / CAD）（P1.5）。
 *
 * <p>★★ 这套接口有一条不可让步的规矩：<b>{@code authSecret} 只进不出</b>。
 * 读出来的一律是 {@link ExternalSystemVO}，里面没有密钥本体，
 * 只有"配没配"（{@code secretConfigured}）和末 4 位（{@code secretHint}）。
 *
 * <p>为什么连脱敏后的主体都不能给：接口一旦把密钥回给浏览器，它就出现在
 * 前端状态、抓包记录、用户截屏、浏览器开发者工具里 ——
 * 这些地方的泄露**没有任何一条能靠改数据库收回**，而库里的密钥至少还能换。
 *
 * <p>★ 前端必须照做的一点：<b>密钥输入框在编辑时永远是空的，且不要回填</b>。
 * 留空提交 = 不改（后端就是这么实现的）；输入新值 = 换密钥。
 * 如果界面回填成 {@code ****3f7a} 再原样提交，那等于把提示串当成新密钥写进去。
 */
@RestController
@RequestMapping("/api/external-systems")
public class ExternalSystemController {

    private final ExternalSystemService systemService;

    public ExternalSystemController(ExternalSystemService systemService) {
        this.systemService = systemService;
    }

    @GetMapping
    public R<List<ExternalSystemVO>> list() {
        return R.ok(systemService.list());
    }

    @GetMapping("/{id}")
    public R<ExternalSystemVO> detail(@PathVariable Long id) {
        return R.ok(systemService.detail(id));
    }

    @PostMapping
    public R<ExternalSystemVO> create(
            @RequestBody ExternalSystemService.CreateExternalSystemCmd cmd) {
        return R.ok(systemService.create(cmd));
    }

    /** 更新。authSecret 传 null = 不改；空串 = 清空 */
    @PutMapping("/{id}")
    public R<ExternalSystemVO> update(@PathVariable Long id,
                                      @RequestBody ExternalSystemService.UpdateExternalSystemCmd cmd) {
        return R.ok(systemService.update(id, cmd));
    }

    /** 删除（软删），并连库里的凭证一起抹掉 */
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        systemService.delete(id);
        return R.ok();
    }

    @PostMapping("/{id}/enabled")
    public R<ExternalSystemVO> setEnabled(@PathVariable Long id, @RequestParam("value") boolean value) {
        return R.ok(systemService.setEnabled(id, value));
    }
}
