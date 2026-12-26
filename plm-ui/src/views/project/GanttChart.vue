<script setup>
import { computed } from 'vue'

/**
 * Bars of the tasks over time. Rows are given in display order; those without dates stay empty. Drawn as
 * SVG because it is only shown, never dragged: dates are edited in the task form.
 */
const props = defineProps({ rows: { type: Array, required: true }, rowHeight: { type: Number, default: 34 } })
const emit = defineEmits(['pick'])
const DAY = 86400000
const HEAD = 34
const toDay = (s) => Math.round(Date.parse(s + 'T00:00:00Z') / DAY)
const toText = (d) => new Date(d * DAY).toISOString().slice(0, 10)
const now = new Date()
const today = toDay(`${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`)

const range = computed(() => {
  const days = props.rows.flatMap((r) => [r.planStart, r.planEnd]).filter(Boolean).map(toDay)
  if (!days.length) return null
  const from = Math.min(...days) - 3
  const to = Math.max(...days) + 7
  const span = to - from
  // Wide enough to read short plans, but never so wide that a plan of years cannot be scrolled
  return { from, to, px: span <= 60 ? 18 : span <= 200 ? 8 : span <= 800 ? 3 : 1 }
})
const x = (day) => (day - range.value.from) * range.value.px
const width = computed(() => (range.value ? x(range.value.to) : 0))
const height = computed(() => HEAD + props.rows.length * props.rowHeight)
const ticks = computed(() => {
  const { from, to, px } = range.value
  const out = []
  if (px >= 8) {
    // Mondays: 1970-01-05 was one, which is day 4
    for (let d = from + ((4 - from) % 7 + 7) % 7; d < to; d += 7) out.push({ d, label: toText(d).slice(5) })
  } else {
    for (let d = from; d < to; d++) {
      const s = toText(d)
      if (s.endsWith('-01') && (px >= 3 || s.endsWith('-01-01'))) out.push({ d, label: s.slice(0, 7) })
    }
  }
  return out
})
const bars = computed(() => props.rows.map((r, i) => {
  if (!r.planStart && !r.planEnd) return null
  const s = toDay(r.planStart || r.planEnd)
  const e = toDay(r.planEnd || r.planStart)
  return { r, x: x(s), w: Math.max((e - s + 1) * range.value.px, 3), y: HEAD + i * props.rowHeight }
}))
const links = computed(() => {
  const at = new Map(props.rows.map((r, i) => [r.id, bars.value[i]]))
  return props.rows.flatMap((r) => r.predecessors.map((p) => ({ a: at.get(p.predecessorId), b: at.get(r.id), key: p.predecessorId + r.id })))
    .filter((l) => l.a && l.b)
    .map((l) => {
      const mid = props.rowHeight / 2
      const x1 = l.a.x + l.a.w
      return { key: l.key, d: `M${x1} ${l.a.y + mid} h6 V${l.b.y + mid} H${l.b.x}` }
    })
})
const color = (r) => (r.taskType === 'PHASE' ? 'var(--plm-text-3, #888)' : r.stateCode === 'DONE' ? 'var(--el-color-success)' : r.overdue ? 'var(--el-color-danger)' : r.critical ? 'var(--el-color-warning)' : 'var(--el-color-primary)')
</script>

<template>
  <div class="gantt" data-test="gantt">
    <p v-if="!range" class="plm-dim" style="padding: 8px 12px">任务还没有计划日期</p>
    <svg v-else :width="width" :height="height" role="img" aria-label="项目甘特图">
      <g v-for="t in ticks" :key="t.d"><line :x1="x(t.d)" :x2="x(t.d)" y1="20" :y2="height" class="grid" /><text :x="x(t.d) + 2" y="16" class="tick">{{ t.label }}</text></g>
      <line v-for="(r, i) in rows" :key="r.id" x1="0" :x2="width" :y1="HEAD + (i + 1) * rowHeight" :y2="HEAD + (i + 1) * rowHeight" class="grid" />
      <line v-if="today >= range.from && today <= range.to" :x1="x(today)" :x2="x(today)" y1="20" :y2="height" class="today" />
      <path v-for="l in links" :key="l.key" :d="l.d" class="link" />
      <template v-for="b in bars" :key="b?.r.id">
        <g v-if="b" class="bar" @click="emit('pick', b.r)">
          <title>{{ b.r.name }}：{{ b.r.planStart }} ~ {{ b.r.planEnd }}，进度 {{ b.r.progress }}%</title>
          <path v-if="b.r.taskType === 'MILESTONE'" :d="`M${b.x + range.px / 2} ${b.y + 8} l9 9 l-9 9 l-9 -9 z`" :fill="color(b.r)" />
          <template v-else>
            <rect :x="b.x" :y="b.y + (b.r.taskType === 'PHASE' ? 13 : 9)" :width="b.w" :height="b.r.taskType === 'PHASE' ? 8 : 16" rx="3" :fill="color(b.r)" opacity="0.35" />
            <rect :x="b.x" :y="b.y + (b.r.taskType === 'PHASE' ? 13 : 9)" :width="(b.w * b.r.progress) / 100" :height="b.r.taskType === 'PHASE' ? 8 : 16" rx="3" :fill="color(b.r)" />
          </template>
        </g>
      </template>
    </svg>
  </div>
</template>

<style scoped>
.gantt { overflow-x: auto; }
svg { display: block; }
.grid { stroke: var(--plm-border, #e5e7eb); stroke-width: 1; }
.tick { font-size: 11px; fill: var(--plm-text-3, #888); }
.today { stroke: var(--el-color-danger); stroke-dasharray: 3 3; }
.link { fill: none; stroke: var(--plm-text-3, #999); stroke-width: 1; }
.bar { cursor: pointer; }
</style>
