package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 版本序列规则（{@code md_version_rule}）——「什么时候升大版本、什么时候升小版本」的配置载体。
 *
 * <p><b>为什么它必须存在，而不能写死在代码里</b>：
 * 升版规则是客户自己的工程规范。有的客户图纸改一版就升 A→B，
 * 有的客户要攒够三次小版本迭代才升一次大版本，还有的客户按零部件类型分档
 * （标准件永远只有 A 版，关键件每次改动都升）。
 * 写死意味着每来一个客户就改一次代码、发一次版 —— 而这恰恰是"配置化"要消灭的东西。
 *
 * <p>{@code sequenceJson} 是这一条规则的<b>全部内容</b>，形如
 * {@code ["A","B","C",…]} 或 {@code {"pattern":"SEQ","width":2}}。
 * 用 JSON 而不是加若干列，是因为序列的形态没法穷举：
 * 字母序列、数字序列、带跳过的序列（I/O 不用）、混合前缀…… 每加一种就加一列，
 * 最后会得到一张 20 列、19 列为空的表。宁可让这一列是个 JSON，
 * 由读取方按约定的形态解释（并且解释不了时必须报错，不能默默当空）。
 */
@Getter
@Setter
@TableName("md_version_rule")
public class MdVersionRule extends BaseAuditEntity {

    private String ruleCode;

    private String name;

    /**
     * 版本序列定义，JSON。形如 {@code ["A","B","C"]} 或 {@code {"pattern":"SEQ","width":2}}。
     * NOT NULL —— 没有序列定义的规则等于没有规则。
     */
    private String sequenceJson;

    /** 适用的 OOTB 根类型；空 = 通用 */
    private String applicableType;

    private Boolean enabled;
}
