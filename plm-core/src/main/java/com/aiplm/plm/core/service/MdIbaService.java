package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.CreateIbaCmd;
import com.aiplm.plm.core.dto.IbaDefVO;

import java.util.List;

/**
 * IBA 属性定义的配置入口 —— "客户自己加字段"的后台。
 *
 * <p>加一个属性 = 一次 {@link #create}（+ 一次 {@link MdTypeService#bindIba} 挂到类型）。
 * 全程不改表结构、不发版，这就是 docs/12 里"能力不是代码，是配置"的第一条。
 *
 * <p><b>这个服务里有两处必须防住的坑，都是"改配置把数据改坏"的类型：</b>
 * <ol>
 *   <li><b>改 dataType</b>：库里已有值是按老类型投影的，改类型后
 *       {@code value_text} 与 {@code value_num} 立刻失效（比如 STRING→DECIMAL，
 *       老值的文本投影是原文，新查询会拿定宽编码去比，永远匹配不上）。
 *       所以有值存在时<b>直接拒绝</b>，不做静默迁移。</li>
 *   <li><b>searchable 由 0 改 1</b>：老值的 {@code value_text} 是 NULL，
 *       属性"看起来可以检索"但检索不到任何历史数据 —— 这是最容易被当成
 *       "数据没进去"的假故障。所以这里<b>自动重算投影</b>，不靠人去记得跑脚本。</li>
 * </ol>
 */
public interface MdIbaService {

    /**
     * 列出属性定义。
     *
     * @param keyword        按 iba_code / name 模糊匹配，可空
     * @param searchableOnly 只列可检索的（前端"按属性检索"下拉用这个）
     */
    List<IbaDefVO> list(String keyword, Boolean searchableOnly);

    IbaDefVO get(Long id);

    /** 新建属性定义。iba_code 在同租户内唯一 */
    IbaDefVO create(CreateIbaCmd cmd);

    /** 改定义。改 dataType 时若已有值则拒绝；searchable 0→1 会自动重算投影 */
    IbaDefVO update(Long id, CreateIbaCmd cmd);

    /** 启停。停用后类型表单不再出现该字段，但历史值保留（可查、可对比） */
    void setEnabled(Long id, boolean enabled);

    /**
     * 逻辑删除，并摘掉所有类型上的挂钩。
     *
     * <p><b>已有属性值不删</b> —— 历史版本里的材质仍然是材质，
     * 删定义不应该把历史数据一起抹掉。代价是这些值变成孤儿行，
     * 所以删除只允许在"确实不再需要该字段"时做，且删完要能查到（留着 deleted_at 供审计）。
     */
    void softDelete(Long id);

    /**
     * 重算某个属性全体已有值的检索投影。
     *
     * <p>把 {@code searchable} 从 0 改成 1 时会自动调用；也可手工触发
     * （例如 {@code constraints_json} 调整后想统一重算）。
     *
     * @return 实际重算的行数
     */
    int reindex(String ibaCode);
}
