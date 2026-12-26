<script setup>
/**
 * 临时任务：不属于任何项目的评审 / 调研 / 支援。
 *
 * - 动作按钮只看详情里的 actions（后端按当前用户算），前端不重算"谁能做什么"；
 * - 截止日含当天：今天到期显示「今天到期」，不是超期；
 * - ?keyword= 深链（简报里的任务号链接走这里），必须 watch（docs/20 坑 12）；
 * - ★ id 字符串原样传，永不 Number()（坑 11）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { changeApi, docApi, metaApi, partApi, taskApi } from '@/api'
import { toastError } from '@/api/request'
import { TASK_ACTION } from '@/utils/labels'
import { statusOf } from '@/utils/status'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'
import StatusTag from '@/components/StatusTag.vue'

const route = useRoute()
const router = useRouter()

const summary = ref(null)
const scope = ref('ASSIGNED')
const state = ref('OPEN_ALL')
const keyword = ref('')
const overdueOnly = ref(false)
const page = ref({ current: 1, size: 20 })
const rows = ref([])
const total = ref(0)
const loading = ref(false)

const categories = ref([])
const priorities = ref([])

const SCOPES = computed(() => [
  { key: 'ASSIGNED', label: '派给我的', n: summary.value?.assignedOpen, alert: summary.value?.assignedOverdue },
  { key: 'CREATED', label: '我创建的', n: summary.value?.createdOpen },
  { key: 'POOL', label: '任务池', n: summary.value?.pool, hint: '没有执行人，谁都能认领' },
  ...(summary.value?.admin ? [{ key: 'ALL', label: '全部' }] : [])
])
const STATES = [
  { v: 'OPEN_ALL', l: '未结束' },
  { v: '', l: '全部状态' },
  { v: 'OPEN', l: '待开始' },
  { v: 'IN_PROGRESS', l: '进行中' },
  { v: 'DONE', l: '已完成' },
  { v: 'CANCELLED', l: '已取消' }
]
const REF_TYPES = [
  { v: 'PART', l: '物料' },
  { v: 'DOC', l: '文档' },
  { v: 'CHANGE', l: '变更单' }
]

async function loadSummary() {
  try {
    summary.value = await taskApi.summary()
  } catch {
    summary.value = null
  }
}

async function load() {
  loading.value = true
  try {
    const r = await taskApi.page({
      scope: scope.value,
      state: state.value || undefined,
      keyword: keyword.value || undefined,
      overdueOnly: overdueOnly.value || undefined,
      current: page.value.current,
      size: page.value.size
    })
    rows.value = r?.records || []
    total.value = Number(r?.total || 0)
  } catch (e) {
    rows.value = []
    toastError(e)
  } finally {
    loading.value = false
  }
}
function reload() {
  page.value.current = 1
  load()
}
function pickScope(k) {
  scope.value = k
  reload()
}

/** Shows a date as words once it is overdue or at most three days away. */
function dueText(row) {
  if (!row.dueDate) return '—'
  if (row.overdueDays) return `超期 ${row.overdueDays} 天`
  if (row.dueInDays === 0) return '今天到期'
  if (row.dueInDays !== null && row.dueInDays !== undefined && row.dueInDays <= 3) return `${row.dueInDays} 天后到期`
  return row.dueDate
}
function dueClass(row) {
  if (row.overdueDays) return 'tk-due-over'
  if (row.dueInDays !== null && row.dueInDays !== undefined && row.dueInDays <= 3) return 'tk-due-soon'
  return ''
}
function refLabel(row) {
  if (!row.refType) return ''
  const t = REF_TYPES.find((x) => x.v === row.refType)?.l || row.refType
  return row.refCode ? `${t} ${row.refCode}` : `${t}（已删除）`
}
function openRef(row) {
  if (!row.refCode) return
  if (row.refType === 'PART') router.push(`/parts/${row.refId}`)
  else if (row.refType === 'DOC') router.push(`/doc/${row.refId}`)
  else if (row.refType === 'CHANGE') router.push({ path: '/change', query: { id: row.refId } })
}

/* ---------------- 详情 ---------------- */
const drawer = ref(false)
const detail = ref(null)
const acting = ref('')
const t = computed(() => detail.value?.task)
const can = (a) => (detail.value?.actions || []).includes(a)

async function openDetail(row) {
  try {
    detail.value = await taskApi.detail(row.id)
    drawer.value = true
  } catch (e) {
    toastError(e)
  }
}
/**
 * Runs one task action. The list and the counters are reloaded because the task may leave the current
 * scope.
 */
async function act(name, fn, okText) {
  acting.value = name
  try {
    detail.value = await fn()
    ElMessage.success(okText)
    load()
    loadSummary()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') toastError(e)
  } finally {
    acting.value = ''
  }
}
function doClaim() {
  act('CLAIM', () => taskApi.claim(t.value.id), '已认领，任务归你了')
}
function doStart() {
  act('START', () => taskApi.start(t.value.id), '已开始')
}
/** Asks for a text. Cancelling rejects the promise, so the caller stops there. */
async function promptText(title, label, required = true) {
  const { value } = await ElMessageBox.prompt(label, title, {
    inputType: 'textarea',
    inputValidator: (v) => (!required || (v && v.trim()) ? true : '必须填写'),
    confirmButtonText: '确定',
    cancelButtonText: '取消'
  })
  return value.trim()
}
function doDone() {
  act('DONE', async () => taskApi.done(t.value.id, await promptText('完成任务', '结果说明（做了什么、结论是什么）')), '已完成')
}
function doCancel() {
  act('CANCEL', async () => {
    const c = await promptText('取消任务', '取消原因')
    return taskApi.cancel(t.value.id, c)
  }, '已取消')
}
function doReopen() {
  act('REOPEN', async () => taskApi.reopen(t.value.id, await promptText('重开任务', '为什么要重开')), '已重开')
}
function onMore(cmd) {
  if (cmd === 'edit') openEdit()
  else if (cmd === 'transfer') openTransfer()
  else if (cmd === 'cancel') doCancel()
}

/* ---------------- 转派 ---------------- */
const transferDlg = ref(false)
const transferForm = ref({ toUserId: '', comment: '' })
function openTransfer() {
  transferForm.value = { toUserId: '', comment: '' }
  searchUsers('')
  transferDlg.value = true
}
async function submitTransfer() {
  const f = transferForm.value
  if (!f.toUserId || !f.comment.trim()) {
    ElMessage.warning('请选择转派给谁，并写明原因')
    return
  }
  await act('TRANSFER', () => taskApi.transfer(t.value.id, f.toUserId, f.comment.trim()), '已转派')
  transferDlg.value = false
}

/* ---------------- 新建 / 编辑 ---------------- */
const formDlg = ref(false)
const editingId = ref('')
const saving = ref(false)
const form = ref(blank())
function blank() {
  return { title: '', description: '', category: 'REVIEW', priority: 'MEDIUM', assigneeId: '', dueDate: '', refType: '', refId: '' }
}
const users = ref([])
const usersLoading = ref(false)
async function searchUsers(kw) {
  usersLoading.value = true
  try {
    users.value = (await taskApi.assignees(kw || undefined)) || []
  } catch {
    users.value = []
  } finally {
    usersLoading.value = false
  }
}
const refOptions = ref([])
const refLoading = ref(false)
/** Searches the objects that a task can be linked to, depending on the selected type. */
async function searchRef(kw) {
  const type = form.value.refType
  if (!type) return
  refLoading.value = true
  try {
    const p = { current: 1, size: 20, keyword: kw || undefined }
    if (type === 'PART') {
      const r = await partApi.page(p)
      refOptions.value = (r?.records || []).map((x) => ({ id: x.id, label: `${x.partNumber} ${x.name || ''}` }))
    } else if (type === 'DOC') {
      const r = await docApi.page(p)
      refOptions.value = (r?.records || []).map((x) => ({ id: x.id, label: `${x.docNumber} ${x.name || ''}` }))
    } else {
      const r = await changeApi.page(p)
      refOptions.value = (r?.records || []).map((x) => ({ id: x.id, label: `${x.changeNo} ${x.name || ''}` }))
    }
  } catch {
    refOptions.value = []
  } finally {
    refLoading.value = false
  }
}
watch(() => form.value.refType, () => {
  form.value.refId = ''
  refOptions.value = []
  searchRef('')
})

function openCreate() {
  editingId.value = ''
  form.value = blank()
  searchUsers('')
  formDlg.value = true
}
function openEdit() {
  const x = t.value
  editingId.value = x.id
  form.value = {
    title: x.title, description: detail.value.description || '', category: x.category, priority: x.priority,
    assigneeId: x.assigneeId || '', dueDate: x.dueDate || '', refType: x.refType || '', refId: x.refId || ''
  }
  // refType 的 watch 会清掉 refId：下一拍再填回去，并把当前关联对象放进候选，否则下拉框只显示一串 id
  const keepRef = x.refId
  setTimeout(() => {
    form.value.refId = keepRef || ''
    if (keepRef && x.refCode) refOptions.value = [{ id: keepRef, label: `${x.refCode} ${x.refName || ''}` }]
  })
  if (x.assigneeId) users.value = [{ id: x.assigneeId, name: x.assigneeName }]
  formDlg.value = true
}
function disabledDate(d) {
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  return d < today
}
async function submitForm() {
  const f = form.value
  if (!f.title.trim()) {
    ElMessage.warning('任务标题必填')
    return
  }
  const payload = {
    title: f.title.trim(), description: f.description, category: f.category, priority: f.priority,
    dueDate: f.dueDate || null, refType: f.refType || null, refId: f.refId || null
  }
  saving.value = true
  try {
    if (editingId.value) {
      detail.value = await taskApi.update(editingId.value, payload)
      ElMessage.success('已保存')
    } else {
      const d = await taskApi.create({ ...payload, assigneeId: f.assigneeId || null })
      ElMessage.success(`已创建 ${d.task.taskNo}`)
      detail.value = d
      drawer.value = true
    }
    formDlg.value = false
    load()
    loadSummary()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

/* ---------------- 深链 ---------------- */
function applyQuery() {
  const kw = route.query.keyword
  if (!kw) return false
  keyword.value = String(kw)
  // 简报里点进来的任务号可能不在"派给我"（已转走 / 我是创建人）：按全部可见范围找
  scope.value = summary.value?.admin ? 'ALL' : 'ASSIGNED'
  state.value = ''
  return true
}
watch(() => route.query.keyword, (v) => {
  if (v && applyQuery()) reload()
})

onMounted(async () => {
  await loadSummary()
  applyQuery()
  load()
  try {
    const [c, p] = await Promise.all([metaApi.dicts('TASK_CATEGORY'), metaApi.dicts('CHANGE_PRIORITY')])
    categories.value = (c || []).map((x) => ({ v: x.dictCode, l: x.dictLabel }))
    priorities.value = (p || []).map((x) => ({ v: x.dictCode, l: x.dictLabel }))
  } catch {
    /* 字典取不到时下拉为空，提交会被后端拒绝并提示 */
  }
})
</script>

<template>
  <div class="plm-page">
    <PageHeader title="临时任务" subtitle="不属于任何项目的评审、调研、支援：派给谁、什么时候要、做完的结论，都在这里留痕。">
      <template #help>
        截止日含当天。派给你的未结束任务会出现在工作台每日简报里（超期与 3 天内到期的排在前面）。
        转派、取消、重开都要写原因；完成要写结果。没有执行人的任务进「任务池」，任何人都可以认领。
      </template>
      <template #actions>
        <el-button type="primary" @click="openCreate"><el-icon style="margin-right: 4px"><Plus /></el-icon>新建任务</el-button>
      </template>
    </PageHeader>

    <div class="tk-scopes" role="tablist">
      <button v-for="s in SCOPES" :key="s.key" type="button" role="tab" class="tk-scope"
              :class="{ on: scope === s.key }" :aria-selected="scope === s.key" :title="s.hint || ''" @click="pickScope(s.key)">
        <span>{{ s.label }}</span>
        <b v-if="s.n !== undefined">{{ s.n }}</b>
        <em v-if="s.alert" class="tk-alert">超期 {{ s.alert }}</em>
      </button>
    </div>

    <SectionCard flush>
      <template #title>
        <div class="tk-filter">
          <el-select v-model="state" style="width: 120px" @change="reload">
            <el-option v-for="s in STATES" :key="s.v" :value="s.v" :label="s.l" />
          </el-select>
          <el-input v-model="keyword" placeholder="按编号或标题搜索" clearable style="width: 220px"
                    @keyup.enter="reload" @clear="reload" />
          <el-checkbox v-model="overdueOnly" @change="reload">只看超期</el-checkbox>
        </div>
      </template>
      <el-table v-loading="loading" :data="rows" size="small" style="width: 100%" row-class-name="tk-row" @row-click="openDetail">
        <el-table-column label="编号" width="110">
          <template #default="{ row }"><span class="plm-mono">{{ row.taskNo }}</span></template>
        </el-table-column>
        <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
        <el-table-column prop="categoryLabel" label="类别" width="80" />
        <el-table-column prop="priorityLabel" label="优先级" width="80" />
        <el-table-column label="状态" width="90">
          <template #default="{ row }"><StatusTag domain="task" :code="row.stateCode" /></template>
        </el-table-column>
        <el-table-column label="执行人" width="110">
          <template #default="{ row }">
            <span v-if="row.assigneeName">{{ row.assigneeName }}</span>
            <span v-else class="tk-muted">待认领</span>
          </template>
        </el-table-column>
        <el-table-column label="截止" width="120">
          <template #default="{ row }"><span :class="dueClass(row)">{{ dueText(row) }}</span></template>
        </el-table-column>
        <el-table-column label="关联" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">
            <a v-if="row.refCode" class="plm-link" @click.stop="openRef(row)">{{ refLabel(row) }}</a>
            <span v-else class="tk-muted">{{ refLabel(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="creatorName" label="创建人" width="100" />
        <template #empty>
          <EmptyState v-if="!loading" :title="scope === 'POOL' ? '任务池是空的' : '没有符合条件的任务'"
                      :hint="scope === 'ASSIGNED' ? '别人派给你的任务会出现在这里。' : '可以点右上角「新建任务」。'" />
        </template>
      </el-table>
      <div v-if="total > page.size" class="tk-pager">
        <el-pagination v-model:current-page="page.current" :page-size="page.size" :total="total"
                       layout="total, prev, pager, next" @current-change="load" />
      </div>
    </SectionCard>

    <!-- 详情 -->
    <el-drawer v-model="drawer" size="560px" :with-header="false">
      <div v-if="t" class="tk-detail">
        <div class="tk-dh">
          <span class="plm-mono tk-no">{{ t.taskNo }}</span>
          <StatusTag domain="task" :code="t.stateCode" />
        </div>
        <h3 class="tk-title">{{ t.title }}</h3>

        <div class="tk-actions">
          <el-button v-if="can('CLAIM')" type="primary" :loading="acting === 'CLAIM'" @click="doClaim">认领</el-button>
          <el-button v-if="can('START')" :type="can('CLAIM') ? 'default' : 'primary'" :loading="acting === 'START'" @click="doStart">开始</el-button>
          <el-button v-if="can('DONE')" :type="can('START') ? 'default' : 'primary'" :loading="acting === 'DONE'" @click="doDone">
            <el-icon style="margin-right: 4px"><Select /></el-icon>完成
          </el-button>
          <el-button v-if="can('REOPEN')" :loading="acting === 'REOPEN'" @click="doReopen">重开</el-button>
          <el-dropdown v-if="can('TRANSFER') || can('EDIT') || can('CANCEL')" trigger="click" @command="onMore">
            <el-button>更多<el-icon style="margin-left: 4px"><ArrowDown /></el-icon></el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item v-if="can('TRANSFER')" command="transfer">转派…</el-dropdown-item>
                <el-dropdown-item v-if="can('EDIT')" command="edit">编辑</el-dropdown-item>
                <el-dropdown-item v-if="can('CANCEL')" command="cancel" divided>
                  <span class="plm-danger-text">取消任务…</span>
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <span v-if="!detail.actions.length" class="tk-muted">你在这个任务上没有可执行的动作</span>
        </div>

        <el-descriptions :column="2" size="small" border class="tk-desc">
          <el-descriptions-item label="类别">{{ t.categoryLabel }}</el-descriptions-item>
          <el-descriptions-item label="优先级">{{ t.priorityLabel }}</el-descriptions-item>
          <el-descriptions-item label="执行人">{{ t.assigneeName || '待认领' }}</el-descriptions-item>
          <el-descriptions-item label="截止"><span :class="dueClass(t)">{{ dueText(t) }}</span></el-descriptions-item>
          <el-descriptions-item label="创建人">{{ t.creatorName }}</el-descriptions-item>
          <el-descriptions-item label="创建时间">{{ t.createdAt }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.startedAt" label="开始">{{ detail.startedAt }}</el-descriptions-item>
          <el-descriptions-item v-if="t.doneAt" :label="t.stateCode === 'CANCELLED' ? '取消' : '完成'">{{ t.doneAt }}</el-descriptions-item>
          <el-descriptions-item v-if="t.refType" label="关联" :span="2">
            <a v-if="t.refCode" class="plm-link" @click="openRef(t)">{{ refLabel(t) }} {{ t.refName }}</a>
            <span v-else class="tk-muted">{{ refLabel(t) }}</span>
          </el-descriptions-item>
        </el-descriptions>

        <section v-if="detail.description" class="tk-block">
          <h4>说明</h4>
          <p>{{ detail.description }}</p>
        </section>
        <section v-if="detail.resultNote" class="tk-block tk-result">
          <h4>结果</h4>
          <p>{{ detail.resultNote }}</p>
        </section>

        <section class="tk-block">
          <h4>流转记录</h4>
          <el-timeline>
            <el-timeline-item v-for="(l, i) in detail.logs" :key="i" :timestamp="l.createdAt" placement="top">
              <b>{{ l.operatorName }}</b> {{ TASK_ACTION[l.action] || l.action }}
              <template v-if="l.action === 'TRANSFER'">：{{ l.fromAssigneeName || '任务池' }} → {{ l.toAssigneeName }}</template>
              <template v-else-if="l.toState && l.fromState !== l.toState">（→ {{ statusOf('task', l.toState).label }}）</template>
              <div v-if="l.comment" class="tk-comment">{{ l.comment }}</div>
            </el-timeline-item>
          </el-timeline>
        </section>
      </div>
    </el-drawer>

    <!-- 新建 / 编辑 -->
    <el-dialog v-model="formDlg" :title="editingId ? '编辑任务' : '新建任务'" width="560px">
      <el-form label-position="top" :model="form">
        <el-form-item label="标题" required>
          <el-input v-model="form.title" maxlength="200" show-word-limit placeholder="一句话说清要做什么" />
        </el-form-item>
        <div class="tk-grid">
          <el-form-item label="类别" required>
            <el-select v-model="form.category">
              <el-option v-for="c in categories" :key="c.v" :value="c.v" :label="c.l" />
            </el-select>
          </el-form-item>
          <el-form-item label="优先级">
            <el-select v-model="form.priority">
              <el-option v-for="p in priorities" :key="p.v" :value="p.v" :label="p.l" />
            </el-select>
          </el-form-item>
          <el-form-item label="执行人" :class="{ 'tk-ro': editingId }">
            <el-select v-model="form.assigneeId" filterable remote clearable :remote-method="searchUsers"
                       :loading="usersLoading" :disabled="!!editingId" placeholder="不选 = 进任务池">
              <el-option v-for="u in users" :key="u.id" :value="u.id" :label="u.name">
                <span>{{ u.name }}</span><span class="tk-opt-sub">{{ u.orgName || u.username }}</span>
              </el-option>
            </el-select>
            <div v-if="editingId" class="tk-tip">换人请用「转派」并写明原因</div>
          </el-form-item>
          <el-form-item label="截止日（含当天）">
            <el-date-picker v-model="form.dueDate" type="date" value-format="YYYY-MM-DD" :disabled-date="disabledDate"
                            placeholder="可不填" style="width: 100%" />
          </el-form-item>
        </div>
        <el-form-item label="关联对象（可选）">
          <div class="tk-ref">
            <el-select v-model="form.refType" clearable placeholder="类型" style="width: 110px">
              <el-option v-for="r in REF_TYPES" :key="r.v" :value="r.v" :label="r.l" />
            </el-select>
            <el-select v-model="form.refId" filterable remote clearable :remote-method="searchRef" :loading="refLoading"
                       :disabled="!form.refType" placeholder="输入编码或名称搜索" style="flex: 1">
              <el-option v-for="o in refOptions" :key="o.id" :value="o.id" :label="o.label" />
            </el-select>
          </div>
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="3" placeholder="背景、要求、交付物" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formDlg = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitForm">{{ editingId ? '保存' : '创建' }}</el-button>
      </template>
    </el-dialog>

    <!-- 转派 -->
    <el-dialog v-model="transferDlg" title="转派任务" width="460px">
      <el-form label-position="top">
        <el-form-item label="转派给" required>
          <el-select v-model="transferForm.toUserId" filterable remote :remote-method="searchUsers" :loading="usersLoading"
                     placeholder="输入姓名或账号" style="width: 100%">
            <el-option v-for="u in users" :key="u.id" :value="u.id" :label="u.name">
              <span>{{ u.name }}</span><span class="tk-opt-sub">{{ u.orgName || u.username }}</span>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="原因" required>
          <el-input v-model="transferForm.comment" type="textarea" :rows="3" placeholder="为什么换人（会写进流转记录）" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="transferDlg = false">取消</el-button>
        <el-button type="primary" :loading="acting === 'TRANSFER'" @click="submitTransfer">转派</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.tk-scopes { display: flex; flex-wrap: wrap; gap: var(--plm-space-2); margin-bottom: var(--plm-space-3); }
.tk-scope {
  display: inline-flex; align-items: center; gap: 6px; height: 32px; padding: 0 14px;
  border: 1px solid var(--plm-border-strong); border-radius: 16px; background: var(--plm-bg-card);
  color: var(--plm-text-2); font: inherit; font-size: var(--plm-fs-body); cursor: pointer;
}
.tk-scope b { font-weight: 600; color: var(--plm-text-1); font-variant-numeric: tabular-nums; }
.tk-scope:hover { border-color: var(--plm-primary); color: var(--plm-primary); }
.tk-scope.on { background: var(--plm-primary-soft); border-color: var(--plm-primary); color: var(--plm-primary); }
.tk-scope.on b { color: var(--plm-primary); }
.tk-scope:focus-visible { outline: 2px solid var(--plm-primary); outline-offset: 2px; }
.tk-alert { font-style: normal; font-size: 11px; color: var(--plm-danger); background: var(--plm-danger-bg); border-radius: 8px; padding: 0 6px; }
.tk-filter { display: flex; align-items: center; flex-wrap: wrap; gap: var(--plm-space-2) var(--plm-space-3); font-weight: 400; }
.tk-muted { color: var(--plm-text-3); }
.tk-due-over { color: var(--plm-danger); font-weight: 600; }
.tk-due-soon { color: var(--plm-warning); font-weight: 600; }
.tk-pager { display: flex; justify-content: flex-end; padding: var(--plm-space-2) var(--plm-space-4); }
:deep(.tk-row) { cursor: pointer; }

.tk-detail { display: flex; flex-direction: column; gap: var(--plm-space-3); }
.tk-dh { display: flex; align-items: center; gap: var(--plm-space-2); }
.tk-no { color: var(--plm-text-3); }
.tk-title { margin: 0; font-size: 17px; font-weight: 600; color: var(--plm-text-1); line-height: 1.4; }
.tk-actions { display: flex; flex-wrap: wrap; align-items: center; gap: var(--plm-space-2); }
.tk-actions .el-button + .el-button { margin-left: 0; }
.tk-block h4 { margin: 0 0 6px; font-size: var(--plm-fs-section); color: var(--plm-text-1); }
.tk-block p { margin: 0; white-space: pre-wrap; color: var(--plm-text-2); line-height: 1.6; }
.tk-result { background: var(--plm-success-bg); border-radius: var(--plm-radius-sm); padding: var(--plm-space-3); }
.tk-comment { margin-top: 4px; color: var(--plm-text-2); white-space: pre-wrap; }
.tk-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 0 var(--plm-space-4); }
.tk-grid .el-select { width: 100%; }
.tk-ref { display: flex; gap: var(--plm-space-2); width: 100%; }
.tk-opt-sub { float: right; color: var(--plm-text-3); font-size: var(--plm-fs-aux); margin-left: 12px; }
.tk-tip { font-size: var(--plm-fs-aux); color: var(--plm-text-3); line-height: 1.4; margin-top: 2px; }
</style>
