<script setup>
/**
 * 页面说明：默认一行，超出时给"展开 / 收起"。
 *
 * 很多页面的说明里写着"为什么这么设计"的长文 —— 内容有价值，但不该挤掉真正要操作的东西。
 * 这里不删内容，只降层级：默认收成一行，需要的人点开看。
 *
 * ★ 输出仍是 p.plm-page-desc（BOM E2E 读它的 textContent；收起只是 CSS 截断，文字一个不少）。
 * 全局注册为 <PlmPageDesc>，页面里把 <p class="plm-page-desc"> 换成它即可，内部绑定原样保留。
 */
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'

const open = ref(false)
const overflow = ref(false)
const el = ref(null)
let ro = null

function measure() {
  const p = el.value
  if (!p) return
  // 收起态下内容高度超过可视高度 = 有被截掉的部分
  overflow.value = open.value || p.scrollHeight > p.clientHeight + 2
}

onMounted(async () => {
  await nextTick()
  measure()
  if (typeof ResizeObserver !== 'undefined' && el.value) {
    ro = new ResizeObserver(measure)
    ro.observe(el.value)
  }
})
onBeforeUnmount(() => ro?.disconnect())
</script>

<template>
  <div class="plm-desc-wrap">
    <p ref="el" class="plm-page-desc plm-desc" :class="{ 'plm-desc--open': open }"><slot /></p>
    <button v-if="overflow" type="button" class="plm-desc-toggle" :aria-expanded="open"
            @click="open = !open; $nextTick(measure)">
      {{ open ? '收起' : '展开' }}
    </button>
  </div>
</template>

<style scoped>
.plm-desc-wrap {
  display: flex;
  align-items: flex-start;
  gap: var(--plm-space-2);
  max-width: 860px;
  margin-top: 6px;
}
.plm-desc-wrap .plm-desc { margin: 0; min-width: 0; font-size: var(--plm-fs-body); }
.plm-desc {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 1;
  line-clamp: 1;
  overflow: hidden;
  color: var(--plm-text-2);
}
.plm-desc--open {
  display: block;
  -webkit-line-clamp: unset;
  line-clamp: unset;
}
.plm-desc-toggle {
  flex: none;
  padding: 0;
  line-height: 1.6;
  border: 0;
  background: none;
  color: var(--plm-primary);
  font-size: var(--plm-fs-aux);
  cursor: pointer;
}
</style>
