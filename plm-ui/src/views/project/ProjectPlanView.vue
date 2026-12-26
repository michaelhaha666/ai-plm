<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { projectApi } from '@/api'
import { toastError } from '@/api/request'
import DocPicker from '@/components/DocPicker.vue'
import PageHeader from '@/components/PageHeader.vue'
import StatusTag from '@/components/StatusTag.vue'
import UserPicker from '@/components/UserPicker.vue'
import PartPicker from '@/views/bom/components/PartPicker.vue'
import GanttChart from './GanttChart.vue'
import ProjectForm from './ProjectForm.vue'
import TimesheetPanel from './TimesheetPanel.vue'

/** Plan of one project: breakdown with Gantt chart, team, deliverables and hours. */
const TYPES = { PHASE: '阶段', TASK: '任务', MILESTONE: '里程碑' }
const LIGHT = { GREEN: 'success', YELLOW: 'warning', RED: 'danger' }
const route = useRoute()
const router = useRouter()
const tab = ref(String(route.query.tab || 'plan'))
const choices = ref([])
const detail = ref(null)
const tasks = ref([])
const deliverables = ref([])
const busy = ref(false)
const form = ref(null)
const editProject = ref(false)
const report = ref(null)
const deps = ref(null)
const members = ref(null)
const delForm = ref(null)
const subForm = ref(null)

const id = computed(() => (route.query.id ? String(route.query.id) : ''))
const open = computed(() => ['DRAFT', 'ACTIVE', 'ON_HOLD'].includes(detail.value?.project.stateCode))
const canEdit = computed(() => !!detail.value?.canManage && open.value)
/** The breakdown as a flat list with depth, parents before their children. */
const rows = computed(() => {
  const byParent = new Map()
  for (const t of tasks.value) {
    const k = t.parentId || ''
    if (!byParent.has(k)) byParent.set(k, [])
    byParent.get(k).push(t)
  }
  const out = []
  const walk = (parent, depth) => {
    for (const t of byParent.get(parent) || []) {
      out.push({ ...t, depth })
      walk(t.id, depth + 1)
    }
  }
  walk('', 0)
  return out
})
const conflicts = computed(() => tasks.value.filter((t) => t.conflict && !['DONE', 'CANCELLED'].includes(t.stateCode)).length)
const work = computed(() => tasks.value.filter((t) => t.taskType !== 'PHASE'))

async function run(fn, message) {
  busy.value = true
  try {
    const r = await fn()
    if (message) ElMessage.success(message)
    return r ?? true
  } catch (e) {
    toastError(e)
    return null
  } finally {
    busy.value = false
  }
}
async function search(keyword) {
  try {
    choices.value = (await projectApi.page({ keyword: keyword || undefined, size: 30 })).records
  } catch {
    choices.value = []
  }
}
async function load() {
  detail.value = null
  tasks.value = []
  deliverables.value = []
  if (!id.value) return search('')
  await run(async () => {
    const [d, t, x] = await Promise.all([projectApi.detail(id.value), projectApi.tasks(id.value), projectApi.deliverables(id.value)])
    detail.value = d
    tasks.value = t
    deliverables.value = x
  })
}
/** Progress and light of the header follow from the tasks, so it is read again after each change. */
async function change(fn, message) {
  const list = await run(fn, message)
  if (!list) return false
  tasks.value = list
  const d = await run(() => projectApi.detail(id.value))
  if (d) detail.value = d
  return true
}

function edit(t, parentId) {
  form.value = t
    ? { ...t, assigneeId: t.assigneeId || '', planHours: Number(t.planHours) }
    : { id: null, parentId: parentId || null, name: '', taskType: 'TASK', assigneeId: '', planStart: null, planEnd: null, planHours: 0, description: '' }
}
async function saveTask() {
  const f = form.value
  if (await change(() => projectApi.saveTask(id.value, f.id, { ...f, assigneeId: f.assigneeId || null, parentId: f.parentId || null }), '已保存')) form.value = null
}
async function removeTask(t) {
  if (await ask(`删除「${t.name}」？`)) await change(() => projectApi.removeTask(id.value, t.id), '已删除')
}
async function ask(text) {
  try {
    await ElMessageBox.confirm(text, '请确认', { type: 'warning' })
    return true
  } catch {
    return false
  }
}
async function saveReport() {
  const r = report.value
  if (await change(() => projectApi.report(r.id, { progress: r.progress, stateCode: r.stateCode || null }), '已汇报')) report.value = null
}
async function saveDeps() {
  if (await change(() => projectApi.setPredecessors(id.value, deps.value.task.id, deps.value.list.filter((d) => d.predecessorId)), '已保存')) deps.value = null
}
const ACTIONS = {
  START: { label: '启动项目', type: 'primary' }, HOLD: { label: '暂停' }, RESUME: { label: '恢复', type: 'primary' },
  CLOSE: { label: '结项', type: 'success' }, CANCEL: { label: '取消项目', type: 'danger' }, DELETE: { label: '删除', type: 'danger' }
}
async function act(action) {
  if (!(await ask(`确定要${ACTIONS[action].label}吗？`))) return
  if (action === 'DELETE') {
    if (await run(() => projectApi.remove(id.value), '已删除')) router.push('/project')
    return
  }
  const d = await run(() => projectApi.transition(id.value, action), '已完成')
  if (d) load()
}
function editMembers() {
  members.value = detail.value.members.map((m) => ({ ...m }))
}
async function saveMembers() {
  const d = await run(() => projectApi.setMembers(id.value, members.value.filter((m) => m.userId)), '已保存')
  if (d) {
    detail.value = d
    members.value = null
  }
}
async function deliver(fn, message) {
  const list = await run(fn, message)
  if (list) deliverables.value = list
  return !!list
}
async function saveDeliverable() {
  const f = delForm.value
  if (await deliver(() => projectApi.saveDeliverable(id.value, f.id, { ...f, taskId: f.taskId || null }), '已保存')) delForm.value = null
}
async function submitDeliverable() {
  const f = subForm.value
  if (await deliver(() => projectApi.submitDeliverable(f.id, { targetType: f.targetType, targetId: f.targetId }), '已提交评审')) subForm.value = null
}
async function review(d, approve) {
  let comment
  try {
    comment = (await ElMessageBox.prompt(approve ? '评审意见（可不填）' : '退回原因', approve ? '通过' : '退回', { inputType: 'textarea', inputValidator: (v) => approve || !!v?.trim() || '必填' })).value
  } catch {
    return
  }
  await deliver(() => projectApi.reviewDeliverable(d.id, approve, comment || undefined), '已评审')
}

watch(id, load)
watch(() => route.query.tab, (t) => t && (tab.value = String(t)))
onMounted(load)
</script>

<template>
  <div class="plm-page" data-test="project-plan">
    <template v-if="!id">
      <PageHeader title="项目计划与工时" subtitle="选一个项目查看计划，或直接填写我的工时。" />
      <el-select filterable remote :remote-method="search" placeholder="搜索并选择项目" style="width: 360px; margin-bottom: 16px" @change="(v) => router.push({ path: '/project/plan', query: { id: v } })"><el-option v-for="p in choices" :key="p.id" :label="`${p.projectNo} ${p.name}`" :value="p.id" /></el-select>
      <TimesheetPanel />
    </template>
    <template v-else-if="detail">
      <PageHeader :title="detail.project.name" back="项目清单" @back="router.push('/project')">
        <template #status><StatusTag domain="project" :code="detail.project.stateCode" /><el-tag v-if="detail.project.light" :type="LIGHT[detail.project.light]" size="small" effect="dark" style="margin-left: 6px" data-test="light">{{ detail.project.lightReason }}</el-tag></template>
        <template #subtitle><span class="plm-mono">{{ detail.project.projectNo }}</span>　经理 {{ detail.project.managerName }}　计划 {{ detail.project.planStart || '—' }} ~ {{ detail.project.planEnd || '—' }}　工时 {{ detail.project.approvedHours }} / {{ detail.project.planHours }}
          <template v-if="detail.project.rootPartId">　产品 <router-link class="plm-link plm-mono" :to="`/parts/${detail.project.rootPartId}`">{{ detail.project.rootPartNumber }}</router-link></template></template>
        <template #actions>
          <el-button v-if="detail.actions.includes('EDIT')" @click="editProject = true">编辑</el-button>
          <el-button v-for="a in detail.actions.filter((x) => ACTIONS[x])" :key="a" :type="ACTIONS[a].type" :loading="busy" :data-test="'prj-' + a" @click="act(a)">{{ ACTIONS[a].label }}</el-button>
        </template>
      </PageHeader>
      <el-progress :percentage="detail.project.progress" :stroke-width="10" style="max-width: 480px; margin-bottom: 8px" />
      <el-tabs v-model="tab">
        <el-tab-pane label="计划" name="plan">
          <el-alert v-if="conflicts" type="warning" show-icon :closable="false" style="margin-bottom: 8px">
            <template #title>有 {{ conflicts }} 个任务的计划早于前置任务完成 <el-button v-if="canEdit" size="small" data-test="reschedule" @click="change(() => projectApi.reschedule(id), '已顺延')">按前后置顺延</el-button></template>
          </el-alert>
          <div v-if="canEdit" class="bar"><el-button size="small" type="primary" data-test="task-new" @click="edit(null)">加任务</el-button></div>
          <div class="plan">
            <table class="wbs">
              <thead><tr><th>任务</th><th>负责人</th><th>进度</th><th>操作</th></tr></thead>
              <tbody>
                <tr v-for="t in rows" :key="t.id" :data-task="t.name">
                  <td :style="{ paddingLeft: 8 + t.depth * 16 + 'px' }" :title="t.name"><div class="name" :class="{ phase: t.taskType === 'PHASE', gone: t.stateCode === 'CANCELLED' }"><span v-if="t.taskType === 'MILESTONE'">◆ </span>{{ t.name }}</div></td>
                  <td>{{ t.assigneeName || (t.taskType === 'PHASE' ? '' : '未指派') }}</td>
                  <td :class="{ late: t.overdue }">{{ t.progress }}%{{ t.overdue ? ' 逾期' : '' }}</td>
                  <td>
                    <el-button v-if="t.canReport" link size="small" type="primary" @click="report = { id: t.id, name: t.name, progress: t.progress, stateCode: '' }">汇报</el-button>
                    <el-dropdown v-if="canEdit" trigger="click" @command="(c) => c()">
                      <el-button link size="small">更多</el-button>
                      <template #dropdown><el-dropdown-menu>
                        <el-dropdown-item :command="() => edit(t)">编辑</el-dropdown-item>
                        <el-dropdown-item v-if="t.taskType === 'PHASE'" :command="() => edit(null, t.id)">在下面加任务</el-dropdown-item>
                        <el-dropdown-item v-else :command="() => (deps = { task: t, list: t.predecessors.map((p) => ({ ...p })) })">前置任务</el-dropdown-item>
                        <el-dropdown-item :command="() => removeTask(t)">删除</el-dropdown-item>
                      </el-dropdown-menu></template>
                    </el-dropdown>
                  </td>
                </tr>
              </tbody>
            </table>
            <GanttChart :rows="rows" @pick="(t) => canEdit && edit(t)" />
          </div>
          <p v-if="!rows.length" class="plm-dim">还没有任务。可以先建阶段，再在阶段下加任务。</p>
          <p v-else class="plm-dim">橙色是关键任务：它晚一天，项目就晚一天。红色是逾期，绿色是已完成，◆ 是里程碑，虚线是今天。</p>
        </el-tab-pane>
        <el-tab-pane :label="`输出物 ${deliverables.length}`" name="deliverables">
          <div v-if="canEdit" class="bar"><el-button size="small" type="primary" data-test="del-new" @click="delForm = { id: null, name: '', taskId: '', required: true }">加输出物</el-button></div>
          <el-table :data="deliverables" size="small" border empty-text="还没有输出物">
            <el-table-column prop="name" label="输出物" min-width="160" /><el-table-column label="所属任务" min-width="130"><template #default="{ row }">{{ row.taskName || '整个项目' }}</template></el-table-column>
            <el-table-column label="必交" width="60"><template #default="{ row }">{{ row.required ? '是' : '否' }}</template></el-table-column>
            <el-table-column label="状态" width="85"><template #default="{ row }"><StatusTag domain="deliverable" :code="row.stateCode" /></template></el-table-column>
            <el-table-column label="提交内容" min-width="200"><template #default="{ row }"><router-link v-if="row.targetCode" class="plm-link" :to="row.targetType === 'DOC' ? `/doc/${row.targetId}` : `/parts/${row.targetId}`"><span class="plm-mono">{{ row.targetCode }}</span> {{ row.targetName }}</router-link><span v-else-if="row.targetState" class="plm-dim">{{ row.targetState === 'HIDDEN' ? '你没有权限查看' : '已被删除' }}</span></template></el-table-column>
            <el-table-column label="提交 / 评审" min-width="160"><template #default="{ row }">{{ row.submittedByName }}<template v-if="row.reviewedByName"> / {{ row.reviewedByName }}</template><div v-if="row.reviewComment" class="plm-dim">{{ row.reviewComment }}</div></template></el-table-column>
            <el-table-column label="操作" width="170"><template #default="{ row }">
              <el-button v-if="row.canSubmit" link size="small" type="primary" @click="subForm = { id: row.id, name: row.name, targetType: 'DOC', targetId: '' }">提交</el-button>
              <template v-if="row.canReview"><el-button link size="small" type="success" @click="review(row, true)">通过</el-button><el-button link size="small" type="danger" @click="review(row, false)">退回</el-button></template>
              <template v-if="canEdit && ['PENDING', 'REJECTED'].includes(row.stateCode)"><el-button link size="small" @click="delForm = { id: row.id, name: row.name, taskId: row.taskId || '', required: row.required }">编辑</el-button><el-button link size="small" type="danger" @click="ask(`删除「${row.name}」？`).then((ok) => ok && deliver(() => projectApi.removeDeliverable(id, row.id), '已删除'))">删除</el-button></template>
            </template></el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="工时" name="hours" lazy><TimesheetPanel :project-id="id" :tasks="work" :can-manage="detail.canManage" /></el-tab-pane>
        <el-tab-pane :label="`成员 ${detail.members.length}`" name="members">
          <el-button v-if="canEdit" size="small" type="primary" style="margin-bottom: 8px" @click="editMembers">编辑成员</el-button>
          <el-table :data="detail.members" size="small" border empty-text="还没有成员，指派任务时会自动加入" style="max-width: 560px"><el-table-column prop="name" label="姓名" /><el-table-column prop="role" label="角色" /></el-table>
        </el-tab-pane>
      </el-tabs>

      <ProjectForm v-model="editProject" :project="detail.project" @saved="load" />
      <el-dialog :model-value="!!form" :title="form?.id ? '编辑任务' : '加任务'" width="560px" @close="form = null">
        <el-form v-if="form" label-width="90px">
          <el-form-item label="类型"><el-radio-group v-model="form.taskType"><el-radio v-for="(l, k) in TYPES" :key="k" :value="k">{{ l }}</el-radio></el-radio-group></el-form-item>
          <el-form-item label="名称" required><el-input v-model="form.name" maxlength="200" data-test="task-name" /></el-form-item>
          <el-form-item label="所属阶段"><el-select v-model="form.parentId" clearable placeholder="顶层"><el-option v-for="p in rows.filter((x) => x.taskType === 'PHASE' && x.id !== form.id)" :key="p.id" :label="'　'.repeat(p.depth) + p.name" :value="p.id" /></el-select></el-form-item>
          <template v-if="form.taskType !== 'PHASE'">
            <el-form-item label="负责人"><UserPicker v-model="form.assigneeId" :name="form.assigneeName" /></el-form-item>
            <el-form-item v-if="form.taskType === 'TASK'" label="计划开始"><el-date-picker v-model="form.planStart" value-format="YYYY-MM-DD" /></el-form-item>
            <el-form-item :label="form.taskType === 'TASK' ? '计划结束' : '日期'"><el-date-picker v-model="form.planEnd" value-format="YYYY-MM-DD" /></el-form-item>
            <el-form-item v-if="form.taskType === 'TASK'" label="计划工时"><el-input-number v-model="form.planHours" :min="0" :precision="1" /></el-form-item>
          </template>
          <p v-else class="plm-dim">阶段的日期、进度和工时由下面的任务汇总。</p>
          <el-form-item label="说明"><el-input v-model="form.description" type="textarea" :rows="2" maxlength="2000" /></el-form-item>
        </el-form>
        <template #footer><el-button @click="form = null">取消</el-button><el-button type="primary" :loading="busy" data-test="task-save" @click="saveTask">保存</el-button></template>
      </el-dialog>
      <el-dialog :model-value="!!report" :title="`汇报：${report?.name}`" width="460px" @close="report = null">
        <el-form v-if="report" label-width="70px">
          <el-form-item label="进度"><el-slider v-model="report.progress" show-input :step="5" /></el-form-item>
          <el-form-item label="状态"><el-select v-model="report.stateCode"><el-option label="按进度自动判断" value="" /><el-option label="进行中" value="DOING" /><el-option label="已完成" value="DONE" /><el-option v-if="detail.canManage" label="取消任务" value="CANCELLED" /></el-select></el-form-item>
        </el-form>
        <template #footer><el-button @click="report = null">取消</el-button><el-button type="primary" :loading="busy" @click="saveReport">提交</el-button></template>
      </el-dialog>
      <el-dialog :model-value="!!deps" :title="`前置任务：${deps?.task.name}`" width="560px" @close="deps = null">
        <template v-if="deps">
          <p class="plm-dim">前置任务完成后才能开始。间隔天数可以是负数，表示允许重叠。</p>
          <div v-for="(d, i) in deps.list" :key="i" class="bar"><el-select v-model="d.predecessorId" filterable style="width: 280px"><el-option v-for="t in work.filter((x) => x.id !== deps.task.id)" :key="t.id" :label="t.name" :value="t.id" /></el-select><el-input-number v-model="d.lagDays" :precision="0" :min="-365" :max="365" /><el-button link type="danger" @click="deps.list.splice(i, 1)">移除</el-button></div>
          <el-button size="small" @click="deps.list.push({ predecessorId: '', lagDays: 0 })">加前置任务</el-button>
        </template>
        <template #footer><el-button @click="deps = null">取消</el-button><el-button type="primary" :loading="busy" @click="saveDeps">保存</el-button></template>
      </el-dialog>
      <el-dialog :model-value="!!members" title="项目成员" width="560px" @close="members = null">
        <template v-if="members">
          <div v-for="(m, i) in members" :key="i" class="bar"><div style="width: 220px"><UserPicker v-model="m.userId" :name="m.name" /></div><el-input v-model="m.role" placeholder="角色，如 机械设计" maxlength="50" style="width: 180px" /><el-button link type="danger" @click="members.splice(i, 1)">移除</el-button></div>
          <el-button size="small" @click="members.push({ userId: '', role: '' })">加成员</el-button>
        </template>
        <template #footer><el-button @click="members = null">取消</el-button><el-button type="primary" :loading="busy" @click="saveMembers">保存</el-button></template>
      </el-dialog>
      <el-dialog :model-value="!!delForm" title="输出物" width="500px" @close="delForm = null">
        <el-form v-if="delForm" label-width="80px">
          <el-form-item label="名称" required><el-input v-model="delForm.name" maxlength="200" data-test="del-name" /></el-form-item>
          <el-form-item label="所属任务"><el-select v-model="delForm.taskId" clearable placeholder="整个项目"><el-option v-for="t in work" :key="t.id" :label="t.name" :value="t.id" /></el-select></el-form-item>
          <el-form-item label="必交"><el-switch v-model="delForm.required" /><span class="plm-dim" style="margin-left: 8px">必交的没通过，任务和项目都不能完成</span></el-form-item>
        </el-form>
        <template #footer><el-button @click="delForm = null">取消</el-button><el-button type="primary" :loading="busy" data-test="del-save" @click="saveDeliverable">保存</el-button></template>
      </el-dialog>
      <el-dialog :model-value="!!subForm" :title="`提交：${subForm?.name}`" width="500px" @close="subForm = null">
        <el-form v-if="subForm" label-width="80px">
          <el-form-item label="类型"><el-radio-group v-model="subForm.targetType" @change="subForm.targetId = ''"><el-radio value="DOC">文档</el-radio><el-radio value="PART">物料</el-radio></el-radio-group></el-form-item>
          <el-form-item label="对象" required><DocPicker v-if="subForm.targetType === 'DOC'" v-model="subForm.targetId" /><PartPicker v-else v-model="subForm.targetId" /></el-form-item>
        </el-form>
        <template #footer><el-button @click="subForm = null">取消</el-button><el-button type="primary" :loading="busy" @click="submitDeliverable">提交评审</el-button></template>
      </el-dialog>
    </template>
  </div>
</template>

<style scoped>
.bar { display: flex; gap: 8px; align-items: center; margin-bottom: 8px; }
.plan { display: grid; grid-template-columns: 460px minmax(0, 1fr); border: 1px solid var(--plm-border); }
.wbs { border-collapse: collapse; table-layout: fixed; width: 460px; border-right: 1px solid var(--plm-border); font-size: 13px; }
.wbs th, .wbs td { height: 34px; padding: 0 8px; border-bottom: 1px solid var(--plm-border); text-align: left; overflow: hidden; white-space: nowrap; box-sizing: border-box; }
.wbs th:nth-child(1) { width: 180px; } .wbs th:nth-child(2) { width: 90px; } .wbs th:nth-child(3) { width: 85px; }
.name { overflow: hidden; text-overflow: ellipsis; }
.phase { font-weight: 600; }
.gone { text-decoration: line-through; color: var(--plm-text-3); }
.late { color: var(--el-color-danger); }
@media (max-width: 1000px) { .plan { grid-template-columns: minmax(0, 1fr); } }
</style>
