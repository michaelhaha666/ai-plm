/**
 * 平台数据的**共享缓存**（能力开关 + 业务表清单）。
 *
 * 为什么要做模块级缓存而不是每个页面各自 onMounted 去取：
 * 框架页有 ~50 个，用户点着看会连续打开十几个。每个页面各发一次请求的话，
 * 同一份平台数据要被拉十几次，而且**页面之间会不一致**（比如你在 A 页看到
 * 能力是开的，点进 B 页因为请求早发了几十毫秒，显示的是还没开的旧值）。
 *
 * 缓存策略：首次调用发一次请求，并发的多个调用共享同一个 Promise
 * （不是"先判断 loaded 再发"——那样并发首屏会同时穿透）。
 */
import { computed, ref } from 'vue'
import { adminApi } from '@/api'

const capabilities = ref([])
const tables = ref([])
const overview = ref(null)
const loading = ref(false)
const error = ref('')

/** 并发去重：见文件头注释 */
let inflight = null

/** capCode -> CapabilityVO */
const capMap = computed(() => {
  const m = new Map()
  capabilities.value.forEach((c) => m.set(c.capCode, c))
  return m
})

/** tableName -> TableStatVO */
const tableMap = computed(() => {
  const m = new Map()
  tables.value.forEach((t) => m.set(t.tableName, t))
  return m
})

/** 按表名前缀归类，供"这个模块涉及哪些表"的兜底匹配用 */
function tablesByNames(names) {
  if (!names || !names.length) return []
  return names.map((n) => tableMap.value.get(n) || { tableName: n, approxRows: null })
}

async function load(force = false) {
  if (inflight && !force) return inflight
  if (capabilities.value.length && !force) return null

  loading.value = true
  error.value = ''
  inflight = Promise.all([
    adminApi.capabilities(),
    adminApi.tables(),
    // 总览单独容错：它只是概览页的锦上添花，失败了不该让框架页整页报错
    adminApi.capabilitiesOverview().catch(() => null)
  ])
    .then(([caps, tbs, ov]) => {
      capabilities.value = caps || []
      tables.value = tbs || []
      overview.value = ov || null
    })
    .catch((e) => {
      // ★ 不把异常往上抛：框架页在数据接口挂掉时**仍然要有内容**
      //   （注册表里写的东西是本地常量）。抛出去只会得到一个白屏，
      //   而白屏无法告诉读者"是接口挂了还是页面没写"。
      error.value = e?.message || String(e)
    })
    .finally(() => {
      loading.value = false
      inflight = null
    })

  return inflight
}

/** 按 capability 分类统计（供概览页） */
function capsByCategory() {
  const acc = {}
  capabilities.value.forEach((c) => {
    const k = c.category || 'OTHER'
    acc[k] = acc[k] || { total: 0, enabled: 0, effective: 0 }
    acc[k].total += 1
    if (c.enabled) acc[k].enabled += 1
    if (c.effectiveEnabled) acc[k].effective += 1
  })
  return acc
}

export function usePlatformData() {
  return {
    capabilities,
    tables,
    overview,
    loading,
    error,
    capMap,
    tableMap,
    load,
    tablesByNames,
    capsByCategory
  }
}
