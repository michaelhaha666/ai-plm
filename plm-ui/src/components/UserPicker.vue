<script setup>
import { ref, watch } from 'vue'
import { taskApi } from '@/api'

/** Selects a user by searching for the name. {@code name} shows a value that is already set. */
const props = defineProps({
  modelValue: { type: String, default: '' },
  name: { type: String, default: '' },
  placeholder: { type: String, default: '输入姓名搜索' },
  disabled: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue', 'change'])

const users = ref([])
const loading = ref(false)
let seq = 0

async function search(keyword) {
  const my = ++seq
  loading.value = true
  try {
    const list = (await taskApi.assignees(keyword || undefined)) || []
    // A slow earlier answer must not replace a later one
    if (my === seq) users.value = list
  } catch {
    if (my === seq) users.value = []
  } finally {
    if (my === seq) loading.value = false
  }
}

function pick(id) {
  emit('update:modelValue', id || '')
  emit('change', users.value.find((u) => u.id === id) || null)
}

watch(() => [props.modelValue, props.name], ([id, name]) => {
  if (id && name && !users.value.some((u) => u.id === id)) users.value = [{ id, name }, ...users.value]
}, { immediate: true })
</script>

<template>
  <el-select :model-value="modelValue || undefined" filterable remote clearable reserve-keyword :remote-method="search"
             :loading="loading" :disabled="disabled" :placeholder="placeholder" style="width: 100%"
             @visible-change="(open) => open && search('')" @change="pick">
    <el-option v-for="u in users" :key="u.id" :label="u.name" :value="u.id" />
  </el-select>
</template>
