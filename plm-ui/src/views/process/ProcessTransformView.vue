<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { bomApi, processApi } from '@/api'
import { toastError } from '@/api/request'
import EmptyState from '@/components/EmptyState.vue'
import { fmtQty, fmtRate, itemRoleLabel, routeStateLabel, routeTypeLabel, siteLabel } from '@/utils/labels'
import { statusOf } from '@/utils/status'

/**
 * EBOM → PBOM 转换（docs/31 UC-PR-05）。
 *
 * <p>★ 三步而不是一步，界面上的三段也是这个意思：
 * <ol>
 *   <li><b>预览</b>（GET preview）：系统按规则算出候选，**一行都不写**；</li>
 *   <li><b>确认</b>（人在界面上勾）：CONFIRM 档默认不勾，必须逐条看；</li>
 *   <li><b>落库</b>（POST apply）：把<b>整行</b>回传，服务端重校验后写入。</li>
 * </ol>
 *
 * <p>★ 每条候选都要人指定<b>挂到哪道工序</b> —— 这是界面上唯一不能省的一步。
 *     转换引擎知道"哪些行、量多少"，但不知道"这道工序投还是那道工序投"：
 *     同一个零件总装投一次、测试站再投一次（备件）是完全正常的安排。
 *     机器替人猜这一格，猜错的表现是"车间少领了一件"，而系统不会有任何报错。
 *
 * <p>★ 候选（candidates）与待办（todos）分两块展示，不能合成一张表：
 *     候选是"系统算好了你确认"，待办是"系统算不了你来补"。
 *     把待办做成一条候选，等于假装能自动。
 */
const route = useRoute()
const router = useRouter()

const routeOptions = ref([])
const routeCode = ref(String(route.query.routeCode || ''))
const structureOptions = ref([])
const structureId = ref(null)

const rules = ref([])
const preview = ref(null)
const diff = ref(null)

const loading = ref(false)
const previewing = ref(false)
const applying = ref(false)
const diffing = ref(false)

const currentRoute = computed(
  () => routeOptions.value.find((r) => r.routeCode === routeCode.value) || null
)
const editable = computed(() => currentRoute.value?.stateCode === 'INWORK')

async function loadRoutes() {
  try {
    const res = await processApi.page({ current: 1, size: 100 })
    routeOptions.value = res?.records || []
    if (!routeCode.value && routeOptions.value.length) {
      routeCode.value = routeOptions.value[0].routeCode
    }
  } catch (e) {
    toastError(e)
  }
}

async function loadStructures() {
  const rev = currentRoute.value?.partRevisionId
  if (!rev) {
    structureOptions.value = []
    structureId.value = null
    return
  }
  try {
    const list = (await bomApi.structuresOfRevision(rev)) || []
    structureOptions.value = list
    // 缺省选路线的源 EBOM；没有就选唯一/第一棵
    const src = currentRoute.value?.sourceEbomStructureId
    const hit = list.find((s) => String(s.id) === String(src || ''))
    structureId.value = hit ? String(hit.id) : list.length ? String(list[0].id) : null
  } catch (e) {
    toastError(e)
  }
}

async function loadRules() {
  try {
    rules.value = (await processApi.rules()) || []
  } catch (e) {
    toastError(e)
  }
}

async function doPreview() {
  if (!routeCode.value) return ElMessage.warning('先选一条工艺路线')
  previewing.value = true
  preview.value = null
  diff.value = null
  try {
    preview.value = await processApi.preview(routeCode.value, structureId.value || undefined)
  } catch (e) {
    toastError(e)
  } finally {
    previewing.value = false
  }
}

async function doDiff() {
  if (!routeCode.value) return ElMessage.warning('先选一条工艺路线')
  diffing.value = true
  try {
    diff.value = await processApi.diff(routeCode.value, structureId.value || undefined)
  } catch (e) {
    toastError(e)
  } finally {
    diffing.value = false
  }
}

/** 工序下拉：来自路线详情。preview VO 不带工序清单，所以单独取一份 */
const operations = ref([])

/** 候选行的勾选状态与"挂到哪道工序"。初始化时按 selectedByDefault 给默认值 */
const picks = ref({})

function resetPicks() {
  const m = {}
  const firstOp = operations.value.length ? String(operations.value[0].id) : null
  for (const c of preview.value?.candidates || []) {
    m[c.no] = { include: !!c.selectedByDefault, operationId: firstOp }
  }
  picks.value = m
}

watch(preview, () => resetPicks())

async function loadOperations() {
  if (!routeCode.value) {
    operations.value = []
    return
  }
  try {
    const d = await processApi.detail(routeCode.value)
    operations.value = d?.operations || []
  } catch (e) {
    operations.value = []
  }
}

const selectedCount = computed(
  () => Object.values(picks.value).filter((p) => p.include).length
)

const missingOps = computed(
  () => Object.values(picks.value).filter((p) => p.include && !p.operationId).length
)

async function doApply() {
  if (!selectedCount.value) return ElMessage.warning('至少勾一条候选')
  if (missingOps.value) {
    return ElMessage.warning(`有 ${missingOps.value} 条已勾候选还没指定工序 —— PBOM 行必须挂在某道工序上`)
  }
  applying.value = true
  try {
    const items = (preview.value?.candidates || []).map((c) => {
      const p = picks.value[c.no] || {}
      return {
        candidateNo: c.no,
        ruleCode: c.ruleCode,
        sourceLineNumber: c.sourceLineNumber,
        operationId: p.operationId ? Number(p.operationId) : null,
        childPartId: c.childPartId,
        quantity: c.quantity,
        unit: c.unit,
        scrapRate: c.scrapRate,
        itemRole: c.itemRole,
        include: !!p.include
      }
    })
    const n = await processApi.apply(routeCode.value, {
      structureId: structureId.value ? Number(structureId.value) : null,
      items
    })
    ElMessage.success(`已写入 ${n} 条 PBOM 行`)
    preview.value = null
    await loadOperations()
    await doDiff()
  } catch (e) {
    toastError(e)
  } finally {
    applying.value = false
  }
}

async function onToggleRule(rule) {
  try {
    await processApi.toggleRule(rule.ruleCode, !rule.enabled)
    await loadRules()
  } catch (e) {
    toastError(e)
  }
}

/**
 * 差异类型的文案与色调。
 *
 * ★ 与 BOM 差异对比（DIFF_KIND）刻意保持一致的取色：**多出=绿、缺失=红、量变=黄**，
 *   这是 PLM 变更评审的习惯（和股票涨跌的红绿是反的，别照搬证券那套）。
 */
const DIFF_KIND = {
  MISSING: { label: '缺失', tone: 'danger' },
  EXTRA: { label: '多出', tone: 'success' },
  QTY_CHANGED: { label: '量变', tone: 'warning' }
}

function kindLabel(k) {
  return DIFF_KIND[k]?.label || k || '—'
}

function kindTag(k) {
  return DIFF_KIND[k]?.tone || 'info'
}

watch(routeCode, async () => {
  preview.value = null
  diff.value = null
  await Promise.all([loadStructures(), loadOperations()])
})

onMounted(async () => {
  loading.value = true
  await Promise.all([loadRoutes(), loadRules()])
  await Promise.all([loadStructures(), loadOperations()])
  loading.value = false
})
</script>

<template>
  <div class="plm-page" data-test="process-transform">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">EBOM → PBOM 转换</h2>
        <p class="plm-page-desc">
          按规则从设计 BOM 推导工艺 BOM。<b>预览不写库</b>，勾完再落库；
          落库时整行回传，服务端重新校验子件已发布与路线可编辑。
          规则本身是数据 —— 客户可以改损耗率阈值，不用发版。
        </p>
      </div>
      <div>
        <el-button @click="router.push({ name: 'process-route-list' })">返回路线列表</el-button>
      </div>
    </div>

    <div class="plm-card">
      <div class="plm-card-body">
        <div class="plm-toolbar">
          <span class="plm-dim">工艺路线</span>
          <el-select v-model="routeCode" filterable placeholder="选一条路线" style="width: 300px">
            <el-option v-for="r in routeOptions" :key="r.routeCode"
                       :value="r.routeCode"
                       :label="`${r.routeCode} · ${r.partNumber} ${r.partRevision} 版 · ${routeTypeLabel(r.routeType)} / ${siteLabel(r.siteCode)}`" />
          </el-select>
          <span class="plm-dim">源 EBOM</span>
          <el-select v-model="structureId" clearable placeholder="（默认取路线的源 EBOM）" style="width: 260px">
            <el-option v-for="s in structureOptions" :key="String(s.id)" :value="String(s.id)"
                       :label="`${s.viewName || s.viewCode} · ${s.stateCode} · ${s.nodeCount ?? 0} 节点`" />
          </el-select>
          <el-button type="primary" :loading="previewing" @click="doPreview">预览候选</el-button>
          <el-button :loading="diffing" @click="doDiff">反向差异</el-button>
        </div>
      </div>
    </div>

    <!-- 规则清单 -->
    <div class="plm-card">
      <div class="plm-card-head">
        <h3 class="plm-card-title">转换规则（{{ rules.length }}）</h3>
        <span class="plm-dim">关掉一条即刻生效下次预览；改数据不改代码</span>
      </div>
      <div class="plm-card-body plm-card-body--flush">
        <el-table :data="rules" v-loading="loading" border size="small">
          <el-table-column prop="seq" label="序" width="56" align="right" />
          <el-table-column prop="ruleCode" label="规则编码" width="180" />
          <el-table-column prop="name" label="名称" min-width="160" show-overflow-tooltip />
          <el-table-column prop="strategy" label="策略" width="180" />
          <el-table-column label="条件" min-width="220" show-overflow-tooltip>
            <template #default="{ row }">{{ row.whenJson || '（无条件）' }}</template>
          </el-table-column>
          <el-table-column label="动作" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">{{ row.thenJson || '—' }}</template>
          </el-table-column>
          <el-table-column label="复核" width="100">
            <template #default="{ row }">
              <el-tag size="small" :type="row.review === 'CONFIRM' ? 'warning' : 'success'">
                {{ row.review === 'CONFIRM' ? '需确认' : '自动' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="启用" width="80" align="center">
            <template #default="{ row }">
              <el-switch :model-value="!!row.enabled" @change="onToggleRule(row)" />
            </template>
          </el-table-column>
          <template #empty><EmptyState title="还没有登记转换规则" /></template>
        </el-table>
      </div>
    </div>

    <!-- 预览结果 -->
    <div v-if="preview" class="plm-card">
      <div class="plm-card-head">
        <h3 class="plm-card-title">
          候选清单 · {{ preview.routeCode }}
          <span class="plm-dim" style="font-weight: 400">
            （源视图 {{ preview.structureViewCode }} · EBOM {{ preview.ebomLineCount }} 行 →
            候选 {{ (preview.candidates || []).length }} 条）
          </span>
        </h3>
        <el-button v-if="editable" type="primary" :loading="applying" @click="doApply">
          落库（{{ selectedCount }}）
        </el-button>
        <el-tag v-else type="info" size="small">路线非「编制中」，不可落库</el-tag>
      </div>
      <div class="plm-card-body plm-card-body--flush">
        <el-table :data="preview.candidates" border size="small" max-height="420">
          <el-table-column label="勾选" width="60" align="center">
            <template #default="{ row }">
              <el-checkbox v-if="editable" v-model="picks[row.no].include" />
              <el-tag v-else size="small" :type="picks[row.no]?.include ? 'success' : 'info'">
                {{ picks[row.no]?.include ? '✓' : '—' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="no" label="#" width="50" align="right" />
          <el-table-column label="动作" width="110">
            <template #default="{ row }">
              <el-tag size="small" :type="row.action === 'DROP_LINE' ? 'danger' : 'success'">
                {{ row.action === 'DROP_LINE' ? '消解/剔除' : '继承/新增' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="childPartNumber" label="子件编码" width="150" />
          <el-table-column prop="childPartName" label="名称" min-width="160" show-overflow-tooltip />
          <el-table-column label="净用量" width="90" align="right">
            <template #default="{ row }"><span class="plm-mono">{{ fmtQty(row.quantity) }}</span></template>
          </el-table-column>
          <el-table-column prop="unit" label="单位" width="60" />
          <el-table-column label="损耗" width="80" align="right">
            <template #default="{ row }"><span class="plm-mono">{{ fmtRate(row.scrapRate) }}</span></template>
          </el-table-column>
          <el-table-column label="角色" width="90">
            <template #default="{ row }">{{ itemRoleLabel(row.itemRole) }}</template>
          </el-table-column>
          <el-table-column prop="ruleCode" label="命中规则" width="150" />
          <el-table-column label="说明" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">{{ row.note || '—' }}</template>
          </el-table-column>
          <el-table-column label="挂到工序" width="190">
            <template #default="{ row }">
              <el-select v-if="editable && picks[row.no]?.include" v-model="picks[row.no].operationId"
                         size="small" placeholder="选工序" style="width: 100%">
                <el-option v-for="op in operations" :key="String(op.id)" :value="String(op.id)"
                           :label="`${op.opNo} ${op.opName}`" />
              </el-select>
              <span v-else class="plm-dim">—</span>
            </template>
          </el-table-column>
          <template #empty><EmptyState title="没有候选行" hint="源 EBOM 可能还没有行" /></template>
        </el-table>
      </div>
    </div>

    <!-- 待办 -->
    <div v-if="preview && (preview.todos || []).length" class="plm-card">
      <div class="plm-card-head">
        <h3 class="plm-card-title">需要人工补充（{{ preview.todos.length }}）</h3>
        <span class="plm-dim">规则只能判断"该不该"，补什么由工艺定</span>
      </div>
      <div class="plm-card-body">
        <div v-for="t in preview.todos" :key="t.ruleCode" class="pr-todo">
          <div class="pr-todo-head">
            <b>{{ t.name }}</b>
            <el-tag size="small" type="info">{{ t.ruleCode }}</el-tag>
          </div>
          <p class="plm-dim" style="margin: 4px 0 0">{{ t.note || '—' }}</p>
        </div>
      </div>
    </div>

    <!-- diff -->
    <div v-if="diff" class="plm-card">
      <div class="plm-card-head">
        <h3 class="plm-card-title">反向差异（PBOM vs 源 EBOM）</h3>
      </div>
      <div class="plm-card-body">
        <div class="plm-diff-summary">
          <div v-for="s in [
            { label: 'EBOM 行', n: diff.ebomLineCount, cls: '' },
            { label: 'PBOM 行', n: diff.pbomLineCount, cls: '' },
            { label: '缺失', n: diff.missingCount, cls: 'plm-old' },
            { label: '多出', n: diff.extraCount, cls: 'plm-new' },
            { label: '量变', n: diff.qtyChangedCount, cls: 'plm-chg' }
          ]" :key="s.label" class="plm-diff-summary-item">
            <div class="plm-diff-summary-num" :class="s.cls">{{ s.n ?? 0 }}</div>
            <div class="plm-diff-summary-label">{{ s.label }}</div>
          </div>
        </div>
        <el-table :data="diff.rows" border size="small" max-height="360" style="margin-top: 14px">
          <el-table-column label="差异" width="100">
            <template #default="{ row }">
              <el-tag size="small" :type="kindTag(row.kind)">{{ kindLabel(row.kind) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="partNumber" label="物料编码" width="150" />
          <el-table-column prop="partName" label="名称" min-width="160" show-overflow-tooltip />
          <el-table-column label="EBOM 行号" width="120">
            <template #default="{ row }">
              <span class="plm-mono">{{ row.ebomLineNumbers || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="PBOM 行号" width="120">
            <template #default="{ row }">
              <span class="plm-mono">{{ row.pbomLineNumbers || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="EBOM 量" width="90" align="right">
            <template #default="{ row }"><span class="plm-mono">{{ fmtQty(row.ebomQty) }}</span></template>
          </el-table-column>
          <el-table-column label="PBOM 量" width="90" align="right">
            <template #default="{ row }"><span class="plm-mono">{{ fmtQty(row.pbomQty) }}</span></template>
          </el-table-column>
          <el-table-column label="损耗" width="130">
            <template #default="{ row }">
              <span class="plm-mono">
                {{ fmtRate(row.ebomScrapRate) }} → {{ fmtRate(row.pbomScrapRate) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column prop="note" label="说明" min-width="180" show-overflow-tooltip />
          <template #empty>
            <EmptyState title="PBOM 与源 EBOM 一致" hint="没有缺失 / 多出 / 量变的行" />
          </template>
        </el-table>
      </div>
    </div>
  </div>
</template>

<style scoped>
.pr-todo {
  padding: 10px 12px;
  border: 1px solid var(--plm-border);
  border-radius: var(--plm-radius-sm);
  margin-bottom: 8px;
}
.pr-todo-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
</style>
