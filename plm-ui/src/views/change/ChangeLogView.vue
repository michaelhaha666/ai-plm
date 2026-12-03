<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { changeApi, metaApi, sysApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtTime } from '@/utils/labels'

/**
 * 变更执行日志（UC-CHG-04 AC-5）—— 这张单"走到今天"的完整档案。
 *
 * ★ 为什么不能只看全局审计（系统管理 → 操作记录）：
 *   全局审计回答"谁动了系统"，变更要回答「<b>这张单走到哪一步了、谁点的、前后状态是什么</b>」。
 *   后者是一条业务链，必须能按单顺序读出来；混在全局审计里只有 target_type/target_id 可反查，
 *   而且 from → to 的语义丢了 —— 那正是审计最想看的两个字段。
 *
 * ★ 两种看法不是重复，是两个真问题：
 *   「按单看」= 复盘（这张单为什么被驳回过两次）；
 *   「跨单检索」= 审计（本周所有 REJECT 是谁批的）。
 *   后者只按单查就永远答不上来，所以它必须有一个不经过变更单的入口。
 *
 * ★ 动作的中文名来自 md_dict(CHANGE_TRANSITION)，不写死在页面里：
 *   加一级会签 = 插一行字典，本页一个字不改（docs/12 D5）。
 *   下面 ACTIONS 里的常量只是字典取不到时的兜底，以及给非审批链动作（CREATE / LOCK …）用。
 */

/** 非审批链动作（这些不会出现在 CHANGE_TRANSITION 字典里，因为它们是系统写的，不是人点的审批） */
const SYSTEM_ACTIONS = {
  CREATE: { label: '建单', type: 'info' },
  ADD_AFFECTED: { label: '加影响项', type: 'info' },
  CONTENT_DONE: { label: '内容改完', type: 'info' },
  EXECUTE: { label: '执行（升版/失效）', type: 'warning' },
  LOCK: { label: '加锁', type: 'warning' },
  UNLOCK: { label: '解锁', type: 'info' },
  EMERGENCY: { label: '紧急快车道', type: 'danger' },
  COUNTERSIGN: { label: '事后补签', type: 'danger' },
  RECALL_MARK: { label: '标记待回收', type: 'warning' }
}

/** 审批链动作的兜底色（字典里只有中文名，没有颜色语义） */
const TRANSITION_TONE = {
  SUBMIT: 'info',
  START_REVIEW: 'warning',
  APPROVE: 'success',
  REJECT: 'danger',
  IMPLEMENT: 'warning',
  VERIFY: 'warning',
  CLOSE: 'success',
  CANCEL: 'danger',
  REWORK: 'danger'
}

const route = useRoute()

const tab = ref('one')
const actionDict = ref({})

const actionMap = computed(() => {
  const m = { ...SYSTEM_ACTIONS }
  for (const [code, name] of Object.entries(actionDict.value)) {
    if (!m[code]) m[code] = { label: name, type: TRANSITION_TONE[code] || 'info' }
  }
  return m
})

async function loadDict() {
  try {
    const items = (await metaApi.dicts('CHANGE_TRANSITION')) || []
    const m = {}
    for (const it of items) m[it.dictCode] = it.dictName
    actionDict.value = m
  } catch {
    // 字典读不到不该让页面空白：审批链动作会退化成显示编码，仍可读
    actionDict.value = {}
  }
}

function actionLabel(code) {
  return (actionMap.value[code] || {}).label || code || '—'
}
function actionType(code) {
  return (actionMap.value[code] || {}).type || 'info'
}

/* ------------------------------------------------------------------ 按单看 */

const keyword = ref('')
const options = ref([])
const current = ref(null)
const logs = ref([])
const loading = ref(false)

async function searchChanges() {
  try {
    // ECR 与 ECO 都要能选：驳回、退回这类事大多发生在 ECR 阶段，只查 ECO 会漏掉半段历史
    const r = await changeApi.page({ current: 1, size: 20, keyword: keyword.value || undefined })
    options.value = r.records || []
  } catch (e) {
    toastError(e)
  }
}

async function pick(id) {
  if (!id) return
  loading.value = true
  try {
    const d = await changeApi.detail(id)
    current.value = d.header
    if (!options.value.some((x) => String(x.id) === String(d.header.id))) options.value.unshift(d.header)
    logs.value = (await changeApi.logs(id)) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

/** 相邻两行合并出"停留时长"：审计里最常被问的是"卡在哪一步最久" */
const timeline = computed(() => {
  const rows = logs.value
  return rows.map((r, i) => {
    const next = rows[i + 1]
    const gap = next ? minutesBetween(r.operatedAt, next.operatedAt) : null
    return { ...r, _detail: parseDetail(r.detail), _gap: gap }
  })
})

function parseDetail(raw) {
  if (!raw) return null
  try {
    const v = JSON.parse(raw)
    return v && typeof v === 'object' ? v : { value: v }
  } catch {
    return { 原始内容: raw }
  }
}

function detailText(v) {
  if (v == null) return '—'
  if (typeof v === 'object') return JSON.stringify(v)
  return String(v)
}

/** 明细里最值得看的两类键，单独提出来高亮；其余仍列在下面，不做取舍 */
function highlightKeys(d) {
  if (!d) return []
  const keys = ['reason', 'comment', 'oldLabel', 'newLabel', 'fromLabel', 'toLabel', 'remark']
  return keys.filter((k) => d[k] != null && d[k] !== '')
}

function minutesBetween(a, b) {
  if (!a || !b) return null
  const ms = new Date(b) - new Date(a)
  if (!Number.isFinite(ms) || ms < 0) return null
  return Math.round(ms / 60000)
}

function fmtGap(min) {
  if (min == null) return ''
  if (min < 60) return `${min} 分钟`
  if (min < 60 * 24) return `${Math.floor(min / 60)} 小时 ${min % 60} 分`
  return `${Math.floor(min / 1440)} 天 ${Math.floor((min % 1440) / 60)} 小时`
}

/* ------------------------------------------------------------------ 跨单检索 */

const q = reactive({ keyword: '', action: '', operatorId: '', range: [] })
const rows = ref([])
const total = ref(0)
const pageNo = ref(1)
const pageSize = ref(20)
const loadingRows = ref(false)
const userOptions = ref([])

const actionOptions = computed(() =>
  Object.entries(actionMap.value).map(([code, v]) => ({ code, label: v.label }))
)

async function searchLogs(reset = true) {
  if (reset) pageNo.value = 1
  loadingRows.value = true
  try {
    const [from, to] = q.range || []
    const r = await changeApi.pageLogs({
      current: pageNo.value,
      size: pageSize.value,
      keyword: q.keyword || undefined,
      action: q.action || undefined,
      operatorId: q.operatorId || undefined,
      from: from || undefined,
      to: to || undefined
    })
    rows.value = r.records || []
    total.value = r.total || 0
  } catch (e) {
    toastError(e)
  } finally {
    loadingRows.value = false
  }
}

async function searchUsers(kw) {
  try {
    const r = await sysApi.users({ current: 1, size: 20, keyword: kw || undefined })
    userOptions.value = r.records || r || []
  } catch {
    // 没有用户管理读权限时按人筛不可用，其余条件仍可用 —— 不阻塞
    userOptions.value = []
  }
}

function reset() {
  q.keyword = ''
  q.action = ''
  q.operatorId = ''
  q.range = []
  searchLogs()
}

function onPage(p) {
  pageNo.value = p
  searchLogs(false)
}

watch(
  () => route.query,
  (v) => {
    if (v.changeId) {
      tab.value = 'one'
      pick(String(v.changeId))
    }
  }
)

onMounted(async () => {
  await loadDict()
  searchChanges()
  searchUsers()
  if (route.query.changeId) {
    tab.value = 'one'
    pick(String(route.query.changeId))
  } else {
    // 默认展示跨单检索的最近记录：进页面就有东西看，而不是一张空表配一个搜索框
    searchLogs()
  }
})
</script>

<template>
  <div class="page">
    <el-card shadow="never">
      <template #header>
        <div class="card-head">
          <h2 class="plm-page-title">变更执行日志</h2>
          <span class="muted">
            每一步是谁点的、前后状态是什么 —— 变更可追溯的最后一环
          </span>
        </div>
      </template>

      <el-tabs v-model="tab">
        <!-- ============ 按单看 ============ -->
        <el-tab-pane label="按变更单看（复盘）" name="one">
          <div class="toolbar">
            <el-select
              :model-value="current?.id"
              filterable
              remote
              :remote-method="(k) => { keyword = k; searchChanges() }"
              placeholder="选一张变更单（编号 / 名称）"
              style="width: 380px"
              @change="pick"
            >
              <el-option
                v-for="o in options"
                :key="o.id"
                :label="o.changeNo + ' · ' + (o.name || '')"
                :value="o.id"
              />
            </el-select>
            <el-tag v-if="current" size="small" type="info">{{ current.changeType }}</el-tag>
            <el-tag v-if="current" size="small">{{ current.stateCode }}</el-tag>
            <span v-if="current" class="muted">
              {{ current.name }} · 共 {{ logs.length }} 步
            </span>
          </div>

          <div v-loading="loading">
            <el-timeline v-if="timeline.length" class="tl">
              <el-timeline-item
                v-for="r in timeline"
                :key="r.id"
                :timestamp="fmtTime(r.operatedAt)"
                placement="top"
                :type="actionType(r.action) === 'danger' ? 'danger' : actionType(r.action) === 'success' ? 'success' : 'primary'"
              >
                <div class="row">
                  <el-tag size="small" :type="actionType(r.action)">{{ actionLabel(r.action) }}</el-tag>
                  <span class="op">{{ r.operatorName || '—' }}</span>
                  <span v-if="r.fromState || r.toState" class="muted">
                    {{ r.fromState || '∅' }} → <b>{{ r.toState || '∅' }}</b>
                  </span>
                  <span v-if="r.targetType" class="muted">
                    对象 {{ r.targetType }}#{{ r.targetId }}
                  </span>
                  <span v-if="r._gap != null" class="gap-tag">停留 {{ fmtGap(r._gap) }}</span>
                </div>

                <div v-if="r._detail" class="detail">
                  <div v-for="k in highlightKeys(r._detail)" :key="k" class="hi">
                    <span class="k">{{ k }}</span>
                    <span class="v">{{ detailText(r._detail[k]) }}</span>
                  </div>
                  <el-collapse v-if="Object.keys(r._detail).length > highlightKeys(r._detail).length">
                    <el-collapse-item name="more">
                      <template #title><span class="muted">明细（{{ Object.keys(r._detail).length }} 个字段）</span></template>
                      <div v-for="(v, k) in r._detail" :key="k" class="kv">
                        <span class="k">{{ k }}</span><span class="v">{{ detailText(v) }}</span>
                      </div>
                    </el-collapse-item>
                  </el-collapse>
                </div>
              </el-timeline-item>
            </el-timeline>
            <el-empty
              v-else-if="current && !loading"
              description="这张单还没有日志 —— 若它确实被人动过，那本身就是问题"
            />
            <el-empty v-else-if="!current" description="先选一张变更单" />
          </div>
        </el-tab-pane>

        <!-- ============ 跨单检索 ============ -->
        <el-tab-pane label="跨单检索（审计）" name="search">
          <div class="toolbar wrap">
            <el-input
              v-model="q.keyword"
              placeholder="单号 / 名称"
              clearable
              style="width: 200px"
              @keyup.enter="searchLogs()"
            />
            <el-select v-model="q.action" placeholder="动作" clearable filterable style="width: 180px">
              <el-option v-for="a in actionOptions" :key="a.code" :label="a.label" :value="a.code" />
            </el-select>
            <el-select
              v-model="q.operatorId"
              placeholder="操作人"
              clearable
              filterable
              remote
              :remote-method="searchUsers"
              style="width: 180px"
            >
              <el-option
                v-for="u in userOptions"
                :key="u.id"
                :label="(u.displayName || u.username) + '（' + u.username + '）'"
                :value="u.id"
              />
            </el-select>
            <el-date-picker
              v-model="q.range"
              type="daterange"
              value-format="YYYY-MM-DD"
              range-separator="至"
              start-placeholder="起始日期"
              end-placeholder="截止日期"
              style="width: 260px"
            />
            <el-button type="primary" @click="searchLogs()">查询</el-button>
            <el-button @click="reset">重置</el-button>
          </div>

          <el-table
            v-loading="loadingRows"
            :data="rows"
            border
            stripe
            size="small"
            row-key="id"
          >
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="expand">
                  <div v-for="(v, k) in (parseDetail(row.detail) || {})" :key="k" class="kv">
                    <span class="k">{{ k }}</span><span class="v">{{ detailText(v) }}</span>
                  </div>
                  <div v-if="!row.detail" class="muted">这一步没有明细</div>
                  <div class="muted">targetType={{ row.targetType || '—' }} · targetId={{ row.targetId || '—' }}</div>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="发生时间" width="170">
              <template #default="{ row }">{{ fmtTime(row.operatedAt) }}</template>
            </el-table-column>
            <el-table-column label="变更单" width="180">
              <template #default="{ row }">
                <el-link type="primary" @click="tab = 'one'; pick(row.changeId)">{{ row.changeNo || row.changeId }}</el-link>
              </template>
            </el-table-column>
            <el-table-column prop="changeTitle" label="名称" min-width="180" show-overflow-tooltip />
            <el-table-column label="动作" width="140">
              <template #default="{ row }">
                <el-tag size="small" :type="actionType(row.action)">{{ actionLabel(row.action) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态变化" width="170">
              <template #default="{ row }">
                <span v-if="row.fromState || row.toState" class="muted">
                  {{ row.fromState || '∅' }} → <b>{{ row.toState || '∅' }}</b>
                </span>
                <span v-else class="muted">—</span>
              </template>
            </el-table-column>
            <el-table-column prop="operatorName" label="操作人" width="120" />
          </el-table>

          <div class="pager">
            <el-pagination
              :current-page="pageNo"
              :page-size="pageSize"
              :total="total"
              layout="total, prev, pager, next"
              background
              @current-change="onPage"
            />
            <span class="muted">共 {{ total }} 条</span>
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.card-head { display: flex; align-items: center; gap: 12px; font-weight: 600; }
.toolbar { display: flex; gap: 8px; margin-bottom: 12px; align-items: center; }
.toolbar.wrap { flex-wrap: wrap; }
.muted { color: #909399; font-size: 12px; font-weight: normal; }
.tl { padding-left: 4px; }
.row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.op { font-weight: 600; }
.gap-tag {
  font-size: 12px;
  color: #b88230;
  background: #fdf6ec;
  border-radius: 3px;
  padding: 0 6px;
}
.detail { margin-top: 6px; }
.hi { display: flex; gap: 8px; font-size: 13px; margin-bottom: 2px; }
.kv { display: flex; gap: 8px; font-size: 12px; line-height: 20px; }
.k { color: #909399; min-width: 96px; flex: none; }
.v { word-break: break-all; }
.expand { padding: 6px 12px; }
.pager { display: flex; align-items: center; gap: 12px; margin-top: 12px; }
</style>
