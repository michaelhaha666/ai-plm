<script setup>
import { ref } from 'vue'
import { docApi } from '@/api'

/** Selects a document by number or name. */
defineProps({ modelValue: { type: String, default: '' } })
const emit = defineEmits(['update:modelValue'])

const docs = ref([])
const loading = ref(false)
let seq = 0

async function search(keyword) {
  const my = ++seq
  loading.value = true
  try {
    const r = await docApi.page({ current: 1, size: 20, keyword: keyword || undefined })
    if (my === seq) docs.value = r?.records || []
  } catch {
    if (my === seq) docs.value = []
  } finally {
    if (my === seq) loading.value = false
  }
}
</script>

<template>
  <el-select :model-value="modelValue || undefined" filterable remote clearable reserve-keyword :remote-method="search"
             :loading="loading" placeholder="输入文档编号或名称搜索" style="width: 100%"
             @visible-change="(open) => open && search('')" @change="(v) => emit('update:modelValue', v || '')">
    <el-option v-for="d in docs" :key="d.id" :label="`${d.docNumber} ${d.name}`" :value="String(d.id)" />
  </el-select>
</template>
