package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.core.dto.TableStatVO;
import com.aiplm.plm.core.service.PlatformService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

/** Lists the database tables with their estimated size. */
@Service
public class PlatformServiceImpl implements PlatformService {

    /**
     * ★ 用 {@code DATABASE()} 取当前库，**不拼接库名**。
     * 拼接就要有参数来源，参数来源就是注入面；而当前库名由连接本身决定，
     * 根本不需要外部输入。少一个输入=少一类漏洞。
     *
     * <p>★ 排除两个前缀：
     * <ul>
     *   <li>{@code flyway_} —— 迁移工具自己的表，不是业务模型；</li>
     *   <li>{@code _}      —— 自检套件的一次性表（如 {@code _check_result}），
     *       它会随自检创建/删除，出现在框架页会让"表数量"每次都不一样。</li>
     * </ul>
     */
    private static final String SQL = """
            SELECT t.table_name,
                   COALESCE(t.table_rows, 0)                     AS approx_rows,
                   (SELECT COUNT(*) FROM information_schema.columns c
                     WHERE c.table_schema = t.table_schema
                       AND c.table_name   = t.table_name)        AS column_count,
                   t.table_comment
              FROM information_schema.tables t
             WHERE t.table_schema = DATABASE()
               AND t.table_type   = 'BASE TABLE'
               AND t.table_name NOT LIKE 'flyway%'
               AND t.table_name NOT LIKE '\\_%'
             ORDER BY t.table_name
            """;

    private final JdbcTemplate jdbc;

    public PlatformServiceImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<TableStatVO> tables() {
        return jdbc.query(SQL, (rs, i) -> new TableStatVO(
                rs.getString("table_name"),
                rs.getLong("approx_rows"),
                rs.getInt("column_count"),
                rs.getString("table_comment")
        ));
    }
}
