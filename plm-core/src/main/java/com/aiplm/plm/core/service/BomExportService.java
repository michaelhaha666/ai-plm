package com.aiplm.plm.core.service;

/**
 * BOM Excel 导出（多级）。
 *
 * <p><b>导出列 = 导入模板的 columns_json</b>：同一份配置既定义"怎么读进来"
 * 也定义"怎么写出去"，于是导出的文件可以**原样再导入**（往返一致）。
 * 这不是锦上添花 —— 现场真实工作流是"从老系统导一份、改一改、导回新系统"，
 * 往返不一致的导出等于逼用户手工对列。
 */
public interface BomExportService {

    /**
     * 导出一个结构头的多级 BOM。
     *
     * @param structureId 结构头 id
     * @param tplCode     导入模板编码（决定导出列）；传 null 用 DESIGN_BOM_STD
     * @return xlsx 字节
     */
    byte[] exportStructure(Long structureId, String tplCode);
}
