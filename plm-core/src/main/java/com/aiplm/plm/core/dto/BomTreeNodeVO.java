package com.aiplm.plm.core.dto;

import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * BOM 树节点（编辑态展开结果）。
 *
 * <p><b>为什么是可变 Bean 而不是 record</b>：这个结构是<b>递归组装</b>的 ——
 * 先铺平查出的所有行，再按父子关系挂 children。record 不可变，只能靠"先建好子树再构造父节点"
 * 的自底向上写法，遇到环或孤儿行时会难以表达"挂到哪一层失败了"。
 * 可变 Bean 让"逐层挂"这个动作能被单步调试。
 *
 * <p>{@code path} 是行号路径（10/20/30），前端树表用它做"定位到第几行"；
 * {@code cycled} 标记这一枝是环 —— 有环时**必须能画出来**而不是抛异常，
 * 否则用户看到的是"打开 BOM 报 500"，而真正的问题是某一行挂错了。
 */
@Getter
@Setter
public class BomTreeNodeVO implements Serializable {

    private Long lineId;
    private String lineNumber;

    /** 子件物料 id / 编码 / 名称 —— 父件自身也在返回体里（root 节点 lineId 为 null） */
    private Long partId;
    private String partNumber;
    private String partName;
    private String partCategory;
    private String sourceType;

    /** 引用的大版本号；null 表示非精确引用（跟随最新） */
    private String childRevision;
    private Long childRevisionId;
    /** 实际解析到的大版本（非精确引用时由系统算出） */
    private Long resolvedRevisionId;
    private String resolvedRevision;

    private BigDecimal quantity;
    private String unit;
    private String findNumber;
    private String referenceDesignatorType;
    private Boolean optional;
    private Boolean phantom;
    private Integer sortOrder;
    private String remark;

    private Integer depth;
    /** 行号路径，如 10/20 */
    private String path;

    /** 生效性（含区间与粒度），前端在树上直接展示小图标 */
    private List<EffectivityVO> effectivity = new ArrayList<>();
    /** 替代件数，避免为每行单独发请求。给了生效性上下文时 = 过滤后的个数 */
    private Integer substituteCount = 0;

    /** 行级替代件（按生效性上下文过滤后的，UC-EFF-02 AC-2）；没有替代件时为空列表 */
    private List<TreeSubstituteVO> substitutes = new ArrayList<>();

    /**
     * 本次展开用的生效性口径 —— <b>只在根节点上有值</b>（其他节点为 null，不序列化）。
     * 调用方据此知道"我看到的是哪一天的 BOM、藏掉了几行"，而不是以为看到了全部。
     */
    private EffectivitySummary effectivitySummary;

    /** 生效性展开摘要（UC-EFF-02 AC-4：未指定上下文时标注"按今天计算"） */
    @Getter
    @Setter
    public static class EffectivitySummary implements Serializable {
        /** CONTEXT = 按给定上下文过滤；DEFAULT_TODAY = 未指定、按今天；ALL = 显式要求不过滤 */
        private String mode;
        /** 人话口径，如"按 2026-11-15 展开"、"未指定上下文，按今天（2026-10-21）计算" */
        private String note;
        /** 因结构行生效性被隐藏的行（含其子树只计本行） */
        private int hiddenByLine;
        /** 因子件版本生效性被隐藏的行 */
        private int hiddenByRevision;
        /** 被过滤掉的替代件 */
        private int hiddenSubstitutes;
    }

    /** 该节点是否处于环中（检出环时置位，不抛异常） */
    private Boolean cycled = Boolean.FALSE;

    private List<BomTreeNodeVO> children = new ArrayList<>();
}
