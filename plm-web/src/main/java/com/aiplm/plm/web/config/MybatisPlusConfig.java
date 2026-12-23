package com.aiplm.plm.web.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 插件配置。
 *
 * <p>插件的<b>顺序</b>有要求：分页必须在最后（官方规定），否则其他插件改写 SQL 后分页会失效。
 */
@Configuration
public class MybatisPlusConfig {

    private static final long MAX_PAGE_SIZE = 500L;

    /** Registers the SQL interceptors. */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();

        // 乐观锁：@Version 字段生效；本方案暂未用，但先装好，避免将来有人加 @Version 却不生效
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());

        // 阻断全表更新/删除：没有 WHERE 的 update/delete 直接抛异常。
        // PLM 里一次误删就是整库事故，这个插件比任何代码规范都管用。
        interceptor.addInnerInterceptor(new BlockAttackInnerInterceptor());

        // 分页必须最后加
        PaginationInnerInterceptor paging = new PaginationInnerInterceptor(DbType.MYSQL);
        // Upper bound for one page. It also covers size=-1, which would otherwise return the whole table.
        paging.setMaxLimit(MAX_PAGE_SIZE);
        interceptor.addInnerInterceptor(paging);

        return interceptor;
    }
}
