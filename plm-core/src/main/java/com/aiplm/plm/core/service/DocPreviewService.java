package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.DocPreviewVO;

/**
 * 文档在线预览（P1.5）。
 *
 * <p><b>预览不是一个"把文件吐出去"的动作</b>，它是四件事串起来的一段判断：
 * 有没有文件 → 这个文件浏览器能不能直接打开 → 不能的话转成 PDF 的任务跑到哪一步了 →
 * 当前这个人有没有资格看（密级 + 水印）。四件事各自有独立的失败原因，
 * 而它们在界面上的表现**完全一样**（一块空白）。
 * 所以 {@link #info(Long)} 必须先把结论和原因问清楚，{@link #content(Long)} 只负责搬运字节。
 */
public interface DocPreviewService {

    /** 预览前置判断：能不能预览、为什么不能、要不要加水印。不发内容。 */
    DocPreviewVO info(Long docId);

    /**
     * 预览内容（已按密级/策略叠加水印）。不能用 {@link #info} 判断为 false 的情况下调用。
     *
     * @return 字节内容；PDF 且需要水印时是**渲染后**的新字节（原件不动）
     */
    byte[] content(Long docId);
}
