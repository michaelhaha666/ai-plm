package com.aiplm.plm.core.dto;

/**
 * 一张表的规模统计（给"框架已具备"提供**可核对的证据**）。
 *
 * <p>为什么要有这个：模块框架页要证明"这个模块不是空白页，是数据模型已就位、
 * 只缺业务代码"。光列一堆表名是自说自话，把**真实行数**摆出来才是证据。
 *
 * <p>★ {@code approxRows} 是**近似值**，来自 {@code information_schema.tables.table_rows}。
 * InnoDB 的该字段由存储引擎估算，误差可能达到 50%，且不是实时值。
 * 因此：<b>界面上必须带"≈"并说明是估算</b>，且绝不能拿它做业务判断
 * （要精确数就 {@code COUNT(*)}，那是另一条路）。用估算的唯一理由是
 * 75 张表逐张 COUNT(*) 在百万行库上要几十秒，而"知道大概有没有数据"用估算就够。
 *
 * @param tableName    表名
 * @param approxRows   近似行数（InnoDB 估算）
 * @param columnCount  列数
 * @param comment      表注释；本项目 DDL 多数没写表注释，此时为 null
 */
public record TableStatVO(
        String tableName,
        Long approxRows,
        Integer columnCount,
        String comment
) {
}
