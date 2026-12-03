<script setup>
import { ref, computed, watch, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { importApi, importTemplateApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'
import DocUploadDialog from '@/views/doc/DocUploadDialog.vue'

/**
 * CAD 文件导入（SolidWorks / AutoCAD 走同一条路）。
 *
 * ★★ **为什么不做 CAD 内嵌插件**：内嵌要维护 N 个 CAD 版本的 COM / Addin，
 *   一个 SolidWorks 大版本升级就能让整条链路失效，而客户那边往往同时存在 2019 与 2024。
 *   投入产出比极低。所以定死走**导出文件导入 + 属性映射**：
 *   CAD 里导出 BOM / 属性表（xlsx / csv），PLM 按模板解析、按规则映射字段、预览后落库。
 *
 * ★ **预览不写业务表**：映射一旦判错，车间就少一件实物而系统不会报错 ——
 *   少的那件会一路漏到装配现场才被发现。所以必须先预览、人确认，再提交。
 *
 * ★ 这个页面与「导入模板与规则」共用后端，不另起一条导入链路 ——
 *   第二条链路意味着"改了映射规则、CAD 导入那边没改"迟早发生。
 */
/**
 * 两个 CAD 模块（SolidWorks / AutoCAD）共用这一个组件，按路由区分：
 * 两条导入链路迟早会不一致（改了映射规则、另一边没改），所以刻意共用一条。
 */
const route = useRoute()
const router = useRouter()
const kind = computed(() => (route.path.includes('autocad') ? 'AUTOCAD' : 'SOLIDWORKS'))

const TITLES = { SOLIDWORKS: 'SolidWorks 集成', AUTOCAD: 'AutoCAD 集成' }
const HINTS = {
  SOLIDWORKS: '在 SolidWorks 里把装配体另存为 BOM / 属性表（xlsx 或 csv），在这里选模板上传。读取 .sldasm 二进制需要 COM 接口，我们有意不内嵌。',
  AUTOCAD: '把图纸导出为 DWG / DXF 与块属性表，在这里批量挂到物料或作为文档入库。'
}
const DRAWING_LABEL = { SOLIDWORKS: '工程图', AUTOCAD: '图纸（DWG / DXF）' }

const templates = ref([])
const tplLoading = ref(false)
const tplCode = ref('')
const autoNumber = ref(false)
const fileList = ref([])
const uploading = ref(false)
const previewResult = ref(null)
const committing = ref(false)

/** 列 → 字段的当前映射；空对象 = 还没选模板 */
const mapping = ref({})

/** 当前模板（列表接口返回的整行，含 columnsJson） */
const tplDetail = computed(() =>
  templates.value.find((t) => (t.tplCode || t.templateCode) === tplCode.value) || null
)

/**
 * 模板声明的列映射：`[{col:'A', field:'partNumber', label:'图号', required:1, rule:'...'}]`
 * 解析失败不抛异常 —— 模板坏掉是模板管理页该报的错，这里是导入现场，
 * 给一句"模板解析不出来，去模板页检查"比白屏有用。
 */
const columns = computed(() => {
  const raw = tplDetail.value?.columnsJson
  if (!raw) return []
  try {
    const arr = JSON.parse(raw)
    return Array.isArray(arr) ? arr : []
  } catch {
    return []
  }
})

/** 可选的字段集合 = 本模板自己用到的字段。不给"随便填一个字段名"的自由：字段名写错的那一列会静默变空 */
const fieldOptions = computed(() => {
  const m = new Map()
  columns.value.forEach((c) => {
    if (c.field && !m.has(c.field)) m.set(c.field, c.label || c.field)
  })
  return [...m.entries()].map(([value, label]) => ({ value, label }))
})

function resetMapping() {
  const m = {}
  columns.value.forEach((c) => {
    if (c.col) m[c.col] = c.field || ''
  })
  mapping.value = m
}

watch(tplCode, resetMapping)

/** 映射与模板默认值是否不同：改了就要重新解析一次，否则看到的还是上一套映射的结果 */
const mappingDirty = computed(() => {
  if (!columns.value.length) return false
  return columns.value.some((c) => (mapping.value[c.col] || '') !== (c.field || ''))
})

/**
 * 同一个字段被两列映射 = 后一列静默覆盖前一列。
 * 后端不会报错（列映射是 Map，同 key 覆盖），所以要在这里拦住：
 * 否则用户看到"预览全绿"，实际少读了半张表的某一列。
 */
const dupFields = computed(() => {
  const seen = new Set()
  const dup = new Set()
  columns.value.forEach((c) => {
    const f = mapping.value[c.col]
    if (!f) return
    if (seen.has(f)) dup.add(f)
    else seen.add(f)
  })
  return [...dup]
})

const docDialog = ref(false)

async function loadTemplates() {
  tplLoading.value = true
  try {
    templates.value = (await importTemplateApi.list()) || []
    if (!tplCode.value && templates.value.length) {
      tplCode.value = templates.value[0].tplCode || templates.value[0].templateCode || ''
    }
    // watch 只对"变化"触发：首次赋值要手动初始化一次映射
    resetMapping()
  } catch (e) {
    toastError(e)
  } finally {
    tplLoading.value = false
  }
}

function onChange(file) {
  fileList.value = [file.raw]
}

async function preview() {
  if (!fileList.value.length) return ElMessage.warning('先选一个文件')
  if (dupFields.value.length) {
    return ElMessage.warning(`字段「${dupFields.value.join('、')}」被两列同时映射，会互相覆盖，先改掉再解析`)
  }
  uploading.value = true
  previewResult.value = null
  try {
    // ★ 映射必须整份传：后端拿到非空映射就<b>整体替换</b>模板默认值（不是合并），
    //   只传改动的那一列会让其余列全部丢映射 —— 表现为"必填列全空"。
    previewResult.value = await importApi.preview(fileList.value[0], {
      tplCode: tplCode.value,
      autoNumber: autoNumber.value,
      mapping: mapping.value
    })
    ElMessage.success('解析完成，先看清映射结果再提交')
  } catch (e) {
    toastError(e)
  } finally {
    uploading.value = false
  }
}

async function commit() {
  const jobNo = previewResult.value?.jobNo || previewResult.value?.job_no
  if (!jobNo) return ElMessage.warning('没有可提交的作业号')
  try {
    committing.value = true
    const r = await importApi.commit(jobNo)
    ElMessage.success(`已提交：${r?.created ?? r?.count ?? '完成'}`)
    previewResult.value = null
    fileList.value = []
  } catch (e) {
    toastError(e)
  } finally {
    committing.value = false
  }
}

function onDocCreated(d) {
  const no = d?.header?.docNumber || d?.docNumber || ''
  ElMessage.success(`已入库${no ? '：' + no : ''}`)
}

onMounted(loadTemplates)
</script>

<template>
  <div class="plm-page">
    <PageHeader :title="TITLES[kind] || 'CAD 导入'" subtitle="导出文件导入 + 属性映射。不做 CAD 内嵌插件。">
      <template #help>{{ HINTS[kind] }}</template>
    </PageHeader>

    <el-row :gutter="16">
      <el-col :xs="24" :lg="10">
        <SectionCard title="1. 选模板与文件" data-test="cad-import-upload">
          <el-form label-position="top" @submit.prevent>
            <el-form-item label="导入模板">
              <el-select v-model="tplCode" style="width: 100%" placeholder="选择模板（决定字段怎么映射）">
                <el-option v-for="t in templates" :key="t.id" :label="t.name || t.templateName" :value="t.tplCode || t.templateCode" />
              </el-select>
            </el-form-item>
            <el-form-item>
              <el-checkbox v-model="autoNumber">按 PLM 编码规则自动编号（不取文件里的编码）</el-checkbox>
            </el-form-item>
            <el-upload :auto-upload="false" :limit="1" :on-change="onChange" :show-file-list="true">
              <el-button>选择文件</el-button>
            </el-upload>
            <el-button type="primary" :loading="uploading" style="margin-top: 8px" @click="preview">
              解析预览（不落库）
            </el-button>
          </el-form>
        </SectionCard>

        <SectionCard :title="`4. ${DRAWING_LABEL[kind]}入库`" tag="复用图文档库" data-test="cad-import-drawing">
          <p class="plm-dim" style="margin: 0 0 10px; line-height: 1.7">
            属性表管"件是什么"，{{ DRAWING_LABEL[kind] }}管"它长什么样"。上传后会自动识别文件名里的图号与类型，
            预填名称 / 类型 / 关联物料，人确认即入库；同一份内容重复上传只存一份。
          </p>
          <el-button @click="docDialog = true">上传{{ DRAWING_LABEL[kind] }}</el-button>
          <el-button link type="primary" @click="router.push('/doc/links')">批量挂到物料 →</el-button>
        </SectionCard>
      </el-col>

      <el-col :xs="24" :lg="14" class="side">
        <SectionCard title="2. 属性映射" :tag="columns.length ? `${columns.length} 列` : ''" flush data-test="cad-import-mapping">
          <template #extra>
            <el-tag v-if="mappingDirty" type="warning" size="small" effect="plain">已改，需重新解析</el-tag>
          </template>
          <EmptyState v-if="!columns.length" title="选一个模板才会显示映射"
                      hint="模板里定义了「第几列读成哪个字段」；客户表头顺序不同的话，在这里改映射即可，模板本身不动" />
          <template v-else>
            <el-table v-loading="tplLoading" :data="columns" size="small">
              <template #empty>
                <span class="plm-dim">这个模板没有声明列映射 —— 去「导入模板与规则」里补 columns_json</span>
              </template>
              <el-table-column label="源列" width="66" align="center">
                <template #default="{ row }"><span class="plm-mono">{{ row.col }}</span></template>
              </el-table-column>
              <el-table-column label="PLM 字段" min-width="200">
                <template #default="{ row }">
                  <el-select v-model="mapping[row.col]" size="small" filterable style="width: 100%"
                             :class="{ 'is-dup': dupFields.includes(mapping[row.col]) }">
                    <el-option v-for="f in fieldOptions" :key="f.value" :value="f.value" :label="`${f.label}（${f.value}）`" />
                  </el-select>
                </template>
              </el-table-column>
              <el-table-column label="必填" width="62" align="center">
                <template #default="{ row }">
                  <el-tag v-if="row.required" type="danger" size="small" effect="plain">必填</el-tag>
                  <span v-else class="plm-dim">—</span>
                </template>
              </el-table-column>
              <el-table-column label="校验规则" width="130">
                <template #default="{ row }">
                  <span class="plm-mono plm-dim" style="font-size: 12px">{{ row.rule || '—' }}</span>
                </template>
              </el-table-column>
            </el-table>
            <div v-if="dupFields.length" class="map-warn">
              字段 {{ dupFields.join('、') }} 被两列同时映射 —— 后一列会静默覆盖前一列，先改掉再解析。
            </div>
            <div class="map-foot">
              <span class="plm-dim">改映射只对本次导入有效，不改模板（改模板是主数据决策，不该被一次上传改掉）。</span>
              <el-button link type="primary" :disabled="!mappingDirty" @click="resetMapping">恢复模板默认</el-button>
            </div>
          </template>
        </SectionCard>

        <SectionCard title="3. 映射结果" data-test="cad-import-preview">
          <EmptyState v-if="!previewResult" title="还没有解析结果"
                      hint="预览不写任何业务表：先看清楚每条映射成了什么，确认后再提交" />
          <template v-else>
            <el-descriptions :column="2" size="small" border>
              <el-descriptions-item label="作业号">{{ previewResult.jobNo }}</el-descriptions-item>
              <el-descriptions-item label="总行数">{{ previewResult.totalRows ?? previewResult.total ?? previewResult.tree?.length ?? '—' }}</el-descriptions-item>
              <el-descriptions-item label="可导入">{{ previewResult.okRows ?? previewResult.validCount ?? '—' }}</el-descriptions-item>
              <el-descriptions-item label="有问题">{{ previewResult.errorRows ?? previewResult.errorCount ?? previewResult.errors?.length ?? '—' }}</el-descriptions-item>
            </el-descriptions>
            <el-alert v-if="previewResult.errors?.length" type="warning" :closable="false" class="mb8"
                      :title="`${previewResult.errors.length} 处问题，提交时会被跳过`"
                      :description="previewResult.errors.slice(0, 3).map((e) => e.message || e).join('；')" />
            <el-button type="primary" :loading="committing" :disabled="previewResult.errorRows > 0" @click="commit">
              确认提交（写业务表）
            </el-button>
          </template>
        </SectionCard>
      </el-col>
    </el-row>

    <DocUploadDialog v-model="docDialog" :folders="[]" @created="onDocCreated" />
  </div>
</template>

<style scoped>
.mb8 { margin-bottom: 8px; }
.map-warn {
  margin: 8px 14px 0;
  padding: 7px 10px;
  border-radius: var(--plm-radius-sm);
  background: var(--plm-del-bg);
  color: var(--plm-del);
  font-size: 12px;
  line-height: 1.6;
}
.map-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 10px 14px;
  border-top: 1px solid var(--plm-border);
  font-size: 12px;
}
.is-dup :deep(.el-select__wrapper) {
  box-shadow: 0 0 0 1px var(--plm-del) inset;
}
@media (max-width: 1199px) { .side { margin-top: var(--plm-space-4); } }
</style>
