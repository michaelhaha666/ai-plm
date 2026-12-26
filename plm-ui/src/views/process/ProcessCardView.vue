<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { processApi, processCardApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import StatusTag from '@/components/StatusTag.vue'
import UserPicker from '@/components/UserPicker.vue'
import { printHtml } from '@/utils/print'
import { fmtTime } from '@/utils/labels'
import { COLUMNS, cardHtml } from './cardHtml'

/** Process cards: made from a route, reviewed, handed to stations, printed. */
const TYPES = { ROUTE: '工艺过程卡', OPERATION: '工序卡' }
const route = useRoute()
const query = reactive({ keyword: '', state: '', current: 1, size: 20 })
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const busy = ref(false)
const templates = ref([])
const dialog = ref(false)
const form = ref({ routeCode: '', templateId: '', operationIds: [] })
const routes = ref([])
const operations = ref([])
const detail = ref(null)
const drawer = ref(false)
const issue = ref({ station: '', receiverId: '' })
const tplOpen = ref(false)
const tpl = ref(null)

const isOperation = computed(() => templates.value.find((t) => t.id === form.value.templateId)?.cardType === 'OPERATION')
const html = computed(() => (detail.value ? cardHtml(detail.value) : ''))

async function load() {
  loading.value = true
  try {
    const r = await processCardApi.page({ ...query, keyword: query.keyword || undefined, state: query.state || undefined })
    rows.value = r.records
    total.value = r.total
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
const loadTemplates = () => run(async () => {
  templates.value = await processCardApi.templates(true)
})

async function open(id) {
  const d = await run(() => processCardApi.detail(id))
  if (d) {
    detail.value = d
    drawer.value = true
  }
}
async function searchRoutes(keyword) {
  try {
    routes.value = (await processApi.page({ current: 1, size: 20, keyword: keyword || undefined })).records || []
  } catch {
    routes.value = []
  }
}
async function pickRoute(code) {
  form.value.operationIds = []
  operations.value = code ? (await run(() => processApi.detail(code)))?.operations || [] : []
}
function create() {
  form.value = { routeCode: '', templateId: templates.value.find((t) => t.enabled)?.id || '', operationIds: [] }
  operations.value = []
  dialog.value = true
}
async function generate() {
  const made = await run(() => processCardApi.generate(form.value))
  if (made) {
    dialog.value = false
    ElMessage.success(`已生成 ${made.length} 张卡片`)
    await load()
    if (made.length === 1) open(made[0].id)
  }
}

const ACTIONS = {
  SUBMIT: { label: '提交审核', type: 'primary' }, APPROVE: { label: '批准发布', type: 'success', prompt: '审核意见（可不填）' },
  REJECT: { label: '退回', type: 'danger', prompt: '退回原因', required: true }, OBSOLETE: { label: '作废', type: 'danger', prompt: '作废原因', required: true },
  DELETE: { label: '删除', type: 'danger' }
}
async function act(action) {
  const a = ACTIONS[action]
  let comment
  try {
    if (a.prompt) comment = (await ElMessageBox.prompt(a.prompt, a.label, { inputType: 'textarea', inputValidator: (v) => !a.required || !!v?.trim() || '必填' })).value
    if (action === 'DELETE') await ElMessageBox.confirm('删除这张草稿？', '删除', { type: 'warning' })
  } catch {
    return
  }
  const id = detail.value.header.id
  const d = await run(() => (action === 'DELETE' ? processCardApi.remove(id) : processCardApi.act(id, action.toLowerCase(), comment || undefined)), '已完成')
  if (d) {
    if (action === 'DELETE') drawer.value = false
    else detail.value = d
    load()
  }
}
async function hand(work) {
  const d = await run(work, '已完成')
  if (d) {
    detail.value = d
    issue.value = { station: '', receiverId: '' }
  }
}

function editTemplate(t) {
  tpl.value = t ? JSON.parse(JSON.stringify(t)) : { tplCode: '', name: '', cardType: 'ROUTE', enabled: true, layout: { title: '工艺过程卡', company: '', formNo: '', columns: ['opNo', 'opName', 'content'], signatures: ['编制', '审核', '批准'] } }
}
async function saveTemplate() {
  if (await run(() => processCardApi.saveTemplate(tpl.value.id, tpl.value), '已保存')) {
    tpl.value = null
    loadTemplates()
  }
}
async function removeTemplate(t) {
  try {
    await ElMessageBox.confirm(`删除模板「${t.name}」？`, '删除', { type: 'warning' })
  } catch {
    return
  }
  if (await run(() => processCardApi.removeTemplate(t.id), '已删除')) loadTemplates()
}

watch(() => route.query.id, (id) => id && open(String(id)))
onMounted(() => {
  load()
  loadTemplates()
  if (route.query.id) open(String(route.query.id))
})
</script>

<template>
  <div class="plm-page" data-test="process-card">
    <PageHeader title="工艺卡片与文档" subtitle="从工艺路线生成过程卡和工序卡，审核发布后下发到工位。卡片内容在生成时固定，路线以后改了要重新生成。">
      <template #actions><el-button @click="tplOpen = true">卡片模板</el-button><el-button type="primary" data-test="card-new" @click="create">生成卡片</el-button></template>
    </PageHeader>
    <div class="bar">
      <el-input v-model="query.keyword" placeholder="卡片编号 / 标题" clearable style="width: 240px" @keyup.enter="reload" @clear="reload" />
      <el-select v-model="query.state" clearable placeholder="状态" style="width: 120px" @change="reload"><el-option label="草稿" value="DRAFT" /><el-option label="审核中" value="REVIEWING" /><el-option label="已发布" value="RELEASED" /><el-option label="已作废" value="OBSOLETE" /></el-select>
    </div>
    <el-table v-loading="loading" :data="rows" size="small" border empty-text="还没有工艺卡片">
      <el-table-column label="编号" width="150"><template #default="{ row }"><a class="plm-link plm-mono" @click="open(row.id)">{{ row.cardNo }}</a></template></el-table-column>
      <el-table-column prop="title" label="标题" min-width="240" show-overflow-tooltip />
      <el-table-column label="版" width="50"><template #default="{ row }">{{ row.revisionNo }}</template></el-table-column>
      <el-table-column label="状态" width="90"><template #default="{ row }"><StatusTag domain="card" :code="row.stateCode" /></template></el-table-column>
      <el-table-column label="物料" width="150"><template #default="{ row }"><span class="plm-mono">{{ row.partNumber }}</span></template></el-table-column>
      <el-table-column prop="createdByName" label="编制" width="110" />
      <el-table-column label="批准" width="190"><template #default="{ row }">{{ row.approvedByName }} {{ row.approvedAt ? fmtTime(row.approvedAt) : '' }}</template></el-table-column>
    </el-table>
    <el-pagination v-model:current-page="query.current" :page-size="query.size" :total="total" layout="total, prev, pager, next" style="margin-top: 12px" @current-change="load" />

    <el-drawer v-model="drawer" size="70%" :title="detail?.header.cardNo">
      <template v-if="detail">
        <p><StatusTag domain="card" :code="detail.header.stateCode" /> {{ detail.header.title }} <span v-if="detail.header.reviewComment" class="plm-dim">　意见：{{ detail.header.reviewComment }}</span></p>
        <el-alert v-if="detail.outdated" type="warning" show-icon :closable="false" title="工艺路线在这张卡片生成之后改过，请重新生成" style="margin-bottom: 8px" />
        <iframe class="preview" sandbox="" :srcdoc="html" title="卡片预览" />
        <template v-if="detail.header.stateCode === 'RELEASED' || detail.issues.length">
          <h3>下发记录</h3>
          <div v-if="detail.actions.includes('ISSUE')" class="bar">
            <el-input v-model="issue.station" placeholder="接收工位，如 一车间 3 号线" maxlength="100" style="width: 240px" data-test="card-station" />
            <div style="width: 200px"><UserPicker v-model="issue.receiverId" placeholder="接收人" /></div>
            <el-button :loading="busy" @click="hand(() => processCardApi.issue(detail.header.id, issue))">下发</el-button>
          </div>
          <el-table :data="detail.issues" size="small" empty-text="还没有下发">
            <el-table-column prop="station" label="工位" min-width="140" /><el-table-column prop="receiverName" label="接收人" width="110" />
            <el-table-column label="状态" width="90"><template #default="{ row }"><StatusTag domain="cardIssue" :code="row.stateCode" /></template></el-table-column>
            <el-table-column label="下发" width="140"><template #default="{ row }">{{ fmtTime(row.issuedAt) }}</template></el-table-column>
            <el-table-column label="签收" width="140"><template #default="{ row }">{{ fmtTime(row.ackedAt) }}</template></el-table-column>
            <el-table-column label="操作" width="120"><template #default="{ row }">
              <el-button v-if="row.stateCode === 'ISSUED'" link size="small" type="primary" @click="hand(() => processCardApi.ack(row.id))">签收</el-button>
              <el-button v-if="row.stateCode !== 'RECALLED' && detail.actions.includes('ISSUE')" link size="small" type="danger" @click="hand(() => processCardApi.recall(row.id))">收回</el-button>
            </template></el-table-column>
          </el-table>
        </template>
      </template>
      <template #footer>
        <el-button @click="printHtml(html)">打印</el-button>
        <el-button v-for="a in (detail?.actions || []).filter((x) => ACTIONS[x])" :key="a" :type="ACTIONS[a].type" :loading="busy" :data-test="'card-' + a" @click="act(a)">{{ ACTIONS[a].label }}</el-button>
      </template>
    </el-drawer>

    <el-dialog v-model="dialog" title="生成工艺卡片" width="560px">
      <el-form label-width="90px">
        <el-form-item label="工艺路线" required><el-select v-model="form.routeCode" filterable remote :remote-method="searchRoutes" placeholder="搜索路线编码或名称" style="width: 100%" data-test="card-route" @visible-change="(v) => v && searchRoutes('')" @change="pickRoute"><el-option v-for="r in routes" :key="r.id" :label="`${r.routeCode} ${r.routeName}`" :value="r.routeCode" /></el-select></el-form-item>
        <el-form-item label="模板" required><el-select v-model="form.templateId" style="width: 100%"><el-option v-for="t in templates.filter((x) => x.enabled)" :key="t.id" :label="`${t.name}（${TYPES[t.cardType]}）`" :value="t.id" /></el-select></el-form-item>
        <el-form-item v-if="isOperation" label="工序"><el-select v-model="form.operationIds" multiple placeholder="不选 = 每道工序各一张" style="width: 100%"><el-option v-for="o in operations" :key="o.id" :label="`${o.opNo} ${o.opName}`" :value="String(o.id)" /></el-select></el-form-item>
      </el-form>
      <template #footer><el-button @click="dialog = false">取消</el-button><el-button type="primary" :loading="busy" data-test="card-generate" @click="generate">生成</el-button></template>
    </el-dialog>

    <el-dialog v-model="tplOpen" title="卡片模板" width="760px">
      <template v-if="!tpl">
        <el-table :data="templates" size="small">
          <el-table-column prop="name" label="名称" min-width="140" /><el-table-column label="类型" width="110"><template #default="{ row }">{{ TYPES[row.cardType] }}</template></el-table-column>
          <el-table-column label="列" min-width="240"><template #default="{ row }">{{ row.layout.columns.map((c) => COLUMNS[row.cardType][c]?.[0] || c).join('、') }}</template></el-table-column>
          <el-table-column label="启用" width="60"><template #default="{ row }">{{ row.enabled ? '是' : '否' }}</template></el-table-column>
          <el-table-column label="操作" width="110"><template #default="{ row }"><el-button link size="small" @click="editTemplate(row)">编辑</el-button><el-button link size="small" type="danger" @click="removeTemplate(row)">删除</el-button></template></el-table-column>
        </el-table>
        <el-button size="small" style="margin-top: 8px" @click="editTemplate(null)">新建模板</el-button>
      </template>
      <el-form v-else label-width="90px">
        <el-form-item label="编码" required><el-input v-model="tpl.tplCode" maxlength="64" /></el-form-item>
        <el-form-item label="名称" required><el-input v-model="tpl.name" maxlength="100" /></el-form-item>
        <el-form-item label="类型"><el-radio-group v-model="tpl.cardType" :disabled="!!tpl.id" @change="tpl.layout.columns = Object.keys(COLUMNS[tpl.cardType]).slice(0, 3)"><el-radio v-for="(l, k) in TYPES" :key="k" :value="k">{{ l }}</el-radio></el-radio-group></el-form-item>
        <el-form-item label="标题" required><el-input v-model="tpl.layout.title" maxlength="50" /></el-form-item>
        <el-form-item label="公司名称"><el-input v-model="tpl.layout.company" maxlength="100" /></el-form-item>
        <el-form-item label="表单号"><el-input v-model="tpl.layout.formNo" maxlength="50" /></el-form-item>
        <el-form-item label="列" required><el-select v-model="tpl.layout.columns" multiple style="width: 100%"><el-option v-for="(c, k) in COLUMNS[tpl.cardType]" :key="k" :label="c[0]" :value="k" /></el-select></el-form-item>
        <el-form-item label="签字栏"><el-select v-model="tpl.layout.signatures" multiple filterable allow-create default-first-option style="width: 100%"><el-option v-for="s in ['编制', '校对', '审核', '标准化', '会签', '批准']" :key="s" :label="s" :value="s" /></el-select></el-form-item>
        <el-form-item label="启用"><el-switch v-model="tpl.enabled" /></el-form-item>
        <el-button @click="tpl = null">返回</el-button><el-button type="primary" :loading="busy" @click="saveTemplate">保存</el-button>
      </el-form>
    </el-dialog>
  </div>
</template>

<style scoped>
.bar { display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 12px; }
.preview { width: 100%; height: 520px; border: 1px solid var(--plm-border); background: #fff; }
</style>
