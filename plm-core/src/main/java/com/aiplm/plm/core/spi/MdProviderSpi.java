package com.aiplm.plm.core.spi;

import java.util.List;
import java.util.Map;

/**
 * 主数据提供者扩展点：把 PLM 之外的主数据源（ERP / MDM / 集团主数据平台）
 * 接成"可选值来源"。
 *
 * <p>与 {@link ImportValidatorSpi} 的差别是<b>时机与用途</b>：
 * 校验器在导入时判"这行对不对"；本接口在<b>录入时</b>给"能填什么"，
 * 同时也在导入时提供"这个值存不存在"的判断依据。
 *
 * <p><b>为什么不让 PLM 直接查 ERP 的库</b>：
 * 直连对方库是最短路径，但它把"PLM 依赖 ERP 的表结构"写死了 ——
 * ERP 升级换表就得改 PLM。走本接口，客户可以选择用 REST、用中间表、
 * 用文件同步，PLM 只认"能查到值"这个约定。
 *
 * <p>★ 注意本接口<b>只读</b>。要往外部系统写（例如让 ERP 新增物料）是另一件事，
 * 走 {@code sys_object_ref} 的引用位 + 明确的接口，不要让一个"提供者"偷偷变双向。
 */
public interface MdProviderSpi extends PlmSpi {

    /** 该提供者能供哪些主数据类型（对应 {@code sys_ref_domain.ref_types_json} 里的 code） */
    List<String> providedTypes();

    /**
     * 按关键字搜索可选值。
     *
     * @param mdType 主数据类型
     * @param keyword 关键字（可为空表示取前若干条）
     * @param limit   上限。<b>必须真的限流</b>：外部系统的全量拉取会把对方拖垮，
     *                而 PLM 这边的表现只是"页面上那个下拉框转圈"。
     */
    List<Map<String, Object>> search(String mdType, String keyword, int limit);

    /** 判断一个业务编码是否存在（导入校验用，比 search 更精确） */
    boolean exists(String mdType, String code);
}
