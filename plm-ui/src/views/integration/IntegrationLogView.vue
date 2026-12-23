<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { integrationApi, aiApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtTime } from '@/utils/labels'
import StatusTag from '@/components/StatusTag.vue'
import { useAiStatus } from '@/modules/aiStatus'
import AiCitedText from '@/views/ai/AiCitedText.vue'

/**
 * 集成日志与重放（UC-INT-01）。
 *
 * 下发（OUT）的每一行同时是队列项：FAILED 且「下次派发」有值 = 还在重试队列；
 * 「下次派发」为空的 FAILED = 已达最大重试次数，等人工重放。
 * 重放让**同一行**回到队列，不新增日志（幂等键不变）。
 *
 * 「诊断」（AI_INTEGRATION_DIAGNOSE，L0）：失败归类与重放建议由**后端代码**判，AI 只写结论 / 原因 / 建议；
 * 界面以代码的建议为准（标签），AI 的话是解释。重放仍由人点 —— 代码判「不要重放 / 先等」时点重放要再确认一次。
 * 顶部「失败归类」只做统计、不调模型，所以不受 AI 开关影响。
 */
const RESULT_TAG = { SUCCESS: 'success', FAILED: 'danger', PENDING: 'info', SENDING: 'warning', SKIPPED: 'info' }
const RESULT_LABEL = { SUCCESS: '成功', FAILED: '失败', PENDING: '待派发', SENDING: '派发中', SKIPPED: '已跳过' }
const BIZ_LABEL = { PART_MASTER: '物料', BOM: 'BOM', PART_COST: '成本库存回读' }

const q = reactive({ current: 1, size: 20, sysCode: '', direction: '', result: '', keyword: '' })
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const drawer = ref(false)
const detail = ref(null)
/** 就地防重复：派发 / 重放都是有副作用的动作 */
const busy = ref('')

const ai = useAiStatus()
const ADVICE_TAG = {
  REPLAY_NOW: 'success', CHECK_THEN_REPLAY: 'warning', FIX_FIRST: 'warning', WAIT: 'info',
  DO_NOT_REPLAY: 'danger', NOT_REPLAYABLE: 'info', NONE: 'info'
}
const overview = ref(null)
const diag = ref(null)
const diagOpen = ref(false)
const diagLoading = ref(false)
const diagRow = ref(null)

async function loadOverview() {
  try { overview.value = await aiApi.integrationFailureOverview(7) } catch { overview.value = null }
}

async function diagnose(row) {
  diagRow.value = row
  diag.value = null
  diagOpen.value = true
  diagLoading.value = true
  try { diag.value = await aiApi.integrationDiagnose(row.id) } catch (e) { toastError(e); diagOpen.value = false }
  finally { diagLoading.value = false }
}

/** Asks for confirmation when the diagnosis advises against a replay. */
async function replayFromDiag() {
  const adv = diag.value?.facts?.advice
  if (adv === 'DO_NOT_REPLAY' || adv === 'WAIT') {
    try {
      await ElMessageBox.confirm(`系统判断：${diag.value.facts.adviceLabel}。仍要重放吗？`, '确认重放', { type: 'warning' })
    } catch { return }
  }
  await replay(diagRow.value)
  diagOpen.value = false
}

async function load() {
  loading.value = true
  try {
    const page = await integrationApi.logs({ ...q })
    rows.value = page?.records || []
    total.value = page?.total || 0
  } catch (e) { toastError(e) } finally { loading.value = false }
}

async function open(row) {
  try {
    detail.value = await integrationApi.log(row.id)
    drawer.value = true
  } catch (e) { toastError(e) }
}

/** Sends the message again. */
async function replay(row) {
  try {
    await integrationApi.replay(row.id)
    ElMessage.success('已放回队列，稍后刷新查看结果')
    await Promise.all([load(), loadOverview()])
  } catch (e) { toastError(e) }
}

async function dispatchNow() {
  // ★ 派发有副作用（真的会往 ERP 推数据），连点 = 重复下发
  if (busy.value) return
  busy.value = 'dispatch'
  try {
    const r = await integrationApi.dispatch()
    ElMessage.success(`本次派发 ${r?.dispatched ?? 0} 条`)
    await load()
  } catch (e) { toastError(e) } finally { busy.value = '' }
}

function pretty(json) {
  try { return JSON.stringify(JSON.parse(json), null, 2) } catch { return json }
}

onMounted(() => { load(); loadOverview(); ai.load() })
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">集成日志与重放</h2>
        <PlmPageDesc>
          每次下发 / 回读的报文、结果、耗时都留痕。下发失败<b>不阻塞</b>发布，按指数退避自动重试；
          重试用尽后在这里人工重放（同一行回队列，不产生第二条下发）。
        </PlmPageDesc>
      </div>
      <el-button type="primary" :loading="busy === 'dispatch'" @click="dispatchNow">立即派发</el-button>
    </div>

    <div v-if="overview?.groups?.length" class="plm-card" data-test="int-failure-overview">
      <div class="plm-card-head">
        <span>近 {{ overview.days }} 天失败归类</span>
        <span class="plm-field-tag">失败 {{ overview.failed }} 条 · 重试已用尽 {{ overview.exhausted }} 条</span>
        <span class="plm-dim" style="font-size: 12px">按错误原文归类、不调模型；对象与系统的现状请点「诊断」</span>
      </div>
      <div class="plm-card-body plm-card-body--flush">
        <el-table :data="overview.groups" size="small" style="width: 100%">
          <el-table-column label="系统" width="100">
            <template #default="{ row }"><span class="plm-mono">{{ row.sysCode }}</span></template>
          </el-table-column>
          <el-table-column label="归类" min-width="180" prop="categoryLabel" />
          <el-table-column label="条数" width="70" prop="count" />
          <el-table-column label="重试已用尽" width="90" prop="exhausted" />
          <el-table-column label="建议" width="170">
            <template #default="{ row }">
              <el-tag size="small" :type="ADVICE_TAG[row.advice] || undefined" effect="plain">{{ row.adviceLabel }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="最近一条错误" min-width="220" show-overflow-tooltip>
            <template #default="{ row }"><span class="plm-dim">{{ row.sampleError || '' }}</span></template>
          </el-table-column>
          <el-table-column v-if="ai.isOn('integrationDiagnose')" label="" width="90">
            <template #default="{ row }">
              <el-button link size="small" type="primary" @click="diagnose({ id: row.sampleLogId, direction: 'OUT' })">诊断最近一条</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <div class="plm-card">
      <div class="plm-card-head" style="gap: 8px; flex-wrap: wrap">
        <el-input v-model="q.keyword" placeholder="业务键 / 幂等键" clearable style="width: 200px" @change="load" />
        <el-input v-model="q.sysCode" placeholder="系统编码" clearable style="width: 120px" @change="load" />
        <el-select v-model="q.direction" placeholder="方向" clearable style="width: 110px" @change="load">
          <el-option label="下发 OUT" value="OUT" />
          <el-option label="回读 IN" value="IN" />
        </el-select>
        <el-select v-model="q.result" placeholder="结果" clearable style="width: 120px" @change="load">
          <el-option v-for="(v, k) in RESULT_LABEL" :key="k" :label="v" :value="k" />
        </el-select>
        <el-button @click="load">刷新</el-button>
        <span class="plm-field-tag">{{ total }} 条</span>
      </div>
      <div class="plm-card-body plm-card-body--flush">
        <el-table :data="rows" v-loading="loading" size="small" style="width: 100%" @row-dblclick="open">
          <el-table-column label="时间" width="150">
            <template #default="{ row }"><span class="plm-dim">{{ fmtTime(row.createdAt) }}</span></template>
          </el-table-column>
          <el-table-column label="结果" width="128">
            <template #default="{ row }">
              <StatusTag domain="integration" :code="row.result" />
              <div v-if="row.nextRetryAt" class="plm-dim plm-cell-sub" :title="'下次派发 ' + row.nextRetryAt">
                重试 {{ row.retryCount }} · {{ fmtTime(row.nextRetryAt).slice(5) }}
              </div>
              <div v-else-if="row.retryCount" class="plm-dim plm-cell-sub">已重试 {{ row.retryCount }} 次</div>
            </template>
          </el-table-column>
          <el-table-column label="业务" width="120">
            <template #default="{ row }">
              {{ BIZ_LABEL[row.bizType] || row.bizType }}
              <div class="plm-dim plm-cell-sub">{{ row.direction === 'OUT' ? '下发' : '回读' }} · {{ row.exchangeType === 'FILE' ? '文件' : row.exchangeType === 'API' ? '接口' : '—' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="业务键" min-width="170" show-overflow-tooltip>
            <template #default="{ row }"><span class="plm-mono">{{ row.bizKey }}</span></template>
          </el-table-column>
          <el-table-column label="系统" width="90">
            <template #default="{ row }"><span class="plm-mono">{{ row.sysCode }}</span></template>
          </el-table-column>
          <el-table-column label="错误" min-width="180" show-overflow-tooltip>
            <template #default="{ row }"><span class="plm-dim">{{ row.errorMessage || '' }}</span></template>
          </el-table-column>
          <el-table-column label="操作" width="150" fixed="right">
            <template #default="{ row }">
              <el-button link size="small" @click="open(row)">报文</el-button>
              <el-button v-if="ai.isOn('integrationDiagnose') && (row.result === 'FAILED' || row.result === 'SKIPPED')"
                         link size="small" type="warning" data-test="int-diagnose" @click="diagnose(row)">诊断</el-button>
              <el-button v-if="row.direction === 'OUT' && row.result !== 'SENDING'" link size="small"
                         type="primary" @click="replay(row)">重放</el-button>
            </template>
          </el-table-column>
          <template #empty><div class="plm-empty">还没有集成记录 —— 发布物料或 BOM 后这里会出现下发</div></template>
        </el-table>
        <el-pagination v-model:current-page="q.current" :page-size="q.size" :total="total"
                       layout="prev, pager, next" style="padding: 8px 12px" @current-change="load" />
      </div>
    </div>

    <el-dialog v-model="diagOpen" title="集成失败诊断" width="640px" append-to-body>
      <div v-loading="diagLoading" style="min-height: 120px" data-test="int-diagnose-result">
        <template v-if="diag">
          <el-alert v-if="diag.degraded" type="warning" :closable="false" show-icon :title="diag.degradeReason"
                    style="margin-bottom: 8px" />
          <p>
            <el-tag size="small" effect="plain">{{ diag.facts.categoryLabel }}</el-tag>
            <el-tag size="small" :type="ADVICE_TAG[diag.facts.advice] || undefined" style="margin-left: 6px">
              {{ diag.facts.adviceLabel }}
            </el-tag>
            <span class="plm-dim" style="margin-left: 8px; font-size: 12px">归类与建议由系统判定</span>
          </p>
          <p><b>结论：</b><AiCitedText :text="diag.conclusion" :citations="diag.citations" /></p>
          <p><b>原因：</b><AiCitedText :text="diag.reason" :citations="diag.citations" /></p>
          <p><b>建议：</b><AiCitedText :text="diag.suggestion" :citations="diag.citations" /></p>
          <p v-if="diag.adviceOverridden" class="plm-dim" style="color: var(--el-color-warning)">
            AI 的建议与系统判定相反，已换成系统说明。
          </p>
          <div v-if="diag.facts.checks?.length" class="plm-dim" style="font-size: 12px">
            核对事项：
            <ol style="margin: 4px 0 0 18px; padding: 0">
              <li v-for="c in diag.facts.checks" :key="c">{{ c }}</li>
            </ol>
          </div>
          <p class="plm-dim" style="font-size: 12px; margin-top: 8px">
            {{ diag.source === 'AI' ? 'AI 撰写' : '系统说明（未调用模型或模型不可用）' }}
            · 近 24 小时同一系统：失败 {{ diag.facts.failedRecent }}（同类 {{ diag.facts.sameCategoryRecent }}）/ 成功 {{ diag.facts.succeededRecent }}
            <template v-if="diag.facts.recoveredAt"> · 本次失败后已有成功（{{ diag.facts.recoveredAt }}）</template>
          </p>
        </template>
      </div>
      <template #footer>
        <el-button @click="diagOpen = false">关闭</el-button>
        <el-button v-if="diag && diag.facts.direction === 'OUT' && diag.facts.result !== 'SENDING'" type="primary"
                   @click="replayFromDiag">重放</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="drawer" title="集成报文" size="50%" append-to-body>
      <template v-if="detail">
        <p class="plm-dim">幂等键：<span class="plm-mono">{{ detail.idemKey || '—' }}</span></p>
        <p class="plm-dim">交换回执：<span class="plm-mono">{{ detail.exchangeRef || '—' }}</span>
          · 耗时 {{ detail.durationMs ?? '—' }} ms</p>
        <p v-if="detail.errorMessage" style="color: var(--el-color-danger)">{{ detail.errorMessage }}</p>
        <pre class="plm-mono" style="white-space: pre-wrap; font-size: 12px">{{ pretty(detail.payloadJson) }}</pre>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.plm-cell-sub {
  font-size: var(--plm-fs-aux);
  line-height: 1.4;
}
</style>
