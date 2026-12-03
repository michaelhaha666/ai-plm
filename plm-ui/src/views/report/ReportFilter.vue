<script setup>
/**
 * 报表 / 看板共用的筛选条：期间（含两端）+ 组织（含下级）。
 *
 * 状态放在路由 query 里（from / to / orgId）：看板下钻到报表、把链接发给别人，
 * 打开的都是同一个口径 —— 放在组件 state 里，一刷新 / 一转发口径就丢了。
 * ★ orgId 是雪花 ID，字符串原样传，永不 Number()（docs/20 坑 11）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { reportApi } from '@/api'

const emit = defineEmits(['change'])
const route = useRoute()
const router = useRouter()
const orgs = ref([])

function iso(d) {
  const z = new Date(d.getTime() - d.getTimezoneOffset() * 60000)
  return z.toISOString().slice(0, 10)
}
function daysAgo(n) {
  const d = new Date()
  d.setDate(d.getDate() - n)
  return iso(d)
}

const range = computed({
  get: () => [route.query.from || daysAgo(29), route.query.to || iso(new Date())],
  set: (v) => push({ from: v?.[0], to: v?.[1] })
})
const orgId = computed({
  get: () => route.query.orgId || '',
  set: (v) => push({ orgId: v || undefined })
})

const QUICK = [
  { label: '近 7 天', days: 6 },
  { label: '近 30 天', days: 29 },
  { label: '近 90 天', days: 89 },
  { label: '近一年', days: 364 }
]
function quick(days) {
  push({ from: daysAgo(days), to: iso(new Date()) })
}
function isQuick(days) {
  return range.value[0] === daysAgo(days) && range.value[1] === iso(new Date())
}

function push(patch) {
  const q = { ...route.query, ...patch }
  Object.keys(q).forEach((k) => q[k] === undefined && delete q[k])
  router.replace({ query: q })
}

/** 交给页面发请求的参数 */
const params = computed(() => ({
  from: range.value[0],
  to: range.value[1],
  ...(orgId.value ? { orgId: orgId.value } : {})
}))
defineExpose({ params })

onMounted(async () => {
  try {
    orgs.value = (await reportApi.orgs()) || []
  } catch {
    orgs.value = []
  }
})
</script>

<template>
  <div class="rf">
    <div class="rf-quick">
      <button v-for="q in QUICK" :key="q.days" type="button" class="rf-chip"
              :class="{ on: isQuick(q.days) }" @click="quick(q.days)">{{ q.label }}</button>
    </div>
    <el-date-picker v-model="range" type="daterange" value-format="YYYY-MM-DD" range-separator="至"
                    start-placeholder="开始" end-placeholder="结束（含当天）" :clearable="false"
                    style="width: 260px" size="default" />
    <el-select v-model="orgId" placeholder="全部组织" clearable filterable style="width: 200px">
      <el-option v-for="o in orgs" :key="o.id" :value="o.id" :label="o.name">
        <span :style="{ paddingLeft: (o.depth * 14) + 'px' }">{{ o.name }}</span>
      </el-option>
    </el-select>
    <span class="rf-hint">组织含下级</span>
    <div class="rf-extra"><slot /></div>
  </div>
</template>

<style scoped>
.rf { display: flex; align-items: center; flex-wrap: wrap; gap: var(--plm-space-2) var(--plm-space-3); }
.rf-quick { display: inline-flex; border: 1px solid var(--plm-border-strong); border-radius: var(--plm-radius-sm); overflow: hidden; }
.rf-chip {
  border: 0; background: var(--plm-bg-card); color: var(--plm-text-2);
  padding: 0 12px; height: 30px; font-size: var(--plm-fs-body); cursor: pointer;
}
.rf-chip + .rf-chip { border-left: 1px solid var(--plm-border); }
.rf-chip:hover { color: var(--plm-primary); }
.rf-chip.on { background: var(--plm-primary-soft); color: var(--plm-primary); font-weight: 600; }
.rf-chip:focus-visible { outline: 2px solid var(--plm-primary); outline-offset: -2px; }
.rf :deep(.el-date-editor.el-range-editor) { width: 260px; flex: none; }
.rf-hint { font-size: var(--plm-fs-aux); color: var(--plm-text-3); }
.rf-extra { margin-left: auto; display: flex; gap: var(--plm-space-2); }
</style>
