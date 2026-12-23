<script setup>
/**
 * 页头：标题 + 状态 + 一句话说明 + 主次操作 + 可折叠的"了解更多"。
 *
 * 用户进页面先要回答三件事：这是什么、现在什么状态、下一步能做什么 ——
 * 对应标题行（#status）、说明行（subtitle / #meta）、右侧操作区（#actions）。
 * 设计说明类长文（"为什么这么设计"）放进 #help，默认收起：内容不删，只降层级。
 *
 * ★ 输出的 DOM 保留 .plm-page-head / h2.plm-page-title / p.plm-page-desc ——
 *   框架 E2E 靠 .plm-page-title 判断页面真的渲染了，BOM E2E 读 .plm-page-desc。
 */
import { ref, useSlots } from 'vue'

const props = defineProps({
  title: { type: String, default: '' },
  /** 一句话说明：页面是干什么的 / 对象是什么。长说明请放 #help */
  subtitle: { type: String, default: '' },
  /** 标题用等宽字体（编码类标题，如物料号） */
  mono: { type: Boolean, default: false },
  /** 显示返回链接；传字符串作为文案 */
  back: { type: [Boolean, String], default: false },
  /** "了解更多"默认是否展开 */
  helpOpen: { type: Boolean, default: false }
})
const emit = defineEmits(['back'])
const slots = useSlots()
const showHelp = ref(props.helpOpen)
</script>

<template>
  <header class="plm-page-head plm-ph">
    <div class="plm-ph-main">
      <button v-if="back" type="button" class="plm-ph-back" @click="emit('back')">
        <el-icon><ArrowLeft /></el-icon>{{ typeof back === 'string' ? back : '返回' }}
      </button>
      <div class="plm-ph-titleline">
        <h2 class="plm-page-title" :class="{ 'plm-mono': mono }">
          <slot name="title">{{ title || '—' }}</slot>
        </h2>
        <div v-if="slots.status" class="plm-ph-status"><slot name="status" /></div>
      </div>
      <p v-if="subtitle || slots.subtitle" class="plm-page-desc plm-ph-sub">
        <slot name="subtitle">{{ subtitle }}</slot>
        <button v-if="slots.help" type="button" class="plm-ph-helpbtn" :aria-expanded="showHelp"
                @click="showHelp = !showHelp">
          {{ showHelp ? '收起说明' : '了解更多' }}
        </button>
      </p>
      <div v-if="slots.meta" class="plm-ph-meta"><slot name="meta" /></div>
      <div v-if="slots.help && showHelp" class="plm-ph-help"><slot name="help" /></div>
    </div>
    <div v-if="slots.actions" class="plm-ph-actions"><slot name="actions" /></div>
  </header>
</template>

<style scoped>
.plm-ph {
  margin-bottom: var(--plm-space-4);
  align-items: flex-start;
}
.plm-ph-main {
  min-width: 0;
  flex: 1;
}
.plm-ph-back {
  display: inline-flex;
  align-items: center;
  gap: var(--plm-space-1);
  padding: 0;
  margin-bottom: var(--plm-space-2);
  border: 0;
  background: none;
  color: var(--plm-text-3);
  font-size: var(--plm-fs-aux);
  cursor: pointer;
}
.plm-ph-back:hover,
.plm-ph-back:focus-visible {
  color: var(--plm-primary);
}
.plm-ph-titleline {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--plm-space-2) var(--plm-space-3);
}
.plm-ph-titleline :deep(.plm-page-title) {
  font-size: var(--plm-fs-title);
  line-height: 1.3;
}
.plm-ph-status {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--plm-space-2);
}
.plm-ph-sub {
  margin-top: var(--plm-space-1);
  color: var(--plm-text-2);
  font-size: var(--plm-fs-body);
}
.plm-ph-helpbtn {
  margin-left: var(--plm-space-2);
  padding: 0;
  border: 0;
  background: none;
  color: var(--plm-primary);
  font-size: var(--plm-fs-aux);
  cursor: pointer;
}
.plm-ph-helpbtn:focus-visible,
.plm-ph-back:focus-visible {
  outline: 2px solid var(--plm-primary);
  outline-offset: 2px;
}
/* 标题栏：像图纸右下角那样分格，每格一个事实。详情页一眼核对"这是哪一版的哪颗件" */
.plm-ph-meta {
  display: inline-flex;
  flex-wrap: wrap;
  margin-top: var(--plm-space-3);
  border: 1px solid var(--plm-border-strong);
  border-radius: var(--plm-radius-sm);
  background: var(--plm-bg-card);
  color: var(--plm-text-2);
  font-size: var(--plm-fs-body);
  overflow: hidden;
}
.plm-ph-meta > :deep(*) {
  padding: 6px 14px;
  margin: 0 0 -1px -1px;
  border-left: 1px solid var(--plm-border);
  border-bottom: 1px solid var(--plm-border);
}
.plm-ph-meta :deep(b) { font-weight: 600; color: var(--plm-text-1); }
.plm-ph-help {
  margin-top: var(--plm-space-3);
  padding: var(--plm-space-3) var(--plm-space-4);
  max-width: 820px;
  border-radius: var(--plm-radius-sm);
  background: var(--plm-neutral-bg);
  color: var(--plm-text-2);
  font-size: var(--plm-fs-aux);
  line-height: 1.7;
}
.plm-ph-actions :deep(.el-button + .el-button) { margin-left: 0; }
.plm-ph-titleline :deep(.plm-page-title .plm-mono) { font-size: .92em; font-weight: 600; margin-right: 4px; }
.plm-ph-actions {
  display: flex;
  align-items: center;
  gap: var(--plm-space-2);
  flex-shrink: 0;
  flex-wrap: wrap;
  justify-content: flex-end;
}
</style>
