<script setup>
/**
 * 企业报表：物料 / 文档 / BOM / 变更 / 项目五个固定口径，可导出 Excel。
 * 每张表顶上必须显示口径（scopeNote）—— 同名数字口径不同是报表最常见的争吵来源。
 */
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { reportApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'
import ReportFilter from './ReportFilter.vue'

const KINDS = [
  { key: 'PART', label: '物料报表' },
  { key: 'DOC', label: '文档报表' },
  { key: 'BOM', label: 'BOM 报表' },
  { key: 'CHANGE', label: '变更报表' },
  { key: 'PROJECT', label: '项目报表' }
]

const route = useRoute()
const router = useRouter()
const filter = ref(null)
const data = ref(null)
const loading = ref(false)
const exporting = ref(false)

const kind = computed({
  get: () => (KINDS.some((k) => k.key === route.query.kind) ? route.query.kind : 'PART'),
  // 切 tab 时丢掉 view：它只属于变更报表
  set: (v) => {
    const q = { ...route.query, kind: v }
    delete q.view
    router.replace({ query: q })
  }
})

/** 变更报表的视图（看板下钻带过来）：BACKLOG / ECO_CLOSED；默认按期间内创建 */
const VIEWS = { BACKLOG: '仅当前积压（与期间无关）', ECO_CLOSED: '仅期间内关闭的 ECO' }
const view = computed(() => (kind.value === 'CHANGE' && VIEWS[route.query.view] ? route.query.view : ''))
function clearView() {
  const q = { ...route.query }
  delete q.view
  router.replace({ query: q })
}
const reqParams = () => ({ ...filter.value.params, ...(view.value ? { view: view.value } : {}) })

async function load() {
  if (!filter.value) return
  loading.value = true
  try {
    data.value = await reportApi.report(kind.value, reqParams())
  } catch (e) {
    data.value = null
    toastError(e)
  } finally {
    loading.value = false
  }
}
watch(() => [route.query.kind, route.query.from, route.query.to, route.query.orgId, route.query.view, filter.value], load)

function fmt(v, type) {
  if (v === null || v === undefined || v === '') return type === 'text' || type === 'date' ? '' : '—'
  if (type === 'percent') return v + '%'
  return v
}
function align(type) {
  return type === 'number' || type === 'percent' ? 'right' : 'left'
}

async function exportXlsx() {
  exporting.value = true
  try {
    const blob = await reportApi.exportXlsx(kind.value, reqParams())
    // 出错时后端回 JSON：认出来报错，别把一句报错存成 .xlsx
    if (blob instanceof Blob && (blob.type || '').includes('json')) {
      const body = JSON.parse(await blob.text())
      ElMessage.error(body.message || `导出失败（${body.code}）`)
      return
    }
    const url = URL.createObjectURL(blob instanceof Blob ? blob : new Blob([blob]))
    const a = document.createElement('a')
    a.href = url
    const p = filter.value.params
    a.download = `${KINDS.find((k) => k.key === kind.value).label}-${p.from}至${p.to}.xlsx`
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

function openRow(row) {
  if (kind.value === 'CHANGE' && row.id) {
    router.push({ path: '/change', query: { id: row.id } })
  }
}
</script>

<template>
  <div class="plm-page">
    <PageHeader title="企业报表" subtitle="物料、文档、BOM、变更、项目五个固定口径，按期间与组织统计，可导出 Excel。">
      <template #help>
        全部从既有数据现算，不另存统计表，所以看到的就是此刻的数。状态类列是快照（与期间无关），
        「本期」类列按期间筛选；期间两端都含当天。
      </template>
      <template #actions>
        <el-button type="primary" :loading="exporting" :disabled="!data" @click="exportXlsx">
          <el-icon style="margin-right: 4px"><Download /></el-icon>导出 Excel
        </el-button>
      </template>
    </PageHeader>

    <el-tabs v-model="kind" class="rp-tabs">
      <el-tab-pane v-for="k in KINDS" :key="k.key" :name="k.key" :label="k.label" />
    </el-tabs>

    <SectionCard flush>
      <template #title>
        <ReportFilter ref="filter" />
      </template>
      <div v-if="view" class="rp-view">
        <el-tag closable type="primary" effect="plain" @close="clearView">{{ VIEWS[view] }}</el-tag>
        <span>来自看板指标卡；关掉后按期间内创建列出</span>
      </div>
      <p v-if="data" class="rp-scope">
        <el-icon><InfoFilled /></el-icon><span>{{ data.scopeNote }}</span>
      </p>
      <p v-if="data?.truncated" class="plm-notice rp-trunc">明细超过 2000 行，只显示最新的 2000 行。请缩小期间或组织范围；导出同样受此限制。</p>
      <el-table v-loading="loading" :data="data?.rows || []" size="small" style="width: 100%"
                :show-summary="!!data?.totals" :summary-method="() => (data?.columns || []).map((c) => fmt(data.totals?.[c.key], c.type))"
                :row-class-name="() => (kind === 'CHANGE' ? 'rp-clickable' : '')" @row-click="openRow">
        <el-table-column v-for="c in data?.columns || []" :key="c.key" :label="c.title" :align="align(c.type)"
                         :min-width="c.key === 'name' ? 220 : (c.type === 'text' ? 110 : 96)"
                         :fixed="c.key === 'dim' || c.key === 'changeNo' ? 'left' : false" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="c.key === 'changeNo'" class="plm-mono">{{ row[c.key] }}</span>
            <span v-else-if="c.type === 'percent'" class="rp-pct">
              <span class="rp-bar"><i :style="{ width: Math.min(100, Number(row[c.key]) || 0) + '%' }" /></span>
              {{ fmt(row[c.key], c.type) }}
            </span>
            <span v-else :class="{ 'plm-danger-text': c.key === 'emergency' }">{{ fmt(row[c.key], c.type) }}</span>
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState v-if="!loading" title="这个期间 / 组织下没有数据" hint="换个期间或清掉组织筛选试试。" />
        </template>
      </el-table>
    </SectionCard>
  </div>
</template>

<style scoped>
.rp-tabs { margin-bottom: calc(-1 * var(--plm-space-2)); }
.rp-tabs :deep(.el-tabs__header) { margin-bottom: var(--plm-space-3); }
.rp-scope {
  display: flex; gap: 6px; align-items: flex-start; margin: 0;
  padding: var(--plm-space-2) var(--plm-space-4); font-size: var(--plm-fs-aux); color: var(--plm-text-3);
  border-bottom: 1px solid var(--plm-border); line-height: 1.6;
}
.rp-view { display: flex; align-items: center; gap: var(--plm-space-2); padding: var(--plm-space-2) var(--plm-space-4) 0; font-size: var(--plm-fs-aux); color: var(--plm-text-3); }
.rp-scope .el-icon { margin-top: 3px; flex: none; }
.rp-trunc { margin: var(--plm-space-2) var(--plm-space-4); }
.rp-pct { display: inline-flex; align-items: center; gap: 6px; font-variant-numeric: tabular-nums; }
.rp-bar { width: 48px; height: 6px; border-radius: 3px; background: var(--plm-neutral-bg); overflow: hidden; }
.rp-bar i { display: block; height: 100%; background: var(--plm-primary); }
:deep(.rp-clickable) { cursor: pointer; }
:deep(.el-table__footer) td { font-weight: 600; }
</style>
