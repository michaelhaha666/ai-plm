package com.aiplm.plm.web;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * PLM 应用入口。
 *
 * <p>{@code @MapperScan} 显式扫描 Mapper 包，不给每个接口加 {@code @Mapper} ——
 * 新增 Mapper 时少一处忘加注解的机会。
 */
@SpringBootApplication(scanBasePackages = "com.aiplm.plm")
@MapperScan("com.aiplm.plm.core.mapper")
public class PlmApplication {

    public static void main(String[] args) {
        SpringApplication.run(PlmApplication.class, args);
    }
}
