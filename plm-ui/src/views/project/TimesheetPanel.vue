<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { projectApi } from '@/api'
import { toastError } from '@/api/request'
import StatusTag from '@/components/StatusTag.vue'

/**
 * Hours: a week to fill in, and the approval list of the manager. Without a project it shows the reader's
 * hours on all projects.
 */
const props = defineProps({ projectId: { type: String, default: '' }, tasks: { type: Array, default: () => [] }, canManage: { type: Boolean, default: false } })
const pad = (n) => String(n).padStart(2, '0')
const iso = (d) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
const monday = (d) => new Date(d.getFullYear(), d.getMonth(), d.getDate() - ((d.getDay() + 6) % 7))
const start = ref(monday(new Date()))
const today = iso(new Date())
const mine = ref([])
const todo = ref([])
const picked = ref([])
const extra = ref([])
const adding = ref('')
const busy = ref(false)
const NAMES = ['一', '二', '三', '四', '五', '六', '日']

const days = computed(() => NAMES.map((n, i) => {
  const d = new Date(start.value.getFullYear(), start.value.getMonth(), start.value.getDate() + i)
  return { date: iso(d), label: `${n} ${pad(d.getMonth() + 1)}-${pad(d.getDate())}` }
}))
/** One row for each task that has hours this week or was added by hand. */
const rows = computed(() => {
  const map = new Map()
  for (const s of mine.value) {
    if (!map.has(s.taskId)) map.set(s.taskId, { taskId: s.taskId, name: props.projectId ? s.taskName : `${s.projectNo} ${s.taskName}`, cells: {} })
    map.get(s.taskId).cells[s.workDate] = s
  }
  for (const t of extra.value) if (!map.has(t.id)) map.set(t.id, { taskId: t.id, name: t.name, cells: {} })
  return [...map.values()]
})
const sum = (date) => mine.value.filter((s) => !date || s.workDate === date).reduce((n, s) => n + Number(s.hours), 0)
const drafts = computed(() => mine.value.filter((s) => ['DRAFT', 'REJECTED'].includes(s.stateCode)).length)
const locked = (cell, date) => date > today || (cell && !['DRAFT', 'REJECTED'].includes(cell.stateCode))

async function load() {
  busy.value = true
  try {
    const range = { from: days.value[0].date, to: days.value[6].date, projectId: props.projectId || undefined }
    const [a, b] = await Promise.all([
      projectApi.timesheets({ scope: 'MINE', ...range }),
      projectApi.timesheets({ scope: 'TODO', projectId: props.projectId || undefined })
    ])
    mine.value = a
    todo.value = b
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = false
  }
}
function shift(n) {
  start.value = new Date(start.value.getFullYear(), start.value.getMonth(), start.value.getDate() + n * 7)
  load()
}
async function book(row, date, value) {
  try {
    await projectApi.book({ taskId: row.taskId, workDate: date, hours: value || 0, note: row.cells[date]?.note })
  } catch (e) {
    toastError(e)
  }
  load() // also after an error, so that the cell shows what is really stored
}
function add(taskId) {
  const t = props.tasks.find((x) => x.id === taskId)
  if (t) extra.value.push(t)
  adding.value = ''
}
async function submit() {
  try {
    const n = await projectApi.submitHours(days.value[0].date, days.value[6].date)
    ElMessage.success(`已提交 ${n} 条`)
  } catch (e) {
    toastError(e)
  }
  load()
}
async function review(approve) {
  let comment
  if (!approve) {
    try {
      comment = (await ElMessageBox.prompt('退回原因', '退回工时', { inputValidator: (v) => !!v?.trim() || '必填' })).value
    } catch {
      return
    }
  }
  try {
    await projectApi.reviewHours(picked.value.map((s) => s.id), approve, comment)
    ElMessage.success('已处理')
  } catch (e) {
    toastError(e)
  }
  load()
}
onMounted(load)
</script>

<template>
  <div v-loading="busy" data-test="timesheet">
    <h3>我的工时</h3>
    <div class="bar">
      <el-button size="small" @click="shift(-1)">上一周</el-button><b>{{ days[0].date }} ~ {{ days[6].date }}</b><el-button size="small" @click="shift(1)">下一周</el-button>
      <el-select v-if="tasks.length" v-model="adding" filterable placeholder="加一个任务来填" size="small" style="width: 220px" @change="add"><el-option v-for="t in tasks" :key="t.id" :label="t.name" :value="t.id" /></el-select>
      <span style="flex: 1" /><el-button size="small" type="primary" :disabled="!drafts" @click="submit">提交本周所有项目的工时</el-button>
    </div>
    <table class="ts">
      <thead><tr><th>任务</th><th v-for="d in days" :key="d.date">{{ d.label }}</th></tr></thead>
      <tbody>
        <tr v-for="r in rows" :key="r.taskId"><td>{{ r.name }}</td>
          <td v-for="d in days" :key="d.date">
            <span v-if="locked(r.cells[d.date], d.date)">{{ r.cells[d.date]?.hours ?? '' }}<StatusTag v-if="r.cells[d.date]" domain="timesheet" :code="r.cells[d.date].stateCode" /></span>
            <template v-else><el-input-number :model-value="r.cells[d.date] ? Number(r.cells[d.date].hours) : undefined" :min="0" :max="24" :precision="2" :controls="false" size="small" style="width: 64px" @change="(v) => book(r, d.date, v)" /><div v-if="r.cells[d.date]?.stateCode === 'REJECTED'" class="late" :title="r.cells[d.date].reviewComment">退回：{{ r.cells[d.date].reviewComment }}</div></template>
          </td></tr>
        <tr v-if="!rows.length"><td colspan="8" class="plm-dim">{{ tasks.length ? '这一周还没有工时，先在上面选一个任务' : '这一周还没有工时。请进入具体项目，在「工时」页填写' }}</td></tr>
        <tr v-else><th>合计 {{ sum() }}</th><th v-for="d in days" :key="d.date">{{ sum(d.date) || '' }}</th></tr>
      </tbody>
    </table>
    <template v-if="canManage || todo.length">
      <h3>待我审批（{{ todo.length }}）</h3>
      <div class="bar"><el-button size="small" type="success" :disabled="!picked.length" @click="review(true)">通过所选</el-button><el-button size="small" type="danger" :disabled="!picked.length" @click="review(false)">退回所选</el-button></div>
      <el-table :data="todo" size="small" border empty-text="没有待审批的工时" @selection-change="(v) => (picked = v)">
        <el-table-column type="selection" width="40" /><el-table-column prop="userName" label="谁" width="110" /><el-table-column prop="workDate" label="日期" width="105" />
        <el-table-column label="任务" min-width="180"><template #default="{ row }">{{ row.projectNo }} {{ row.taskName }}</template></el-table-column><el-table-column prop="hours" label="小时" width="70" /><el-table-column prop="note" label="说明" min-width="120" />
      </el-table>
    </template>
  </div>
</template>

<style scoped>
.bar { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 8px; }
.ts { width: 100%; border-collapse: collapse; font-size: 13px; }
.ts th, .ts td { border: 1px solid var(--plm-border); padding: 4px 6px; text-align: left; }
.late { color: var(--el-color-danger); font-size: 12px; }
</style>
