package com.aiplm.plm.common.model;

import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 分页结果。字段名刻意与 MyBatis-Plus 的 {@code IPage} 对齐（total/pages/current/size/records），
 * 前端换分页组件时不用改字段映射。
 */
@Getter
@Setter
public class PageResult<T> implements Serializable {

    /** 总记录数 */
    private long total;

    /** 总页数 */
    private long pages;

    /** 当前页，从 1 开始 */
    private long current;

    /** 每页条数 */
    private long size;

    private List<T> records;

    public PageResult() {
    }

    public PageResult(long total, long pages, long current, long size, List<T> records) {
        this.total = total;
        this.pages = pages;
        this.current = current;
        this.size = size;
        this.records = records == null ? Collections.emptyList() : records;
    }

    public static <T> PageResult<T> empty(long current, long size) {
        return new PageResult<>(0L, 0L, current, size, Collections.emptyList());
    }
}
