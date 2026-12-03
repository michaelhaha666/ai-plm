package com.aiplm.plm.core.service;

import com.aiplm.plm.core.domain.MdView;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartIteration;
import com.aiplm.plm.core.domain.PartRevision;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 主数据读取的共用入口。
 *
 * <p><b>为什么单独抽出来</b>：P2 的结构服务（树编辑/闭包/快照/导入/导出）都要做同一批事 ——
 * 取物料、取大版本、解析"最新大版本"、按视图取定义。散在各处写会出现
 * "树编辑按 DESIGN 取版本、闭包按 latest 取版本"这种细微不一致，
 * 而这类不一致的表现是"两处算出来的子树不一样"，最难查。
 *
 * <p>不做成 MyBatis-Plus 的 ServiceImpl 子类：本项目不用 {@code IService}，
 * 因为它会把 {@code save/updateById} 这类"无约束写入口"暴露给所有人。
 * 主数据的写入必须走 PartService（那里才有取号、检出、发布保护）。
 */
public interface PlmLookupService {

    /** 原生视图编码。其余视图是派生视图，其结构由视图转换产生 */
    String NATIVE_VIEW = "DESIGN";

    Part requirePart(Long partId);

    /** 批量取物料，返回 id → Part。缺失的 id 不会出现在结果里（由调用方决定怎么处理） */
    Map<Long, Part> partsByIds(Collection<Long> partIds);

    PartRevision requireRevision(Long revisionId);

    Map<Long, PartRevision> revisionsByIds(Collection<Long> revisionIds);

    /** 某物料在某视图下的当前大版本（latest=1）。没有则返回 null */
    PartRevision currentRevisionOrNull(Long partId, String viewCode);

    /** 当前大版本下的最新小版本（latest=1）。没有则返回 null */
    PartIteration latestIterationOrNull(Long revisionId);

    /**
     * 解析"跟随最新"到底跟到哪个大版本。
     *
     * <p>这是非精确引用（{@code bom_line.child_revision_id IS NULL}）的实现基础。
     * 取当前视图的 latest 大版本 —— 注意<b>不是</b>取 revision 号最大的那个：
     * "最大"与"当前"在有并行分支或撤回版本时会不一致。
     */
    Long resolveLatestRevisionId(Long partId);

    /** 视图定义（含未启用的）。不存在时返回 null */
    MdView viewOrNull(String viewCode);

    List<MdView> listViews(boolean onlyAvailable);

    /**
     * 某物料的全部大版本（含各视图、含非 latest 的历史版本）。
     *
     * <p>BOM 版本对比要用它："对比 A 版与 B 版的 BOM" 第一步就是按
     * (物料, 版本号, 视图) 找到两个大版本。仅取 latest 是不够的 ——
     * A 版早就不是 latest 了。
     */
    List<PartRevision> listRevisionsOfPart(Long partId);
}
