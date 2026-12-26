<script setup>
/**
 * 企业看板：指标卡 → 趋势 → 分布 → 按组织下钻。
 *
 * 设计取舍：
 * - 四条趋势量级差几个数量级（新建物料一天上万、关闭 ECO 个位数），**不叠在一张图、不用双轴**，
 *   用小多图各自一根轴；
 * - 每张指标卡写明口径（basis），点卡片进对应报表 —— 看板上的数字要能追到明细；
 * - 后端 Long 按字符串下发，画图前 Number()（这里是计数，不是 id）。
 */
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { reportApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'
import ReportFilter from './ReportFilter.vue'

const route = useRoute()
const router = useRouter()
const filter = ref(null)
const data = ref(null)
const loading = ref(false)
const root = ref(null)
const big = ref(false)

async function load() {
  if (!filter.value) return
  loading.value = true
  try {
    data.value = await reportApi.dashboard(filter.value.params)
  } catch (e) {
    data.value = null
    toastError(e)
  } finally {
    loading.value = false
  }
}
watch(() => [route.query.from, route.query.to, route.query.orgId, filter.value], load)

const num = (v) => (v === null || v === undefined ? null : Number(v))
function fmtNum(v) {
  const n = num(v)
  return n === null ? '—' : n.toLocaleString('zh-CN')
}

/** drillKind：PART / CHANGE:BACKLOG（报表种类:视图）—— 下钻到"这张卡数的那批"，不是笼统的一张表 */
function drill(drillKind) {
  if (!drillKind) return
  const [kind, view] = drillKind.split(':')
  const q = { kind }
  if (view) q.view = view
  for (const k of ['from', 'to', 'orgId']) if (route.query[k]) q[k] = route.query[k]
  router.push({ path: '/report', query: q })
}
function drillOrg(row) {
  const q = { ...route.query }
  if (row.orgId) q.orgId = row.orgId
  else delete q.orgId
  router.replace({ query: q })
}

/* ---------- 趋势小多图 ---------- */
const W = 320
const H = 84
/** Pre-calculates bar positions for the SVG charts. */
const trends = computed(() => {
  const t = data.value?.trend
  if (!t) return []
  return t.series.map((s) => {
    const vals = s.values.map(Number)
    const max = Math.max(1, ...vals)
    const n = vals.length
    const slot = W / n
    const bw = Math.max(1, Math.min(18, slot - 2))
    return {
      ...s,
      total: vals.reduce((a, b) => a + b, 0),
      max,
      bars: vals.map((v, i) => {
        const h = v === 0 ? 0 : Math.max(2, (v / max) * (H - 4))
        return { v, label: t.labels[i], x: i * slot + (slot - bw) / 2, w: bw, h, y: H - 1 - h, slotX: i * slot, slotW: slot }
      }),
      first: t.labels[0],
      last: t.labels[n - 1]
    }
  })
})
const tip = ref(null)
function showTip(e, s, b) {
  const box = e.currentTarget.ownerSVGElement.getBoundingClientRect()
  tip.value = { key: s.key, x: ((b.x + b.w / 2) / W) * box.width, label: b.label, v: b.v, name: s.name }
}

/* ---------- 分布条 ---------- */
const dists = computed(() =>
  (data.value?.dists || []).map((d) => {
    const total = d.slices.reduce((a, s) => a + Number(s.count), 0)
    const max = Math.max(1, ...d.slices.map((s) => Number(s.count)))
    return {
      ...d,
      total,
      slices: d.slices.map((s) => ({
        ...s,
        n: Number(s.count),
        w: (Number(s.count) / max) * 100,
        pct: total ? Math.round((Number(s.count) / total) * 1000) / 10 : 0
      }))
    }
  })
)

/* ---------- 大屏 ---------- */
async function toggleBig() {
  try {
    if (!document.fullscreenElement) {
      await root.value.requestFullscreen()
      big.value = true
    } else {
      await document.exitFullscreen()
    }
  } catch {
    big.value = !big.value // 不支持全屏 API 时退化为页面内放大
  }
}
/** Leaving with Esc does not go through toggleBig, so the flag follows the browser event. */
function onFs() {
  if (!document.fullscreenElement) big.value = false
}
onMounted(() => document.addEventListener('fullscreenchange', onFs))
onUnmounted(() => document.removeEventListener('fullscreenchange', onFs))
</script>

<template>
  <div ref="root" class="plm-page db" :class="{ 'db-big': big }">
    <PageHeader title="企业看板" subtitle="变更积压、发布进度、文档发放一屏总览；点指标卡看明细报表，点组织下钻。">
      <template #help>
        全部现算，看到的是此刻的数。鼠标停在指标卡上可看口径；「本期」类指标按所选期间（含两端），其余是快照。
        组织口径：物料 / 文档按创建人所属组织，变更优先取归口组织、没填按发起人组织，均含下级。
      </template>
      <template #actions>
        <el-button @click="toggleBig"><el-icon style="margin-right: 4px"><FullScreen /></el-icon>{{ big ? '退出大屏' : '大屏展示' }}</el-button>
      </template>
    </PageHeader>

    <div class="db-filter">
      <ReportFilter ref="filter" />
      <span v-if="data?.orgName" class="db-scope">当前：{{ data.orgName }}（含下级）
        <el-button link type="primary" @click="drillOrg({ orgId: undefined })">看全部</el-button>
      </span>
    </div>

    <div v-loading="loading" class="db-kpis">
      <button v-for="k in data?.kpis || []" :key="k.key" type="button" class="db-kpi"
              :class="{ 'db-kpi-link': k.drillKind }" :disabled="!k.drillKind" :title="k.basis" @click="drill(k.drillKind)">
        <span class="db-kpi-title">{{ k.title }}</span>
        <span class="db-kpi-value">
          {{ fmtNum(k.value) }}<small v-if="k.value !== null && k.value !== undefined">{{ k.unit }}</small>
        </span>
        <span class="db-kpi-sub">{{ k.sub || k.basis }}</span>
      </button>
    </div>

    <SectionCard v-if="data" :title="`趋势（按${data.trend.bucket === 'DAY' ? '日' : '月'}）`">
      <div class="db-trends">
        <figure v-for="s in trends" :key="s.key" class="db-trend" @mouseleave="tip = null">
          <figcaption>
            <span>{{ s.name }}</span><b>{{ s.total.toLocaleString('zh-CN') }}</b>
          </figcaption>
          <div class="db-svgwrap">
            <!-- 文字放在 SVG 外面：图形要横向拉伸铺满，文字不能跟着变形 -->
            <span class="db-ytick">{{ s.max.toLocaleString('zh-CN') }}</span>
            <svg :viewBox="`0 0 ${W} ${H}`" preserveAspectRatio="none" role="img" :aria-label="`${s.name}趋势，合计 ${s.total}`">
              <line x1="0" :x2="W" y1="1" y2="1" class="db-grid" />
              <line x1="0" :x2="W" :y1="H - 1" :y2="H - 1" class="db-axis" />
              <g v-for="b in s.bars" :key="b.label">
                <rect v-if="b.h" :x="b.x" :y="b.y" :width="b.w" :height="b.h" class="db-bar"
                      :class="{ on: tip && tip.key === s.key && tip.label === b.label }" />
                <rect :x="b.slotX" y="0" :width="b.slotW" :height="H" fill="transparent" @mouseenter="showTip($event, s, b)" />
              </g>
            </svg>
            <div class="db-xticks"><span>{{ s.first }}</span><span>{{ s.last }}</span></div>
            <div v-if="tip && tip.key === s.key" class="db-tip" :style="{ left: tip.x + 'px' }">
              <span>{{ tip.label }}</span><b>{{ tip.v.toLocaleString('zh-CN') }}</b>
            </div>
          </div>
        </figure>
      </div>
    </SectionCard>

    <div v-if="data" class="db-dists">
      <SectionCard v-for="d in dists" :key="d.key" :title="d.title" :tag="d.total.toLocaleString('zh-CN')">
        <EmptyState v-if="!d.slices.length" compact title="没有数据" />
        <ul v-else class="db-hbars">
          <li v-for="s in d.slices.slice(0, 8)" :key="s.code" :title="`${s.label}：${s.n}（${s.pct}%）`">
            <span class="db-hb-label">{{ s.label }}</span>
            <span class="db-hb-track"><i :style="{ width: Math.max(s.w, 0.8) + '%' }" /></span>
            <span class="db-hb-val">{{ s.n.toLocaleString('zh-CN') }}<small>{{ s.pct }}%</small></span>
          </li>
          <li v-if="d.slices.length > 8" class="db-hb-more">另有 {{ d.slices.length - 8 }} 项</li>
        </ul>
      </SectionCard>
    </div>

    <SectionCard v-if="data" title="按组织" :tag="data.byOrg.length" flush>
      <template #extra><span class="db-hint">数含下级组织；点行下钻</span></template>
      <el-table :data="data.byOrg" size="small" style="width: 100%" row-class-name="db-row" @row-click="drillOrg">
        <el-table-column label="组织" min-width="200">
          <template #default="{ row }">
            <span :style="{ paddingLeft: row.depth * 18 + 'px' }">{{ row.orgName }}</span>
          </template>
        </el-table-column>
        <el-table-column label="本期新建物料" align="right" width="130">
          <template #default="{ row }">{{ fmtNum(row.newParts) }}</template>
        </el-table-column>
        <el-table-column label="本期新建文档" align="right" width="130">
          <template #default="{ row }">{{ fmtNum(row.newDocs) }}</template>
        </el-table-column>
        <el-table-column label="变更积压" align="right" width="110">
          <template #default="{ row }">{{ fmtNum(row.openChanges) }}</template>
        </el-table-column>
        <el-table-column label="本期关闭变更" align="right" width="130">
          <template #default="{ row }">{{ fmtNum(row.closedChanges) }}</template>
        </el-table-column>
        <template #empty><EmptyState compact title="没有组织" /></template>
      </el-table>
    </SectionCard>
  </div>
</template>

<style scoped>
.db > * + * { margin-top: var(--plm-space-4); }
.db > :deep(.plm-page-head) + * { margin-top: 0; }
.db-big { background: var(--plm-bg-page); padding: var(--plm-space-5); overflow: auto; }
.db-filter { display: flex; align-items: center; flex-wrap: wrap; gap: var(--plm-space-3); }
.db-scope { font-size: var(--plm-fs-body); color: var(--plm-text-2); }

/* 一整条指标带，不拆成 7 张小卡：数字对齐在同一条线上才好横向比较，也不会剩孤行 */
.db-kpis { display: grid; grid-template-columns: repeat(7, minmax(0, 1fr)); min-height: 104px; background: var(--plm-border); gap: 1px;
  border: 1px solid var(--plm-border); border-radius: var(--plm-radius); overflow: hidden; }
.db-kpi { display: flex; flex-direction: column; align-items: flex-start; gap: 4px; text-align: left; background: var(--plm-bg-card);
  border: 0; padding: 16px; font: inherit; color: inherit; cursor: default; }
.db-kpi-link { cursor: pointer; transition: background .12s; }
.db-kpi-link:hover { background: var(--plm-bg-hover); }
.db-kpi-link:hover .db-kpi-title { color: var(--plm-primary); }
.db-kpi:focus-visible { outline: 2px solid var(--plm-primary); outline-offset: -2px; }
.db-kpi-title { font-size: 13px; color: var(--plm-text-2); }
.db-kpi-value { font-size: 28px; font-weight: 600; letter-spacing: -.02em; color: var(--plm-text-1); line-height: 1.2; }
.db-kpi-value small { font-size: 12px; font-weight: 400; letter-spacing: 0; color: var(--plm-text-3); margin-left: 4px; }
.db-kpi-sub { font-size: 12px; line-height: 1.5; color: var(--plm-text-3); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
@media (max-width: 1280px) { .db-kpis { grid-template-columns: repeat(4, minmax(0, 1fr)); } .db-kpi:last-child { grid-column: span 2; } }
@media (max-width: 700px) { .db-kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); } }

.db-trends { display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: var(--plm-space-4) var(--plm-space-5); }
.db-trend { margin: 0; }
.db-trend figcaption { display: flex; justify-content: space-between; align-items: baseline; font-size: var(--plm-fs-body); color: var(--plm-text-2); margin-bottom: 4px; }
.db-trend figcaption b { color: var(--plm-text-1); font-size: 16px; font-variant-numeric: tabular-nums; }
.db-svgwrap { position: relative; }
.db-svgwrap svg { width: 100%; height: 84px; display: block; }
.db-axis { stroke: var(--plm-border-strong); stroke-width: 1; vector-effect: non-scaling-stroke; }
.db-grid { stroke: var(--plm-border); stroke-width: 1; vector-effect: non-scaling-stroke; }
.db-bar { fill: var(--plm-primary); }
.db-trend:hover .db-bar:not(.on) { opacity: .45; }
.db-ytick { display: block; font-size: 11px; line-height: 16px; color: var(--plm-text-3); font-variant-numeric: tabular-nums; }
.db-xticks { display: flex; justify-content: space-between; font-size: 11px; line-height: 18px; color: var(--plm-text-3); font-variant-numeric: tabular-nums; }
.db-tip {
  position: absolute; top: -6px; transform: translate(-50%, -100%); pointer-events: none; white-space: nowrap;
  background: var(--plm-text-1); color: var(--plm-bg-card); border-radius: var(--plm-radius-sm); padding: 3px 8px; font-size: var(--plm-fs-aux);
  display: flex; gap: 8px;
}
.db-tip span { opacity: .7; }

/* 网格里的卡片由 gap 控间距；SectionCard 自带的"相邻卡片上边距"会让右列错位，这里清掉 */
.db .db-dists > .plm-sc { margin-top: 0; }
.db-dists { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--plm-space-4); }
@media (max-width: 760px) { .db-dists { grid-template-columns: minmax(0, 1fr); } }
.db-hbars { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 8px; }
.db-hbars li { display: grid; grid-template-columns: 96px 1fr 92px; align-items: center; gap: 8px; font-size: var(--plm-fs-body); }
.db-hb-label { color: var(--plm-text-2); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.db-hb-track { height: 8px; background: var(--plm-neutral-bg); border-radius: 4px; overflow: hidden; }
.db-hb-track i { display: block; height: 100%; background: var(--plm-primary); border-radius: 0 4px 4px 0; }
.db-hb-val { text-align: right; color: var(--plm-text-1); font-variant-numeric: tabular-nums; }
.db-hb-val small { color: var(--plm-text-3); margin-left: 6px; font-size: 11px; }
.db-hb-more { display: block !important; font-size: var(--plm-fs-aux); color: var(--plm-text-3); }
.db-hint { font-size: var(--plm-fs-aux); color: var(--plm-text-3); }
:deep(.db-row) { cursor: pointer; }
</style>
