<script setup>
import { computed } from 'vue'

/**
 * Paths from the changed parts to everything they reach. Changed parts are on the left, each column to the
 * right is one BOM level up, and documents are below. Dashed lines skip parts that the analysis leaves out.
 */
const props = defineProps({ graph: { type: Object, required: true }, highlight: { type: String, default: '' } })
const emit = defineEmits(['open'])
const W = 200
const H = 50
const GX = 90
const GY = 16

const columns = computed(() => {
  const by = new Map()
  for (const n of props.graph.nodes.filter((x) => x.type === 'PART')) {
    if (!by.has(n.level)) by.set(n.level, [])
    by.get(n.level).push(n)
  }
  return [...by.entries()].sort((a, b) => a[0] - b[0]).map(([, list]) => list)
})
const layout = computed(() => {
  const at = new Map()
  columns.value.forEach((list, c) => list.forEach((n, i) => at.set(n.id, { n, x: 10 + c * (W + GX), y: 10 + i * (H + GY) })))
  const rows = Math.max(1, ...columns.value.map((l) => l.length))
  const docs = props.graph.nodes.filter((x) => x.type === 'DOC')
  const perRow = Math.max(3, columns.value.length)
  const top = 10 + rows * (H + GY) + 30
  docs.forEach((n, i) => at.set(n.id, { n, x: 10 + (i % perRow) * (W + GX), y: top + Math.floor(i / perRow) * (H + GY) }))
  const all = [...at.values()]
  return {
    at,
    boxes: all,
    width: Math.max(...all.map((b) => b.x), 0) + W + 20,
    height: Math.max(...all.map((b) => b.y), 0) + H + 20
  }
})
const edges = computed(() => props.graph.edges.map((e, i) => {
  const a = layout.value.at.get(e.from)
  const b = layout.value.at.get(e.to)
  if (!a || !b) return null
  if (e.kind !== 'BOM') return { key: i, d: `M${a.x + W / 2} ${a.y} L${b.x + W / 2} ${b.y + H}`, dashed: true, title: e.label }
  const x1 = a.x + W
  const m = (x1 + b.x) / 2
  return { key: i, d: `M${x1} ${a.y + H / 2} C${m} ${a.y + H / 2} ${m} ${b.y + H / 2} ${b.x} ${b.y + H / 2}`, dashed: !e.direct, title: e.label, mx: m, my: (a.y + b.y + H) / 2 - 4 }
}).filter(Boolean))
const short = (s, n) => (s && s.length > n ? s.slice(0, n - 1) + '…' : s || '')
const tone = (n) => (n.seed ? 'seed' : n.group === 'CANDIDATE' ? 'candidate' : n.impactType === 'NO_CHANGE' ? 'excluded' : 'evaluated')
</script>

<template>
  <div class="graph" data-test="impact-graph">
    <p class="legend"><i class="seed" />要改的物料 <i class="candidate" />还没评估 <i class="evaluated" />已纳入 <i class="excluded" />已排除　虚线表示中间还隔着别的层级，或是关联文档</p>
    <div class="scroll">
      <svg :width="layout.width" :height="layout.height" role="img" aria-label="影响路径图">
        <g v-for="e in edges" :key="e.key"><title>{{ e.title }}</title><path :d="e.d" class="edge" :class="{ dashed: e.dashed }" /><text v-if="e.mx" :x="e.mx" :y="e.my" class="label">{{ short(e.title, 14) }}</text></g>
        <g v-for="b in layout.boxes" :key="b.n.id" class="node" :class="[tone(b.n), { dim: highlight && !b.n.risks?.includes(highlight) }]" :transform="`translate(${b.x} ${b.y})`" @click="emit('open', b.n)">
          <title>{{ b.n.code }} {{ b.n.name }}</title>
          <rect :width="W" :height="H" rx="6" /><text x="10" y="20" class="code">{{ short(b.n.code, 20) }} {{ b.n.revision }}</text><text x="10" y="38" class="name">{{ short(b.n.name, 15) }}{{ b.n.released ? '（已发布）' : '' }}</text>
        </g>
      </svg>
    </div>
  </div>
</template>

<style scoped>
.graph { padding: 8px 16px; }
.scroll { overflow: auto; max-height: 560px; }
.legend { font-size: 12px; color: var(--plm-text-3); margin: 0 0 8px; }
.legend i { display: inline-block; width: 10px; height: 10px; border-radius: 2px; margin: 0 4px 0 10px; border: 1px solid; }
.legend .seed { border-color: var(--el-color-danger); } .legend .candidate { border-color: var(--el-color-warning); } .legend .evaluated { border-color: var(--el-color-primary); } .legend .excluded { border-color: var(--plm-text-3); }
.edge { fill: none; stroke: var(--plm-text-3); }
.dashed { stroke-dasharray: 4 4; }
.label { font-size: 11px; fill: var(--plm-text-3); text-anchor: middle; }
.node { cursor: pointer; }
.node rect { fill: var(--plm-bg-card); stroke: var(--el-color-primary); stroke-width: 1.5; }
.node.seed rect { stroke: var(--el-color-danger); } .node.candidate rect { stroke: var(--el-color-warning); } .node.excluded rect { stroke: var(--plm-text-3); }
.node.dim { opacity: 0.25; }
.code { font-size: 12px; font-weight: 600; fill: var(--plm-text-1); } .name { font-size: 12px; fill: var(--plm-text-2); }
</style>
