<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import { docApi } from '@/api'
import { getToken, toastError } from '@/api/request'
import { MODEL_FORMATS } from '@/utils/modelFormats'
import ModelViewer from '@/components/ModelViewer.vue'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'

/**
 * 三维轻量预览（不装 CAD 也能看）。
 *
 * Works for glTF, OBJ and STL directly and for STEP, IGES and BREP through a geometry kernel in the
 * browser. SolidWorks and other native formats need licensed software; the page says so.
 *
 * ★ 三维预览**不烘焙水印**：画布上那层只是提示，截图与录屏都绕得过去。
 *   三维场景要做水印只能走后处理着色器，那属于受控三维的范畴，不在这一档。
 */
const docs = ref([])
const docId = ref('')
const info = ref(null)
const loading = ref(false)
const blobUrl = ref('')
const errText = ref('')

const isModel = computed(() => MODEL_FORMATS.includes((info.value?.format || '').toUpperCase()))

/**
 * 格式矩阵：把"能看什么、看不了的是什么原因"摊在页面上。
 *
 * ★ 为什么必须摆在界面上而不是只写在「了解更多」里：客户第一次试用十有八九拖一个 STEP 进来，
 *   那时若页面只是空白一块，他得到的信息是"这个功能是假的"，而不是"要先装转换器"。
 */
const FORMAT_MATRIX = [
  { format: 'GLB / GLTF', ok: true, why: 'three.js 原生支持，PBR 材质与层级都保留' },
  { format: 'OBJ', ok: true, why: '纯几何，灰色默认材质（OBJ 不带材质）' },
  { format: 'STL', ok: true, why: '只有三角面，没有装配层级' },
  { format: 'STEP / IGES / BREP', ok: true, why: '在浏览器里用开源几何内核（OpenCascade）解析，第一次打开要多下载约 8 MB' },
  { format: 'SLDPRT / SLDASM', ok: false, why: '厂商私有格式，需要另购商业组件；请从 CAD 导出 STEP 再上传' },
  { format: 'PDF / DWG / DXF', ok: false, why: '二维产物，走图文档库的在线预览，不是三维预览' }
]

async function loadDocs() {
  try {
    const page = await docApi.page({ current: 1, size: 50 })
    docs.value = page?.records || page?.list || []
  } catch (e) {
    console.warn('文档列表加载失败', e)
  }
}

function release() {
  if (blobUrl.value) {
    URL.revokeObjectURL(blobUrl.value)
    blobUrl.value = ''
  }
}

async function preview() {
  if (!docId.value) return ElMessage.warning('先选一个文档')
  loading.value = true
  errText.value = ''
  info.value = null
  release()
  try {
    info.value = await docApi.previewInfo(docId.value)
    if (!info.value?.ready) {
      // ★ 不自己编错误信息：后端那句话里带着"是哪种没准备好"
      errText.value = info.value?.conversionNote || info.value?.note || '暂不可预览'
      return
    }
    const res = await fetch(`/api/docs/${docId.value}/preview`, {
      headers: { Authorization: 'Bearer ' + getToken() }
    })
    if (!res.ok) throw new Error('预览请求失败：HTTP ' + res.status)
    blobUrl.value = URL.createObjectURL(await res.blob())
  } catch (e) {
    errText.value = e?.message || '预览失败'
    toastError(e)
  } finally {
    loading.value = false
  }
}

onMounted(loadDocs)
onBeforeUnmount(release)
</script>

<template>
  <div class="plm-page">
    <PageHeader title="三维轻量预览" subtitle="不装 CAD 也能看三维模型，支持 STEP、IGES、glTF、OBJ、STL。">
      <template #help>
        SolidWorks 等原生格式需要另购商业组件，请从 CAD 导出 STEP 再上传。大装配解析可能要几十秒。三维预览不烘焙水印 —— 画布上那层只是提示，截图绕得过去。
      </template>
    </PageHeader>

    <el-row :gutter="16">
      <el-col :xs="24" :lg="8">
        <SectionCard title="选一个文档" data-test="model3d-pick">
          <el-select v-model="docId" filterable placeholder="选择文档" style="width: 100%">
            <el-option v-for="d in docs" :key="d.id" :label="`${d.docNumber} ${d.name || ''}`" :value="d.id" />
          </el-select>
          <el-button type="primary" style="margin-top: 8px" :loading="loading" @click="preview">预览</el-button>

          <el-alert v-if="errText" type="warning" :closable="false" class="mb8" :title="errText" />
          <el-alert v-if="info && info.ready && !isModel" type="info" :closable="false" class="mb8"
                    title="这个格式不能直接在浏览器里渲染"
                    :description="`当前产物格式 = ${info.format}。能看的格式：${MODEL_FORMATS.join(' / ')}。`" />
          <el-alert v-if="info" type="info" :closable="false" class="mb8"
                    :title="`产物格式 ${info.format}`" :description="info.note || ''" />
        </SectionCard>
      </el-col>

      <el-col :xs="24" :lg="16" class="side">
        <SectionCard title="模型" data-test="model3d-canvas">
          <EmptyState v-if="!blobUrl" title="左边选一个文档开始预览"
                      hint="支持 STEP、IGES、glTF、OBJ、STL" />
          <ModelViewer v-else :url="blobUrl" :format="info?.format || ''" :watermark="info?.watermarkText || ''" />
        </SectionCard>

        <SectionCard title="能看什么格式" tag="浏览器读取，不需要转换器">
          <div class="fmt-list">
            <div v-for="f in FORMAT_MATRIX" :key="f.format" class="fmt-row">
              <span class="plm-mono fmt-name">{{ f.format }}</span>
              <el-tag :type="f.ok ? 'success' : 'info'" size="small" effect="plain" class="fmt-tag">
                {{ f.ok ? '能看' : '不能' }}
              </el-tag>
              <span class="fmt-why">{{ f.why }}</span>
            </div>
          </div>
        </SectionCard>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.mb8 { margin-bottom: 8px; }
.fmt-list {
  display: flex;
  flex-direction: column;
}
.fmt-row {
  display: flex;
  align-items: baseline;
  gap: 10px;
  padding: 6px 0;
  border-bottom: 1px dashed var(--plm-border);
  font-size: 13px;
  line-height: 1.6;
}
.fmt-row:last-child {
  border-bottom: 0;
}
.fmt-name {
  flex: none;
  width: 132px;
  color: var(--plm-text-1);
}
.fmt-tag {
  flex: none;
}
.fmt-why {
  flex: 1 1 auto;
  min-width: 0;
  color: var(--plm-text-2);
}
@media (max-width: 1199px) { .side { margin-top: var(--plm-space-4); } }
</style>
