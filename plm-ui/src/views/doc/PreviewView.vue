<script setup>
import { MODEL_FORMATS } from '@/utils/modelFormats'
import { computed, ref, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { docApi } from '@/api'
import { getToken, toastError } from '@/api/request'
import ModelViewer from '@/components/ModelViewer.vue'
import PdfSignViewer from '@/components/PdfSignViewer.vue'

/**
 * 在线预览（P1.5）。
 *
 * ★★ 预览走 **fetch + Blob URL**，不能把接口地址直接塞进 <iframe src>：
 *   浏览器不会为 iframe 的请求带上 Authorization 头，直接给 src 的结果是
 *   一个 401 的 HTML 被当成文档内容渲染 —— 现象是"预览区一片空白"，
 *   而排查方向会跑到"PDF 是不是坏了"上去。
 *
 * ★★ 先问 /preview-info 再取内容，是在把三种失败分开：
 *     没有文件 / 转换还没跑完 / 没有注册这个格式的转换器 / 密级不够。
 *   它们在界面上都长得一样（一块空白），但处置方式完全不同：
 *   前两种等一等，第三种要装转换器，第四种要提密级。
 *   所以这里**把后端给的 note 原样显示**，不要自己编一句"预览失败"。
 *
 * ★ 水印是后端叠在字节上的，页面不做任何叠加 ——
 *   前端叠一层半透明文字看起来一样，但截屏、另存、转发全都绕得过去，
 *   而受控发放场景里"转发出去的那份有没有水印"正是唯一要紧的事。
 *
 * ★ PDF 用 pdf.js 渲染并叠加电子签章（PdfSignViewer）：签署位、签名人、
 *   日期按 position_json（百分比坐标）贴到对应页上，INVALID 的章灰显划线。
 *   签章数据拉不到（能力未开 / 无权限 / 文档无签章）时静默无章，
 *   不阻断预览本身 —— 叠加是增强，不是预览的前置条件。
 */
const route = useRoute()
const docs = ref([])
const docId = ref('')
const info = ref(null)
const loading = ref(false)
const blobUrl = ref('')
const errText = ref('')
const signatures = ref([])

/**
 * 三维格式走 WebGL 渲染，不能塞进 iframe ——
 * 浏览器没有内置的 glTF/STL 阅读器，iframe 只会下载一个文件或显示空白。
 * 判定按后端返回的 format（它是"预览产物"的格式，不是源文件扩展名）。
 */
const isModel = computed(() => MODEL_FORMATS.includes((info.value?.format || '').toUpperCase()))
const isPdf = computed(() => (info.value?.format || '').toUpperCase() === 'PDF')

async function loadSignatures() {
  signatures.value = []
  if (!isPdf.value) return
  try {
    const panel = await docApi.signatures(docId.value)
    // 每个签署位取「已有签章」的那些（没签的位在预览上没有东西可叠）
    signatures.value = (panel?.slots || [])
      .filter((s) => s.signature)
      .map((s) => ({
        slotName: s.slotName,
        signerName: s.signature.signerName,
        signedAt: s.signature.signedAt,
        positionJson: s.signature.positionJson,
        verifyState: s.signature.verifyState
      }))
  } catch {
    // 无签章权限 / 能力未开 / 网络失败：无章预览，不报错打断
  }
}

async function loadDocs() {
  try {
    // ★ 文档列表 VO 的形状在别处是 {records:[...]}，这里兼容两种，
    //   但**不静默吞错**：拿不到就 console.warn，别让"选择器空的"看起来像"没有文档"。
    const page = await docApi.page({ current: 1, size: 50 })
    docs.value = page?.records || page?.list || []
  } catch (e) {
    // 列表加载失败不阻断预览：docId 也可以手填
    console.warn('文档列表加载失败', e)
  }
}

async function preview() {
  if (!docId.value) {
    ElMessage.warning('先选一个文档')
    return
  }
  loading.value = true
  errText.value = ''
  release()
  try {
    info.value = await docApi.previewInfo(docId.value)
    if (!info.value?.ready) {
      // ★ 不自己编错误信息 —— 后端那句话里带着"是哪种没准备好"
      errText.value = info.value?.conversionNote || info.value?.note || '暂不可预览'
      return
    }
    const res = await fetch(`/api/docs/${docId.value}/preview`, {
      headers: { Authorization: 'Bearer ' + getToken() }
    })
    if (!res.ok) throw new Error('预览请求失败：HTTP ' + res.status)
    const blob = await res.blob()
    blobUrl.value = URL.createObjectURL(blob)
    await loadSignatures()
  } catch (e) {
    errText.value = e?.message || '预览失败'
    toastError(e)
  } finally {
    loading.value = false
  }
}

function release() {
  if (blobUrl.value) {
    URL.revokeObjectURL(blobUrl.value)
    blobUrl.value = ''
  }
}

/** The detail page links here with ?docId= */
async function openLinked(id) {
  if (!id) return
  if (!docs.value.some((d) => String(d.id) === id)) {
    const h = (await docApi.detail(id).catch(() => null))?.header
    if (h) docs.value.unshift({ id, docNumber: h.docNumber, name: h.name })
  }
  docId.value = id
  preview()
}

onMounted(async () => {
  await loadDocs()
  openLinked(String(route.query.docId || ''))
})
watch(() => route.query.docId, (id) => openLinked(String(id || '')))
onBeforeUnmount(release)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">在线预览</h2>
        <PlmPageDesc>
          预览内容由后端按<b>密级与策略</b>决定是否叠加水印后下发，页面不做任何前端叠加
          —— 前端叠的那层在另存、截屏、转发时全都绕得过去。
        </PlmPageDesc>
      </div>
    </div>

    <div class="toolbar">
      <el-select v-model="docId" filterable clearable placeholder="选择文档" style="width: 360px">
        <el-option v-for="d in docs" :key="d.id" :label="`${d.docNumber} ${d.name}`" :value="String(d.id)" />
      </el-select>
      <el-button type="primary" :loading="loading" @click="preview">预览</el-button>
    </div>

    <el-descriptions v-if="info" :column="2" border size="small" class="mb12">
      <el-descriptions-item label="文件">{{ info.fileName }}</el-descriptions-item>
      <el-descriptions-item label="格式">{{ info.format }}</el-descriptions-item>
      <el-descriptions-item label="可直接预览">
        <el-tag :type="info.ready ? 'success' : 'warning'" size="small">
          {{ info.ready ? '是' : '否' }}
        </el-tag>
      </el-descriptions-item>
      <el-descriptions-item label="转换任务">
        {{ info.conversionState || '—' }}
      </el-descriptions-item>
      <el-descriptions-item label="水印">
        <span v-if="info.watermarkText" class="wm">{{ info.watermarkText }}</span>
        <span v-else class="muted">不加水印</span>
      </el-descriptions-item>
      <el-descriptions-item label="说明">{{ info.note || '—' }}</el-descriptions-item>
    </el-descriptions>

    <el-alert v-if="errText" type="warning" :closable="false" class="mb12">
      <template #title>{{ errText }}</template>
    </el-alert>

    <div class="viewer">
      <ModelViewer v-if="blobUrl && isModel" :url="blobUrl" :format="info.format" :watermark="info.watermarkText || ''" />
      <PdfSignViewer v-else-if="blobUrl && isPdf" :url="blobUrl" :signatures="signatures" />
      <iframe v-else-if="blobUrl" :src="blobUrl" class="frame" title="文档预览" />
      <div v-else class="empty muted">
        {{ info ? '当前没有可显示的内容' : '选一个文档，点「预览」' }}
      </div>
    </div>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.page__head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; }
.muted { color: var(--plm-text-3); font-size: 12px; }
.toolbar { display: flex; flex-wrap: wrap; gap: 12px; align-items: center; margin: 12px 0; }
.viewer { border: 1px solid var(--plm-border); border-radius: 6px; height: 62vh; overflow: hidden; }
.frame { width: 100%; height: 100%; border: 0; }
.empty { height: 100%; display: flex; align-items: center; justify-content: center; }
.wm { color: var(--plm-warning); }
.mb12 { margin-bottom: 12px; }
</style>
