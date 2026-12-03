package com.aiplm.plm.core.dto;

import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;

/**
 * 「这个零件被哪些父件用到」的一行结果。
 *
 * <p>回答的是反查问题（P2 验收第 3 条）。刻意带上 {@code viewCode} / {@code stateCode}：
 * 同一个零件可能同时被某父件的「设计 BOM」和「制造 BOM」引用，也可能一个已发布一个在改。
 * 只回父件编码，用户没法判断"这条引用要不要走变更单"。
 *
 * <p><b>为什么是普通 Bean 而不是 record</b>：它由 MyBatis 直接从结果集装配。
 * record 需要 MyBatis 走"构造器自动映射"（依赖 {@code -parameters} 编译参数与列名严格对齐），
 * 哪天有人改了 SQL 的别名就会静默装配失败 —— 而静默失败的后果是"反查结果少了几条"，
 * 这种错比报错难查得多。setter 装配只依赖列名与属性名的驼峰映射，稳。
 */
@Getter
@Setter
public class UsedByVO implements Serializable {

    /** 用到了该零件的 BOM 结构头 */
    private Long structureId;

    /** 父件（用到该零件的那一级）物料 id */
    private Long ancestorPartId;

    /** 1 = 直接父件；>1 = 隔代祖先 */
    private Integer depth;

    /** 行号路径 10/20/30，用于定位到具体哪一行 */
    private String pathLine;

    private String ancestorPartNumber;

    private String ancestorPartName;

    /** 父件的种类（PRODUCT/ASSEMBLY/…），用来区分"被产品用到"与"被零件用到" */
    private String ancestorPartCategory;

    /** 该结构头所属视图：DESIGN / MANUFACTURE … */
    private String viewCode;

    /** 该结构头状态：RELEASED 的引用更要紧（改它必须走变更单） */
    private String stateCode;

    /** 父件的大版本号 A/B/C */
    private String parentRevision;
}
