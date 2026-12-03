package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * BOM 结构头。对应 {@code bom_structure} 表。
 *
 * <p><b>为什么需要"头 + 明细"两层，而不是让父子 part 直接相连：</b>
 * 结构头承载 {@code viewCode}，于是"同一物料的同一个大版本"可以同时拥有
 * 设计 BOM 与制造 BOM 两棵树（唯一键 {@code uk_bom_struct} 就是
 * {@code (parent_part_revision_id, view_code, deleted_at)}）。
 * 若把结构直接挂在 part 上，多视图就只能靠复制物料来实现 —— 那是数据灾难。
 *
 * <p><b>结构挂在 {@code part_revision} 而不是 {@code part_iteration} 上</b>：
 * 设计 BOM 是大版本级的交付物。挂 iteration 会导致 A.1/A.2 各带一份结构，
 * 反查与对比全部炸开。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("bom_structure")
public class BomStructure extends BaseAuditEntity {

    /** BOM 归属的父件大版本（part_revision.id） */
    private Long parentPartRevisionId;

    /** DESIGN / MANUFACTURE / PURCHASE / SERVICE…，取自 md_view，不写死枚举 */
    private String viewCode;

    /** BOM 自身状态：INWORK 草稿 / RELEASED 已发布。已发布不可直接改行 */
    private String stateCode;

    /** MANUAL / CAD_IMPORT / ERP_SYNC / COPY_FROM。派生视图用它留痕 */
    private String source;

    /** 来源标识：CAD 装配体文件名，或派生时的源结构 id */
    private String sourceRef;

    /** 展开后总节点数（冗余加速，发布时重算） */
    private Integer nodeCount;

    /**
     * 内容指纹缓存（walk 规范形的 SHA-256，由 {@code BomFingerprintService} 计算）。
     *
     * <p><b>{@code NULL} 的语义是"不敢证明新鲜"，不是"内容为空"</b>：
     * 行变更、子孙结构变更、以及将来外部触发（子件升版）都会把它清成 NULL，
     * {@code isStale} 遇到 NULL 一律按过期处理 —— 宁可退回实时展开，
     * 也不能拿旧快照答新问题。
     *
     * <p>列由 V1_21 加上（E7，docs/13 §11）。此前快照新鲜度靠"结构头时间戳
     * 是否晚于快照时间戳"来判，那条判据会把"手工刷计数器"和"改完又改回"
     * 都误报成过期，到 P3 变更单可以直接改已发布 BOM 时会升级成
     * "发布基线状态不可信"，所以换成内容指纹。
     */
    private String contentHash;

    /** 最大层级（冗余加速） */
    private Integer maxDepth;

    private java.time.LocalDateTime publishedAt;

    private Long publishedBy;

    /**
     * 站点 / 工厂（多站点 MBOM 变体的第一维）。
     *
     * <p><b>为什么是 NOT NULL DEFAULT '*' 而不是可空</b>：MySQL 的唯一索引里
     * NULL 互不相等，{@code UNIQUE(rev, view, site=NULL)} 等于<b>没有约束</b> ——
     * 同一条主线能被建无数次，而报错一次都不会有（docs/20 坑 137）。
     * 所以"未分站点"必须有一个真实取值，这里沿用 '*'。
     */
    private String siteCode;

    /**
     * 产线（第二维）。{@code '*'} = 该站点下全产线通用。
     *
     * <p><b>为什么站点和产线分成两列而不是一列</b>：解析时它们有<b>优先级</b>
     * （产线级变体优先于站点级），合成一列就得在字符串里编码层级关系，
     * 那是把结构信息塞进数据的典型错误 —— 之后任何按站点汇总的查询都要 LIKE。
     */
    private String lineCode;
}
