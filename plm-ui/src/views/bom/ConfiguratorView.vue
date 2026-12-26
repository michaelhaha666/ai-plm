<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bomApi, configuratorApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import { saveBlob } from '@/utils/download'
import { fmtTime } from '@/utils/labels'
import PartPicker from './components/PartPicker.vue'

/**
 * Variant configuration. The super BOM contains the lines of all variants; variables and rules decide
 * which of them belong to one configured product.
 */
const TYPES = { ENUM: '选项', NUMBER: '数字', BOOL: '是 / 否' }
const RULES = { LINE: '何时使用', QUANTITY: '数量', CONSTRAINT: '约束' }
const items = ref([])
const query = reactive({ keyword: '', current: 1, size: 20 })
const total = ref(0)
const detail = ref(null)
const tree = ref(null)
const tab = ref('configure')
const busy = ref(false)
const itemForm = ref(null)
const varForm = ref(null)
const ruleForm = ref(null)
const values = ref({})
const context = reactive({ asOf: null, serial: '' })
const result = ref(null)
const instances = ref([])
const instance = ref(null)
const checked = ref(null)
const saveForm = ref(null)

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
async function ask(text) {
  try {
    await ElMessageBox.confirm(text, '请确认', { type: 'warning' })
    return true
  } catch {
    return false
  }
}
async function load() {
  const r = await run(() => configuratorApi.page({ ...query, keyword: query.keyword || undefined }))
  if (r) {
    items.value = r.records
    total.value = r.total
  }
}
function reload() {
  query.current = 1
  load()
}
async function open(id) {
  const d = await run(() => configuratorApi.detail(id))
  if (!d) return
  show(d)
  tab.value = 'configure'
  context.asOf = null
  context.serial = ''
  values.value = Object.fromEntries(d.variables.map((v) => [v.varCode, v.defaultValue || '']))
  tree.value = d.structureId ? await run(() => bomApi.tree(d.structureId)) : null
  loadInstances()
}
/** Takes over a changed definition. A result shown before may no longer be right, so it goes. */
function show(d) {
  detail.value = d
  result.value = null
  checked.value = null
  for (const v of d.variables) if (!(v.varCode in values.value)) values.value[v.varCode] = v.defaultValue || ''
  for (const k of Object.keys(values.value)) if (!d.variables.some((v) => v.varCode === k)) delete values.value[k]
}
async function loadInstances() {
  const r = await run(() => configuratorApi.instances({ itemId: detail.value.item.id, size: 100 }))
  if (r) instances.value = r.records
}
async function saveItem() {
  const f = itemForm.value
  const d = await run(() => configuratorApi.save(f.id, f), '已保存')
  if (d) {
    itemForm.value = null
    await load()
    open(d.item.id)
  }
}
async function removeItem() {
  if (!(await ask(`删除配置「${detail.value.item.name}」？变量和规则会一起删除。`))) return
  if (await run(() => configuratorApi.remove(detail.value.item.id), '已删除')) {
    detail.value = null
    load()
  }
}

function editVariable(v) {
  varForm.value = v ? JSON.parse(JSON.stringify(v)) : { varCode: '', name: '', valueType: 'ENUM', options: [{ value: '', label: '' }], min: null, max: null, defaultValue: '', required: true, sortOrder: (detail.value.variables.length + 1) * 10 }
}
async function saveVariable() {
  const f = varForm.value
  const options = f.options.filter((o) => o.value).map((o) => ({ value: o.value, label: o.label || o.value }))
  const d = await run(() => configuratorApi.saveVariable(detail.value.item.id, f.id, { ...f, options, defaultValue: f.defaultValue || null }), '已保存')
  if (d) {
    varForm.value = null
    show(d)
  }
}

/** Lines of the super BOM, each with its parent, for choosing the line of a rule. */
const lines = computed(() => {
  const out = []
  const walk = (parent, depth) => {
    for (const c of parent.children || []) {
      out.push({ key: `${parent.partId}|${c.partId}|${c.lineNumber}`, parentPartId: String(parent.partId), childPartId: String(c.partId), lineNumber: c.lineNumber, label: `${'　'.repeat(depth)}${c.lineNumber} ${c.partNumber} ${c.partName}（上级 ${parent.partNumber}）` })
      walk(c, depth + 1)
    }
  }
  if (tree.value) walk(tree.value, 0)
  return [...new Map(out.map((l) => [l.key, l])).values()]
})
function editRule(r, type) {
  ruleForm.value = r ? { ...r, line: `${r.parentPartId}|${r.childPartId}|${r.lineNumber}` } : { ruleType: type, line: '', expression: '', message: '', sortOrder: (detail.value.rules.length + 1) * 10 }
}
async function saveRule() {
  const f = ruleForm.value
  const line = lines.value.find((l) => l.key === f.line) || {}
  const d = await run(() => configuratorApi.saveRule(detail.value.item.id, f.id, { ...f, parentPartId: line.parentPartId || null, childPartId: line.childPartId || null, lineNumber: line.lineNumber || null }), '已保存')
  if (d) {
    ruleForm.value = null
    show(d)
  }
}
async function removeDefinition(text, fn) {
  if (!(await ask(text))) return
  const d = await run(fn, '已删除')
  if (d) show(d)
}
async function check() {
  checked.value = await run(() => configuratorApi.check(detail.value.item.id))
}

const selection = () => ({ values: values.value, asOf: context.asOf || null, serial: context.serial || null })
async function evaluate() {
  result.value = await run(() => configuratorApi.evaluate(detail.value.item.id, selection()))
}
async function saveInstance() {
  const d = await run(() => configuratorApi.createInstance(detail.value.item.id, { ...selection(), ...saveForm.value }), '已保存')
  if (d) {
    saveForm.value = null
    instance.value = d
    loadInstances()
  }
}
async function openInstance(id) {
  instance.value = await run(() => configuratorApi.instance(id))
}
async function exportInstance(h) {
  const blob = await run(() => configuratorApi.exportInstance(h.id))
  if (blob) saveBlob(blob, `${h.instanceNo}.xlsx`)
}
async function removeInstance(h) {
  if ((await ask(`删除选配实例 ${h.instanceNo}？`)) && (await run(() => configuratorApi.removeInstance(h.id), '已删除'))) loadInstances()
}
/** The table needs a key that is unique in the tree; the same part can occur in several places. */
function keyed(node, path = '0') {
  return { ...node, key: path, children: (node.children || []).map((c, i) => keyed(c, `${path}.${i}`)) }
}
const valueText = (code, value) => {
  const v = detail.value?.variables.find((x) => x.varCode === code)
  if (value == null) return `${v?.name || code}：未选`
  return `${v?.name || code}：${v?.valueType === 'BOOL' ? (value === 'true' ? '是' : '否') : v?.options.find((o) => o.value === value)?.label || value}`
}

onMounted(load)
</script>

<template>
  <div class="plm-page" data-test="configurator">
    <PageHeader title="超级 BOM / 变量配置" subtitle="一份 BOM 装下所有可选件，按选配条件自动得出某个具体产品的 BOM。">
      <template #help>
        做法：先在顶层物料的设计 BOM 里放齐全部可选件，再在这里建变量（如 电压、功率），给 BOM 行写条件（如 VOLTAGE == "380"），最后选值得出实例 BOM。没有写条件的行总是使用。
        条件里可用 == != &lt; &lt;= &gt; &gt;= &amp;&amp; || ! 、括号、in(变量, "值1", "值2")；数量规则还可用 + - * / 和 ceil、max、if(条件, 值, 值)。
      </template>
      <template #actions><el-button type="primary" data-test="cfg-new" @click="itemForm = { itemCode: '', name: '', rootPartId: null, description: '' }">新建配置</el-button></template>
    </PageHeader>
    <div class="layout">
      <SectionCard title="可配置产品" :tag="total" compact>
        <el-input v-model="query.keyword" placeholder="编码 / 名称" clearable size="small" @keyup.enter="reload" @clear="reload" />
        <button v-for="i in items" :key="i.id" type="button" class="item" :class="{ on: detail?.item.id === i.id }" @click="open(i.id)"><b>{{ i.name }}</b><br><span class="plm-dim">{{ i.itemCode }} · {{ i.variableCount }} 个变量 · {{ i.instanceCount }} 个实例</span></button>
        <p v-if="!items.length" class="plm-dim">还没有配置</p>
        <el-pagination v-if="total > query.size" v-model:current-page="query.current" small :page-size="query.size" :total="total" layout="prev, pager, next" @current-change="load" />
      </SectionCard>
      <div v-if="!detail" class="plm-dim" style="padding: 40px">在左边选一个配置，或新建一个。</div>
      <div v-else v-loading="busy">
        <div class="head"><div><b>{{ detail.item.name }}</b> <span class="plm-mono plm-dim">{{ detail.item.itemCode }}</span><br>顶层物料 <router-link class="plm-link plm-mono" :to="`/parts/${detail.item.rootPartId}`">{{ detail.item.rootPartNumber }}</router-link> {{ detail.item.rootPartName }}</div>
          <div v-if="detail.canEdit"><el-button size="small" @click="itemForm = { ...detail.item }">编辑</el-button><el-button size="small" type="danger" plain @click="removeItem">删除</el-button></div></div>
        <el-alert v-if="detail.bomNote" type="error" show-icon :closable="false" :title="detail.bomNote" />
        <el-tabs v-model="tab">
          <el-tab-pane label="选配" name="configure">
            <p v-if="!detail.variables.length" class="plm-dim">还没有变量，请先到「变量」页添加。</p>
            <el-form label-width="120px" class="grid">
              <el-form-item v-for="v in detail.variables" :key="v.id" :label="v.name" :required="v.required">
                <el-select v-if="v.valueType !== 'NUMBER'" v-model="values[v.varCode]" :clearable="!v.required" :data-test="'cfg-' + v.varCode" style="width: 100%"><el-option v-for="o in v.valueType === 'BOOL' ? [{ value: 'true', label: '是' }, { value: 'false', label: '否' }] : v.options" :key="o.value" :label="o.label" :value="o.value" /></el-select>
                <el-input v-else v-model="values[v.varCode]" :placeholder="`${v.min ?? ''} ~ ${v.max ?? ''}`" :data-test="'cfg-' + v.varCode" />
              </el-form-item>
              <el-form-item label="生效日期"><el-date-picker v-model="context.asOf" value-format="YYYY-MM-DD" placeholder="不按日期筛选" /></el-form-item>
              <el-form-item label="序列号"><el-input v-model="context.serial" placeholder="不按序列号筛选" /></el-form-item>
            </el-form>
            <el-button type="primary" data-test="cfg-run" @click="evaluate">生成 BOM</el-button>
            <el-button v-if="result?.tree" data-test="cfg-save" @click="saveForm = { name: '', remark: '' }">保存为实例</el-button>
            <el-alert v-for="p in result?.problems || []" :key="p" type="error" show-icon :closable="false" :title="p" style="margin-top: 8px" data-test="cfg-problem" />
            <template v-if="result?.tree">
              <p>共 {{ result.nodeCount }} 个节点，按条件去掉了 {{ result.removed }} 行。</p>
              <el-table :data="[keyed(result.tree)]" row-key="key" default-expand-all size="small" border max-height="460" data-test="cfg-tree">
                <el-table-column label="物料" min-width="260"><template #default="{ row }"><span class="plm-mono">{{ row.partNumber }}</span> {{ row.partName }}</template></el-table-column><el-table-column prop="lineNumber" label="行号" width="70" /><el-table-column label="版本" width="70"><template #default="{ row }">{{ row.resolvedRevision || row.childRevision }}</template></el-table-column><el-table-column prop="quantity" label="数量" width="90" align="right" /><el-table-column prop="unit" label="单位" width="70" />
              </el-table>
            </template>
          </el-tab-pane>
          <el-tab-pane :label="`变量 ${detail.variables.length}`" name="variables">
            <el-button v-if="detail.canEdit" size="small" type="primary" data-test="cfg-var-new" @click="editVariable(null)">加变量</el-button>
            <el-table :data="detail.variables" size="small" border style="margin-top: 8px" empty-text="还没有变量">
              <el-table-column label="代号" width="130"><template #default="{ row }"><span class="plm-mono">{{ row.varCode }}</span></template></el-table-column><el-table-column prop="name" label="名称" width="130" /><el-table-column label="类型" width="80"><template #default="{ row }">{{ TYPES[row.valueType] }}</template></el-table-column>
              <el-table-column label="取值" min-width="220"><template #default="{ row }">{{ row.valueType === 'ENUM' ? row.options.map((o) => (o.label === o.value ? o.value : `${o.value}（${o.label}）`)).join('、') : row.valueType === 'NUMBER' ? `${row.min ?? '不限'} ~ ${row.max ?? '不限'}` : '是、否' }}</template></el-table-column>
              <el-table-column prop="defaultValue" label="默认" width="90" /><el-table-column label="必选" width="60"><template #default="{ row }">{{ row.required ? '是' : '否' }}</template></el-table-column>
              <el-table-column v-if="detail.canEdit" label="操作" width="110"><template #default="{ row }"><el-button link size="small" @click="editVariable(row)">编辑</el-button><el-button link size="small" type="danger" @click="removeDefinition(`删除变量「${row.name}」？`, () => configuratorApi.removeVariable(detail.item.id, row.id))">删除</el-button></template></el-table-column>
            </el-table>
          </el-tab-pane>
          <el-tab-pane :label="`规则 ${detail.rules.length}`" name="rules">
            <template v-if="detail.canEdit"><el-button v-for="(l, k) in RULES" :key="k" size="small" type="primary" plain :data-test="'cfg-rule-' + k" @click="editRule(null, k)">加{{ l }}规则</el-button></template>
            <el-button size="small" data-test="cfg-check" @click="check">检查规则</el-button>
            <template v-if="checked">
              <el-alert v-for="e in checked.errors" :key="e" type="error" :closable="false" show-icon :title="e" style="margin-top: 8px" />
              <el-alert v-for="n in checked.neverUsed" :key="n" type="warning" :closable="false" show-icon :title="`任何一种选择都用不到：${n}`" style="margin-top: 8px" />
              <p>{{ checked.combinations == null ? '有数字变量或组合太多，只检查了规则本身的写法。' : `共 ${checked.combinations} 种选择，${checked.allowed} 种满足约束。` }}</p>
            </template>
            <el-table :data="detail.rules" size="small" border style="margin-top: 8px" empty-text="还没有规则，所有 BOM 行都会使用">
              <el-table-column label="类型" width="90"><template #default="{ row }">{{ RULES[row.ruleType] }}</template></el-table-column>
              <el-table-column label="BOM 行" min-width="210"><template #default="{ row }"><template v-if="row.ruleType !== 'CONSTRAINT'">{{ row.lineNumber }} <span class="plm-mono">{{ row.childPartNumber }}</span> {{ row.childPartName }}<el-tag v-if="row.orphan" size="small" type="danger">BOM 里已没有这一行</el-tag><div class="plm-dim">上级 {{ row.parentPartNumber }}</div></template></template></el-table-column>
              <el-table-column label="表达式" min-width="220"><template #default="{ row }"><span class="plm-mono">{{ row.expression }}</span><div v-if="row.message" class="plm-dim">{{ row.message }}</div></template></el-table-column>
              <el-table-column v-if="detail.canEdit" label="操作" width="110"><template #default="{ row }"><el-button link size="small" @click="editRule(row)">编辑</el-button><el-button link size="small" type="danger" @click="removeDefinition('删除这条规则？', () => configuratorApi.removeRule(detail.item.id, row.id))">删除</el-button></template></el-table-column>
            </el-table>
          </el-tab-pane>
          <el-tab-pane :label="`实例 ${instances.length}`" name="instances">
            <el-table :data="instances" size="small" border empty-text="还没有保存过实例">
              <el-table-column label="编号" width="150"><template #default="{ row }"><a class="plm-link plm-mono" @click="openInstance(row.id)">{{ row.instanceNo }}</a></template></el-table-column><el-table-column prop="name" label="名称" min-width="140" />
              <el-table-column label="选择" min-width="240"><template #default="{ row }">{{ Object.entries(row.selection).map(([k, v]) => valueText(k, v)).join('，') }}</template></el-table-column><el-table-column prop="nodeCount" label="节点" width="60" /><el-table-column label="创建" width="180"><template #default="{ row }">{{ row.createdByName }} {{ fmtTime(row.createdAt) }}</template></el-table-column>
              <el-table-column label="操作" width="110"><template #default="{ row }"><el-button link size="small" @click="exportInstance(row)">导出</el-button><el-button link size="small" type="danger" @click="removeInstance(row)">删除</el-button></template></el-table-column>
            </el-table>
          </el-tab-pane>
        </el-tabs>
      </div>
    </div>

    <el-dialog :model-value="!!itemForm" :title="itemForm?.id ? '编辑配置' : '新建配置'" width="540px" @close="itemForm = null">
      <el-form v-if="itemForm" label-width="90px">
        <el-form-item label="编码" required><el-input v-model="itemForm.itemCode" maxlength="50" data-test="cfg-code" /></el-form-item><el-form-item label="名称" required><el-input v-model="itemForm.name" maxlength="200" data-test="cfg-name" /></el-form-item>
        <el-form-item label="顶层物料" required><PartPicker v-model="itemForm.rootPartId" /></el-form-item><el-form-item label="说明"><el-input v-model="itemForm.description" type="textarea" maxlength="1000" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="itemForm = null">取消</el-button><el-button type="primary" :loading="busy" data-test="cfg-item-save" @click="saveItem">保存</el-button></template>
    </el-dialog>
    <el-dialog :model-value="!!varForm" title="变量" width="580px" @close="varForm = null">
      <el-form v-if="varForm" label-width="90px">
        <el-form-item label="代号" required><el-input v-model="varForm.varCode" placeholder="写在条件里，如 VOLTAGE" maxlength="50" /></el-form-item><el-form-item label="名称" required><el-input v-model="varForm.name" maxlength="100" /></el-form-item>
        <el-form-item label="类型"><el-radio-group v-model="varForm.valueType" @change="varForm.defaultValue = ''"><el-radio v-for="(l, k) in TYPES" :key="k" :value="k">{{ l }}</el-radio></el-radio-group></el-form-item>
        <el-form-item v-if="varForm.valueType === 'ENUM'" label="选项" required><div v-for="(o, i) in varForm.options" :key="i" class="row"><el-input v-model="o.value" placeholder="值，如 380" /><el-input v-model="o.label" placeholder="显示名，可不填" /><el-button link type="danger" @click="varForm.options.splice(i, 1)">移除</el-button></div><el-button size="small" @click="varForm.options.push({ value: '', label: '' })">加选项</el-button></el-form-item>
        <el-form-item v-if="varForm.valueType === 'NUMBER'" label="范围"><el-input-number v-model="varForm.min" :controls="false" placeholder="最小" />　<el-input-number v-model="varForm.max" :controls="false" placeholder="最大" /></el-form-item>
        <el-form-item label="默认值"><el-input v-if="varForm.valueType === 'NUMBER'" v-model="varForm.defaultValue" /><el-select v-else v-model="varForm.defaultValue" clearable><el-option v-for="o in varForm.valueType === 'BOOL' ? [{ value: 'true', label: '是' }, { value: 'false', label: '否' }] : varForm.options.filter((x) => x.value)" :key="o.value" :label="o.label || o.value" :value="o.value" /></el-select></el-form-item>
        <el-form-item label="必选"><el-switch v-model="varForm.required" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="varForm = null">取消</el-button><el-button type="primary" :loading="busy" @click="saveVariable">保存</el-button></template>
    </el-dialog>
    <el-dialog :model-value="!!ruleForm" :title="RULES[ruleForm?.ruleType] + '规则'" width="640px" @close="ruleForm = null">
      <el-form v-if="ruleForm" label-width="90px">
        <el-form-item v-if="ruleForm.ruleType !== 'CONSTRAINT'" label="BOM 行" required><el-select v-model="ruleForm.line" filterable style="width: 100%"><el-option v-for="l in lines" :key="l.key" :label="l.label" :value="l.key" /></el-select></el-form-item>
        <el-form-item label="表达式" required><el-input v-model="ruleForm.expression" :placeholder="{ LINE: 'VOLTAGE == &quot;380&quot;', QUANTITY: 'ceil(LENGTH / 500)', CONSTRAINT: 'POWER < 5 || VOLTAGE == &quot;380&quot;' }[ruleForm.ruleType]" maxlength="1000" /></el-form-item>
        <p class="plm-dim">可用变量：{{ detail?.variables.map((v) => `${v.varCode}（${v.name}）`).join('、') || '还没有' }}</p>
        <el-form-item v-if="ruleForm.ruleType === 'CONSTRAINT'" label="提示" required><el-input v-model="ruleForm.message" placeholder="不满足时显示，如 5 kW 以上只能选 380 V" maxlength="300" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="ruleForm = null">取消</el-button><el-button type="primary" :loading="busy" @click="saveRule">保存</el-button></template>
    </el-dialog>
    <el-dialog :model-value="!!saveForm" title="保存为实例" width="480px" @close="saveForm = null">
      <el-form v-if="saveForm" label-width="70px"><el-form-item label="名称" required><el-input v-model="saveForm.name" placeholder="订单号或客户" maxlength="200" data-test="cfg-inst-name" /></el-form-item><el-form-item label="备注"><el-input v-model="saveForm.remark" maxlength="500" /></el-form-item></el-form>
      <template #footer><el-button @click="saveForm = null">取消</el-button><el-button type="primary" :loading="busy" data-test="cfg-inst-save" @click="saveInstance">保存</el-button></template>
    </el-dialog>
    <el-drawer :model-value="!!instance" size="760px" :title="`${instance?.header.instanceNo} ${instance?.header.name}`" @close="instance = null">
      <template v-if="instance">
        <p>{{ Object.entries(instance.header.selection).map(([k, v]) => valueText(k, v)).join('，') }}</p><p class="plm-dim">保存后固定不变，之后改 BOM 或规则都不影响。</p>
        <el-table :data="[keyed(instance.tree)]" row-key="key" default-expand-all size="small" border><el-table-column label="物料" min-width="260"><template #default="{ row }"><span class="plm-mono">{{ row.partNumber }}</span> {{ row.partName }}</template></el-table-column><el-table-column label="版本" width="70"><template #default="{ row }">{{ row.resolvedRevision || row.childRevision }}</template></el-table-column><el-table-column prop="quantity" label="数量" width="90" align="right" /><el-table-column prop="unit" label="单位" width="70" /></el-table>
        <h3>用量汇总（最底层物料）</h3>
        <el-table :data="instance.parts" size="small" border><el-table-column prop="partNumber" label="编码" width="170" /><el-table-column prop="partName" label="名称" /><el-table-column prop="quantity" label="合计" width="90" align="right" /><el-table-column prop="unit" label="单位" width="70" /></el-table>
      </template>
      <template #footer><el-button @click="exportInstance(instance.header)">导出 Excel</el-button></template>
    </el-drawer>
  </div>
</template>

<style scoped>
.layout { display: grid; grid-template-columns: 260px minmax(0, 1fr); gap: 16px; align-items: start; }
.item { display: block; width: 100%; padding: 8px; margin-top: 6px; text-align: left; font: inherit; color: inherit; line-height: 1.6; background: none; border: 1px solid var(--plm-border); border-radius: 6px; cursor: pointer; }
.item.on { border-color: var(--el-color-primary); }
.head { display: flex; justify-content: space-between; margin-bottom: 8px; line-height: 1.7; }
.grid { display: grid; grid-template-columns: 1fr 1fr; gap: 0 16px; }
.row { display: flex; gap: 6px; margin-bottom: 6px; width: 100%; }
@media (max-width: 1000px) { .layout, .grid { grid-template-columns: minmax(0, 1fr); } }
</style>
