<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { classificationApi, dupRuleApi, metaApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import StatusTag from '@/components/StatusTag.vue'

/** Rules that say when two parts are the same, and a search for duplicates among the existing parts. */
const FIXED = [
  { value: 'NAME', label: '名称' }, { value: 'TYPE', label: '物料类型' }, { value: 'CLASS', label: '分类' },
  { value: 'UNIT', label: '单位' }, { value: 'SOURCE', label: '制造来源' }
]
const rules = ref([])
const fields = ref(FIXED)
const classes = ref([])
const loading = ref(false)
const dialog = ref(false)
const form = ref({})
const saving = ref(false)
const scanning = ref(false)
const scan = ref(null)

const label = (v) => fields.value.find((f) => f.value === v)?.label || v

async function load() {
  loading.value = true
  try {
    rules.value = await dupRuleApi.list()
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function flatten(nodes, out = [], prefix = '') {
  for (const n of nodes || []) {
    out.push({ id: String(n.id), name: prefix + n.name })
    flatten(n.children, out, prefix + n.name + ' / ')
  }
  return out
}

function edit(row) {
  form.value = row
    ? { ...row, classificationId: row.classificationId || '', keyFields: [...row.keyFields] }
    : { name: '', classificationId: '', keyFields: ['NAME'], action: 'WARN', enabled: true, remark: '' }
  dialog.value = true
}

async function save() {
  saving.value = true
  try {
    await dupRuleApi.save(form.value.id, { ...form.value, classificationId: form.value.classificationId || null })
    dialog.value = false
    ElMessage.success('已保存')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`删除规则「${row.name}」？`, '删除', { type: 'warning' })
  } catch {
    return
  }
  try {
    await dupRuleApi.remove(row.id)
    await load()
  } catch (e) {
    toastError(e)
  }
}

async function runScan() {
  scanning.value = true
  try {
    scan.value = await dupRuleApi.scan()
  } catch (e) {
    toastError(e)
  } finally {
    scanning.value = false
  }
}

onMounted(async () => {
  load()
  const [tree, ibas] = await Promise.allSettled([classificationApi.tree(), metaApi.listIbas()])
  if (tree.status === 'fulfilled') classes.value = flatten(tree.value)
  if (ibas.status === 'fulfilled') {
    fields.value = [...FIXED, ...(ibas.value || []).map((i) => ({ value: 'IBA:' + i.ibaCode, label: '属性：' + i.name }))]
  }
})
</script>

<template>
  <div class="plm-page" data-test="dup-check">
    <PageHeader title="物料查重规则" subtitle="关键字段全部相同的物料视为重复；新建、导入和物料申请时自动检查。">
      <template #help>
        比较时忽略大小写、空格和全半角。某个分类有自己的规则时用它的规则，否则用上级分类的，最后用不限分类的规则。关键字段有空值的物料不参与比较。
      </template>
      <template #actions><el-button type="primary" data-test="dup-new" @click="edit(null)">新建规则</el-button></template>
    </PageHeader>
    <SectionCard title="规则" flush>
      <el-table v-loading="loading" :data="rules" size="small" empty-text="还没有规则，新建物料时不会查重">
        <el-table-column prop="name" label="名称" min-width="140" />
        <el-table-column label="适用分类" min-width="140"><template #default="{ row }">{{ row.className || '不限' }}</template></el-table-column>
        <el-table-column label="关键字段" min-width="220"><template #default="{ row }">{{ row.keyFields.map(label).join(' + ') }}</template></el-table-column>
        <el-table-column label="发现重复时" width="110">
          <template #default="{ row }"><el-tag size="small" :type="row.action === 'BLOCK' ? 'danger' : 'warning'">{{ row.action === 'BLOCK' ? '禁止新建' : '只提醒' }}</el-tag></template>
        </el-table-column>
        <el-table-column label="启用" width="70"><template #default="{ row }">{{ row.enabled ? '是' : '否' }}</template></el-table-column>
        <el-table-column label="操作" width="120">
          <template #default="{ row }"><el-button link size="small" @click="edit(row)">编辑</el-button><el-button link size="small" type="danger" @click="remove(row)">删除</el-button></template>
        </el-table-column>
      </el-table>
    </SectionCard>
    <SectionCard title="存量查重">
      <template #extra><el-button size="small" :loading="scanning" data-test="dup-scan" @click="runScan">开始扫描</el-button></template>
      <p v-if="!scan" class="plm-dim">按上面启用的规则在现有物料里找重复，只给建议，不会改动数据。</p>
      <p v-else>检查了 {{ scan.scanned }} 个物料，发现 {{ scan.groupCount }} 组重复{{ scan.groupCount > scan.groups.length ? `，显示前 ${scan.groups.length} 组` : '' }}。</p>
      <div v-for="(g, i) in scan?.groups || []" :key="i" class="group">
        <div>{{ g.key }} <span class="plm-dim">（规则：{{ g.ruleName }}）</span></div>
        <div v-for="p in g.parts" :key="p.id">
          <router-link class="plm-link plm-mono" :to="`/parts/${p.id}`">{{ p.partNumber }}</router-link> {{ p.name }}
          <StatusTag domain="lifecycle" :code="p.stateCode" /> <span class="plm-dim">被 {{ p.usedBy }} 个 BOM 使用</span>
          <el-tag v-if="p.id === g.keepId" size="small" type="success" style="margin-left: 6px">建议保留：{{ g.keepReason }}</el-tag>
        </div>
      </div>
    </SectionCard>
    <el-dialog v-model="dialog" :title="form.id ? '编辑规则' : '新建规则'" width="560px">
      <el-form label-width="100px">
        <el-form-item label="名称" required><el-input v-model="form.name" maxlength="100" data-test="dup-name" /></el-form-item>
        <el-form-item label="适用分类">
          <el-select v-model="form.classificationId" clearable filterable placeholder="不限分类" style="width: 100%"><el-option v-for="c in classes" :key="c.id" :label="c.name" :value="c.id" /></el-select>
        </el-form-item>
        <el-form-item label="关键字段" required>
          <el-select v-model="form.keyFields" multiple filterable style="width: 100%"><el-option v-for="f in fields" :key="f.value" :label="f.label" :value="f.value" /></el-select>
        </el-form-item>
        <el-form-item label="发现重复时"><el-radio-group v-model="form.action"><el-radio value="WARN">只提醒</el-radio><el-radio value="BLOCK">禁止新建</el-radio></el-radio-group></el-form-item>
        <el-form-item label="启用"><el-switch v-model="form.enabled" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="form.remark" maxlength="500" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="dialog = false">取消</el-button><el-button type="primary" :loading="saving" data-test="dup-save" @click="save">保存</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped>
.group { padding: 8px 0; border-top: 1px solid var(--plm-border); line-height: 1.9; }
</style>
