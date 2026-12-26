<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { qualityApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import StatusTag from '@/components/StatusTag.vue'
import UserPicker from '@/components/UserPicker.vue'
import PartPicker from '@/views/bom/components/PartPicker.vue'
import { fmtTime } from '@/utils/labels'

/** Quality issues, inspection results, and tracing a defect to the assemblies it reaches. */
const SOURCES = { CUSTOMER: '客户投诉', SUPPLIER: '供应商', INCOMING: '来料检验', PROCESS: '制程', INTERNAL: '内部发现' }
const INSPECTIONS = { INCOMING: '来料', PROCESS: '制程', FINAL: '成品', FIRST_ARTICLE: '首件' }
const SEVERITIES = { LOW: '低', MEDIUM: '中', HIGH: '高', CRITICAL: '严重' }
const route = useRoute()
const tab = ref('issues')
const query = reactive({ keyword: '', state: 'OPEN_ALL', severity: '', mine: false, current: 1, size: 20 })
const rows = ref([])
const total = ref(0)
const summary = ref(null)
const loading = ref(false)
const busy = ref(false)
const dialog = ref(false)
const form = ref({})
const detail = ref(null)
const drawer = ref(false)

const iq = reactive({ keyword: '', result: '', current: 1, size: 20 })
const inspections = ref([])
const itotal = ref(0)
const idialog = ref(false)
const iform = ref({})
const tracePart = ref(null)
const trace = ref(null)

async function run(work, message) {
  busy.value = true
  try {
    const r = await work()
    if (message) ElMessage.success(message)
    return r ?? true
  } catch (e) {
    toastError(e)
    return null
  } finally {
    busy.value = false
  }
}
async function load() {
  loading.value = true
  try {
    const [r, s] = await Promise.all([
      qualityApi.page({ ...query, keyword: query.keyword || undefined, state: query.state || undefined, severity: query.severity || undefined }),
      qualityApi.summary()
    ])
    rows.value = r.records
    total.value = r.total
    summary.value = s
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}
function reload() {
  query.current = 1
  load()
}
async function loadInspections() {
  await run(async () => {
    const r = await qualityApi.inspections({ ...iq, keyword: iq.keyword || undefined, result: iq.result || undefined })
    inspections.value = r.records
    itotal.value = r.total
  })
}
async function open(id) {
  const d = await run(() => qualityApi.detail(id))
  if (d) {
    detail.value = d
    drawer.value = true
  }
}
function edit(i) {
  form.value = i ? { ...i, assigneeId: i.assigneeId || '' } : { title: '', sourceType: 'INTERNAL', severity: 'MEDIUM', description: '', partId: null, batchNo: '', defectQty: null, foundDate: null, assigneeId: '', dueDate: null, externalRef: '', externalUrl: '' }
  dialog.value = true
}
async function save() {
  const d = await run(() => qualityApi.save(form.value.id, { ...form.value, assigneeId: form.value.assigneeId || null }), '已保存')
  if (d) {
    dialog.value = false
    detail.value = d
    drawer.value = true
    load()
  }
}
const STEPS = {
  START: { label: '开始分析' }, CAUSE: { label: '填写根本原因', prompt: '根本原因' }, ACTION: { label: '填写整改措施', prompt: '采取了什么措施' },
  PASS: { label: '验证通过并关闭', prompt: '怎么验证的、结论是什么', type: 'success' }, FAIL: { label: '验证未通过', prompt: '未通过的原因', type: 'danger' },
  CANCEL: { label: '取消问题单', prompt: '取消原因', type: 'danger' }
}
const steps = computed(() => (detail.value?.actions || []).filter((a) => STEPS[a]))
async function step(action) {
  let text
  if (STEPS[action].prompt) {
    try {
      text = (await ElMessageBox.prompt(STEPS[action].prompt, STEPS[action].label, { inputType: 'textarea', inputValidator: (v) => !!v?.trim() || '必填' })).value
    } catch {
      return
    }
  }
  const d = await run(() => qualityApi.transition(detail.value.issue.id, action, text), '已完成')
  if (d) {
    detail.value = d
    load()
  }
}
async function toChange() {
  try {
    await ElMessageBox.confirm('会新建一条变更问题，把描述、原因和措施带过去，之后可以纳入变更申请。', '转变更问题')
  } catch {
    return
  }
  const d = await run(() => qualityApi.requestChange(detail.value.issue.id), '已转为变更问题')
  if (d) detail.value = d
}
function editInspection(i, issue) {
  iform.value = i ? { ...i } : { inspectionNo: '', inspectionType: 'PROCESS', partId: issue?.partId || null, issueId: issue?.id || null, issueNo: issue?.issueNo, batchNo: issue?.batchNo || '', result: issue ? 'FAIL' : 'PASS', inspectedQty: null, defectQty: null, inspectedOn: null, externalUrl: '', remark: '' }
  idialog.value = true
}
async function saveInspection() {
  if (await run(() => qualityApi.saveInspection(iform.value.id, iform.value), '已保存')) {
    idialog.value = false
    loadInspections()
    if (drawer.value) open(detail.value.issue.id)
  }
}
async function removeInspection(i) {
  try {
    await ElMessageBox.confirm(`删除检验结果 ${i.inspectionNo}？`, '删除', { type: 'warning' })
  } catch {
    return
  }
  if (await run(() => qualityApi.removeInspection(i.id), '已删除')) loadInspections()
}
async function runTrace(id) {
  trace.value = id ? await run(() => qualityApi.trace(id)) : null
}
function traceOf(i) {
  drawer.value = false
  tab.value = 'trace'
  tracePart.value = i.partId
  runTrace(i.partId)
}

watch(tab, (t) => t === 'inspections' && loadInspections())
watch(() => route.query.id, (id) => id && open(String(id)))
onMounted(() => {
  load()
  if (route.query.id) open(String(route.query.id))
})
</script>

<template>
  <div class="plm-page" data-test="quality">
    <PageHeader title="质量问题" subtitle="问题从发现、分析、整改到验证关闭，必要时转成设计变更。检验结果在这里登记并链接到外部质量系统的报告。" />
    <el-tabs v-model="tab">
      <el-tab-pane label="问题单" name="issues">
        <p v-if="summary">未关闭 <b>{{ summary.open }}</b>　逾期 <b :class="{ late: summary.overdue }">{{ summary.overdue }}</b>　高和严重 <b>{{ summary.critical }}</b>　近 30 天关闭 <b>{{ summary.closedLast30Days }}</b></p>
        <div class="bar">
          <el-input v-model="query.keyword" placeholder="单号 / 标题 / 批次 / 外部单号" clearable style="width: 240px" @keyup.enter="reload" @clear="reload" />
          <el-select v-model="query.state" style="width: 130px" @change="reload"><el-option label="未关闭" value="OPEN_ALL" /><el-option label="全部状态" value="" /><el-option label="待处理" value="OPEN" /><el-option label="分析中" value="ANALYZING" /><el-option label="整改中" value="ACTION" /><el-option label="待验证" value="VERIFYING" /><el-option label="已关闭" value="CLOSED" /><el-option label="已取消" value="CANCELLED" /></el-select>
          <el-select v-model="query.severity" clearable placeholder="严重程度" style="width: 120px" @change="reload"><el-option v-for="(l, k) in SEVERITIES" :key="k" :label="l" :value="k" /></el-select>
          <el-checkbox v-model="query.mine" @change="reload">只看我负责的</el-checkbox>
          <span style="flex: 1" /><el-button type="primary" data-test="q-new" @click="edit(null)">登记问题</el-button>
        </div>
        <el-table v-loading="loading" :data="rows" size="small" border empty-text="没有质量问题">
          <el-table-column label="单号" width="150"><template #default="{ row }"><a class="plm-link plm-mono" @click="open(row.id)">{{ row.issueNo }}</a></template></el-table-column>
          <el-table-column prop="title" label="标题" min-width="200" show-overflow-tooltip />
          <el-table-column label="严重程度" width="85"><template #default="{ row }"><StatusTag domain="severity" :code="row.severity" /></template></el-table-column>
          <el-table-column label="状态" width="90"><template #default="{ row }"><StatusTag domain="quality" :code="row.stateCode" /></template></el-table-column>
          <el-table-column label="来源" width="90"><template #default="{ row }">{{ SOURCES[row.sourceType] }}</template></el-table-column>
          <el-table-column label="物料" min-width="180"><template #default="{ row }"><template v-if="row.partId"><span class="plm-mono">{{ row.partNumber }}</span> {{ row.partName }}</template></template></el-table-column>
          <el-table-column prop="assigneeName" label="负责人" width="100" />
          <el-table-column label="期限" width="105"><template #default="{ row }"><span :class="{ late: row.overdue }">{{ row.dueDate || '—' }}</span></template></el-table-column>
        </el-table>
        <el-pagination v-model:current-page="query.current" :page-size="query.size" :total="total" layout="total, prev, pager, next" style="margin-top: 12px" @current-change="load" />
      </el-tab-pane>
      <el-tab-pane label="检验结果" name="inspections">
        <div class="bar">
          <el-input v-model="iq.keyword" placeholder="检验单号 / 批次" clearable style="width: 220px" @keyup.enter="iq.current = 1; loadInspections()" />
          <el-select v-model="iq.result" clearable placeholder="结论" style="width: 120px" @change="iq.current = 1; loadInspections()"><el-option label="合格" value="PASS" /><el-option label="不合格" value="FAIL" /><el-option label="让步接收" value="CONCESSION" /></el-select>
          <span style="flex: 1" /><el-button type="primary" @click="editInspection(null)">登记检验结果</el-button>
        </div>
        <el-table :data="inspections" size="small" border empty-text="没有检验结果">
          <el-table-column label="检验单号" min-width="150"><template #default="{ row }"><a v-if="row.externalUrl" class="plm-link plm-mono" :href="row.externalUrl" target="_blank" rel="noopener noreferrer">{{ row.inspectionNo }}</a><span v-else class="plm-mono">{{ row.inspectionNo }}</span></template></el-table-column>
          <el-table-column label="类型" width="70"><template #default="{ row }">{{ INSPECTIONS[row.inspectionType] }}</template></el-table-column>
          <el-table-column label="物料" min-width="190"><template #default="{ row }"><span class="plm-mono">{{ row.partNumber }}</span> {{ row.partName }}</template></el-table-column>
          <el-table-column prop="batchNo" label="批次" width="120" />
          <el-table-column label="结论" width="90"><template #default="{ row }"><StatusTag domain="inspection" :code="row.result" /></template></el-table-column>
          <el-table-column label="不良 / 检验" width="100"><template #default="{ row }">{{ row.defectQty ?? '—' }} / {{ row.inspectedQty ?? '—' }}</template></el-table-column>
          <el-table-column prop="inspectedOn" label="日期" width="105" />
          <el-table-column label="问题单" width="140"><template #default="{ row }"><a v-if="row.issueId" class="plm-link plm-mono" @click="open(row.issueId)">{{ row.issueNo }}</a></template></el-table-column>
          <el-table-column label="操作" width="110"><template #default="{ row }"><el-button link size="small" @click="editInspection(row)">编辑</el-button><el-button link size="small" type="danger" @click="removeInspection(row)">删除</el-button></template></el-table-column>
        </el-table>
        <el-pagination v-model:current-page="iq.current" :page-size="iq.size" :total="itotal" layout="total, prev, pager, next" style="margin-top: 12px" @current-change="loadInspections" />
      </el-tab-pane>
      <el-tab-pane label="追溯" name="trace">
        <div style="width: 420px"><PartPicker v-model="tracePart" placeholder="选择有问题的物料" @change="(p) => runTrace(p?.id)" /></div>
        <template v-if="trace">
          <h3>用到 {{ trace.partNumber }} {{ trace.partName }} 的上级（{{ trace.usedBy.length }}）</h3>
          <p v-if="trace.usedByNote" class="plm-dim">{{ trace.usedByNote }}</p>
          <el-table :data="trace.usedBy" size="small" max-height="320" empty-text="没有 BOM 用到这个物料">
            <el-table-column label="层数" width="60" prop="depth" /><el-table-column label="上级物料" min-width="220"><template #default="{ row }"><router-link class="plm-link plm-mono" :to="`/parts/${row.ancestorPartId}`">{{ row.ancestorPartNumber }}</router-link> {{ row.ancestorPartName }}</template></el-table-column>
            <el-table-column prop="parentRevision" label="版本" width="70" /><el-table-column label="状态" width="90"><template #default="{ row }"><StatusTag domain="bom" :code="row.stateCode" /></template></el-table-column>
          </el-table>
          <h3>质量问题（{{ trace.issues.length }}）</h3>
          <p v-for="i in trace.issues" :key="i.id"><a class="plm-link plm-mono" @click="open(i.id)">{{ i.issueNo }}</a> {{ i.title }} <StatusTag domain="quality" :code="i.stateCode" /> <span class="plm-dim">批次 {{ i.batchNo || '—' }}</span></p>
          <h3>检验结果（{{ trace.inspections.length }}）</h3>
          <p v-for="i in trace.inspections" :key="i.id"><span class="plm-mono">{{ i.inspectionNo }}</span> {{ i.inspectedOn }} <StatusTag domain="inspection" :code="i.result" /> <span class="plm-dim">批次 {{ i.batchNo || '—' }}</span></p>
        </template>
      </el-tab-pane>
    </el-tabs>

    <el-drawer v-model="drawer" size="640px" :title="detail?.issue.issueNo">
      <template v-if="detail">
        <h3 style="margin-top: 0">{{ detail.issue.title }}</h3>
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="状态"><StatusTag domain="quality" :code="detail.issue.stateCode" /></el-descriptions-item>
          <el-descriptions-item label="严重程度"><StatusTag domain="severity" :code="detail.issue.severity" /></el-descriptions-item>
          <el-descriptions-item label="来源">{{ SOURCES[detail.issue.sourceType] }}</el-descriptions-item>
          <el-descriptions-item label="发现日期">{{ detail.issue.foundDate }}</el-descriptions-item>
          <el-descriptions-item label="物料" :span="2"><template v-if="detail.issue.partId"><router-link class="plm-link plm-mono" :to="`/parts/${detail.issue.partId}`">{{ detail.issue.partNumber }}</router-link> {{ detail.issue.partName }}，发现时版本 {{ detail.issue.partRevision }} <el-button link size="small" type="primary" @click="traceOf(detail.issue)">追溯</el-button></template><span v-else>—</span></el-descriptions-item>
          <el-descriptions-item label="批次">{{ detail.issue.batchNo || '—' }}</el-descriptions-item>
          <el-descriptions-item label="不良数量">{{ detail.issue.defectQty ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="负责人">{{ detail.issue.assigneeName || '未指派' }}</el-descriptions-item>
          <el-descriptions-item label="期限"><span :class="{ late: detail.issue.overdue }">{{ detail.issue.dueDate || '—' }}</span></el-descriptions-item>
          <el-descriptions-item label="外部单号"><a v-if="detail.issue.externalUrl" class="plm-link" :href="detail.issue.externalUrl" target="_blank" rel="noopener noreferrer">{{ detail.issue.externalRef || '打开' }}</a><span v-else>{{ detail.issue.externalRef || '—' }}</span></el-descriptions-item>
          <el-descriptions-item label="变更问题"><router-link v-if="detail.issue.changeIssueId" class="plm-link plm-mono" to="/change/issues">{{ detail.issue.changeIssueNo }}</router-link><span v-else>—</span></el-descriptions-item>
          <el-descriptions-item label="描述" :span="2"><div class="text">{{ detail.issue.description }}</div></el-descriptions-item>
          <el-descriptions-item label="根本原因" :span="2"><div class="text">{{ detail.issue.cause || '—' }}</div></el-descriptions-item>
          <el-descriptions-item label="整改措施" :span="2"><div class="text">{{ detail.issue.action || '—' }}</div></el-descriptions-item>
          <el-descriptions-item label="验证" :span="2"><div class="text">{{ detail.issue.verification || '—' }}</div></el-descriptions-item>
        </el-descriptions>
        <p class="plm-dim">{{ detail.issue.createdByName }} {{ fmtTime(detail.issue.createdAt) }} 登记</p>
        <h3>相关检验结果 <el-button v-if="detail.issue.partId" size="small" @click="editInspection(null, detail.issue)">登记</el-button></h3>
        <p v-for="i in detail.inspections" :key="i.id"><span class="plm-mono">{{ i.inspectionNo }}</span> {{ i.inspectedOn }} <StatusTag domain="inspection" :code="i.result" /></p>
      </template>
      <template #footer>
        <el-button v-if="detail?.actions.includes('EDIT')" @click="edit(detail.issue)">编辑</el-button>
        <el-button v-if="detail?.actions.includes('REQUEST_CHANGE')" :loading="busy" data-test="q-change" @click="toChange">转变更问题</el-button>
        <el-button v-for="a in steps" :key="a" :type="STEPS[a].type || 'primary'" :loading="busy" :data-test="'q-' + a" @click="step(a)">{{ STEPS[a].label }}</el-button>
      </template>
    </el-drawer>

    <el-dialog v-model="dialog" :title="form.id ? '编辑问题单' : '登记质量问题'" width="680px">
      <el-form label-width="90px">
        <el-form-item label="标题" required><el-input v-model="form.title" maxlength="200" data-test="q-title" /></el-form-item>
        <el-form-item label="描述" required><el-input v-model="form.description" type="textarea" :rows="3" maxlength="5000" data-test="q-desc" /></el-form-item>
        <div class="grid">
          <el-form-item label="来源"><el-select v-model="form.sourceType"><el-option v-for="(l, k) in SOURCES" :key="k" :label="l" :value="k" /></el-select></el-form-item>
          <el-form-item label="严重程度"><el-select v-model="form.severity"><el-option v-for="(l, k) in SEVERITIES" :key="k" :label="l" :value="k" /></el-select></el-form-item>
          <el-form-item label="物料"><PartPicker v-model="form.partId" /></el-form-item>
          <el-form-item label="批次"><el-input v-model="form.batchNo" maxlength="100" placeholder="批次或序列号" /></el-form-item>
          <el-form-item label="不良数量"><el-input-number v-model="form.defectQty" :min="0" :controls="false" /></el-form-item>
          <el-form-item label="发现日期"><el-date-picker v-model="form.foundDate" value-format="YYYY-MM-DD" placeholder="默认今天" /></el-form-item>
          <el-form-item label="负责人"><UserPicker v-model="form.assigneeId" :name="form.assigneeName" /></el-form-item>
          <el-form-item label="期限"><el-date-picker v-model="form.dueDate" value-format="YYYY-MM-DD" /></el-form-item>
          <el-form-item label="外部单号"><el-input v-model="form.externalRef" maxlength="200" /></el-form-item>
          <el-form-item label="外部链接"><el-input v-model="form.externalUrl" placeholder="https://" /></el-form-item>
        </div>
      </el-form>
      <template #footer><el-button @click="dialog = false">取消</el-button><el-button type="primary" :loading="busy" data-test="q-save" @click="save">保存</el-button></template>
    </el-dialog>
    <el-dialog v-model="idialog" :title="iform.id ? '编辑检验结果' : '登记检验结果'" width="600px">
      <el-form label-width="90px">
        <el-form-item v-if="iform.issueNo" label="问题单">{{ iform.issueNo }}</el-form-item>
        <el-form-item label="检验单号" required><el-input v-model="iform.inspectionNo" maxlength="100" /></el-form-item>
        <el-form-item label="类型"><el-select v-model="iform.inspectionType"><el-option v-for="(l, k) in INSPECTIONS" :key="k" :label="l" :value="k" /></el-select></el-form-item>
        <el-form-item label="物料" required><PartPicker v-model="iform.partId" /></el-form-item>
        <el-form-item label="批次"><el-input v-model="iform.batchNo" maxlength="100" /></el-form-item>
        <el-form-item label="结论" required><el-radio-group v-model="iform.result"><el-radio value="PASS">合格</el-radio><el-radio value="FAIL">不合格</el-radio><el-radio value="CONCESSION">让步接收</el-radio></el-radio-group></el-form-item>
        <el-form-item label="检验 / 不良数"><el-input-number v-model="iform.inspectedQty" :min="0" :controls="false" />　<el-input-number v-model="iform.defectQty" :min="0" :controls="false" /></el-form-item>
        <el-form-item label="日期"><el-date-picker v-model="iform.inspectedOn" value-format="YYYY-MM-DD" placeholder="默认今天" /></el-form-item>
        <el-form-item label="报告链接"><el-input v-model="iform.externalUrl" placeholder="https://" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="iform.remark" maxlength="1000" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="idialog = false">取消</el-button><el-button type="primary" :loading="busy" @click="saveInspection">保存</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped>
.bar { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 12px; }
.grid { display: grid; grid-template-columns: 1fr 1fr; gap: 0 16px; }
.text { white-space: pre-wrap; word-break: break-word; }
.late { color: var(--el-color-danger); font-weight: 600; }
</style>
