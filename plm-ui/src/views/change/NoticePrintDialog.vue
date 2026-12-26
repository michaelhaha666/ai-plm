<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { changeExtraApi } from '@/api'
import { toastError } from '@/api/request'
import { printHtml } from '@/utils/print'
import { SECTIONS, noticeHtml } from './noticeHtml'

/** Preview and printing of a change notice, and upkeep of its layouts. */
const props = defineProps({ modelValue: { type: Boolean, default: false }, notice: { type: Object, default: null } })
const emit = defineEmits(['update:modelValue'])
const templates = ref([])
const picked = ref('')
const form = ref(null)
const busy = ref(false)
const template = computed(() => templates.value.find((t) => t.id === picked.value))
const html = computed(() => (props.notice && template.value ? noticeHtml(props.notice, template.value) : ''))

async function load() {
  try {
    templates.value = await changeExtraApi.printTemplates('CHANGE_NOTICE', false)
    if (!template.value) picked.value = templates.value[0]?.id || ''
  } catch (e) {
    toastError(e)
  }
}
function edit(copy) {
  const t = JSON.parse(JSON.stringify(template.value))
  form.value = copy ? { ...t, id: null, name: t.name + ' 副本', isDefault: false } : t
}
async function save() {
  busy.value = true
  try {
    const t = await changeExtraApi.savePrintTemplate(form.value.id, form.value)
    form.value = null
    picked.value = t.id
    ElMessage.success('已保存')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = false
  }
}
async function remove() {
  try {
    await ElMessageBox.confirm(`删除模板「${template.value.name}」？`, '删除', { type: 'warning' })
  } catch {
    return
  }
  try {
    await changeExtraApi.removePrintTemplate(picked.value)
    picked.value = ''
    await load()
  } catch (e) {
    toastError(e)
  }
}
watch(() => props.modelValue, (open) => {
  form.value = null
  if (open) load()
})
</script>

<template>
  <el-dialog :model-value="modelValue" title="打印通知单" width="860px" append-to-body data-test="notice-print" @update:model-value="(v) => emit('update:modelValue', v)">
    <template v-if="!form">
      <div class="bar"><el-select v-model="picked" style="width: 240px"><el-option v-for="t in templates" :key="t.id" :label="t.name + (t.isDefault ? '（默认）' : '')" :value="t.id" /></el-select><template v-if="template"><el-button @click="edit(false)">修改模板</el-button><el-button @click="edit(true)">复制为新模板</el-button><el-button v-if="!template.isDefault" type="danger" plain @click="remove">删除</el-button></template></div>
      <iframe v-if="html" class="preview" sandbox="" :srcdoc="html" title="打印预览" />
      <p v-else class="plm-dim">没有可用的打印模板</p>
    </template>
    <el-form v-else label-width="90px">
      <el-form-item label="模板名称" required><el-input v-model="form.name" maxlength="100" /></el-form-item>
      <el-form-item label="标题" required><el-input v-model="form.layout.title" maxlength="50" /></el-form-item>
      <el-form-item label="公司名称"><el-input v-model="form.layout.company" maxlength="100" /></el-form-item>
      <el-form-item label="表单号"><el-input v-model="form.layout.formNo" maxlength="50" /></el-form-item>
      <el-form-item label="纸张"><el-radio-group v-model="form.layout.paper"><el-radio v-for="p in ['A3', 'A4', 'A5']" :key="p" :value="p">{{ p }}</el-radio></el-radio-group></el-form-item>
      <el-form-item label="打印内容"><el-select v-model="form.layout.sections" multiple style="width: 100%"><el-option v-for="(l, k) in SECTIONS" :key="k" :label="l" :value="k" /></el-select></el-form-item>
      <el-form-item label="签字栏"><el-select v-model="form.layout.signatures" multiple filterable allow-create default-first-option :multiple-limit="8" style="width: 100%"><el-option v-for="s in ['编制', '审核', '会签', '批准', '生产接收', '质量接收', '采购接收']" :key="s" :label="s" :value="s" /></el-select></el-form-item>
      <el-form-item label="页脚"><el-input v-model="form.layout.footer" maxlength="200" /></el-form-item>
      <el-form-item label="默认"><el-switch v-model="form.isDefault" /></el-form-item>
    </el-form>
    <template #footer>
      <template v-if="form"><el-button @click="form = null">返回</el-button><el-button type="primary" :loading="busy" @click="save">保存模板</el-button></template>
      <template v-else><el-button @click="emit('update:modelValue', false)">关闭</el-button><el-button type="primary" :disabled="!html" @click="printHtml(html)">打印</el-button></template>
    </template>
  </el-dialog>
</template>

<style scoped>
.bar { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 8px; }
.preview { width: 100%; height: 560px; border: 1px solid var(--plm-border); background: #fff; }
</style>
