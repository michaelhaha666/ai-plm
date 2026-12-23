<script setup>
/**
 * BOM 差异对比（P2 验收 6）。
 *
 * 两种口径都要有，因为它们回答的是**不同人的问题**：
 *   · 按结构比（两棵结构头）—— "制造 BOM 和设计 BOM 差在哪" / "改了之后和发布基线差在哪"
 *   · 按大版本比（同一物料 A 版 vs B 版）—— "这次升版动了什么"
 *
 * ★ 后端给了**两套匹配基准**（matchKey = LINE_NO / PART），界面上必须都显示出来。
 * 只用行号：设计院按图读行号很顺，但采购看到的是"删了第 30 行、加了第 40 行"，
 * 而其实是同一颗件挪了位置，他会以为件变了。
 * 只用编码：采购顺，但同一颗件用两次的装配里会对不上。
 * 所以每一行都标出它是按哪个口径匹配上的，让人自己判断。
 */
import { ref, computed, onMounted, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import PartPicker from './components/PartPicker.vue'
import { bomApi, aiApi } from '@/api'
import AiExplainPanel from '@/views/ai/AiExplainPanel.vue'
import { useAiStatus } from '@/modules/aiStatus'
import { toastError } from '@/api/request'
import { DIFF_KIND, DIFF_MATCH_KEY, bomStateLabel, fmtQty } from '@/utils/labels'

const route = useRoute()
const ai = useAiStatus()

const tab = ref('structure')
const loading = ref(false)
const diff = ref(null)

// --- 按结构比 ---------------------------------------------------------
const structOptions = ref([])
const sel = ref({ from: null, to: null })
const refreshCache = ref(false)

async function searchStructures(keyword, which) {
  try {
    const res = await bomApi.pageStructures({ current: 1, size: 30, keyword: keyword || '' })
    const records = res?.records || []
    structOptions.value = records
    // 下拉是共享的，但选中值要分开存 —— 用同一份 options 最省事
    void which
  } catch (e) {
    toastError(e)
  }
}

function structLabel(s) {
  return `${s.parentPartNumber} ${s.parentRevision}版 · ${s.viewName} · ${bomStateLabel(s.stateCode)}`
}

async function runStructureDiff() {
  if (!sel.value.from || !sel.value.to) {
    return ElMessage.warning('请选择要对比的两个结构')
  }
  if (sel.value.from === sel.value.to) {
    return ElMessage.warning('两侧不能是同一棵结构 —— 那样必然"没有差异"，看不出是功能对了还是参数选错了')
  }
  loading.value = true
  diff.value = null
  try {
    diff.value = await bomApi.diffStructures(sel.value.from, sel.value.to, refreshCache.value)
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

// --- 按大版本比 -------------------------------------------------------
const revForm = ref({ partId: null, fromRevision: 'A', toRevision: 'B', viewCode: 'DESIGN' })
const views = ref([])

async function runRevisionDiff() {
  if (!revForm.value.partId) return ElMessage.warning('请选择物料')
  if (!revForm.value.fromRevision || !revForm.value.toRevision) {
    return ElMessage.warning('请填两侧的大版本号')
  }
  loading.value = true
  diff.value = null
  try {
    diff.value = await bomApi.diffRevisions(
      revForm.value.partId,
      revForm.value.fromRevision,
      revForm.value.toRevision,
      revForm.value.viewCode
    )
    lastRevDiff.value = {
      partId: String(revForm.value.partId),
      fromRevision: revForm.value.fromRevision,
      toRevision: revForm.value.toRevision,
      viewCode: revForm.value.viewCode
    }
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

/**
 * AI 变更摘要：只在「按大版本比」时提供 —— 摘要接口按 物料 + 两个大版本 重新计算差异，
 * 与表格用的是同一个领域服务，保证 AI 读到的和人看到的是同一份结果。
 * 用"上次实际对比时"的参数快照，而不是表单当前值：表单改了没点对比时，不能拿新参数去讲旧表格。
 */
const lastRevDiff = ref(null)
const explainDiff = () => aiApi.diffSummary(lastRevDiff.value)

// --- 结果 -------------------------------------------------------------
const kindFilter = ref(null)
const keyword = ref('')

/** 四类合成一张表：用户关心的是"这一行变了没"，不是"它属于新增还是删除类" */
const rows = computed(() => {
  if (!diff.value) return []
  const order = { ADDED: 0, CHANGED: 1, REMOVED: 2, SUBSTITUTE: 3 }
  const all = [
    ...(diff.value.added || []),
    ...(diff.value.changed || []),
    ...(diff.value.removed || []),
    // ★ 替代变更必须进主表：它是"行没动、料换了"，采购与成本最关心，
    // 单独藏在一个页签里等于让人以为这次改版没动过替代料
    ...(diff.value.substitutions || [])
  ]
  return all
    .filter((e) => !kindFilter.value || e.changeKind === kindFilter.value)
    .filter((e) => {
      if (!keyword.value) return true
      const k = keyword.value.toLowerCase()
      return (
        String(e.partNumber || '').toLowerCase().includes(k) ||
        String(e.partName || '').toLowerCase().includes(k) ||
        String(e.lineNumber || '').includes(k)
      )
    })
    .sort((a, b) => (order[a.changeKind] ?? 9) - (order[b.changeKind] ?? 9))
})

function rowClass({ row }) {
  if (row.changeKind === 'ADDED') return 'plm-diff-row--added'
  if (row.changeKind === 'REMOVED') return 'plm-diff-row--removed'
  if (row.changeKind === 'SUBSTITUTE') return 'plm-diff-row--substitute'
  return 'plm-diff-row--changed'
}

function kindTag(kind) {
  const k = DIFF_KIND[kind] || { label: kind, type: 'info' }
  return k
}

/**
 * ★ 深链参数必须**持续**跟随，不能只在 onMounted 里读一次。
 *
 * 从 /bom/diff?from=X 改成 /bom/diff?from=Y 只是同一个路由的 query 变化，
 * Vue Router 不会重建组件 —— onMounted 不会再跑，两个选择框就一直是空的，
 * 点「对比」得到的是"请选择要对比的两个结构"。而页面看起来完全正常。
 */
function applyQuery() {
  if (route.query.from) {
    sel.value.from = String(route.query.from)
    tab.value = 'structure'
  }
  if (route.query.to) sel.value.to = String(route.query.to)
}

watch(() => [route.query.from, route.query.to], applyQuery)

onMounted(async () => {
  ai.load()
  try {
    views.value = (await bomApi.listViews()) || []
  } catch {
    views.value = []
  }
  // ★ 不做 Number()：雪花 id 超过 2^53，转数字会丢精度
  applyQuery()
  await searchStructures('')
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">BOM 差异对比</h2>
        <PlmPageDesc>
          差异是<b>读侧能力、不落表</b>（只对两个已发布基线做缓存，不缓存就现算）。
          每一条差异都会标出它按哪个基准匹配上的 —— 只按行号会让"同一颗件挪了位置"看起来像删一件加一件。
        </PlmPageDesc>
      </div>
    </div>

    <!-- 口径选择 -->
    <div class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-body">
        <el-tabs v-model="tab">
          <el-tab-pane label="两棵结构对比" name="structure">
            <div class="plm-toolbar" style="margin-top: 6px">
              <el-select
                v-model="sel.from"
                filterable
                remote
                clearable
                reserve-keyword
                placeholder="左（旧）结构：输入父件编码搜索"
                :remote-method="(k) => searchStructures(k, 'from')"
                style="width: 300px"
              >
                <el-option v-for="s in structOptions" :key="s.id" :label="structLabel(s)" :value="s.id" />
              </el-select>
              <el-icon><Right /></el-icon>
              <el-select
                v-model="sel.to"
                filterable
                remote
                clearable
                reserve-keyword
                placeholder="右（新）结构：输入父件编码搜索"
                :remote-method="(k) => searchStructures(k, 'to')"
                style="width: 300px"
              >
                <el-option v-for="s in structOptions" :key="s.id" :label="structLabel(s)" :value="s.id" />
              </el-select>
              <el-checkbox v-model="refreshCache">忽略缓存重算</el-checkbox>
              <el-button type="primary" :loading="loading" @click="runStructureDiff">对比</el-button>
            </div>
            <div class="plm-dim" style="margin-top: 8px">
              两侧填结构 id 也可以（编辑器地址栏里那个）。下拉搜索匹配的是<b>父件</b>编码/名称。
            </div>
          </el-tab-pane>

          <el-tab-pane label="同一物料两个大版本" name="revision">
            <div class="plm-toolbar" style="margin-top: 6px">
              <PartPicker v-model="revForm.partId" placeholder="选择物料" style="width: 280px" />
              <el-input v-model="revForm.fromRevision" placeholder="旧版本号，如 A" style="width: 130px" />
              <el-icon><Right /></el-icon>
              <el-input v-model="revForm.toRevision" placeholder="新版本号，如 B" style="width: 130px" />
              <el-select v-model="revForm.viewCode" style="width: 160px">
                <el-option v-for="v in views" :key="v.viewCode" :label="v.name" :value="v.viewCode" />
              </el-select>
              <el-button type="primary" :loading="loading" @click="runRevisionDiff">对比</el-button>
            </div>
            <div class="plm-dim" style="margin-top: 8px">
              大版本号填 A / B / C（不是 A.1 这种小版本 —— 小版本对比在物料详情页）。
            </div>
          </el-tab-pane>
        </el-tabs>
      </div>
    </div>

    <!-- 结果 -->
    <template v-if="diff">
      <AiExplainPanel v-if="tab === 'revision' && lastRevDiff && ai.isOn('diffSummary')" title="AI 变更摘要"
                      hint="由 AI 根据下方差异写一段给审阅人看的摘要；差异表格本身由系统计算，不受影响。"
                      :runner="explainDiff" :reset-key="JSON.stringify(lastRevDiff)" />
      <div class="plm-card" style="margin-bottom: 14px">
        <div class="plm-card-body">
          <div class="plm-toolbar" style="margin-bottom: 12px">
            <el-tag effect="plain">{{ diff.fromLabel || '—' }}</el-tag>
            <el-icon><Right /></el-icon>
            <el-tag type="primary" effect="plain">{{ diff.toLabel || '—' }}</el-tag>
            <el-tag v-if="diff.fromCache" size="small" type="success" effect="light">
              来自缓存
            </el-tag>
            <el-tag v-else size="small" effect="plain">现算</el-tag>
          </div>

          <div class="plm-diff-summary">
            <div class="plm-diff-summary-item" style="border-color: color-mix(in srgb, var(--plm-success) 35%, transparent); background: var(--plm-add-bg)">
              <div class="plm-diff-summary-num plm-new">{{ diff.addedCount ?? 0 }}</div>
              <div class="plm-diff-summary-label">新增</div>
            </div>
            <div class="plm-diff-summary-item" style="border-color: color-mix(in srgb, var(--plm-danger) 35%, transparent); background: var(--plm-del-bg)">
              <div class="plm-diff-summary-num plm-old">{{ diff.removedCount ?? 0 }}</div>
              <div class="plm-diff-summary-label">删除</div>
            </div>
            <div class="plm-diff-summary-item" style="border-color: color-mix(in srgb, var(--plm-warning) 35%, transparent); background: var(--plm-chg-bg)">
              <div class="plm-diff-summary-num" style="color: var(--plm-chg)">{{ diff.changedCount ?? 0 }}</div>
              <div class="plm-diff-summary-label">变更</div>
            </div>
            <!-- 第四类：行本身没变、替代件变了。与前三类并列，不是"变更"的子类 -->
            <div class="plm-diff-summary-item" style="border-color: color-mix(in srgb, var(--plm-ai) 24%, transparent); background: var(--plm-info-bg)">
              <div class="plm-diff-summary-num" style="color: var(--plm-primary)">
                {{ diff.substituteCount ?? 0 }}
              </div>
              <div class="plm-diff-summary-label">替代变更</div>
            </div>
          </div>

          <el-alert
            v-if="diff.notes?.length"
            type="info"
            :closable="false"
            show-icon
            style="margin-top: 12px"
          >
            <template #title>
              <div v-for="(n, i) in diff.notes" :key="i">{{ n }}</div>
            </template>
          </el-alert>

          <div class="plm-toolbar" style="margin-top: 12px">
            <el-radio-group v-model="kindFilter" size="small">
              <el-radio-button :value="null">全部</el-radio-button>
              <el-radio-button value="ADDED">新增 {{ diff.addedCount ?? 0 }}</el-radio-button>
              <el-radio-button value="CHANGED">变更 {{ diff.changedCount ?? 0 }}</el-radio-button>
              <el-radio-button value="REMOVED">删除 {{ diff.removedCount ?? 0 }}</el-radio-button>
              <el-radio-button value="SUBSTITUTE">替代 {{ diff.substituteCount ?? 0 }}</el-radio-button>
            </el-radio-group>
            <el-input
              v-model="keyword"
              placeholder="按编码/名称/行号过滤"
              clearable
              style="width: 220px"
            >
              <template #prefix><el-icon><Search /></el-icon></template>
            </el-input>
          </div>
        </div>
      </div>

      <div class="plm-card">
        <el-table v-loading="loading" :data="rows" size="small" border style="width: 100%" :row-class-name="rowClass">
          <el-table-column label="差异" width="76">
            <template #default="{ row }">
              <el-tag size="small" :type="kindTag(row.changeKind).type" effect="light">
                {{ kindTag(row.changeKind).label }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="匹配基准" width="94">
            <template #default="{ row }">
              <span class="plm-dim">{{ DIFF_MATCH_KEY[row.matchKey] || row.matchKey || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="行号" width="72">
            <template #default="{ row }">
              <span class="plm-mono">{{ row.lineNumber || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="路径" width="120">
            <template #default="{ row }">
              <span class="plm-mono plm-dim">{{ row.path || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="物料" min-width="220">
            <template #default="{ row }">
              <span class="plm-mono">{{ row.partNumber || '—' }}</span>
              <span style="margin-left: 8px">{{ row.partName }}</span>
            </template>
          </el-table-column>
          <el-table-column label="变更字段" width="120">
            <template #default="{ row }">
              <span v-if="row.field" class="plm-mono">{{ row.field }}</span>
              <span v-else class="plm-dim">—</span>
            </template>
          </el-table-column>
          <el-table-column label="旧值" min-width="150">
            <template #default="{ row }">
              <span v-if="row.oldValue !== null && row.oldValue !== undefined" class="plm-old">
                {{ row.oldValue }}
              </span>
              <span v-else-if="row.oldQuantity != null" class="plm-old">{{ fmtQty(row.oldQuantity) }}</span>
              <span v-else class="plm-dim">—</span>
            </template>
          </el-table-column>
          <el-table-column label="新值" min-width="150">
            <template #default="{ row }">
              <span v-if="row.newValue !== null && row.newValue !== undefined" class="plm-new">
                {{ row.newValue }}
              </span>
              <span v-else-if="row.newQuantity != null" class="plm-new">{{ fmtQty(row.newQuantity) }}</span>
              <span v-else class="plm-dim">—</span>
            </template>
          </el-table-column>
          <el-table-column prop="note" label="说明" min-width="140" show-overflow-tooltip />

          <template #empty>
            <div class="plm-empty">
              两侧<b>没有差异</b>。<br />
              <span class="plm-dim">
                如果这出乎意料，先确认选的是不是同一棵结构、或者两侧的快照是不是同一次发布的
                —— 差异对比比的是<b>已发布基线</b>，改动还没发布是看不出来的。
              </span>
            </div>
          </template>
        </el-table>
      </div>
    </template>
  </div>
</template>
