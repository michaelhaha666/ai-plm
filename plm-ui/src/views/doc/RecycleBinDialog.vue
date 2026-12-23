<script setup>
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { docFolderApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtTime } from '@/utils/labels'

/** Deleted documents and folders, which can be put back. */
const props = defineProps({ modelValue: { type: Boolean, default: false } })
const emit = defineEmits(['update:modelValue', 'restored'])
const rows = ref([])
const busy = ref(false)

async function load() {
  busy.value = true
  try {
    rows.value = await docFolderApi.recycle()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = false
  }
}
async function restore(row) {
  busy.value = true
  try {
    await (row.kind === 'DOC' ? docFolderApi.restoreDoc(row.id) : docFolderApi.restoreFolder(row.id))
    ElMessage.success('已恢复')
    emit('restored')
  } catch (e) {
    toastError(e)
  }
  load()
}
watch(() => props.modelValue, (open) => open && load())
</script>

<template>
  <el-dialog :model-value="modelValue" title="回收站" width="860px" data-test="recycle-bin" @update:model-value="(v) => emit('update:modelValue', v)">
    <el-table v-loading="busy" :data="rows" size="small" border max-height="480" empty-text="回收站是空的">
      <el-table-column label="类型" width="60"><template #default="{ row }">{{ row.kind === 'DOC' ? '文档' : '目录' }}</template></el-table-column>
      <el-table-column prop="code" label="编号" width="130" /><el-table-column prop="name" label="名称" min-width="180" show-overflow-tooltip />
      <el-table-column label="原来的目录" min-width="130"><template #default="{ row }">{{ row.location || '根目录' }}</template></el-table-column>
      <el-table-column label="删除" width="220"><template #default="{ row }">{{ row.deletedBy }} {{ fmtTime(row.deletedAt) }}</template></el-table-column>
      <el-table-column width="70"><template #default="{ row }"><el-button link type="primary" size="small" @click="restore(row)">恢复</el-button></template></el-table-column>
    </el-table>
  </el-dialog>
</template>
