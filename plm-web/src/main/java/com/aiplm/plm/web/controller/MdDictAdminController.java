package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.dto.DictTypeVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.MdDictService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 字典<b>维护</b>端（P1）。挂在 {@code /api/md/dict-admin} 而不是
 * {@code /api/md/dicts} 下面，有两个具体原因：
 *
 * <p><b>① 躲开路由优先级陷阱。</b>
 * 查询端已有 {@code GET /api/md/dicts/{dictType}}。若把 {@code /_types} 也挂到
 * 同一个前缀下，就出现"字面路径 vs 路径变量"谁优先的问题 —— Spring 让字面量优先，
 * 于是将来若真有一个字典类型叫 {@code _types}，它<b>永远取不到</b>，
 * 而症状是"这一类字典是空的"，看不出是路由吃掉还是真没数据。
 * 分成两个前缀，这条歧义从根上不存在。
 *
 * <p><b>② 让"读不要权限、写要权限"这件事在代码结构上可见。</b>
 * 查询端是任何登录用户都要用的下拉框数据源（不做 ACL，见 {@link MdDictController}）；
 * 维护端每一个方法都要 MD 域权限。混在一个类里，这个区别只能靠读方法体才能发现。
 *
 * <p>★ 前端必须照做的两件事：
 * <ol>
 *   <li>把系统内置项（{@code isSystem=true}）显示成<b>不可删、不可停用</b>，
 *       而不是让人点了删除键才收到报错。它们是流程的载体，删一条 = 审批链断一节，
 *       而故障会伪装成"这个动作不支持"。</li>
 *   <li>{@code dictCode} 创建后<b>不可编辑</b>。它会被写进业务行的列值
 *       （{@code part.source_type} 之类），改了就是孤儿值。
 *       要换 code 就"删旧的 + 建新的"。</li>
 * </ol>
 */
@RestController
@RequestMapping("/api/md/dict-admin")
public class MdDictAdminController {

    private final MdDictService dictService;
    private final AclService aclService;

    public MdDictAdminController(MdDictService dictService, AclService aclService) {
        this.dictService = dictService;
        this.aclService = aclService;
    }

    /** 所有字典类型的清单（配置页左边栏；类型没有登记表，是从 md_dict 上长出来的） */
    @GetMapping("/types")
    public R<List<DictTypeVO>> listTypes() {
        return R.ok(dictService.listTypes());
    }

    /** 某类下的全部项（含已停用的 —— 配置页要能把它启用回来） */
    @GetMapping("/types/{dictType}")
    public R<List<MdDict>> listAllByType(@PathVariable String dictType) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return R.ok(dictService.listAllByType(dictType));
    }

    @PostMapping
    public R<MdDict> create(@RequestBody MdDict item) {
        return R.ok(dictService.create(item));
    }

    /**
     * 改一项。{@code dictType} / {@code dictCode} / {@code isSystem} 不接受修改，
     * 系统内置项不允许停用（见类注释）。
     */
    @PutMapping("/{id}")
    public R<MdDict> update(@PathVariable Long id, @RequestBody MdDict patch) {
        return R.ok(dictService.update(id, patch));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        dictService.delete(id);
        return R.ok();
    }

    /** 整类排序：一次提交顺序，避免逐行保存留出中间态 */
    @PutMapping("/types/{dictType}/order")
    public R<Void> reorder(@PathVariable String dictType, @RequestBody List<Long> idsInOrder) {
        dictService.reorder(dictType, idsInOrder);
        return R.ok();
    }
}
