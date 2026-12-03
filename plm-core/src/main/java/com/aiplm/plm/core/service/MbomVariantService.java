package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.MbomVariantCmd;

import java.math.BigDecimal;
import java.util.List;

/**
 * 多站点 / 多产线 MBOM 变体。
 *
 * <p><b>问题</b>：同一个 EBOM（父件 A 版）在不同站点、不同产线上要产出不同的制造 BOM ——
 * 上海厂自制箱体、南京厂外协箱体；2 线用替代件、3 线不用。
 *
 * <p><b>解法：变体就是"另一个结构头"</b>。不新建变体表，而是把 {@code site_code / line_code}
 * 加进 {@code bom_structure}，让唯一键从「父件版本 × 视图」变成
 * 「父件版本 × 视图 × 站点 × 产线」。这样做的收益是复用了 BOM 域<b>全部</b>既有能力：
 * 树形编辑、生效性、发布快照、闭包反查、差异对比、ERP 下发 —— 全都不用重写一遍。
 *
 * <p><b>这个服务只做三件增量事</b>（其余都在既有 BOM 服务里）：
 * <ol>
 *   <li>{@link #derive} —— 从源结构复制出一棵站点变体（树结构照抄，之后各自独立演化）；</li>
 *   <li>{@link #resolve} —— 给一个上下文（站点 + 产线）回答"该用哪一棵"，把优先级规则收在一处；</li>
 *   <li>{@link #compare} —— 两个变体之间按<b>物料</b>聚合的差异。</li>
 * </ol>
 *
 * <p>★ <b>刻意不做"变体规则引擎"</b>：站点差异绝大多数是<b>结构差异</b>
 * （自制 vs 外协、多一道工序），把它们表达成条件规则，等于用配置语言重写一遍 BOM 编辑。
 *
 * <p>★ <b>嵌套 record 一律显式写 public</b>：嵌套在 record 里的成员类型<b>不会</b>像接口成员
 *   那样被隐式提升为 public，默认是包级私有。impl 包里的实现类因此访问不到 ——
 *   而编译错误只说“不是公共的”，不看这里容易改错地方（docs/20 坑 141）。
 */
public interface MbomVariantService {

    /**
     * 某父件大版本下的 MBOM 变体清单（按变体身份排序：通用在前还是后由 sort 决定）。
     *
     * @param partRevisionId 父件大版本；为空 = 不过滤（跨版本看全厂 MBOM）
     */
    List<VariantVO> list(Long partRevisionId, String viewCode);

    /**
     * 从源结构派生出一个站点 / 产线变体。
     *
     * <p>语义是<b>复制一份快照到新身份上，之后两者各自独立演化</b> ——
     * 不是"建一个引用、源动了跟着动"。理由见 ProcessTransformService：
     * 制造 BOM 一旦下发车间，就不能被上游的无声改动带跑。
     *
     * @return 新结构头 id
     */
    Long derive(MbomVariantCmd.Derive cmd);

    /**
     * 解析：给一个上下文，回答该用哪一棵 MBOM。
     *
     * <p>优先级：<b>产线级 &gt; 站点级 &gt; 通用</b>。
     * 没有精确命中时<b>逐级回退</b>，而不是返回空 —— 因为"这个站点没有专属 MBOM"
     * 的正确答案是"用通用的那棵"，不是"没有 BOM 可用"。
     */
    ResolveVO resolve(Long partRevisionId, String viewCode, String siteCode, String lineCode);

    /** 两个变体结构头的差异（按物料聚合，行号只作定位线索） */
    VariantDiffVO compare(Long fromStructureId, Long toStructureId);

    /** 站点 / 产线清单（新建变体时的下拉数据源） */
    List<SiteVO> sites(boolean onlyEnabled);

    // ---------------- 视图对象 ----------------

    /**
     * @param variantKey 变体身份，形如 {@code SH / *}；供列表显示与排重核对
     * @param lineCount  该变体下的直接行数
     * @param generic    是否通用变体（站点与产线都为 '*'）
     */
    record VariantVO(
            Long structureId,
            String partNumber,
            String partName,
            String revision,
            String viewCode,
            String viewName,
            String siteCode,
            String lineCode,
            String variantKey,
            String stateCode,
            Integer lineCount,
            Boolean generic
    ) {
    }

    /**
     * @param siteCode 编码；{@code '*'} 表示通用，界面应翻成"通用"而不是印一个星号
     * @param kind     SITE=站点 / LINE=产线
     */
    record SiteVO(Long id, String siteCode, String siteName, String kind,
                  String parentCode, Boolean enabled, Integer sortOrder) {
    }

    /**
     * 解析结果。
     *
     * @param matched 命中的那一级：LINE / SITE / GENERIC；未命中任何一级为 NONE
     * @param reason  人能读的命中说明 —— 让"为什么给我这棵树"有出处，
     *                否则运维只能靠猜（和访问策略的 source 字段同一个用意）
     */
    record ResolveVO(Long structureId, String matched, String reason,
                     String siteCode, String lineCode) {
    }

    /**
     * @param kind MISSING=左有右无 / EXTRA=右多出来 / QTY_CHANGED=量或损耗变了
     */
    public record VariantDiffVO(
            Long fromStructureId,
            Long toStructureId,
            String fromKey,
            String toKey,
            int fromLineCount,
            int toLineCount,
            int missingCount,
            int extraCount,
            int qtyChangedCount,
            List<RowVO> rows
    ) {
        /**
         * ★ 这里必须显式写 public —— 嵌套在 record 里的成员类型<b>不会</b>像接口成员那样
         *   被隐式提升为 public，默认是包级私有。少了它，MbomVariantServiceImpl
 *   （在 impl 包）就访问不到 RowVO，而报错信息只会说"不是公共的"，不看这里想不到。
         */
        public record RowVO(String kind, String partNumber, String partName,
                            String fromLineNumbers, String toLineNumbers,
                            BigDecimal fromQty, BigDecimal toQty, String note) {
        }
    }
}
