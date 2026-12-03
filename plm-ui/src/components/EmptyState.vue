<script setup>
/**
 * 空状态：说清"为什么是空的"和"下一步怎么做"，而不是只写"暂无数据"。
 * 保留 .plm-empty 类名（老页面与 E2E 的空态判断沿用它）。
 */
defineProps({
  title: { type: String, default: '暂无数据' },
  /** 下一步提示，如"在图文档库上传时可直接关联" */
  hint: { type: String, default: '' },
  /** 紧凑模式：详情页右栏这类小卡片里用，不要大图标 */
  compact: { type: Boolean, default: false }
})
</script>

<template>
  <div class="plm-empty plm-es" :class="{ 'plm-es--compact': compact }" role="status">
    <el-icon v-if="!compact" class="plm-es-icon" aria-hidden="true"><Box /></el-icon>
    <div class="plm-es-title">{{ title }}</div>
    <div v-if="hint" class="plm-es-hint">{{ hint }}</div>
    <div v-if="$slots.default" class="plm-es-action"><slot /></div>
  </div>
</template>

<style scoped>
.plm-es {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--plm-space-1);
  padding: var(--plm-space-5) var(--plm-space-4);
  text-align: center;
}
.plm-es--compact {
  align-items: flex-start;
  padding: var(--plm-space-1) 0;
  text-align: left;
}
.plm-es-icon {
  font-size: 28px;
  color: var(--plm-text-4);
  margin-bottom: var(--plm-space-1);
}
.plm-es-title {
  color: var(--plm-text-2);
  font-size: var(--plm-fs-body);
}
.plm-es-hint {
  color: var(--plm-text-3);
  font-size: var(--plm-fs-aux);
}
.plm-es-action {
  margin-top: var(--plm-space-2);
}
</style>
