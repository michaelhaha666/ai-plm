<script setup>
import { computed, ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { partApi, metaApi } from '@/api'
import { toastError } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import { APP_NAME, APP_VERSION, APP_TAGLINE } from '@/brand'
import { MODULE_GROUPS, MODULE_STATUS, statusCounts } from '@/modules/registry'
import { usePlatformData } from '@/modules/platformData'
import AiBriefingCard from '@/views/ai/AiBriefingCard.vue'

/**
 * 概览 —— 整个产品的驾驶舱。
 *
 * 它同时承担三件事，缺一件就只是"欢迎页"：
 *  ① **产品地图**：AI_PLM 一共 11 组 / 60 个模块，各自到哪一步（可用/部分/已规划/预留）。
 *     这是回答"这个系统到底有哪些功能"的唯一入口 —— 靠翻文档不行，
 *     文档一定会过期；而这里的状态取自注册表，与侧栏同源。
 *  ② **环境探针**：进程活着、数据库连得上、参考数据齐全。运维换机器部署完，
 *     打开首页就知道成没成，不必翻日志。
 *  ③ **能力总览**：登记 / GA / BETA / RESERVED / 实际生效 —— 取自 sys_capability。
 *
 * ★ 一定要把「预留」与「已规划」分开显示。把 RESERVED 混进"待做"里，
 *   会让人以为进度比实际靠前；反过来把 PLANNED 说成"已预留"，又显得没在做事。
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
  MODULE_GROUPS.map((g) => {
    const vis = g.modules.filter((m) => !m.hidden)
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

const CHIP_CLASS = {
  READY: 'plm-ov-chip--ready',
  PARTIAL: 'plm-ov-chip--partial',
  PLANNED: 'plm-ov-chip--planned',
  RESERVED: 'plm-ov-chip--reserved'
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

onMounted(() => {
  runProbes().catch(toastError)
  load()
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">{{ APP_NAME }} <span class="plm-ov-ver">{{ APP_VERSION }}</span></h2>
        <PlmPageDesc>
          {{ APP_TAGLINE }} ｜ 欢迎，{{ auth.displayName }}。
          下方是完整的产品地图与运行自检。
        </PlmPageDesc>
      </div>
      <el-button :loading="loading" @click="runProbes">
        <el-icon style="margin-right: 4px"><Refresh /></el-icon>重新检测
      </el-button>
    </div>

    <!-- AI 今日简报（能力关掉整张卡片不出现） -->
    <AiBriefingCard />

    <!-- 环境探针 -->
    <el-row :gutter="14" style="margin-bottom: 14px">
      <el-col v-for="p in probes" :key="p.key" :span="8">
        <div class="plm-card">
          <div class="plm-card-body" style="padding: 16px 18px">
            <div style="display: flex; align-items: center; justify-content: space-between">
              <span style="font-size: 13px; color: var(--plm-text-2)">{{ p.label }}</span>
              <el-tag size="small" :type="probeType(p.status)" effect="light">
                {{ probeText(p.status) }}
              </el-tag>
            </div>
            <div class="plm-mono" style="margin-top: 8px; font-size: 12px; color: var(--plm-text-3)">
              {{ p.detail || '—' }}
            </div>
          </div>
        </div>
      </el-col>
    </el-row>

    <!-- ① 产品地图 -->
    <div class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-head">
        <h3 class="plm-card-title">产品地图</h3>
        <span class="plm-ov-legend">
          <i class="plm-ov-dot" style="background: var(--plm-add)"></i>可用
          <i class="plm-ov-dot" style="background: var(--plm-chg)"></i>部分可用
          <i class="plm-ov-dot" style="background: #9aa2b2"></i>已规划
          <i class="plm-ov-dot" style="background: #cfd4de"></i>有意预留
        </span>
      </div>
      <div class="plm-card-body">
        <div class="plm-ov-summary">
          <div class="plm-ov-sitem">
            <div class="plm-ov-snum">{{ counts.READY }}</div>
            <div class="plm-ov-slbl">可用</div>
          </div>
          <div class="plm-ov-sitem">
            <div class="plm-ov-snum" style="color: var(--plm-chg)">{{ counts.PARTIAL }}</div>
            <div class="plm-ov-slbl">部分可用</div>
          </div>
          <div class="plm-ov-sitem">
            <div class="plm-ov-snum" style="color: #6b7482">{{ counts.PLANNED }}</div>
            <div class="plm-ov-slbl">已规划</div>
          </div>
          <div class="plm-ov-sitem">
            <div class="plm-ov-snum" style="color: var(--plm-text-3)">{{ counts.RESERVED }}</div>
            <div class="plm-ov-slbl">有意预留</div>
          </div>
        </div>

        <div class="plm-ov-groups">
          <div v-for="g in groupMap" :key="g.key" class="plm-ov-group">
            <div class="plm-ov-ghead">
              <el-icon :size="14"><component :is="g.icon" /></el-icon>
              <span class="plm-ov-gname">{{ g.name }}</span>
              <span class="plm-ov-gnum">{{ g.ready }}/{{ g.total }}</span>
            </div>
            <div class="plm-ov-bar">
              <div class="plm-ov-barfill" :style="{ width: g.pct + '%' }"></div>
            </div>
            <div class="plm-ov-chips">
              <span
                v-for="m in g.items"
                :key="m.key"
                class="plm-ov-chip"
                :class="CHIP_CLASS[m.status]"
                :title="chipTitle(m)"
                @click="go(m)"
              >
                {{ m.title }}<sup v-if="m.ai?.length" class="plm-ov-ai" data-test="ov-ai-badge">AI</sup>
              </span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- ② 能力开关总览 + ③ 数据规模 -->
    <el-row :gutter="14">
      <el-col :span="14">
        <div class="plm-card" style="margin-bottom: 14px">
          <div class="plm-card-head">
            <h3 class="plm-card-title">能力开关总览</h3>
            <el-button link type="primary" size="small" @click="router.push('/system/capabilities')">
              去管理 →
            </el-button>
          </div>
          <div class="plm-card-body">
            <div v-if="overview" class="plm-ov-srow">
              <span>登记 <b>{{ overview.registeredCount }}</b></span>
              <span>已实现 <b class="plm-mf-on">{{ overview.gaCount }}</b></span>
              <span>待打磨 <b style="color: var(--plm-chg)">{{ overview.betaCount }}</b></span>
              <span>预留 <b class="plm-ov-dim">{{ overview.reservedCount }}</b></span>
              <span>本租户生效 <b>{{ overview.effectiveCount }}</b></span>
            </div>
            <el-table v-loading="loading" :data="capCats" size="small" style="margin-top: 10px">
              <el-table-column label="类别" width="130">
                <template #default="{ row }">
                  {{ CATEGORY_LABEL[row.key] || row.key }}
                </template>
              </el-table-column>
              <el-table-column prop="total" label="登记" width="70" align="right" />
              <el-table-column prop="enabled" label="已启用" width="80" align="right" />
              <el-table-column prop="effective" label="实际生效" width="90" align="right" />
            </el-table>
            <p v-if="!capabilities.length" class="plm-ov-dim" style="font-size: 12px">
              未取到能力清单（接口不可用或未登录）。
            </p>
          </div>
        </div>
      </el-col>

      <el-col :span="10">
        <div class="plm-card" style="margin-bottom: 14px">
          <div class="plm-card-head">
            <h3 class="plm-card-title">数据规模</h3>
            <span class="plm-ov-dim" style="font-size: 12px">
              共 {{ tableTotal }} 张业务表 · 行数为估算
            </span>
          </div>
          <div class="plm-card-body">
            <div class="plm-stat-grid">
              <div class="plm-stat">
                <div class="plm-stat-num plm-mono">{{ stats.parts }}</div>
                <div class="plm-stat-label">物料</div>
              </div>
              <div class="plm-stat">
                <div class="plm-stat-num plm-mono">{{ stats.types }}</div>
                <div class="plm-stat-label">软类型</div>
              </div>
              <div class="plm-stat">
                <div class="plm-stat-num plm-mono">{{ stats.ibas }}</div>
                <div class="plm-stat-label">属性定义</div>
              </div>
              <div class="plm-stat">
                <div class="plm-stat-num plm-mono">{{ stats.units }}</div>
                <div class="plm-stat-label">计量单位</div>
              </div>
            </div>
            <div class="plm-ov-trow" v-for="t in keyTableRows" :key="t.name">
              <span class="plm-mono">{{ t.name }}</span>
              <span class="plm-ov-dim">≈ {{ fmtRows(t.rows) }}</span>
            </div>
          </div>
        </div>

        <div class="plm-card">
          <div class="plm-card-head"><h3 class="plm-card-title">当前账号权限</h3></div>
          <div class="plm-card-body">
            <div class="plm-ov-perm">
              <span v-for="p in auth.permissions" :key="p" class="plm-ov-pchip">{{ p }}</span>
              <span v-if="!auth.permissions.length" class="plm-ov-dim">（无）</span>
            </div>
            <p class="plm-ov-dim" style="font-size: 12px; margin: 8px 0 0; line-height: 1.7">
              按钮显隐依据后端下发的权限名列表，不是前端自己的位运算 ——
              判定位序只有后端一处，避免两边漂移。
            </p>
          </div>
        </div>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.plm-ov-ver {
  font-size: 12px;
  color: var(--plm-text-3);
  font-weight: 400;
  margin-left: 6px;
}
.plm-ov-legend {
  font-size: 12px;
  color: var(--plm-text-3);
  display: flex;
  align-items: center;
  gap: 5px;
}
.plm-ov-dot {
  display: inline-block;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  margin-left: 8px;
}
.plm-ov-summary {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 16px;
}
.plm-ov-sitem {
  border-left: 3px solid var(--plm-border);
  padding-left: 10px;
}
.plm-ov-snum {
  font-size: 20px;
  font-weight: 600;
  line-height: 1.2;
  color: var(--plm-add);
  font-variant-numeric: tabular-nums;
}
.plm-ov-slbl {
  font-size: 12px;
  color: var(--plm-text-3);
}
.plm-ov-groups {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 16px 22px;
}
.plm-ov-ghead {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--plm-text-1);
}
.plm-ov-gname {
  flex: 1;
  min-width: 0;
}
.plm-ov-gnum {
  font-size: 12px;
  font-weight: 400;
  color: var(--plm-text-3);
  font-variant-numeric: tabular-nums;
}
.plm-ov-bar {
  height: 3px;
  background: var(--plm-border);
  border-radius: 2px;
  margin: 6px 0 8px;
  overflow: hidden;
}
.plm-ov-barfill {
  height: 100%;
  background: var(--plm-add);
  border-radius: 2px;
  transition: width 0.3s;
}
.plm-ov-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}
.plm-ov-chip {
  padding: 2px 8px;
  border-radius: 4px;
  font-size: 12px;
  cursor: pointer;
  border: 1px solid transparent;
  transition: filter 0.12s;
  white-space: nowrap;
}
.plm-ov-chip:hover {
  filter: brightness(0.96);
}
.plm-ov-chip--ready {
  background: var(--plm-add-bg);
  color: var(--plm-add);
  border-color: #cdebd8;
}
.plm-ov-chip--partial {
  background: var(--plm-chg-bg);
  color: var(--plm-chg);
  border-color: #f0e0bd;
}
.plm-ov-chip--planned {
  background: #f2f4f8;
  color: var(--plm-text-2);
  border-color: var(--plm-border);
}
.plm-ov-chip--reserved {
  background: #fafbfc;
  color: var(--plm-text-3);
  border-color: #e9ecf1;
}
.plm-ov-srow {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  font-size: 13px;
  color: var(--plm-text-2);
}
.plm-ov-trow {
  display: flex;
  justify-content: space-between;
  padding: 5px 0;
  border-bottom: 1px dashed var(--plm-border);
  font-size: 12px;
}
.plm-ov-trow:last-child {
  border-bottom: 0;
}
.plm-ov-dim {
  color: var(--plm-text-3);
}
.plm-ov-perm {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}
.plm-ov-pchip {
  padding: 2px 8px;
  border-radius: 4px;
  background: var(--plm-primary-soft);
  color: var(--plm-primary);
  font-size: 12px;
}
.plm-stat-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(90px, 1fr));
  gap: 14px;
  margin-bottom: 12px;
}
.plm-stat-num {
  font-size: 22px;
  font-weight: 600;
  color: var(--plm-text-1);
  letter-spacing: -0.02em;
}
.plm-stat-label {
  margin-top: 2px;
  font-size: 12px;
  color: var(--plm-text-3);
}
.plm-ov-ai {
  margin-left: 2px;
  font-size: 9px;
  font-weight: 600;
  color: var(--el-color-primary);
}
</style>
