<script setup>
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { metaApi, projectApi } from '@/api'
import { toastError } from '@/api/request'
import UserPicker from '@/components/UserPicker.vue'
import PartPicker from '@/views/bom/components/PartPicker.vue'

/** Dialog for the header of a project. */
const props = defineProps({ modelValue: { type: Boolean, default: false }, project: { type: Object, default: null } })
const emit = defineEmits(['update:modelValue', 'saved'])
const form = ref({})
const busy = ref(false)
const categories = ref([])

watch(() => props.modelValue, async (open) => {
  if (!open) return
  const p = props.project
  form.value = p ? { ...p } : { name: '', category: 'NEW_PRODUCT', managerId: '', rootPartId: null, planStart: null, planEnd: null, description: '' }
  if (!categories.value.length) {
    try {
      categories.value = await metaApi.dicts('PROJECT_CATEGORY')
    } catch (e) {
      toastError(e)
    }
  }
})
async function save() {
  busy.value = true
  try {
    const d = await projectApi.save(form.value.id, { ...form.value, managerId: form.value.managerId || null })
    ElMessage.success('已保存')
    emit('update:modelValue', false)
    emit('saved', d)
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <el-dialog :model-value="modelValue" :title="project ? '编辑项目' : '新建项目'" width="560px" append-to-body @update:model-value="(v) => emit('update:modelValue', v)">
    <el-form label-width="100px">
      <el-form-item label="名称" required><el-input v-model="form.name" maxlength="200" data-test="prj-name" /></el-form-item>
      <el-form-item label="类别"><el-select v-model="form.category"><el-option v-for="c in categories" :key="c.dictCode" :label="c.dictLabel" :value="c.dictCode" /></el-select></el-form-item>
      <el-form-item label="项目经理"><UserPicker v-model="form.managerId" :name="form.managerName" placeholder="不选就是我自己" /></el-form-item>
      <el-form-item label="顶层物料"><PartPicker v-model="form.rootPartId" placeholder="项目要开发的产品（可不填）" /></el-form-item>
      <el-form-item label="计划开始"><el-date-picker v-model="form.planStart" value-format="YYYY-MM-DD" /></el-form-item>
      <el-form-item label="计划结束"><el-date-picker v-model="form.planEnd" value-format="YYYY-MM-DD" /></el-form-item>
      <el-form-item label="说明"><el-input v-model="form.description" type="textarea" :rows="3" maxlength="5000" /></el-form-item>
    </el-form>
    <template #footer><el-button @click="emit('update:modelValue', false)">取消</el-button><el-button type="primary" :loading="busy" data-test="prj-save" @click="save">保存</el-button></template>
  </el-dialog>
</template>
