<script setup>
import { computed, ref, onMounted, watch } from 'vue'
import { useRouter } from 'vue-router'
import { bomApi, changeApi, docApi, partApi, metaApi } from '@/api'
import { toastError } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import { APP_NAME, APP_VERSION } from '@/brand'
import PageHeader from '@/components/PageHeader.vue'
import { MODULE_GROUPS, MODULE_STATUS, statusCounts } from '@/modules/registry'
import { usePlatformData } from '@/modules/platformData'
import AiBriefingCard from '@/views/ai/AiBriefingCard.vue'

/**
 * 概览 —— 进系统的第一屏。按"人进来要回答的问题"排先后：
 *  ① 今天有什么要我处理（AI 简报 + 待办计数）；
 *  ② 库里现在有多少东西，点数字直接进列表；
 *  ③ 这个系统有哪些功能（产品地图，状态取自注册表，与侧栏同源）；
 *  ④ 系统本身是否正常（探针 / 能力 / 数据规模）—— 运维才看，默认收起，有异常时自动展开。
 *
 * ★ 「预留」与「已规划」分开显示：混在一起会让人误判进度。
 */
const router = useRouter()
const auth = useAuthStore()
const { load, overview, capabilities, tables, capsByCategory } = usePlatformData()

const probes = ref([
  { key: 'api', label: '后端进程', status: 'pending', detail: '' },
  { key: 'db', label: '数据库', status: 'pending', detail: '' },
  { key: 'meta', label: '参考数据', status: 'pending', detail: '' }
])
const stats = ref({ parts: 0, types: 0, ibas: 0, units: 0, stages: 0 })
const loading = ref(false)

// ---- 模块地图 --------------------------------------------------------------
const counts = computed(() => statusCounts())

const groupMap = computed(() =>
  MODULE_GROUPS.filter((g) => !g.modules.some((m) => m.path === 'overview')).map((g) => {
    const vis = g.modules.filter((m) => !m.hidden && (!m.perm || auth.has(m.perm)))
    const ready = vis.filter((m) => m.status === 'READY').length
    return {
      key: g.key,
      name: g.name,
      icon: g.icon,
      total: vis.length,
      ready,
      pct: vis.length ? Math.round((ready / vis.length) * 100) : 0,
      items: vis
    }
  }).filter((g) => g.total > 0)
)

/** 悬停说明：成熟度 + 本页就地的 AI 能力（注册表 ai 字段，docs/21 §3.4） */
function chipTitle(m) {
  const hint = (MODULE_STATUS[m.status] || {}).hint || ''
  if (!m.ai?.length) return hint
  return hint + '\nAI：' + m.ai.map((a) => `${a.name}（${a.level}）`).join('、')
}

function go(m) {
  router.push('/' + m.path.replace(/^\//, ''))
}

// ---- 数据规模 --------------------------------------------------------------
const tableTotal = computed(() => tables.value.length)
/** 只挑几个"一眼知道系统有没有数据"的业务表 */
const KEY_TABLES = ['part', 'part_revision', 'bom_structure', 'bom_line', 'bom_closure', 'md_iba_value']
const keyTableRows = computed(() =>
  KEY_TABLES.map((n) => {
    const hit = tables.value.find((t) => t.tableName === n)
    return { name: n, rows: hit ? hit.approxRows : null }
  })
)

const capCats = computed(() => {
  const m = capsByCategory()
  return Object.keys(m)
    .sort()
    .map((k) => ({ key: k, ...m[k] }))
})

const CATEGORY_LABEL = {
  EXT: '扩展内核',
  DOC: '文档',
  STRUCT: '结构',
  MD: '主数据',
  CHG: '变更',
  INT: '集成',
  AI: '智能'
}

// ---- 探针 ------------------------------------------------------------------
async function runProbes() {
  loading.value = true

  // 1) 进程存活（不依赖数据库）
  try {
    const r = await metaApi.ping()
    setProbe('api', 'ok', `app=${r?.app || APP_NAME}`)
  } catch (e) {
    setProbe('api', 'fail', e?.message || '无法连接')
  }

  // 2) 数据库：用最小的分页查询探。total 拿到就说明库通了
  try {
    const p = await partApi.page({ current: 1, size: 1 })
    setProbe('db', 'ok', `物料表可读，共 ${p?.total ?? 0} 条`)
    stats.value.parts = p?.total ?? 0
  } catch (e) {
    setProbe('db', 'fail', e?.message || '查询失败')
  }

  // 3) 参考数据齐不齐
  const [t, i, u, s] = await Promise.allSettled([
    metaApi.listTypes(),
    metaApi.listIbas({}),
    metaApi.units(),
    metaApi.stages()
  ])
  stats.value.types = t.status === 'fulfilled' ? (t.value?.length ?? 0) : 0
  stats.value.ibas = i.status === 'fulfilled' ? (i.value?.length ?? 0) : 0
  stats.value.units = u.status === 'fulfilled' ? (u.value?.length ?? 0) : 0
  stats.value.stages = s.status === 'fulfilled' ? (s.value?.length ?? 0) : 0

  const failed = [t, i, u, s].filter((x) => x.status === 'rejected').length
  if (failed === 0 && stats.value.types > 0) {
    setProbe('meta', 'ok', `${stats.value.types} 类型 / ${stats.value.ibas} 属性 / ${stats.value.units} 单位`)
  } else if (failed === 0) {
    setProbe('meta', 'warn', '接口正常，但没有任何软类型 —— 请检查迁移是否执行完整')
  } else {
    setProbe('meta', 'fail', `${failed} 个参考数据接口不可用`)
  }

  loading.value = false
}

function setProbe(key, status, detail) {
  const p = probes.value.find((x) => x.key === key)
  if (p) {
    p.status = status
    p.detail = detail
  }
}

function probeType(status) {
  return status === 'ok' ? 'success' : status === 'warn' ? 'warning' : status === 'fail' ? 'danger' : 'info'
}

function probeText(status) {
  return status === 'ok' ? '正常' : status === 'warn' ? '注意' : status === 'fail' ? '异常' : '检测中'
}

function fmtRows(n) {
  if (n === null || n === undefined) return '—'
  if (n >= 1000000) return `${(n / 1000000).toFixed(1)}M+`
  if (n >= 10000) return `${Math.round(n / 1000)}K+`
  return String(n)
}

// ---- 问候与规模 ------------------------------------------------------------
const now = new Date()
const hello = (() => {
  const h = now.getHours()
  return h < 5 ? '夜深了' : h < 11 ? '早上好' : h < 13 ? '中午好' : h < 18 ? '下午好' : '晚上好'
})()
const today = now.toLocaleDateString('zh-CN', { year: 'numeric', month: 'long', day: 'numeric', weekday: 'long' })

/** 四个主对象的总数。没权限的那一项显示"—"，不影响其余三项 */
const totals = ref([
  { key: 'part', label: '物料', to: '/parts', icon: 'Files', n: undefined },
  { key: 'bom', label: 'BOM 结构', to: '/bom', icon: 'Share', n: undefined },
  { key: 'doc', label: '图文档', to: '/doc', icon: 'Document', n: undefined },
  { key: 'change', label: '变更单', to: '/change', icon: 'Promotion', n: undefined }
])
async function loadTotals() {
  const one = { current: 1, size: 1 }
  const rs = await Promise.allSettled([partApi.page(one), bomApi.pageStructures(one), docApi.page(one), changeApi.page(one)])
  rs.forEach((r, i) => { totals.value[i].n = r.status === 'fulfilled' ? Number(r.value?.total ?? 0) : null })
}

const quick = computed(() => [
  { label: '新建物料', icon: 'Plus', to: { path: '/parts', query: { create: '1' } }, perm: 'CREATE' },
  { label: '从 Excel 导入 BOM', icon: 'Upload', to: '/bom/import', perm: 'CREATE' },
  { label: '上传图纸', icon: 'DocumentAdd', to: '/doc', perm: 'CREATE' },
  { label: '反查被引用', icon: 'Connection', to: '/bom/where-used' },
  { label: '对比 BOM 差异', icon: 'Switch', to: '/bom/diff' }
].filter((x) => !x.perm || auth.has(x.perm)))

const sysOpen = ref(false)
const worst = computed(() => ['fail', 'warn', 'pending', 'ok'].find((s) => probes.value.some((p) => p.status === s)))
const sysText = computed(() => ({ ok: '全部正常', warn: '有一项需要留意', fail: '有服务异常', pending: '检测中' })[worst.value])
watch(worst, (w) => { if (w === 'fail') sysOpen.value = true })

onMounted(() => {
  loadTotals()
  runProbes().catch(toastError)
  load()
})
</script>

<template>
  <div class="plm-page">
    <PageHeader :title="`${hello}，${auth.displayName || '欢迎'}`" :subtitle="today" />

    <div class="ov-top">
      <!-- AI 今日简报（能力关掉整张卡片不出现） -->
      <div class="ov-left">
        <AiBriefingCard class="ov-brief" />
        <div class="ov-totals plm-card">
          <router-link v-for="t in totals" :key="t.key" :to="t.to" class="ov-total">
            <span class="ov-total-l"><el-icon :size="15"><component :is="t.icon" /></el-icon>{{ t.label }}</span>
            <b>{{ t.n === undefined ? ' ' : t.n === null ? '—' : t.n.toLocaleString('zh-CN') }}</b>
          </router-link>
        </div>
      </div>
      <nav class="plm-card ov-quick" aria-label="常用操作">
        <h3 class="plm-card-title">常用操作</h3>
        <router-link v-for="a in quick" :key="a.label" :to="a.to">
          <el-icon :size="16"><component :is="a.icon" /></el-icon><span>{{ a.label }}</span>
          <el-icon :size="12" class="ov-arrow"><ArrowRight /></el-icon>
        </router-link>
      </nav>
    </div>

    <!-- 产品地图 -->
    <section class="plm-card">
      <div class="plm-card-head">
        <h3 class="plm-card-title">产品地图</h3>
        <div class="ov-legend">
          <span class="plm-ov-sitem"><b>{{ counts.READY }}</b> 可用</span>
          <span class="plm-ov-sitem"><b>{{ counts.PARTIAL }}</b> 部分可用</span>
          <span class="plm-ov-sitem"><b>{{ counts.PLANNED }}</b> 已规划</span>
          <span class="plm-ov-sitem ov-dim"><b>{{ counts.RESERVED }}</b> 有意预留</span>
        </div>
      </div>
      <div class="plm-ov-groups">
        <div v-for="g in groupMap" :key="g.key" class="plm-ov-group">
          <h4><el-icon :size="15"><component :is="g.icon" /></el-icon>{{ g.name }}</h4>
          <ul>
            <li v-for="m in g.items" :key="m.key">
              <button type="button" class="plm-ov-chip" :class="'is-' + m.status.toLowerCase()" :title="chipTitle(m)" @click="go(m)">
                {{ m.title }}<span v-if="m.ai?.length" class="ov-ai" data-test="ov-ai-badge">AI</span>
              </button>
            </li>
          </ul>
        </div>
      </div>
    </section>

    <!-- 系统状态 -->
    <section class="plm-card ov-sys">
      <button type="button" class="ov-syshead" :aria-expanded="sysOpen" @click="sysOpen = !sysOpen">
        <el-icon :size="12" class="ov-caret" :class="{ on: sysOpen }"><ArrowRight /></el-icon>
        <span class="plm-card-title">系统状态</span>
        <el-tag size="small" :type="probeType(worst)" effect="light">{{ sysText }}</el-tag>
        <span class="ov-dim">{{ APP_NAME }} {{ APP_VERSION }}</span>
      </button>
      <div v-if="sysOpen" class="ov-sysbody">
        <div>
          <div class="ov-h">
            <h4>运行自检</h4>
            <el-button link type="primary" size="small" :loading="loading" @click="runProbes">重新检测</el-button>
          </div>
          <dl class="ov-kv">
            <div v-for="p in probes" :key="p.key">
              <dt>{{ p.label }}</dt>
              <dd><el-tag size="small" :type="probeType(p.status)" effect="light">{{ probeText(p.status) }}</el-tag> <span class="ov-dim">{{ p.detail }}</span></dd>
            </div>
          </dl>
        </div>
        <div>
          <div class="ov-h">
            <h4>能力开关</h4>
            <el-button link type="primary" size="small" @click="router.push('/system/capabilities')">去管理</el-button>
          </div>
          <dl v-if="overview" class="ov-kv">
            <div><dt>登记 / 生效</dt><dd>{{ overview.registeredCount }} / {{ overview.effectiveCount }}</dd></div>
            <div v-for="c in capCats" :key="c.key"><dt>{{ CATEGORY_LABEL[c.key] || c.key }}</dt><dd>{{ c.effective }} / {{ c.total }} 生效</dd></div>
          </dl>
          <p v-else-if="!capabilities.length" class="ov-dim">未取到能力清单。</p>
        </div>
        <div>
          <div class="ov-h"><h4>数据规模</h4><span class="ov-dim">{{ tableTotal }} 张业务表，行数为估算</span></div>
          <dl class="ov-kv">
            <div v-for="t in keyTableRows" :key="t.name"><dt class="plm-mono">{{ t.name }}</dt><dd>{{ fmtRows(t.rows) }}</dd></div>
          </dl>
        </div>
        <div>
          <div class="ov-h"><h4>我的权限</h4></div>
          <div class="ov-perm"><el-tag v-for="p in auth.permissions" :key="p" size="small" effect="plain">{{ p }}</el-tag><span v-if="!auth.permissions.length" class="ov-dim">无</span></div>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.ov-top { display: grid; grid-template-columns: minmax(0, 1fr) 300px; gap: 16px; margin-bottom: 16px; }
.ov-left { display: flex; flex-direction: column; gap: 16px; min-width: 0; }
.ov-brief { flex: 1; }
.ov-top :deep(.ov-brief) { margin: 0 !important; }
.ov-quick { padding: 14px 8px 8px; display: flex; flex-direction: column; }
.ov-quick .plm-card-title { padding: 0 10px 8px; }
.ov-quick a { display: flex; align-items: center; gap: 10px; height: 34px; padding: 0 10px; border-radius: 6px; color: var(--plm-text-1); text-decoration: none; }
.ov-quick a .el-icon { color: var(--plm-text-3); }
.ov-quick a:hover { background: var(--plm-bg-hover); }
.ov-quick a:hover .el-icon { color: var(--plm-primary); }
.ov-arrow { margin-left: auto; opacity: 0; }
.ov-quick a:hover .ov-arrow { opacity: 1; }

.ov-totals { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); }
.ov-total { display: flex; flex-direction: column; gap: 4px; padding: 16px 20px; color: inherit; text-decoration: none; transition: background .12s; }
.ov-total + .ov-total { border-left: 1px solid var(--plm-border); }
.ov-total:hover { background: var(--plm-bg-hover); }
.ov-total-l { display: flex; align-items: center; gap: 6px; color: var(--plm-text-3); }
.ov-total b { font-size: 28px; font-weight: 600; line-height: 1.2; letter-spacing: -.02em; font-variant-numeric: tabular-nums; min-height: 34px; }

.ov-legend { display: flex; flex-wrap: wrap; gap: 4px 18px; font-size: 12px; color: var(--plm-text-3); }
.ov-legend b { color: var(--plm-text-1); font-variant-numeric: tabular-nums; }
.plm-ov-groups { display: grid; grid-template-columns: repeat(auto-fill, minmax(250px, 1fr)); gap: 26px 28px; padding: 20px 20px 24px; }
.plm-ov-group h4 { display: flex; align-items: center; gap: 8px; margin: 0 0 8px; padding-bottom: 8px; border-bottom: 1px solid var(--plm-border); font-size: 14px; font-weight: 600; }
.plm-ov-group h4 .el-icon { color: var(--plm-primary); }
.plm-ov-group ul { list-style: none; margin: 0; padding: 0; columns: 2; column-gap: 12px; }
.plm-ov-group li { break-inside: avoid; }
.plm-ov-chip { max-width: 100%; padding: 4px 0; border: 0; background: none; font: inherit; line-height: 1.5; text-align: left; color: var(--plm-text-2); cursor: pointer; }
.plm-ov-chip:hover { color: var(--plm-primary); text-decoration: underline; text-underline-offset: 3px; }
.plm-ov-chip.is-reserved, .plm-ov-chip.is-planned { color: var(--plm-text-4); }
.ov-ai { margin-left: 5px; font-size: 10px; font-weight: 600; color: var(--plm-ai); }

.ov-sys { margin-top: 16px; }
.ov-syshead { display: flex; align-items: center; gap: 10px; width: 100%; padding: 14px 18px; border: 0; background: none; font: inherit; color: inherit; cursor: pointer; text-align: left; }
.ov-syshead > .ov-dim { margin-left: auto; }
.ov-caret { color: var(--plm-text-3); transition: transform .15s; }
.ov-caret.on { transform: rotate(90deg); }
.ov-sysbody { display: grid; grid-template-columns: repeat(auto-fit, minmax(240px, 1fr)); gap: 24px 32px; padding: 6px 20px 22px 40px; }
.ov-h { display: flex; align-items: center; justify-content: space-between; min-height: 24px; margin-bottom: 4px; }
.ov-h h4 { margin: 0; font-size: 13px; font-weight: 600; }
.ov-kv { margin: 0; }
.ov-kv > div { display: flex; justify-content: space-between; gap: 12px; padding: 6px 0; border-bottom: 1px solid var(--plm-border); }
.ov-kv > div:last-child { border: 0; }
.ov-kv dt { color: var(--plm-text-3); flex: none; }
.ov-kv dd { margin: 0; text-align: right; font-variant-numeric: tabular-nums; }
.ov-perm { display: flex; flex-wrap: wrap; gap: 6px; padding-top: 6px; }
.ov-dim { color: var(--plm-text-3); font-size: 12px; }
@media (max-width: 1100px) { .ov-top { grid-template-columns: minmax(0, 1fr); } }
@media (max-width: 860px) { .ov-totals { grid-template-columns: repeat(2, minmax(0, 1fr)); } .ov-total:nth-child(3) { border-left: 0; } .ov-total:nth-child(n+3) { border-top: 1px solid var(--plm-border); } .ov-sysbody { padding-left: 20px; } }
</style>
