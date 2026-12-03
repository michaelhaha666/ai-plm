package com.aiplm.plm.core.dto;

/**
 * 行号批量重排用的一对 (行 id, 新行号)。
 *
 * <p>单独成类型是为了让"重排行号"能用**一条** UPDATE 完成
 * （{@code SET line_number = CASE id WHEN ... END}），而不是逐行 updateById。
 * 一条 3000 行的 BOM 逐行更新就是 3000 次往返，重排一次要好几秒；
 * 而这个重排是插行时可能触发的，用户在界面上会直接感觉到卡。
 */
public record LineNumberPair(Long id, String lineNumber) {
}
