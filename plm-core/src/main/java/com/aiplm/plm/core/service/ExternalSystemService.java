package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.ExternalSystemVO;

import java.util.List;

/**
 * 外部系统注册（ERP / APS / MES / CAD）（P1.5）。
 *
 * <p>★ 本接口的所有读方法都返回 {@link ExternalSystemVO} 而<b>不是</b>实体，
 * 原因写在那个 VO 的类注释上：实体上带着 {@code authSecret}，
 * 一旦序列化出去，密钥就进了浏览器，而那条泄露是收不回的。
 *
 * <p>★ 更新的语义有一点必须写清楚（也是最容易实现错的一点）：
 * <b>{@code authSecret} 传 null 表示"不改"，不是"清空"</b>。
 * 因为界面上那个框永远是空的（值不下发），把它当"清空"来实现，
 * 结果就是每次改个名称都会把密钥抹掉 ——
 * 而表现出来的故障是"集成突然 401"，排查方向一路指向对方系统的口令改了。
 * 要清空请显式传空串。
 */
public interface ExternalSystemService {

    List<ExternalSystemVO> list();

    ExternalSystemVO detail(Long id);

    ExternalSystemVO create(CreateExternalSystemCmd cmd);

    ExternalSystemVO update(Long id, UpdateExternalSystemCmd cmd);

    void delete(Long id);

    ExternalSystemVO setEnabled(Long id, boolean enabled);

    /** 新建。密钥必填 —— 没有凭证的集成注册，只会让"为什么连不上"更晚被发现 */
    record CreateExternalSystemCmd(
            String sysCode,
            String name,
            String baseUrl,
            String authType,
            String authUsername,
            String authSecret,
            String description,
            String exchangeType,
            String exchangeDir,
            String outboundBizTypes,
            Boolean inboundEnabled
    ) {
    }

    /**
     * 更新。{@code authSecret} 为 null = 不改；空串 = 清空。
     *
     * <p>{@code sysCode} 不在这里 —— 它会被引擎/integration_log 记着，
     * 改名等于让历史日志指向一个不存在的系统编码。
     */
    record UpdateExternalSystemCmd(
            String name,
            String baseUrl,
            String authType,
            String authUsername,
            String authSecret,
            String description,
            String exchangeType,
            String exchangeDir,
            String outboundBizTypes,
            Boolean inboundEnabled
    ) {
    }
}
