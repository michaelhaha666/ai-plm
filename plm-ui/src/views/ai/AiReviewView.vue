<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import AiDraftPreview from './AiDraftPreview.vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtTime } from '@/utils/labels'

/**
 * 审阅队列（docs/21 AI-D10：人的工作界面以审阅队列为主，表单退为兜底）。
 *
 * <p>这里只显示"你有资格处理"的草稿（服务端已裁剪）。每张卡片 = 一份 AI 起草的写操作：
 * 确认前业务数据零变化；确认 = 以你的名义执行（审计记 actor=AI + 确认人=你）；
 * 拒绝必须写理由（它是改进提示词与评测集的原料）。
 *
 * <p>人可以在卡片上改值再确认 —— 改过的会被记为"人工修改"（人工修改率是升降自治级别的证据）。
 */
const TABS = [
  { key: 'PENDING', label: '待确认' },
  { key: 'REVIEW', label: '待复核（L3 抽检）' },
  { key: 'EXECUTED', label: 'AI 已执行（L3）' },
  { key: 'UNDONE', label: '已撤销' },
  { key: 'CONFIRMED', label: '已确认' },
  { key: 'REJECTED', label: '已拒绝' },
  { key: 'STALE', label: '已过期（数据变了）' },
  { key: 'EXPIRED', label: '超时' }
]
const OP_LABEL = {
  PART_ATTR_FILL: '物料属性填充', ECR_DRAFT: '起草变更申请', BOM_IMPORT_MAPPING: 'BOM 导入列映射',
  CLASSIFICATION_TREE_DRAFT: '分类树起草', IMPORT_TEMPLATE_DRAFT: '导入模板起草', PERM_CHANGE: '角色授权（签字位）'
}
const REVIEW_LABEL = { PENDING: '待复核', PASS: '复核通过', FAIL: '复核不通过（已撤销）' }

const tab = ref('PENDING')
const loading = ref(false)
const rows = ref([])
/** draftId -> { code: 新值 }（人改过的值） */
const edits = reactive({})
const busy = ref('')

async function load() {
  loading.value = true
  try {
    rows.value = (await aiApi.drafts(tab.value)) || []
    rows.value.forEach((d) => {
      if (!edits[d.id]) {
        edits[d.id] = Object.fromEntries((changesOf(d) || []).map((c) => [c.ibaCode, c.newValue]))
      }
    })
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function changesOf(d) {
  return d?.preview?.changes || null
}

function modified(d) {
  const ch = changesOf(d)
  return !!ch && ch.some((c) => String(edits[d.id]?.[c.ibaCode] ?? '') !== String(c.newValue ?? ''))
}

/** 只有 PART_ATTR_FILL 支持卡片上改值；改过就把整份参数（含人改的值）交给后端 */
function payloadFor(d) {
  if (d.opCode !== 'PART_ATTR_FILL' || !modified(d)) return null
  return { partNumber: d.targetName, values: { ...(d.payload?.values || {}), ...edits[d.id] } }
}

async function confirm(d) {
  busy.value = d.id
  try {
    const r = await aiApi.confirmDraft(d.id, payloadFor(d))
    if (r.status === 'CONFIRMED') {
      ElMessage.success(modified(d) ? '已按你修改后的值执行' : '已执行')
    } else {
      // STALE / FAILED：服务端已说明原因
      ElMessage.warning(`未执行：${r.reason || r.status}`)
    }
    await load()
  } catch (e) {
    // 业务拒绝（如"只能由检出人修改"）：草稿保持待确认，换有资格的人仍可处理
    toastError(e)
  } finally {
    busy.value = ''
  }
}

async function reject(d) {
  let reason
  try {
    const r = await ElMessageBox.prompt('拒绝理由（必填，会用于改进 AI）', '拒绝这份草稿', {
      inputPattern: /\S/,
      inputErrorMessage: '请填写理由'
    })
    reason = r.value
  } catch {
    return
  }
  busy.value = d.id
  try {
    await aiApi.rejectDraft(d.id, reason)
    ElMessage.success('已拒绝，数据未改变')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = ''
  }
}

/**
 * L3 撤销：必填理由。★ 执行之后又被人改过的，后端会拒绝撤销（不把人的改动一起抹掉），
 * 那时只能人工核对后手工改回 —— 报错信息里有执行后与现在的两份快照。
 */
async function undo(d) {
  let reason
  try {
    reason = (await ElMessageBox.prompt('撤销理由（必填；撤销率是自动降级的依据）', '撤销 AI 的这次执行', {
      inputPattern: /\S/,
      inputErrorMessage: '请填写理由'
    })).value
  } catch {
    return
  }
  busy.value = d.id
  try {
    await aiApi.undoDraft(d.id, reason)
    ElMessage.success('已撤销，恢复到 AI 执行前的值')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = ''
  }
}

async function review(d, pass) {
  let comment = ''
  if (!pass) {
    try {
      comment = (await ElMessageBox.prompt('AI 哪里做错了？（必填；不通过会自动撤销这次执行）', '复核不通过', {
        inputPattern: /\S/,
        inputErrorMessage: '请写明错误'
      })).value
    } catch {
      return
    }
  }
  busy.value = d.id
  try {
    await aiApi.reviewDraft(d.id, pass, comment)
    ElMessage.success(pass ? '已记为复核通过' : '已判不通过并撤销')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = ''
  }
}

const pendingCount = computed(() => (tab.value === 'PENDING' ? rows.value.length : null))

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">审阅队列</h2>
        <PlmPageDesc>
          AI 起草、等你确认的写操作。确认前数据<strong>零变化</strong>；确认即以你的名义执行并留痕。
          只显示你有权处理的草稿。
        </PlmPageDesc>
      </div>
    </div>

    <div class="plm-toolbar">
      <el-radio-group v-model="tab" size="small" @change="load">
        <el-radio-button v-for="t in TABS" :key="t.key" :value="t.key">{{ t.label }}</el-radio-button>
      </el-radio-group>
      <span v-if="pendingCount !== null && !loading" class="plm-dim">共 {{ pendingCount }} 份待确认</span>
      <div style="flex: 1"></div>
      <el-button size="small" @click="load">刷新</el-button>
    </div>

    <div v-loading="loading">
      <div v-if="!rows.length && !loading" class="plm-empty">
        {{ tab === 'PENDING' ? '没有等你确认的草稿' : '暂无记录' }}
      </div>

      <div v-for="d in rows" :key="d.id" class="plm-card" style="margin-bottom: 12px" data-test="draft-card">
        <div class="plm-card-head">
          <span class="plm-card-title">{{ d.summary }}</span>
          <span class="plm-dim" style="font-size: 12px">
            {{ OP_LABEL[d.opCode] || d.opCode }} · L{{ d.autonomyLevel }} · {{ d.modelRef || '—' }} · 起草于 {{ fmtTime(d.createdAt) }}
          </span>
        </div>
        <div class="plm-card-body">
          <el-table v-if="changesOf(d)" :data="changesOf(d)" size="small" border>
            <el-table-column label="属性" width="180">
              <template #default="{ row }">{{ row.name }} <span class="plm-mono plm-dim">{{ row.ibaCode }}</span></template>
            </el-table-column>
            <el-table-column label="现值" min-width="120">
              <template #default="{ row }"><span class="plm-dim">{{ row.oldValue || '（空）' }}</span></template>
            </el-table-column>
            <el-table-column label="AI 提议的新值" min-width="200">
              <template #default="{ row }">
                <el-input v-if="d.status === 'PENDING'" v-model="edits[d.id][row.ibaCode]" size="small" />
                <span v-else>{{ row.newValue }}</span>
              </template>
            </el-table-column>
            <el-table-column label="原文出处" width="120">
              <template #default="{ row }">
                <el-tag v-if="row.inSource === true" type="success" size="small">原文可查</el-tag>
                <el-tooltip v-else-if="row.inSource === false" content="原文里找不到这个值（可能是规范化写法，也可能是猜的），请重点核对">
                  <el-tag type="warning" size="small">原文未见</el-tag>
                </el-tooltip>
                <span v-else class="plm-dim">—</span>
              </template>
            </el-table-column>
          </el-table>
          <div v-else-if="d.opCode === 'ECR_DRAFT' && d.preview" class="ecr">
            <div><b>{{ d.preview.name }}</b>
              <el-tag size="small" class="gap">{{ d.preview.category || '类别未填' }}</el-tag>
              <el-tag size="small" class="gap">{{ d.preview.priority || '优先级未填' }}</el-tag>
              <span class="plm-dim">字段完整率 {{ d.preview.completeness }}</span>
            </div>
            <div class="plm-dim" style="margin: 6px 0; white-space: pre-wrap">{{ d.preview.description || '（无说明）' }}</div>
            <el-table v-if="(d.preview.affected || []).length" :data="d.preview.affected" size="small" border>
              <el-table-column prop="partNumber" label="物料" width="160" />
              <el-table-column prop="partName" label="名称" min-width="140" />
              <el-table-column prop="impactType" label="处置" width="100" />
              <el-table-column prop="reason" label="为什么受影响" min-width="200" show-overflow-tooltip />
              <el-table-column label="原文出处" width="100">
                <template #default="{ row }">
                  <el-tag v-if="row.inSource === true" type="success" size="small">原文可查</el-tag>
                  <el-tag v-else-if="row.inSource === false" type="warning" size="small">原文未见</el-tag>
                  <span v-else class="plm-dim">—</span>
                </template>
              </el-table-column>
            </el-table>
            <div v-if="d.result && d.result.changeNo" style="margin-top: 6px">已建单：<b>{{ d.result.changeNo }}</b>（变更单列表里带 AI 标记）</div>
          </div>
          <!-- V1_39 起的新草稿类型统一用 preview.lines / preview.table 描述，不再每类写一套渲染 -->
          <AiDraftPreview v-else-if="d.preview && (d.preview.lines || d.preview.table)" :draft="d" />
          <pre v-else class="plm-mono plm-dim" style="white-space: pre-wrap">{{ JSON.stringify(d.payload, null, 2) }}</pre>
          <div v-if="d.result && (d.result.assigned != null || d.result.tplCode || d.result.roleCount != null)" style="margin-top: 6px">
            执行结果：<span v-if="d.result.assigned != null">建 {{ d.result.roots }} 个大类 / {{ d.result.leaves }} 个小类，归类 {{ d.result.assigned }} 件</span>
            <span v-if="d.result.tplCode">已建模板 <b>{{ d.result.tplCode }}</b></span>
            <span v-if="d.result.roleCount != null">已设置 {{ d.result.roleCount }} 个角色</span>
          </div>
          <div v-if="d.result?.jobNo" style="margin-top: 6px">
            执行结果：已生成导入校验任务 <b class="plm-mono">{{ d.result.jobNo }}</b>（{{ d.result.state }}）；请回 BOM 导入页查询报告，校验全绿后再决定是否提交。
          </div>

          <div v-if="d.reason" class="plm-dim" style="margin-top: 8px">说明：{{ d.reason }}</div>
          <div v-if="d.status === 'EXECUTED' || d.status === 'UNDONE'" class="l3">
            <el-tag size="small" type="warning">AI 直接执行（L{{ d.autonomyLevel }}，无人确认）</el-tag>
            <el-tag v-if="d.reviewState" size="small" :type="d.reviewState === 'PASS' ? 'success' : d.reviewState === 'FAIL' ? 'danger' : 'info'">
              {{ REVIEW_LABEL[d.reviewState] }}
            </el-tag>
            <span v-if="d.status === 'UNDONE'" class="plm-dim">已于 {{ fmtTime(d.undoneAt) }} 撤销</span>
            <span class="plm-dim">执行于 {{ fmtTime(d.decidedAt) }}</span>
          </div>
          <div v-if="d.status === 'EXECUTED'" style="margin-top: 10px; display: flex; gap: 8px">
            <template v-if="d.reviewState === 'PENDING'">
              <el-button size="small" type="success" :loading="busy === d.id" @click="review(d, true)">复核通过</el-button>
              <el-button size="small" type="danger" plain :disabled="busy === d.id" @click="review(d, false)">复核不通过（撤销）</el-button>
            </template>
            <el-button v-else size="small" :loading="busy === d.id" @click="undo(d)">撤销</el-button>
          </div>
          <div v-if="d.status === 'CONFIRMED'" class="plm-dim" style="margin-top: 8px">
            {{ d.modified ? '确认前人工改过参数' : '按 AI 起草原样执行' }} · {{ fmtTime(d.decidedAt) }}
          </div>

          <div v-if="d.status === 'PENDING'" style="margin-top: 12px; display: flex; gap: 8px; align-items: center">
            <el-button type="primary" size="small" :loading="busy === d.id" @click="confirm(d)">
              {{ modified(d) ? '按修改后的值确认' : '确认执行' }}
            </el-button>
            <el-button size="small" :disabled="busy === d.id" @click="reject(d)">拒绝</el-button>
            <span v-if="modified(d)" class="plm-dim">已修改，将记为人工修改</span>
            <span class="plm-dim" style="margin-left: auto">{{ fmtTime(d.expiresAt) }} 前有效</span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.gap { margin-left: 6px; }
.l3 { margin-top: 10px; display: flex; gap: 8px; align-items: center; }
</style>
