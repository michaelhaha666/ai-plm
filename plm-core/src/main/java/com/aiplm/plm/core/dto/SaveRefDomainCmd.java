package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 登记 / 修改一个外部引用域（P1.5 引用位与外部状态）。
 *
 * <p>★ 这个 Cmd 存在的意义是让"<b>接一个新外部系统 = 插一行数据</b>"这句话成立。
 * 以前要给 BOM 行挂一个外部系统的东西，做法是加一列 {@code xxx_ref}；
 * 接第二个系统再加一列 —— 表就这么被撑成一排稀疏列，而每一列都要改代码、改 migration。
 * 登记一个域之后，任意对象引用这个域的任意编码都走 {@code sys_object_ref}，
 * <b>代码一行不动</b>。这是"工艺不做但预留"能落地的唯一原因（docs/12 第 2 条）。
 *
 * @param refTypesJson 该域可被引用的对象类型清单，形如
 *                     {@code [{"code":"PROCESS_ROUTE","name":"工艺路线"}]}。
 *                     ★ 用 JSON 而不是再开一张子表：类型清单是"给下拉框用的元数据"，
 *                     给它建表等于给每个域的配置都造一张明细表，而它永远不会被单独查询。
 * @param sysCode      若该域对应一个已注册的外部系统，指向 {@code sys_external_system.sys_code}
 */
public record SaveRefDomainCmd(
        @NotBlank(message = "域编码不能为空") String domainCode,
        @NotBlank(message = "域名称不能为空") String name,
        /** REFERENCE=仅引用 / MIRROR=镜像 / SYNC=双向同步 */
        String integrationMode,
        /** PLM 是否是这个域的主权方：true 表示数据落在本库，false 表示主权在外 */
        Boolean isLocalAuthority,
        String sysCode,
        String refTypesJson,
        String capabilityCode,
        String description
) {
}
