<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { classificationApi, metaApi, partApplicationApi } from '@/api'
import { toastError } from '@/api/request'
import DynamicField from '@/components/DynamicField.vue'
import PageHeader from '@/components/PageHeader.vue'
import StatusTag from '@/components/StatusTag.vue'
import { fmtTime, sourceLabel } from '@/utils/labels'

/**
 * Part applications: people without the right to create parts ask for them, and approval creates them.
 * ADVANCE applications also give the number before the drawing is finished.
 */
const TYPES = { BASIC: '新增物料', ADVANCE: '提前申请编码' }
const route = useRoute()
const query = reactive({ scope: 'MINE', state: '', keyword: '', current: 1, size: 20 })
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const detail = ref(null)
const drawer = ref(false)
const busy = ref(false)
const dialog = ref(false)
const form = ref({ items: [] })
const types = ref([])
const units = ref([])
const classes = ref([])
const fieldsByType = reactive({})

async function load() {
  loading.value = true
  try {
    const r = await partApplicationApi.page({ ...query, state: query.state || undefined, keyword: query.keyword || undefined })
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

async function open(id) {
  try {
    detail.value = await partApplicationApi.detail(id)
    drawer.value = true
  } catch (e) {
    toastError(e)
  }
}

const newItem = () => ({ name: '', typeId: '', classificationId: '', unit: '', sourceType: 'MAKE', description: '', attributes: {} })

function edit(d) {
  form.value = d
    ? {
        id: d.header.id, appType: d.header.appType, title: d.header.title, reason: d.header.reason, needDate: d.header.needDate || '',
        items: d.items.map((i) => ({
          name: i.name, typeId: i.typeId, classificationId: i.classificationId || '', unit: i.unit || '', sourceType: i.sourceType || 'MAKE',
          description: i.description || '', attributes: { ...i.attributes }
        }))
      }
    : { id: null, appType: 'BASIC', title: '', reason: '', needDate: '', items: [newItem()] }
  form.value.items.forEach((i) => loadFields(i.typeId))
  dialog.value = true
}

async function loadFields(typeId) {
  if (!typeId || fieldsByType[typeId]) return
  try {
    fieldsByType[typeId] = (await metaApi.fieldsOf(typeId)) || []
  } catch (e) {
    toastError(e)
  }
}

async function save(submit) {
  busy.value = true
  try {
    const f = form.value
    let d = await partApplicationApi.save(f.id, {
      appType: f.appType, title: f.title, reason: f.reason, needDate: f.needDate || null,
      items: f.items.map((i) => ({ ...i, classificationId: i.classificationId || null, unit: i.unit || null }))
    })
    f.id = d.header.id // if submitting fails, saving again must not create a second application
    if (submit) d = await partApplicationApi.act(d.header.id, 'submit')
    detail.value = d
    dialog.value = false
    drawer.value = true
    ElMessage.success(submit ? '已提交审批' : '已保存草稿')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = false
  }
}

const ACTIONS = {
  SUBMIT: { label: '提交审批', type: 'primary' }, APPROVE: { label: '批准并建料', type: 'success', comment: '审批意见（可不填）' },
  REJECT: { label: '驳回', type: 'danger', comment: '驳回原因', required: true }, CANCEL: { label: '取消申请', type: '' }
}
const buttons = computed(() => (detail.value?.actions || []).filter((a) => ACTIONS[a]))

async function act(action) {
  const a = ACTIONS[action]
  let comment
  try {
    if (a.comment) {
      comment = (await ElMessageBox.prompt(a.comment, a.label, { inputType: 'textarea', inputValidator: (v) => !a.required || !!v?.trim() || '必填' })).value
    } else if (action === 'CANCEL') {
      await ElMessageBox.confirm('取消后不能恢复。', '取消申请', { type: 'warning' })
    }
  } catch {
    return
  }
  busy.value = true
  try {
    detail.value = await partApplicationApi.act(detail.value.header.id, action.toLowerCase(), comment || undefined)
    ElMessage.success('已完成')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = false
  }
}

function flatten(nodes, out = [], prefix = '') {
  for (const n of nodes || []) {
    out.push({ id: String(n.id), name: prefix + n.name })
    flatten(n.children, out, prefix + n.name + ' / ')
  }
  return out
}

watch(() => route.query.id, (id) => id && open(String(id)))
onMounted(async () => {
  load()
  if (route.query.id) open(String(route.query.id))
  const [t, u, c] = await Promise.allSettled([metaApi.listTypes(), metaApi.units(), classificationApi.tree()])
  if (t.status === 'fulfilled') types.value = (t.value || []).filter((x) => x.enabled !== false && x.rootTypeCode === 'PART' && x.typeCode !== 'PART')
  if (u.status === 'fulfilled') units.value = u.value || []
  if (c.status === 'fulfilled') classes.value = flatten(c.value)
})
</script>

<template>
  <div class="plm-page" data-test="part-application">
    <PageHeader title="物料申请单" subtitle="没有建料权限的人在这里申请，批准后自动建好物料并给出编码。">
      <template #actions><el-button type="primary" data-test="app-new" @click="edit(null)">新建申请</el-button></template>
    </PageHeader>
    <div class="bar">
      <el-radio-group v-model="query.scope" @change="reload"><el-radio-button value="MINE">我的申请</el-radio-button><el-radio-button value="TODO">待我审批</el-radio-button><el-radio-button value="ALL">全部</el-radio-button></el-radio-group>
      <el-select v-model="query.state" clearable placeholder="状态" style="width: 120px" @change="reload">
        <el-option label="草稿" value="DRAFT" /><el-option label="待审批" value="SUBMITTED" /><el-option label="已通过" value="APPROVED" /><el-option label="已驳回" value="REJECTED" /><el-option label="已取消" value="CANCELLED" />
      </el-select>
      <el-input v-model="query.keyword" placeholder="单号 / 标题" clearable style="width: 200px" @keyup.enter="reload" @clear="reload" />
    </div>
    <el-table v-loading="loading" :data="rows" size="small" border empty-text="没有申请单">
      <el-table-column label="单号" width="170"><template #default="{ row }"><a class="plm-link plm-mono" @click="open(row.id)">{{ row.appNo }}</a></template></el-table-column>
      <el-table-column prop="title" label="标题" min-width="200" show-overflow-tooltip />
      <el-table-column label="类型" width="120"><template #default="{ row }">{{ TYPES[row.appType] || row.appType }}</template></el-table-column>
      <el-table-column label="状态" width="90"><template #default="{ row }"><StatusTag domain="application" :code="row.stateCode" /></template></el-table-column>
      <el-table-column prop="itemCount" label="物料数" width="80" align="right" />
      <el-table-column prop="applicantName" label="申请人" width="110" />
      <el-table-column prop="needDate" label="需要日期" width="110" />
      <el-table-column label="提交时间" width="150"><template #default="{ row }">{{ fmtTime(row.submittedAt) }}</template></el-table-column>
    </el-table>
    <el-pagination v-model:current-page="query.current" :page-size="query.size" :total="total" layout="total, prev, pager, next" style="margin-top: 12px" @current-change="load" />

    <el-drawer v-model="drawer" size="720px" :title="detail?.header.appNo">
      <template v-if="detail">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="标题" :span="2">{{ detail.header.title }}</el-descriptions-item>
          <el-descriptions-item label="类型">{{ TYPES[detail.header.appType] }}</el-descriptions-item>
          <el-descriptions-item label="状态"><StatusTag domain="application" :code="detail.header.stateCode" /></el-descriptions-item>
          <el-descriptions-item label="申请人">{{ detail.header.applicantName }}</el-descriptions-item>
          <el-descriptions-item label="需要日期">{{ detail.header.needDate || '—' }}</el-descriptions-item>
          <el-descriptions-item label="申请原因" :span="2">{{ detail.header.reason }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.header.decidedByName" label="审批" :span="2">{{ detail.header.decidedByName }} {{ fmtTime(detail.header.decidedAt) }} {{ detail.header.decisionComment }}</el-descriptions-item>
        </el-descriptions>
        <div v-for="i in detail.items" :key="i.id" class="item">
          <div><b>{{ i.lineNo }}. {{ i.name }}</b> <span class="plm-dim">{{ i.typeName }} · {{ i.className || '未分类' }} · {{ i.unit || '默认单位' }} · {{ sourceLabel(i.sourceType) }}</span></div>
          <div v-if="Object.keys(i.attributes || {}).length" class="plm-dim">{{ Object.entries(i.attributes).map(([k, v]) => `${k}=${v}`).join('，') }}</div>
          <div v-if="i.description">{{ i.description }}</div>
          <div v-if="i.partId">已建料：<router-link class="plm-link plm-mono" :to="`/parts/${i.partId}`">{{ i.partNumber }}</router-link></div>
          <el-alert v-else-if="i.duplicates?.matches?.length" :type="i.duplicates.action === 'BLOCK' ? 'error' : 'warning'" :closable="false" show-icon
                    :title="`库里已有相同物料（规则：${i.duplicates.ruleName}）${i.duplicates.action === 'BLOCK' ? '，不能批准' : ''}`">
            <span v-for="m in i.duplicates.matches" :key="m.id" style="margin-right: 12px"><router-link class="plm-link plm-mono" :to="`/parts/${m.id}`">{{ m.partNumber }}</router-link> {{ m.name }}</span>
          </el-alert>
        </div>
      </template>
      <template #footer>
        <el-button v-if="detail?.actions.includes('EDIT')" @click="edit(detail)">编辑</el-button>
        <el-button v-for="a in buttons" :key="a" :type="ACTIONS[a].type" :loading="busy" :data-test="'app-' + a" @click="act(a)">{{ ACTIONS[a].label }}</el-button>
      </template>
    </el-drawer>

    <el-dialog v-model="dialog" :title="form.id ? '编辑申请' : '新建物料申请'" width="860px" top="5vh">
      <el-form label-width="90px">
        <el-form-item label="类型"><el-radio-group v-model="form.appType"><el-radio v-for="(l, k) in TYPES" :key="k" :value="k">{{ l }}</el-radio></el-radio-group></el-form-item>
        <el-form-item label="标题" required><el-input v-model="form.title" maxlength="200" data-test="app-title" /></el-form-item>
        <el-form-item label="申请原因" required><el-input v-model="form.reason" type="textarea" :rows="2" maxlength="1000" data-test="app-reason" /></el-form-item>
        <el-form-item label="需要日期" :required="form.appType === 'ADVANCE'"><el-date-picker v-model="form.needDate" value-format="YYYY-MM-DD" /></el-form-item>
        <div v-for="(i, n) in form.items" :key="n" class="item">
          <div class="item-head"><b>物料 {{ n + 1 }}</b><el-button v-if="form.items.length > 1" link type="danger" size="small" @click="form.items.splice(n, 1)">移除</el-button></div>
          <div class="grid">
            <el-form-item label="名称" required><el-input v-model="i.name" maxlength="200" :data-test="'app-item-name-' + n" /></el-form-item>
            <el-form-item label="物料类型" required><el-select v-model="i.typeId" style="width: 100%" :data-test="'app-item-type-' + n" @change="loadFields"><el-option v-for="t in types" :key="t.id" :label="t.name" :value="String(t.id)" /></el-select></el-form-item>
            <el-form-item label="分类"><el-select v-model="i.classificationId" clearable filterable style="width: 100%"><el-option v-for="c in classes" :key="c.id" :label="c.name" :value="c.id" /></el-select></el-form-item>
            <el-form-item label="单位"><el-select v-model="i.unit" clearable filterable style="width: 100%"><el-option v-for="u in units" :key="u.unitCode" :label="u.name" :value="u.unitCode" /></el-select></el-form-item>
            <el-form-item label="制造来源"><el-select v-model="i.sourceType" style="width: 100%"><el-option label="自制" value="MAKE" /><el-option label="外购" value="BUY" /><el-option label="虚拟件" value="PHANTOM" /></el-select></el-form-item>
            <el-form-item label="说明"><el-input v-model="i.description" maxlength="1000" /></el-form-item>
            <DynamicField v-for="f in fieldsByType[i.typeId] || []" :key="f.ibaId" v-model="i.attributes[f.ibaCode]" :field="f" />
          </div>
        </div>
        <el-button size="small" style="margin-top: 8px" @click="form.items.push(newItem())">再加一个物料</el-button>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button><el-button :loading="busy" data-test="app-save" @click="save(false)">存草稿</el-button>
        <el-button type="primary" :loading="busy" data-test="app-submit" @click="save(true)">提交审批</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.bar { display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 12px; }
.item { margin-top: 12px; padding: 10px 12px; border: 1px solid var(--plm-border); border-radius: 6px; line-height: 1.9; }
.item-head { display: flex; justify-content: space-between; margin-bottom: 8px; }
.grid { display: grid; grid-template-columns: 1fr 1fr; gap: 0 16px; }
</style>
