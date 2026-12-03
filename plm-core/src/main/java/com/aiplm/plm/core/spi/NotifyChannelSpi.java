package com.aiplm.plm.core.spi;

import java.util.List;

/**
 * 通知通道扩展点（邮件 / 钉钉 / 企业微信 / 短信）。
 *
 * <p>{@code channelKey} 就是 {@code sys_plugin.supported_keys} 里的值，
 * 于是"给这个通知组再加一个通道"= 数据层面的两行改动
 * （插一条插件登记 + 在通知组里加一条成员），不需要动代码。
 *
 * <p>{@code render} 与 {@code send} 分开是刻意的：
 * 渲染失败（模板语法错）与发送失败（网络/凭据）是两类问题，
 * 排查手段完全不同。合并成一个方法后，报错只能给一句"发送失败"，
 * 而运维既不知道是模板还是网络。
 */
public interface NotifyChannelSpi extends PlmSpi {

    /** 渲染消息体，返回该通道认识的形式（HTML / Markdown / JSON 卡片） */
    String render(String template, java.util.Map<String, Object> model);

    /** 发送。{@code recipients} 由调用方按通知组解析好，插件不查库 */
    void send(List<String> recipients, String renderedBody, String configJson) throws Exception;
}
