<script setup>
/**
 * 影响分析（registry change-impact）：一张变更单"改这些会牵动谁"的评审页。
 *
 * ★★ 已评估与未评估候选是两张表，绝不合并（ImpactAnalysisVO 的说明：两者在台账上的法律含义相反）。
 * 候选的评审动作只有两个：纳入（升版）或明确排除（确认不影响，NO_CHANGE）—— 排除也要落成一条影响项，
 * 否则"看过、判定不影响"和"没看过"在台账上分不出来。
 *
 * 反查路径、风险标记由后端代码算（GET /changes/{id}/impact），不依赖 AI 开关；
 * AI 逐项解释在变更单详情里（可选），这一页只放确定性结果。
 * ★ id 字符串原样传（雪花 ID，坑 11）；?id= 深链必须 watch（坑 12）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { changeApi, changeExtraApi, partApi } from '@/api'
import { toastError } from '@/api/request'
import { CHANGE_STATE } from '@/utils/labels'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'
import ImpactGraph from './ImpactGraph.vue'

const route = useRoute()
const router = useRouter()

const changeId = ref('')
const changeOptions = ref([])
const changeLoading = ref(false)
const seedIds = ref([])
const seedOptions = ref([])
const seedLoading = ref(false)

const data = ref(null)
const loading = ref(false)
const exporting = ref(false)
const graph = ref(null)
const riskFilter = ref('')
const selected = ref([])
const applying = ref(false)

const RISK = {
  NOT_EVALUATED: { label: '未评估', tone: 'warning' },
  UNRELEASED: { label: '未发布', tone: 'info' },
  RELEASED_PARENT: { label: '上级已发布', tone: 'danger' },
  RELEASED_DOC: { label: '文档已发布', tone: 'danger' },
  INDIRECT: { label: '隔代', tone: 'info' },
  LOCKED: { label: '已锁定', tone: 'neutral' },
  OBSOLETE: { label: '处置为失效', tone: 'danger' }
}
const TONE_TAG = { success: 'success', warning: 'warning', danger: 'danger', info: 'primary', neutral: 'info' }
const STRATEGY = { REVISE: '升版', REDLINE: '红线标注', OBSOLETE: '失效', RENUMBER: '变号', NO_CHANGE: '确认不影响' }
const TYPE = { PART_REVISION: '物料', DOC_REVISION: '文档' }

const evaluated = computed(() => filterRows('EVALUATED'))
const candidates = computed(() => filterRows('CANDIDATE'))
function filterRows(group) {
  return (data.value?.rows || []).filter((r) => r.group === group && (!riskFilter.value || r.risks.some((k) => k.kind === riskFilter.value)))
}
const riskChips = computed(() => Object.entries(data.value?.riskCounts || {}).map(([k, n]) => ({ k, n, ...(RISK[k] || { label: k, tone: 'neutral' }) })))

async function searchChanges(kw) {
  changeLoading.value = true
  try {
    const r = await changeApi.page({ current: 1, size: 20, keyword: kw || undefined })
    changeOptions.value = (r?.records || []).map((c) => ({ id: c.id, label: `${c.changeNo} ${c.name || ''}`, type: c.changeType }))
  } catch {
    changeOptions.value = []
  } finally {
    changeLoading.value = false
  }
}
/** Keeps the selected options in the list; otherwise the select would show their ids. */
async function searchSeeds(kw) {
  seedLoading.value = true
  try {
    const r = await partApi.page({ current: 1, size: 20, keyword: kw || undefined })
    const keep = seedOptions.value.filter((o) => seedIds.value.includes(o.id))
    const fresh = (r?.records || []).map((p) => ({ id: p.id, label: `${p.partNumber} ${p.name || ''}` }))
    seedOptions.value = [...keep, ...fresh.filter((f) => !keep.some((k) => k.id === f.id))]
  } catch {
    /* 保留已选 */
  } finally {
    seedLoading.value = false
  }
}

async function load() {
  if (!changeId.value) {
    data.value = null
    return
  }
  loading.value = true
  selected.value = []
  try {
    graph.value = null
    data.value = await changeApi.impact(changeId.value, seedIds.value)
    // Only a drawing of the same result, so the page also works without it
    changeExtraApi.graph(changeId.value, seedIds.value).then((g) => (graph.value = g)).catch(toastError)
    if (!changeOptions.value.some((o) => o.id === changeId.value)) {
      changeOptions.value = [{ id: changeId.value, label: `${data.value.changeNo} ${data.value.changeName || ''}` }, ...changeOptions.value]
    }
  } catch (e) {
    data.value = null
    toastError(e)
  } finally {
    loading.value = false
  }
}
function openNode(n) {
  router.push(n.type === 'PART' ? `/parts/${n.targetId}` : `/doc/${n.targetId}`)
}
function pickChange(id) {
  seedIds.value = []
  router.replace({ query: { ...route.query, id: id || undefined } })
}
watch(() => route.query.id, (v) => {
  changeId.value = v ? String(v) : ''
  load()
})

/** Errors arrive as JSON inside a blob, so the type is checked before saving the file. */
async function exportXlsx() {
  exporting.value = true
  try {
    const blob = await changeApi.impactExport(changeId.value, seedIds.value)
    if (blob instanceof Blob && (blob.type || '').includes('json')) {
      const body = JSON.parse(await blob.text())
      ElMessage.error(body.message || `导出失败（${body.code}）`)
      return
    }
    const url = URL.createObjectURL(blob instanceof Blob ? blob : new Blob([blob]))
    const a = document.createElement('a')
    a.href = url
    a.download = `影响分析-${data.value.changeNo}.xlsx`
    document.body.appendChild(a)
    a.click()
    document.body.removeChild(a)
    URL.revokeObjectURL(url)
  } catch (e) {
    toastError(e)
  } finally {
    exporting.value = false
  }
}

/** 评审候选：纳入（升版）或明确排除（确认不影响）。两者都落成影响项 —— 排除也要留痕 */
async function evaluate(impactType) {
  const rows = selected.value
  if (!rows.length) return
  const exclude = impactType === 'NO_CHANGE'
  let reason = ''
  if (exclude) {
    try {
      const { value } = await ElMessageBox.prompt(`把选中的 ${rows.length} 项标为「确认不影响」：写明判断依据（会写进每一项的原因里）`,
        '明确排除', { inputType: 'textarea', inputValidator: (v) => (v && v.trim() ? true : '排除必须写依据') })
      reason = value.trim()
    } catch {
      return
    }
  }
  applying.value = true
  try {
    const items = rows.map((r) => ({
      targetType: r.targetType,
      targetId: r.targetId,
      impactType,
      impactReason: exclude ? `${r.path}；确认不影响：${reason}` : r.path,
      source: 'AUTO'
    }))
    await changeApi.addAffected(changeId.value, items)
    ElMessage.success(`已${exclude ? '排除' : '纳入'} ${items.length} 项`)
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    applying.value = false
  }
}

function openTarget(r) {
  if (r.targetType === 'PART_REVISION' && r.targetCode) router.push({ path: '/parts', query: { keyword: r.targetCode } })
  else if (r.targetType === 'DOC_REVISION' && r.targetCode) router.push({ path: '/doc', query: { keyword: r.targetCode } })
}

onMounted(() => {
  searchChanges('')
  searchSeeds('')
  if (route.query.id) {
    changeId.value = String(route.query.id)
    load()
  }
})
</script>

<template>
  <div class="plm-page">
    <PageHeader title="影响分析" subtitle="一张变更单会牵动哪些物料和文档：已评估与未评估候选分开列，逐项给出反查路径与风险，可导出评审。">
      <template #help>
        反查按 BOM 闭包（跟随最新引用的上级，含隔代）与文档引用计算，结果是确定性的，不依赖 AI。
        「未评估候选」是算出来但还没人判断过的对象 —— 评审时每一项要么纳入（升版），要么明确排除（确认不影响，要写依据），
        两种都会落成一条影响项；不能留空。AI 的逐项说明在变更单详情里。
      </template>
      <template #actions>
        <el-button v-if="data" @click="router.push({ path: '/change', query: { id: changeId } })">打开变更单</el-button>
        <el-button type="primary" :disabled="!data" :loading="exporting" @click="exportXlsx">
          <el-icon style="margin-right: 4px"><Download /></el-icon>导出 Excel
        </el-button>
      </template>
    </PageHeader>

    <div class="im-pick">
      <el-select :model-value="changeId" filterable remote clearable :remote-method="searchChanges" :loading="changeLoading"
                 placeholder="选择变更单（输入编号或名称）" style="width: 320px" @update:model-value="pickChange">
        <el-option v-for="o in changeOptions" :key="o.id" :value="o.id" :label="o.label" />
      </el-select>
      <el-select v-model="seedIds" multiple filterable remote clearable collapse-tags collapse-tags-tooltip
                 :remote-method="searchSeeds" :loading="seedLoading" :disabled="!changeId"
                 placeholder="反查种子：默认取本单的物料类影响项" style="width: 340px" @change="load">
        <el-option v-for="o in seedOptions" :key="o.id" :value="o.id" :label="o.label" />
      </el-select>
    </div>

    <EmptyState v-if="!changeId" title="先选一张变更单" hint="也可以从变更单详情里点「影响分析」进来。" />

    <template v-else-if="data">
      <div v-loading="loading" class="im-summary">
        <div class="im-head">
          <span class="plm-mono">{{ data.changeNo }}</span>
          <b>{{ data.changeName }}</b>
          <el-tag size="small" effect="plain">{{ CHANGE_STATE[data.stateCode] || data.stateCode }}</el-tag>
          <span class="im-seed">反查种子：{{ data.seedCodes.length ? data.seedCodes.join('、') : '无' }}</span>
        </div>
        <p class="im-text">{{ data.summary }}</p>
        <div class="im-counts">
          <div class="im-count"><b>{{ data.evaluatedCount }}</b><span>已评估</span></div>
          <div class="im-count" :class="{ warn: data.candidateCount > 0 }"><b>{{ data.candidateCount }}</b><span>未评估候选</span></div>
          <div class="im-chips">
            <button type="button" class="im-chip" :class="{ on: !riskFilter }" @click="riskFilter = ''">全部</button>
            <button v-for="c in riskChips" :key="c.k" type="button" class="im-chip" :class="[{ on: riskFilter === c.k }, 'tone-' + c.tone]"
                    @click="riskFilter = riskFilter === c.k ? '' : c.k">{{ c.label }} {{ c.n }}</button>
          </div>
        </div>
      </div>

      <SectionCard v-if="graph?.nodes.length" title="影响路径图" :tag="graph.nodes.length" flush>
        <ImpactGraph :graph="graph" :highlight="riskFilter" @open="openNode" />
      </SectionCard>

      <SectionCard title="未评估候选" :tag="candidates.length" flush>
        <template #extra>
          <span class="im-hint">反查算出、还没人判断过</span>
          <el-button size="small" :disabled="!selected.length" :loading="applying" @click="evaluate('NO_CHANGE')">明确排除…</el-button>
          <el-button size="small" type="primary" :disabled="!selected.length" :loading="applying" @click="evaluate('REVISE')">纳入（升版）</el-button>
        </template>
        <el-table :data="candidates" size="small" style="width: 100%" @selection-change="(v) => (selected = v)">
          <el-table-column type="selection" width="40" />
          <el-table-column label="对象" min-width="220">
            <template #default="{ row }">
              <span class="im-type">{{ TYPE[row.targetType] || row.targetType }}</span>
              <a class="plm-link plm-mono" @click="openTarget(row)">{{ row.targetCode }}</a>
              <span class="im-name">{{ row.targetName }}</span>
              <span v-if="row.targetRevision" class="im-rev">{{ row.targetRevision }}</span>
            </template>
          </el-table-column>
          <el-table-column label="层" width="56" align="center">
            <template #default="{ row }">{{ row.depth === 0 ? '本身' : row.depth }}</template>
          </el-table-column>
          <el-table-column label="反查原因（父件 / 层级 / 行号路径）" min-width="300">
            <template #default="{ row }">
              <span class="im-reason">{{ row.path }}</span>
            </template>
          </el-table-column>
          <el-table-column label="风险" min-width="200">
            <template #default="{ row }">
              <el-tooltip v-for="k in row.risks" :key="k.kind" :content="k.message" placement="top">
                <el-tag size="small" :type="TONE_TAG[(RISK[k.kind] || {}).tone] || 'info'" effect="light" class="im-risk">
                  {{ (RISK[k.kind] || {}).label || k.kind }}
                </el-tag>
              </el-tooltip>
            </template>
          </el-table-column>
          <template #empty>
            <EmptyState compact :title="riskFilter ? '这个筛选下没有候选' : '没有未评估的候选'"
                        :hint="riskFilter ? '' : '反查出来的对象都已评估（纳入或明确排除）。'" />
          </template>
        </el-table>
      </SectionCard>

      <SectionCard title="已评估" :tag="evaluated.length" flush>
        <template #extra><span class="im-hint">已勾进影响项（含明确排除的）</span></template>
        <el-table :data="evaluated" size="small" style="width: 100%">
          <el-table-column label="对象" min-width="220">
            <template #default="{ row }">
              <span class="im-type">{{ TYPE[row.targetType] || row.targetType }}</span>
              <a class="plm-link plm-mono" @click="openTarget(row)">{{ row.targetCode }}</a>
              <span class="im-name">{{ row.targetName }}</span>
              <span v-if="row.targetRevision" class="im-rev">{{ row.targetRevision }}</span>
            </template>
          </el-table-column>
          <el-table-column label="处置" width="100">
            <template #default="{ row }">
              <span :class="{ 'im-excluded': row.impactType === 'NO_CHANGE' }">{{ STRATEGY[row.impactType] || row.impactType }}</span>
            </template>
          </el-table-column>
          <el-table-column label="原因 / 反查路径" min-width="300" show-overflow-tooltip>
            <template #default="{ row }"><span class="im-reason">{{ row.path }}</span></template>
          </el-table-column>
          <el-table-column label="风险" min-width="200">
            <template #default="{ row }">
              <el-tooltip v-for="k in row.risks" :key="k.kind" :content="k.message" placement="top">
                <el-tag size="small" :type="TONE_TAG[(RISK[k.kind] || {}).tone] || 'info'" effect="light" class="im-risk">
                  {{ (RISK[k.kind] || {}).label || k.kind }}
                </el-tag>
              </el-tooltip>
            </template>
          </el-table-column>
          <template #empty><EmptyState compact title="还没有影响项" hint="在上面的候选里纳入，或在变更单里手工添加。" /></template>
        </el-table>
      </SectionCard>
    </template>
  </div>
</template>

<style scoped>
.im-pick { display: flex; flex-wrap: wrap; gap: var(--plm-space-2) var(--plm-space-3); margin-bottom: var(--plm-space-4); }
.im-summary {
  background: var(--plm-bg-card); border: 1px solid var(--plm-border); border-radius: var(--plm-radius);
  padding: var(--plm-space-3) var(--plm-space-4); margin-bottom: var(--plm-space-4);
}
.im-head { display: flex; flex-wrap: wrap; align-items: center; gap: var(--plm-space-2); color: var(--plm-text-1); }
.im-seed { margin-left: auto; font-size: var(--plm-fs-aux); color: var(--plm-text-3); }
.im-text { margin: var(--plm-space-2) 0; color: var(--plm-text-2); font-size: var(--plm-fs-body); line-height: 1.6; }
.im-counts { display: flex; flex-wrap: wrap; align-items: center; gap: var(--plm-space-4); }
.im-count { display: flex; align-items: baseline; gap: 6px; }
.im-count b { font-size: 22px; color: var(--plm-text-1); font-variant-numeric: tabular-nums; }
.im-count span { font-size: var(--plm-fs-aux); color: var(--plm-text-3); }
.im-count.warn b { color: var(--plm-warning); }
.im-chips { display: flex; flex-wrap: wrap; gap: 6px; margin-left: auto; }
.im-chip {
  border: 1px solid var(--plm-border-strong); background: var(--plm-bg-card); border-radius: 12px; height: 24px; padding: 0 10px;
  font: inherit; font-size: var(--plm-fs-aux); color: var(--plm-text-2); cursor: pointer;
}
.im-chip.on { border-color: var(--plm-primary); color: var(--plm-primary); background: var(--plm-primary-soft); }
.im-chip.tone-danger:not(.on) { color: var(--plm-danger); }
.im-chip.tone-warning:not(.on) { color: var(--plm-warning); }
.im-chip:focus-visible { outline: 2px solid var(--plm-primary); outline-offset: 1px; }
.im-hint { font-size: var(--plm-fs-aux); color: var(--plm-text-3); margin-right: var(--plm-space-2); }
.im-type { display: inline-block; font-size: 11px; color: var(--plm-text-3); border: 1px solid var(--plm-border); border-radius: 3px; padding: 0 4px; margin-right: 6px; }
.im-name { margin-left: 6px; color: var(--plm-text-2); }
.im-rev { margin-left: 6px; font-size: 11px; color: var(--plm-text-3); }
.im-reason { color: var(--plm-text-2); }
.im-risk { margin: 1px 4px 1px 0; }
.im-excluded { color: var(--plm-text-3); }
</style>
