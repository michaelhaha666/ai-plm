package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.service.MdDictService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 字典<b>查询</b>。前端所有下拉框的数据源，AI 的"探字典"工具也走这里。
 *
 * <p>★ 这里刻意<b>不做 ACL 校验</b>、也刻意不放写操作：
 *
 * <ul>
 *   <li>不做 ACL —— 下拉框是任何登录用户都要用的东西。
 *       若在这里加一层权限，表现不是"报错"，而是"某个下拉框是空的"，
 *       而空下拉框看起来跟"还没配这个字典"一模一样，极难定位。</li>
 *   <li>不放写操作 —— 写操作要 MD 域权限。把它们跟这个"人人可读"的端点
 *       放在同一个类里，会让"读要不要权限"这件事在代码结构上变得看不出来。
 *       维护端见 {@link MdDictAdminController}。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/md/dicts")
public class MdDictController {

    private final MdDictService dictService;

    public MdDictController(MdDictService dictService) {
        this.dictService = dictService;
    }

    /** 取一类字典，如 /api/md/dicts/MATERIAL（只返回启用的） */
    @GetMapping("/{dictType}")
    public R<List<MdDict>> listByType(@PathVariable String dictType) {
        return R.ok(dictService.listByType(dictType));
    }

    /** 一次取多类，如 /api/md/dicts?types=MATERIAL&types=HEAT_TREATMENT */
    @GetMapping
    public R<Map<String, List<MdDict>>> listByTypes(@RequestParam("types") List<String> types) {
        return R.ok(dictService.listByTypes(types));
    }
}
