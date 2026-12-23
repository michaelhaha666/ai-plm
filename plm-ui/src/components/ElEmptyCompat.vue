<script setup>
/**
 * 替换 Element Plus 自带的 <el-empty>（灰色纸箱插画），接口保持 description + 默认插槽。
 * 目的只有一个：全站的"没有数据"长得一样。新代码请直接用 <EmptyState title hint>。
 */
defineProps({
  description: { type: String, default: '暂无数据' },
  imageSize: { type: Number, default: undefined }
})
</script>

<template>
  <EmptyState :title="description"><template v-if="$slots.default" #default><slot /></template></EmptyState>
</template>
