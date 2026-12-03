package com.aiplm.plm.core.spi;

/**
 * 格式转换扩展点（PLM 里最主要的用法：PDF 预览、3D 轻量化、缩略图）。
 *
 * <p>典型实现：{@code libreoffice-converter}、{@code step-to-gltf}、{@code dwg-to-pdf}。
 *
 * <p><b>为什么接口只收字节、只回字节</b>：
 * 转换器大多是一个外部命令（LibreOffice、FreeCAD、ASSIMP），
 * 它们以文件为输入输出。如果接口传"vault_file 的 id"、回"另一个 id"，
 * 就等于逼每个实现都要先查库、再回写库 —— 于是每个实现里都有一份
 * 半截的存储逻辑，而存储逻辑一变就要改 N 个插件。
 * 传字节回字节，存储只在调用方（ConversionService）一处做。
 *
 * <p>{@code supportedKeys} 的匹配语义见 {@link PluginKeys}：它既是路由依据，
 * 也是"这个插件能干什么"的能力地图 —— 客户问"能不能转 STEP"时，
 * 答案来自数据而不是代码。
 */
public interface ConverterSpi extends PlmSpi {

    /**
     * 转换。
     *
     * @param request 源文件字节 + 目标格式 + 业务参数
     * @return 产物字节（含建议文件名与 MIME）
     * @throws Exception 转换失败。<b>由调用方包成 FAILED</b>，
     *                   与"没有转换器"（UNSUPPORTED）严格区分 ——
     *                   前者要去查日志，后者要去装插件，混在一起运维会白查半天。
     */
    ConvertedFile convert(ConvertRequest request) throws Exception;
}
