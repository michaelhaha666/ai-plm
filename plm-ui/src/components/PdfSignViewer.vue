<script setup>
import { onBeforeUnmount, ref, watch } from 'vue'
import * as pdfjsLib from 'pdfjs-dist'
import workerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url'

/**
 * PDF 渲染 + 签章叠加（UC-DOC-07 的"签章图片叠加到 PDF 预览"）。
 *
 * ★★ 为什么弃用 iframe 原生阅读器改用 pdf.js：原生阅读器是一个黑盒，
 *   页面没法知道"第几页滚到了哪里"，任何叠加层都贴不准；
 *   pdf.js 每页一个 canvas，签章层是 canvas 上的绝对定位元素，
 *   坐标随页面一起缩放/滚动，才谈得上"贴到签署位置"。
 *
 * ★ 坐标口径（与签署时写入的 position_json 一致，docs/32）：
 *   {page: 页码从 1 起, x, y, w, h: 相对页面宽高的百分比 0~100, 原点左上}。
 *   用百分比而不是像素：预览宽度随窗口变，像素坐标在 800px 宽的窗口里
 *   会贴到页外，百分比在哪个宽度下都在同一个相对位置。
 *
 * ★ 签章的"图片"是矢量绘制（椭圆章 + 位名 + 签名人 + 日期），不是图片文件：
 *   后端存的签章值是 HMAC 摘要（doc_signature.signature_value），
 *   本来就不存在一张"章图"。INVALID（换过文件）的章显示为灰色 + 划线，
 *   让人一眼看出"这章不作数"。
 *
 * ★ 失败降级：pdf.js 解析不了（损坏 / 加密）时回退 iframe 原生阅读器 ——
 *   叠加是增强，不能因为叠加层坏了就整个预览不可用。
 */
pdfjsLib.GlobalWorkerOptions.workerSrc = workerUrl

const props = defineProps({
  url: { type: String, required: true },
  /** [{slotName, signerName, signedAt, positionJson, verifyState}] */
  signatures: { type: Array, default: () => [] }
})

const pages = ref([])          // [{canvasUrl, width, height, pageNo}]
const failed = ref(false)
const busy = ref(false)
let pdfDoc = null
const objectUrls = []

/** positionJson 的 x/y/w/h 是百分比；容错：缺字段/非数字 → 不叠（章贴错位置比不叠更糟） */
function parsePos(json) {
  if (!json) return null
  try {
    const p = JSON.parse(json)
    const n = (v) => (typeof v === 'number' && isFinite(v) ? v : null)
    const page = n(p.page) || 1
    const x = n(p.x); const y = n(p.y); const w = n(p.w); const h = n(p.h)
    if (x == null || y == null || w == null || h == null) return null
    if (w <= 0 || h <= 0 || x < 0 || y < 0 || x + w > 100.5 || y + h > 100.5) return null
    return { page, x, y, w, h }
  } catch {
    return null
  }
}

function stampsOf(pageNo) {
  return (props.signatures || [])
    .map((s) => ({ sig: s, pos: parsePos(s.positionJson) }))
    .filter((it) => it.pos && it.pos.page === pageNo)
}

function fmtDate(v) {
  return v ? String(v).replace('T', ' ').slice(0, 16) : ''
}

async function render() {
  release()
  failed.value = false
  busy.value = true
  try {
    pdfDoc = await pdfjsLib.getDocument({ url: props.url }).promise
    const out = []
    for (let i = 1; i <= pdfDoc.numPages; i++) {
      const page = await pdfDoc.getPage(i)
      // 渲染到固定宽度 1000px（清晰度与内存的折中），容器按 CSS 宽度自适应缩放
      const base = await page.getViewport({ scale: 1 })
      const scale = 1000 / base.width
      const viewport = page.getViewport({ scale })
      const canvas = document.createElement('canvas')
      canvas.width = Math.floor(viewport.width)
      canvas.height = Math.floor(viewport.height)
      await page.render({ canvasContext: canvas.getContext('2d'), viewport }).promise
      const url = URL.createObjectURL(await new Promise((res) => canvas.toBlob(res, 'image/png')))
      objectUrls.push(url)
      out.push({ url, pageNo: i })
    }
    pages.value = out
  } catch (e) {
    // 损坏 / 加密 / 非 PDF：回退原生阅读器（叠加没了但预览还在）
    console.warn('pdf.js 渲染失败，回退 iframe', e)
    failed.value = true
  } finally {
    busy.value = false
  }
}

function release() {
  objectUrls.splice(0).forEach((u) => URL.revokeObjectURL(u))
  pages.value = []
  if (pdfDoc) {
    pdfDoc.destroy()
    pdfDoc = null
  }
}

watch(() => props.url, (v) => { if (v) render() }, { immediate: true })
onBeforeUnmount(release)
</script>

<template>
  <div class="pv" data-test="pdf-sign-viewer">
    <iframe v-if="failed" :src="url" class="pv-fallback" title="文档预览" />
    <div v-else v-loading="busy" class="pv-scroll">
      <div v-for="p in pages" :key="p.pageNo" class="pv-page">
        <img class="pv-canvas" :src="p.url" :alt="'第 ' + p.pageNo + ' 页'" >
        <!-- 签章层：百分比定位，随页宽等比缩放 -->
        <div
          v-for="(it, idx) in stampsOf(p.pageNo)"
          :key="idx"
          class="pv-stamp"
          :class="{ 'pv-stamp--invalid': it.sig.verifyState === 'INVALID' || it.sig.verifyState === 'REVOKED' }"
          :style="{
            left: it.pos.x + '%',
            top: it.pos.y + '%',
            width: it.pos.w + '%',
            height: it.pos.h + '%'
          }"
        >
          <svg viewBox="0 0 200 62" preserveAspectRatio="none" class="pv-stamp-svg">
            <ellipse cx="100" cy="31" rx="96" ry="28" fill="none" stroke="currentColor" stroke-width="3" />
            <text x="100" y="20" text-anchor="middle" class="pv-t1">{{ it.sig.slotName || '签署' }}</text>
            <text x="100" y="36" text-anchor="middle" class="pv-t2">{{ it.sig.signerName || '' }}</text>
            <text x="100" y="50" text-anchor="middle" class="pv-t3">{{ fmtDate(it.sig.signedAt) }}</text>
          </svg>
          <span v-if="it.sig.verifyState === 'INVALID' || it.sig.verifyState === 'REVOKED'" class="pv-invalid-line" />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.pv { width: 100%; height: 100%; display: flex; flex-direction: column; }
.pv-fallback { width: 100%; height: 100%; border: 0; }
.pv-scroll { flex: 1; overflow: auto; background: #525659; padding: 12px 0; }
.pv-page { position: relative; width: min(100%, 900px); margin: 0 auto 12px; }
.pv-canvas { display: block; width: 100%; height: auto; background: #fff; box-shadow: 0 1px 4px rgba(0,0,0,.4); }
.pv-stamp { position: absolute; color: #d03027; pointer-events: none; }
.pv-stamp-svg { width: 100%; height: 100%; }
.pv-t1 { font-size: 11px; font-weight: 600; fill: currentColor; }
.pv-t2 { font-size: 12px; fill: currentColor; }
.pv-t3 { font-size: 9px; fill: currentColor; }
.pv-stamp--invalid { color: #9aa0a6; opacity: .8; }
.pv-invalid-line { position: absolute; left: 4%; top: 48%; width: 92%; height: 2px; background: currentColor; transform: rotate(-8deg); }
</style>
