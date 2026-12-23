<script setup>
import { computed } from 'vue'

/**
 * 只读属性列表。
 *
 * 用在两个地方：详情页的"当前属性"、版本历史里每个小版本的属性快照。
 * 两处**必须长得一模一样**，否则用户对比"A.1 和 A.2 有什么不同"时，
 * 会分不清是值变了还是展示方式变了。
 */
const props = defineProps({
  /** IbaValueVO[] */
  values: { type: Array, default: () => [] },
  /** 与另一份对比时的差异标记：ibaCode -> 'left' | 'right' | 'changed' */
  highlight: { type: Object, default: () => ({}) }
})

const rows = computed(() => props.values || [])
</script>

<template>
  <div v-if="!rows.length" class="plm-empty">
    该版本没有属性值
  </div>

  <div v-else class="plm-attr-table">
    <div
      v-for="v in rows"
      :key="v.ibaCode"
      class="plm-attr-row"
      :class="{ 'plm-attr-row--changed': highlight[v.ibaCode] === 'changed' }"
    >
      <div class="plm-attr-name">
        {{ v.name }}
        <span class="plm-field-tag">{{ v.ibaCode }}</span>
      </div>
      <div class="plm-attr-val">
        <span v-if="v.display !== null && v.display !== undefined && v.display !== ''">
          {{ v.display }}
        </span>
        <span v-else class="plm-diff-val--empty">未填</span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.plm-attr-table {
  border-top: 1px solid var(--plm-border);
}
.plm-attr-row {
  display: grid;
  grid-template-columns: 220px 1fr;
  gap: 14px;
  padding: 9px 2px;
  border-bottom: 1px solid var(--plm-border);
  align-items: baseline;
}
.plm-attr-row:last-child {
  border-bottom: none;
}
.plm-attr-row--changed {
  background: var(--plm-warning-bg);
}
.plm-attr-name {
  font-size: 12.5px;
  color: var(--plm-text-2);
}
.plm-attr-val {
  font-size: 13px;
  color: var(--plm-text-1);
  word-break: break-all;
}
</style>
