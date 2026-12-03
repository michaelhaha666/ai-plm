<script setup>
/**
 * 状态标签。颜色和文案只从 utils/status.js 取 —— 页面里不再手写 type="success" 去配状态。
 * 用法：<StatusTag domain="lifecycle" :code="rev.stateCode" />；文案要补充时用默认插槽。
 */
import { computed } from 'vue'
import { statusOf } from '@/utils/status'

const props = defineProps({
  domain: { type: String, required: true },
  code: { type: String, default: '' }
})
const s = computed(() => statusOf(props.domain, props.code))
</script>

<template>
  <el-tag size="small" :type="s.tag" effect="light" disable-transitions>
    <slot :label="s.label">{{ s.label }}</slot>
  </el-tag>
</template>
