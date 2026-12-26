<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { processResourceApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'

/** Register of equipment and tools, and formulas for the material an operation consumes. */
const TYPES = { EQUIPMENT: '设备', FIXTURE: '夹具', CUTTER: '刀具', GAUGE: '量具', MOLD: '模具' }
const STATES = { AVAILABLE: '可用', MAINTENANCE: '维修中', DISABLED: '已停用' }
const tab = ref('resources')
const query = reactive({ keyword: '', type: '', problemOnly: false, current: 1, size: 20 })
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const dialog = ref(false)
const form = ref({})
const busy = ref(false)
const usage = ref(null)

async function load() {
  loading.value = true
  try {
    const r = await processResourceApi.page({ ...query, keyword: query.keyword || undefined, type: query.type || undefined })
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
function edit(row) {
  form.value = row ? { ...row } : { resourceCode: '', name: '', resourceType: 'EQUIPMENT', spec: '', workCenterCode: '', quantity: 1, stateCode: 'AVAILABLE', calibrationDue: null, remark: '' }
  dialog.value = true
}
async function run(work, message) {
  busy.value = true
  try {
    await work()
    if (message) ElMessage.success(message)
    return true
  } catch (e) {
    toastError(e)
    return false
  } finally {
    busy.value = false
  }
}
async function save() {
  if (await run(() => processResourceApi.save(form.value.id, form.value), '已保存')) {
    dialog.value = false
    load()
  }
}
async function confirmRemove(text, work, after) {
  try {
    await ElMessageBox.confirm(text, '删除', { type: 'warning' })
  } catch {
    return
  }
  if (await run(work, '已删除')) after()
}
async function showUsage(row) {
  await run(async () => {
    usage.value = { row, list: await processResourceApi.usage(row.id) }
  })
}

// ---- material quota
const formulas = ref([])
const picked = ref(null)
const values = ref({})
const result = ref(null)
const fdialog = ref(false)
const fform = ref({ params: [] })

async function loadFormulas() {
  await run(async () => {
    formulas.value = await processResourceApi.formulas()
    pick(formulas.value.find((f) => f.id === picked.value?.id) || formulas.value.find((f) => f.enabled))
  })
}
function pick(f) {
  picked.value = f || null
  result.value = null
  values.value = Object.fromEntries((f?.params || []).map((p) => [p.code, p.defaultValue]))
}
async function calculate() {
  result.value = null
  await run(async () => {
    result.value = await processResourceApi.calculate(picked.value.id, values.value)
  })
}
function editFormula(f) {
  fform.value = f ? JSON.parse(JSON.stringify(f)) : { formulaCode: '', name: '', params: [{ code: '', label: '', unit: 'mm', defaultValue: null }], grossExpr: '', netExpr: '', remark: '', enabled: true }
  fdialog.value = true
}
async function saveFormula() {
  if (await run(() => processResourceApi.saveFormula(fform.value.id, fform.value), '已保存')) {
    fdialog.value = false
    loadFormulas()
  }
}

onMounted(() => {
  load()
  loadFormulas()
})
</script>

<template>
  <div class="plm-page" data-test="process-resource">
    <PageHeader title="工艺资源与工装" subtitle="设备、夹具、刀具、量具、模具台账，以及材料定额计算。工序要用哪些资源，在工艺路线详情页里绑定。" />
    <el-tabs v-model="tab">
      <el-tab-pane label="资源台账" name="resources">
        <div class="bar">
          <el-input v-model="query.keyword" placeholder="编码 / 名称 / 规格" clearable style="width: 220px" @keyup.enter="reload" @clear="reload" />
          <el-select v-model="query.type" clearable placeholder="类型" style="width: 120px" @change="reload"><el-option v-for="(l, k) in TYPES" :key="k" :label="l" :value="k" /></el-select>
          <el-checkbox v-model="query.problemOnly" @change="reload">只看当前不可用的</el-checkbox>
          <span style="flex: 1" />
          <el-button type="primary" data-test="res-new" @click="edit(null)">新建资源</el-button>
        </div>
        <el-table v-loading="loading" :data="rows" size="small" border empty-text="还没有工艺资源">
          <el-table-column label="编码" width="150"><template #default="{ row }"><span class="plm-mono">{{ row.resourceCode }}</span></template></el-table-column>
          <el-table-column prop="name" label="名称" min-width="150" />
          <el-table-column label="类型" width="80"><template #default="{ row }">{{ TYPES[row.resourceType] }}</template></el-table-column>
          <el-table-column prop="spec" label="规格" min-width="130" />
          <el-table-column prop="workCenterCode" label="工作中心" width="110" />
          <el-table-column prop="quantity" label="数量" width="70" align="right" />
          <el-table-column label="检定到期" width="110"><template #default="{ row }">{{ row.calibrationDue || '—' }}</template></el-table-column>
          <el-table-column label="可用性" min-width="160"><template #default="{ row }"><el-tag size="small" :type="row.problem ? 'danger' : 'success'">{{ row.problem || '可用' }}</el-tag></template></el-table-column>
          <el-table-column label="使用工序" width="90"><template #default="{ row }"><a v-if="row.usedBy" class="plm-link" @click="showUsage(row)">{{ row.usedBy }} 道</a><span v-else>—</span></template></el-table-column>
          <el-table-column label="操作" width="110"><template #default="{ row }"><el-button link size="small" @click="edit(row)">编辑</el-button><el-button link size="small" type="danger" @click="confirmRemove(`删除资源「${row.name}」？`, () => processResourceApi.remove(row.id), load)">删除</el-button></template></el-table-column>
        </el-table>
        <el-pagination v-model:current-page="query.current" :page-size="query.size" :total="total" layout="total, prev, pager, next" style="margin-top: 12px" @current-change="load" />
      </el-tab-pane>
      <el-tab-pane label="材料定额" name="quota">
        <div class="quota">
          <el-table :data="formulas" size="small" border highlight-current-row empty-text="还没有定额公式" @current-change="(f) => f && pick(f)">
            <el-table-column prop="name" label="公式" min-width="110" />
            <el-table-column label="毛重（kg）" min-width="240"><template #default="{ row }"><span class="plm-mono">{{ row.grossExpr }}</span></template></el-table-column>
            <el-table-column label="操作" width="110"><template #default="{ row }"><el-button link size="small" @click.stop="editFormula(row)">编辑</el-button><el-button link size="small" type="danger" @click.stop="confirmRemove(`删除公式「${row.name}」？`, () => processResourceApi.removeFormula(row.id), loadFormulas)">删除</el-button></template></el-table-column>
          </el-table>
          <div>
            <el-form v-if="picked" label-width="110px" @submit.prevent>
              <h3>{{ picked.name }}</h3>
              <el-form-item v-for="p in picked.params" :key="p.code" :label="p.label"><el-input-number v-model="values[p.code]" :controls="false" /><span class="plm-dim" style="margin-left: 8px">{{ p.unit }}</span></el-form-item>
              <el-form-item><el-button type="primary" :loading="busy" data-test="quota-calc" @click="calculate">计算</el-button></el-form-item>
              <el-alert v-if="result" type="success" :closable="false" :title="`毛坯 ${result.gross} kg${result.net ? `，净重 ${result.net} kg，材料利用率 ${(result.utilisation * 100).toFixed(1)}%` : ''}`" />
            </el-form>
          </div>
        </div>
        <el-button style="margin-top: 12px" @click="editFormula(null)">新建公式</el-button>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="dialog" :title="form.id ? '编辑资源' : '新建资源'" width="560px">
      <el-form label-width="100px">
        <el-form-item label="编码" required><el-input v-model="form.resourceCode" maxlength="64" data-test="res-code" /></el-form-item>
        <el-form-item label="名称" required><el-input v-model="form.name" maxlength="200" data-test="res-name" /></el-form-item>
        <el-form-item label="类型" required><el-select v-model="form.resourceType"><el-option v-for="(l, k) in TYPES" :key="k" :label="l" :value="k" /></el-select></el-form-item>
        <el-form-item label="规格"><el-input v-model="form.spec" maxlength="200" /></el-form-item>
        <el-form-item label="工作中心"><el-input v-model="form.workCenterCode" maxlength="64" /></el-form-item>
        <el-form-item label="数量"><el-input-number v-model="form.quantity" :min="0" :precision="0" /></el-form-item>
        <el-form-item label="状态"><el-select v-model="form.stateCode"><el-option v-for="(l, k) in STATES" :key="k" :label="l" :value="k" /></el-select></el-form-item>
        <el-form-item label="检定到期"><el-date-picker v-model="form.calibrationDue" value-format="YYYY-MM-DD" placeholder="不需要检定可不填" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="form.remark" maxlength="500" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="dialog = false">取消</el-button><el-button type="primary" :loading="busy" data-test="res-save" @click="save">保存</el-button></template>
    </el-dialog>
    <el-dialog :model-value="!!usage" :title="`使用 ${usage?.row.name} 的工序`" width="640px" @close="usage = null">
      <el-table :data="usage?.list || []" size="small">
        <el-table-column label="工艺路线" min-width="200"><template #default="{ row }"><router-link class="plm-link" :to="`/process/route/${encodeURIComponent(row.routeCode)}`">{{ row.routeCode }} {{ row.routeName }}</router-link></template></el-table-column>
        <el-table-column label="工序" min-width="140"><template #default="{ row }">{{ row.opNo }} {{ row.opName }}</template></el-table-column>
        <el-table-column prop="quantity" label="数量" width="70" />
      </el-table>
    </el-dialog>
    <el-dialog v-model="fdialog" :title="fform.id ? '编辑公式' : '新建公式'" width="720px">
      <el-form label-width="90px">
        <el-form-item label="编码" required><el-input v-model="fform.formulaCode" maxlength="64" /></el-form-item>
        <el-form-item label="名称" required><el-input v-model="fform.name" maxlength="100" /></el-form-item>
        <el-form-item label="参数" required>
          <div v-for="(p, i) in fform.params" :key="i" class="param">
            <el-input v-model="p.code" placeholder="代号" style="width: 90px" /><el-input v-model="p.label" placeholder="名称" style="width: 150px" /><el-input v-model="p.unit" placeholder="单位" style="width: 90px" />
            <el-input-number v-model="p.defaultValue" :controls="false" placeholder="默认值" style="width: 100px" /><el-button link type="danger" @click="fform.params.splice(i, 1)">移除</el-button>
          </div>
          <el-button size="small" @click="fform.params.push({ code: '', label: '', unit: '', defaultValue: null })">加参数</el-button>
        </el-form-item>
        <el-form-item label="毛重公式" required><el-input v-model="fform.grossExpr" placeholder="例如 PI*(D/2)^2*L*RHO/1000000，结果为 kg" /></el-form-item>
        <el-form-item label="净重公式"><el-input v-model="fform.netExpr" placeholder="可不填；填了才能算材料利用率" /></el-form-item>
        <p class="plm-dim">可用 + - * / ^、括号、PI，以及 min、max、round、ceil、floor、sqrt、abs、if(条件, 值, 值)。</p>
        <el-form-item label="启用"><el-switch v-model="fform.enabled" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="fdialog = false">取消</el-button><el-button type="primary" :loading="busy" @click="saveFormula">保存</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped>
.bar { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 12px; }
.quota { display: grid; grid-template-columns: minmax(0, 1fr) 380px; gap: 24px; }
.param { display: flex; gap: 6px; margin-bottom: 6px; width: 100%; }
@media (max-width: 1100px) { .quota { grid-template-columns: minmax(0, 1fr); } }
</style>
