package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.ClassificationVO;
import com.aiplm.plm.core.dto.PartVO;
import com.aiplm.plm.core.dto.SaveClassificationCmd;
import com.aiplm.plm.core.service.ClassificationService;
import jakarta.validation.Valid;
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
 * 产品与物料分类树。
 *
 * <p>读不加 ACL（分类是主数据，人人要看）；写走 {@code MD} 域的 UPDATE ——
 * 改分类等于改查重口径与编码规则分组的切片依据，不是随手能动的。
 */
@RestController
@RequestMapping("/api/classifications")
public class ClassificationController {

    private final ClassificationService service;

    public ClassificationController(ClassificationService service) {
        this.service = service;
    }

    /** 全树（扁平，含统计与 depth） */
    @GetMapping
    public R<List<ClassificationVO>> tree() {
        return R.ok(service.tree());
    }

    @GetMapping("/{id}")
    public R<ClassificationVO> get(@PathVariable Long id) {
        return R.ok(service.get(id));
    }

    /** 新增/修改（改 parentId 即移动：服务端负责防环与子树路径重写） */
    @PostMapping
    public R<ClassificationVO> save(@Valid @RequestBody SaveClassificationCmd cmd) {
        return R.ok(service.save(cmd));
    }

    @PutMapping("/{id}")
    public R<ClassificationVO> update(@PathVariable Long id, @Valid @RequestBody SaveClassificationCmd cmd) {
        return R.ok(service.save(new SaveClassificationCmd(
                String.valueOf(id), cmd.clsCode(), cmd.name(), cmd.parentId(),
                cmd.identifier(), cmd.sortOrder())));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return R.ok(null);
    }

    /** 物料归属调整：把一批物料归到该分类下（覆盖语义） */
    @PostMapping("/{id}/parts")
    public R<Integer> assign(@PathVariable Long id, @RequestBody AssignCmd cmd) {
        return R.ok(service.assign(id, cmd.partIds()));
    }

    /** 该分类（含子孙）下的物料 */
    @GetMapping("/{id}/parts")
    public R<List<PartVO>> parts(@PathVariable Long id) {
        return R.ok(service.partsUnder(id));
    }

    public record AssignCmd(List<Long> partIds) {
    }
}
