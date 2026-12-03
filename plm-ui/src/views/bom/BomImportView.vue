<script setup>
/**
 * BOM 两阶段导入向导。
 *
 * 两阶段导入：**先 preview 拿全量错误报告，全绿才 commit**。
 * 所以这个页面的结构是"一个页面、三个阶段"，而不是"一个上传框 + 一个结果弹窗"：
 *
 *   ① 选文件          —— 什么都不落库
 *   ② 校验报告        —— 一次列出**全部**错误（不是遇到第一个就停），库里零写入
 *   ③ 提交            —— 只在校验全绿时可点；提交前服务端会重新校验
 *
 * ★ 为什么提交按钮必须绑在 state==='READY' 上，而不是"点了让服务端拒绝"：
 * 两阶段导入的全部价值就是"让用户在改数据之前看到全部问题"。允许提交带错的文件，
 * 用户体验会退化成"点一次、报一个错、改了再点" —— 那和没有预览是一样的。
 *
 * ★ 错误清单必须能从**行号**读起。用户手上是 Excel，他改数据的方式是
 * "定位到第 137 行"。所以错误按行分组渲染，而不是一张按规则码排序的平表
 * —— 后者好看，但用户得自己在 300 行里找第 137 行。
 */
import { ref, computed } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi, importApi } from '@/api'
import { toastError } from '@/api/request'
import { IMPORT_STATE } from '@/utils/labels'
import { useAiStatus } from '@/modules/aiStatus'
import AiDraftPreview from '@/views/ai/AiDraftPreview.vue'

const router = useRouter()
const ai = useAiStatus()
ai.load()

const tplCode = ref('DESIGN_BOM_STD')
const autoNumber = ref(false)
const file = ref(null)
const fileList = ref([])

const uploading = ref(false)
const committing = ref(false)
const preview = ref(null)
const result = ref(null)
const mappingBusy = ref(false)
const mapping = ref(null)

const jobNoInput = ref('')

const stateTag = computed(() => IMPORT_STATE[preview.value?.state] || { label: preview.value?.state || '—', type: 'info' })

const canCommit = computed(() => preview.value?.state === 'READY' && !preview.value?.persisted)

/** 按行号分组的错误。顺序保持后端给的 (rowNo, colKey) 排序 */
const errorsByRow = computed(() => {
  const list = preview.value?.errors || []
  const map = new Map()
  for (const e of list) {
    const key = e.rowNo ?? 0
    if (!map.has(key)) map.set(key, [])
    map.get(key).push(e)
  }
  return [...map.entries()].map(([rowNo, items]) => ({ rowNo, items }))
})

/** 结构预览：按 depth 缩进，把 hasError 的行标红 */
const previewTree = computed(() => preview.value?.tree || [])

function onFileChange(uploadFile) {
  file.value = uploadFile?.raw || null
  // 换文件必须清掉上一次的预览结果：留着会让用户以为"这份新文件也是全绿"
  preview.value = null
  result.value = null
  mapping.value = null
}

function onFileRemove() {
  file.value = null
  preview.value = null
  result.value = null
  mapping.value = null
}

/**
 * AI 只为当前 Excel 起草列映射。结果进审阅队列；确认后才生成一次导入校验任务，
 * 仍需在本页查看全量报告并手动提交，绝不把“识别表头”偷换成“直接导入”。
 */
async function draftMapping() {
  if (!file.value) return ElMessage.warning('请先选择客户 Excel 文件')
  mappingBusy.value = true
  mapping.value = null
  try {
    mapping.value = await aiApi.importMap(tplCode.value, file.value)
  } catch (e) {
    toastError(e)
  } finally {
    mappingBusy.value = false
  }
}

async function doPreview() {
  if (!file.value) return ElMessage.warning('请先选择要导入的 Excel 文件')
  uploading.value = true
  result.value = null
  try {
    preview.value = await importApi.preview(file.value, {
      tplCode: tplCode.value,
      autoNumber: autoNumber.value
    })
    if (preview.value?.state === 'READY') {
      ElMessage.success(`校验通过：${preview.value.totalRows} 行全部可用`)
    } else {
      ElMessage.warning(`校验未通过：共 ${preview.value?.errorRows ?? 0} 处错误，库里没有任何写入`)
    }
  } catch (e) {
    preview.value = null
    toastError(e)
  } finally {
    uploading.value = false
  }
}

async function doCommit() {
  if (!canCommit.value) return
  const p = preview.value
  try {
    // 提交会真建物料和 BOM，必须二次确认 —— 300 行的导入建 300 个物料，
    // 误点一次的清理成本远高于一次确认的成本
    await ElMessageBox.confirm(
      `将提交任务 ${p.jobNo}：${p.totalRows} 行、${p.okRows} 行待入库。\n`
        + '提交会在一个事务里新建物料、建 BOM 结构、挂行。任何一步失败整体回滚。',
      '确认提交',
      { confirmButtonText: '提交', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  committing.value = true
  try {
    result.value = await importApi.commit(preview.value.jobNo)
    ElMessage.success(
      `已提交：新建物料 ${result.value.createdParts} 个、BOM 行 ${result.value.createdLines} 条`
    )
  } catch (e) {
    toastError(e)
  } finally {
    committing.value = false
  }
}

/** 事后把某个任务的报告拉回来（比如刷新页面后） */
async function loadJob() {
  if (!jobNoInput.value) return
  try {
    preview.value = await importApi.job(jobNoInput.value.trim())
    result.value = null
  } catch (e) {
    toastError(e)
  }
}

function gotoStructure() {
  if (result.value?.structureId) {
    router.push({ name: 'bom-editor', params: { id: result.value.structureId } })
  } else {
    ElMessage.info('该任务没有产生 BOM 结构（文件里只有物料行，或父件行未落）')
  }
}

function reset() {
  file.value = null
  fileList.value = []
  preview.value = null
  result.value = null
  mapping.value = null
}
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">BOM 导入</h2>
        <PlmPageDesc>
          两阶段导入：先<b>校验</b>并列出全部错误，校验全绿才允许<b>提交</b>。
          校验阶段不碰业务表，提交阶段一个事务内完成 —— 所以"失败后库里零残留"是结构保证的，
          不是靠事后清理。
        </PlmPageDesc>
      </div>
      <el-button @click="router.push({ name: 'bom-list' })">BOM 结构列表</el-button>
    </div>

    <!-- ① 配置与文件 -->
    <div class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-head">
        <h3 class="plm-card-title">① 选择模板与文件</h3>
        <el-button link size="small" @click="reset">清空</el-button>
      </div>
      <div class="plm-card-body">
        <div class="plm-toolbar" style="margin-bottom: 14px">
          <span class="plm-dim" style="width: 64px">导入模板</span>
          <el-select
            v-model="tplCode"
            filterable
            allow-create
            default-first-option
            style="width: 260px"
            placeholder="模板编码"
          >
            <el-option label="标准设计 BOM（DESIGN_BOM_STD）" value="DESIGN_BOM_STD" />
          </el-select>
          <span class="plm-dim">
            模板决定了"要哪些列、每列什么规则"。规则本身是<b>数据</b>
            （模板的 rules_json），客户改规则 = 改数据，不用改代码重新发版。
          </span>
        </div>

        <div class="plm-toolbar" style="margin-bottom: 14px">
          <span class="plm-dim" style="width: 64px">空编码</span>
          <el-switch v-model="autoNumber" />
          <span class="plm-dim">
            打开后：物料编码列为空的行由系统自动发号（来图制造场景 ——
            图纸还没编物料码就要先建 BOM）
          </span>
        </div>

        <el-upload
          drag
          v-model:file-list="fileList"
          :auto-upload="false"
          :limit="1"
          accept=".xlsx,.xls"
          :on-change="onFileChange"
          :on-remove="onFileRemove"
        >
          <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
          <div class="el-upload__text">
            把 Excel 拖到这里，或<em>点击选择文件</em>
          </div>
          <template #tip>
            <div class="el-upload__tip">
              支持 .xlsx / .xls。一次一个文件；上传后不会立即入库，先做校验。
            </div>
          </template>
        </el-upload>

        <div v-if="file" class="plm-toolbar" style="margin-top: 14px">
          <el-tag type="info" effect="plain">{{ file.name }}</el-tag>
          <span class="plm-dim">{{ (file.size / 1024).toFixed(1) }} KB</span>
          <el-button v-if="ai.isOn('importMap')" class="plm-ai-btn" :loading="mappingBusy" @click="draftMapping">
            <el-icon style="margin-right: 4px"><MagicStick /></el-icon>AI 识别列映射
          </el-button>
          <el-button type="primary" :loading="uploading" @click="doPreview">
            开始校验
          </el-button>
        </div>
        <div v-if="ai.isOn('importMap')" class="plm-dim" style="margin-top: 8px; font-size: 12px">
          客户表头和标准模板不一致？让 AI 起草“列 → 字段”映射；需在审阅队列确认后才会生成校验任务，不会直接入库。
        </div>

        <div v-if="mapping" class="plm-card" style="margin-top: 14px; border-color: var(--el-color-primary-light-7)">
          <div class="plm-card-head">
            <h3 class="plm-card-title"><el-icon style="margin-right: 4px"><MagicStick /></el-icon>AI 列映射草稿</h3>
            <el-tag v-if="mapping.degraded" type="warning" size="small">已降级</el-tag>
            <el-tag v-else type="primary" size="small">待人工确认</el-tag>
          </div>
          <div class="plm-card-body">
            <el-alert v-if="mapping.degraded" type="warning" :closable="false" show-icon :title="mapping.degradeReason" style="margin-bottom: 8px" />
            <el-alert v-if="mapping.blocked?.length" type="warning" :closable="false" show-icon
                      :title="`已拦截模板外字段：${mapping.blocked.join('、')}`" style="margin-bottom: 8px" />
            <el-table v-loading="mappingBusy" :data="mapping.columns" size="small" border max-height="280">
              <el-table-column prop="col" label="Excel 列" width="78" />
              <el-table-column prop="header" label="客户表头" min-width="140" />
              <el-table-column prop="fieldLabel" label="映射到" min-width="130">
                <template #default="{ row }"><span>{{ row.fieldLabel || '不导入' }}</span><span class="plm-dim plm-mono"> {{ row.field || '' }}</span></template>
              </el-table-column>
              <el-table-column label="来源" width="90"><template #default="{ row }"><el-tag size="small" :type="row.source === 'AI' ? 'primary' : 'info'">{{ row.source === 'AI' ? 'AI' : '代码候选' }}</el-tag></template></el-table-column>
            </el-table>
            <AiDraftPreview v-if="mapping.draftId" :draft="{ preview: { lines: [`已起草映射草稿 #${mapping.draftId}。确认后只生成校验任务，仍需人工提交入库。`] } }" show-link />
          </div>
        </div>
      </div>
    </div>

    <!-- ② 校验报告 -->
    <div v-if="preview" class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-head">
        <h3 class="plm-card-title">
          ② 校验报告
          <el-tag size="small" :type="stateTag.type" effect="light" style="margin-left: 8px">
            {{ stateTag.label }}
          </el-tag>
        </h3>
        <div class="plm-toolbar">
          <span class="plm-dim">任务号 <span class="plm-mono">{{ preview.jobNo }}</span></span>
          <el-button
            size="small"
            type="success"
            :disabled="!canCommit"
            :loading="committing"
            @click="doCommit"
          >
            提交入库
          </el-button>
        </div>
      </div>

      <div class="plm-card-body">
        <div class="plm-toolbar" style="margin-bottom: 14px">
          <el-tag effect="plain">共 {{ preview.totalRows }} 行</el-tag>
          <el-tag type="success" effect="plain">可入库 {{ preview.okRows }} 行</el-tag>
          <el-tag v-if="preview.errorRows" type="danger" effect="plain">
            报错 {{ preview.errorRows }} 行
          </el-tag>
          <el-tag v-if="preview.persisted" type="success" effect="light">已入库</el-tag>
          <span v-else class="plm-dim">尚未写入数据库</span>
        </div>

        <el-alert
          v-if="preview.state !== 'READY'"
          type="error"
          :closable="false"
          show-icon
          style="margin-bottom: 14px"
        >
          <template #title>
            校验未通过。<b>库里没有任何残留</b>：校验阶段只写了任务与错误清单（sys_import_job /
            sys_import_error），业务表一行未动。修好 Excel 后重新上传即可。
          </template>
        </el-alert>

        <el-alert
          v-if="preview.notes?.length"
          type="info"
          :closable="false"
          show-icon
          style="margin-bottom: 14px"
        >
          <template #title>
            <div v-for="(n, i) in preview.notes" :key="i">{{ n }}</div>
          </template>
        </el-alert>

        <!-- 错误清单：按行分组 -->
        <template v-if="errorsByRow.length">
          <div style="font-weight: 600; margin-bottom: 8px; font-size: 13px">
            错误清单（按 Excel 行号分组，共 {{ preview.errors.length }} 条）
          </div>
          <div style="border: 1px solid var(--plm-border); border-radius: var(--plm-radius); max-height: 420px; overflow-y: auto">
            <div v-for="g in errorsByRow" :key="g.rowNo" class="plm-err-row">
              <div class="plm-err-rownum">第 {{ g.rowNo }} 行</div>
              <div>
                <div v-for="(e, i) in g.items" :key="i" class="plm-err-item">
                  <span class="plm-err-col">{{ e.fieldName || e.colKey || '—' }}</span>
                  <span class="plm-err-msg">{{ e.message }}</span>
                  <span v-if="e.rawValue" class="plm-err-raw">原值「{{ e.rawValue }}」</span>
                  <span class="plm-err-raw plm-mono">{{ e.ruleCode }}</span>
                </div>
              </div>
            </div>
          </div>
          <div class="plm-dim" style="margin-top: 8px; line-height: 1.7">
            规则码（如 <span class="plm-mono">R-01</span>）是模板里那条规则的编号，
            顾问对表排查时按它定位。同一条规则被同义拼写写成两个名字时引擎都要认 ——
            丢掉一个条件会让规则退化成"全局约束"，报错条数看着还挺合理，最难查。
          </div>
        </template>

        <!-- 结构预览 -->
        <template v-if="previewTree.length">
          <div style="font-weight: 600; margin: 18px 0 8px; font-size: 13px">
            结构预览（{{ previewTree.length }} 行）
          </div>
          <el-table v-loading="uploading || committing" :data="previewTree" size="small" border max-height="360" style="width: 100%">
            <el-table-column label="行" width="64">
              <template #default="{ row }">
                <span class="plm-mono">{{ row.rowNo }}</span>
              </template>
            </el-table-column>
            <el-table-column label="层级" width="72">
              <template #default="{ row }">
                <span :style="{ paddingLeft: (row.depth || 0) * 12 + 'px' }" class="plm-dim">
                  L{{ row.depth }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="父件" min-width="180">
              <template #default="{ row }">
                <span class="plm-mono">{{ row.parentPartNumber || '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="本行物料" min-width="220">
              <template #default="{ row }">
                <span class="plm-mono">{{ row.partNumber || '（待发号）' }}</span>
                <span style="margin-left: 8px">{{ row.partName }}</span>
                <el-tag v-if="row.createdAsParent" size="small" effect="plain" style="margin-left: 6px">
                  同时作父件
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="partCategory" label="类别" width="94" />
            <el-table-column label="用量" width="86" align="right">
              <template #default="{ row }">
                {{ row.quantity }} <span class="plm-dim">{{ row.unit }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="lineNumber" label="行号" width="72" />
            <el-table-column label="状态" width="80">
              <template #default="{ row }">
                <el-tag v-if="row.hasError" size="small" type="danger" effect="light">有错</el-tag>
                <el-tag v-else size="small" type="success" effect="plain">OK</el-tag>
              </template>
            </el-table-column>
          </el-table>
        </template>
      </div>
    </div>

    <!-- ③ 提交结果 -->
    <div v-if="result" class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-head">
        <h3 class="plm-card-title">③ 提交结果</h3>
        <el-button
          v-if="result.structureId"
          size="small"
          type="primary"
          @click="gotoStructure"
        >
          打开生成的 BOM
        </el-button>
      </div>
      <div class="plm-card-body">
        <el-descriptions :column="3" border size="small">
          <el-descriptions-item label="任务号">
            <span class="plm-mono">{{ result.jobNo }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="状态">{{ result.state }}</el-descriptions-item>
          <el-descriptions-item label="总行数">{{ result.totalRows }}</el-descriptions-item>
          <el-descriptions-item label="新建物料">{{ result.createdParts }}</el-descriptions-item>
          <el-descriptions-item label="新建 BOM 行">{{ result.createdLines }}</el-descriptions-item>
          <el-descriptions-item label="自动发号">{{ result.generatedCount ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="更新已有">{{ result.updatedCount ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="BOM 结构 id">
            <span class="plm-mono">{{ result.structureId ?? '—' }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="父件大版本 id">
            <span class="plm-mono">{{ result.rootPartRevisionId ?? '—' }}</span>
          </el-descriptions-item>
        </el-descriptions>
        <div class="plm-dim" style="margin-top: 10px; line-height: 1.7">
          建出的 BOM 是<b>草稿</b>状态，行可以继续调。要成为可反查、可快照的基线，
          需要在编辑器里点「发布」—— 发布时才会重建闭包。
        </div>
      </div>
    </div>

    <!-- 事后查任务 -->
    <div class="plm-card">
      <div class="plm-card-head">
        <h3 class="plm-card-title">查历史任务</h3>
      </div>
      <div class="plm-card-body">
        <div class="plm-toolbar">
          <el-input
            v-model="jobNoInput"
            placeholder="输入任务号，如 IMP-20261013-0001"
            style="width: 300px"
            @keyup.enter="loadJob"
          />
          <el-button @click="loadJob">查询</el-button>
          <span class="plm-dim">
            刷新页面后校验报告不会丢 —— 它落在 sys_import_job / sys_import_error 里
          </span>
        </div>
      </div>
    </div>
  </div>
</template>
