<script setup>
/**
 * 区块卡片：标题 + 计数 / 标签 + 右侧操作 + 内容。
 *
 * ★ 输出保留 .plm-card / .plm-card-head / .plm-card-title / .plm-card-body ——
 *   BOM E2E 按这几个类名找卡片，老页面的样式也挂在它们上面。
 */
import { useSlots } from 'vue'

defineProps({
  title: { type: String, default: '' },
  /** 标题旁的小字（计数 / 版本号等） */
  tag: { type: [String, Number], default: '' },
  /** 内容区不留内边距（表格直接贴边） */
  flush: { type: Boolean, default: false },
  /** 紧凑内边距（详情页右栏） */
  compact: { type: Boolean, default: false }
})
const slots = useSlots()
</script>

<template>
  <section class="plm-card plm-sc">
    <div v-if="title || slots.title || slots.extra" class="plm-card-head plm-sc-head">
      <h3 class="plm-card-title">
        <slot name="title">{{ title }}</slot>
        <span v-if="tag !== '' && tag !== null" class="plm-sc-tag">{{ tag }}</span>
      </h3>
      <div v-if="slots.extra" class="plm-sc-extra"><slot name="extra" /></div>
    </div>
    <div class="plm-card-body" :class="{ 'plm-card-body--flush': flush, 'plm-sc-compact': compact }">
      <slot />
    </div>
  </section>
</template>

<style scoped>
.plm-sc + .plm-sc {
  margin-top: var(--plm-space-4);
}
.plm-sc-head {
  padding: var(--plm-space-3) var(--plm-space-4);
}
.plm-sc-head .plm-card-title {
  display: inline-flex;
  align-items: center;
  gap: var(--plm-space-2);
  font-size: var(--plm-fs-section);
}
.plm-sc-tag {
  font-size: var(--plm-fs-aux);
  font-weight: 400;
  color: var(--plm-text-3);
}
.plm-sc-extra {
  display: flex;
  align-items: center;
  gap: var(--plm-space-2);
  color: var(--plm-text-3);
  font-size: var(--plm-fs-aux);
}
.plm-sc-compact {
  padding: var(--plm-space-3) var(--plm-space-4);
}
</style>
