<script setup>
/**
 * 能力开关 —— "不写死"机制的管理面。
 *
 * 【这一页要防的一个误读】
 * RESERVED（预留）与"待开发"不是一回事：
 *   GA       = 已实现
 *   BETA     = 能用但待打磨
 *   RESERVED = 想清楚了**先不做**，结构位留着
 * 把 RESERVED 混进"待做清单"会制造进度假象。所以：
 *   ① 总览卡片把 RESERVED 单列一格；
 *   ② 表格里 RESERVED 行的开关是**禁用的** —— 后端语义上也拒开
 *      （开了也不生效，那开关表什么态？），前端若做成可点，
 *      用户会得到一次"点了没反应"的糟糕体验。
 *
 * 【关闭开关 ≠ 删配置】
 * 关掉一个能力，它的数据与配置都保留（P1.5 已验：关掉水印能力后
 * 策略不生效但配置行还在，重开即恢复、无需重启）。页面上要写出来，
 * 否则没人敢关任何一个开关。
 */
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '@/api'
import { toastError } from '@/api/request'

const rows = ref([])
const ov = ref(null)
const loading = ref(false)
const filterCat = ref('')
const filterMaturity = ref('')

const MATURITY = {
  GA: { label: '已实现', tag: 'success' },
  BETA: { label: '可用待打磨', tag: 'warning' },
  RESERVED: { label: '预留（结构在位·代码未启用）', tag: 'info' }
}

/** 类别是人读的分组名。后端给的是短码，映射放前端（加新类别改这里一处） */
const CATEGORY = {
  EXT: '扩展内核',
  DOC: '文档',
  STRUCT: '结构',
  MD: '主数据',
  CHG: '变更',
  INT: '集成',
  AI: '智能'
}

/** Categories present in the data. */
const categories = computed(() => {
  const s = new Set(rows.value.map((r) => r.category).filter(Boolean))
  return [...s].sort()
})

const filtered = computed(() =>
  rows.value.filter(
    (r) =>
      (!filterCat.value || r.category === filterCat.value) &&
      (!filterMaturity.value || r.maturity === filterMaturity.value)
  )
)

async function load() {
  loading.value = true
  try {
    const [list, overview] = await Promise.all([
      adminApi.capabilities(),
      adminApi.capabilitiesOverview()
    ])
    rows.value = list || []
    ov.value = overview
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function onToggle(row, val) {
  // 乐观更新失败后要**回滚**：不回滚的话界面显示"已开"、后端其实是"关"，
  // 而用户不会再去点第二次，于是这个谎就一直挂着。
  const prev = row.enabled
  row.enabled = val
  try {
    const updated = await adminApi.toggleCapability(row.capCode, val)
    Object.assign(row, updated)
    ElMessage.success(`${row.name} 已${val ? '启用' : '停用'}`)
  } catch (e) {
    row.enabled = prev
    toastError(e)
  }
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">能力开关</h2>
        <PlmPageDesc>
          可选能力逐条登记，带成熟度与依赖。关闭只停用、不删配置 —— 重开即恢复，无需重启。
        </PlmPageDesc>
      </div>
    </div>

    <div v-if="ov" class="plm-cap-ov">
      <div class="plm-cap-ovitem">
        <div class="plm-cap-num">{{ ov.registeredCount }}</div>
        <div class="plm-cap-lbl">已登记</div>
      </div>
      <div class="plm-cap-ovitem">
        <div class="plm-cap-num plm-mf-on">{{ ov.gaCount }}</div>
        <div class="plm-cap-lbl">已实现 GA</div>
      </div>
      <div class="plm-cap-ovitem">
        <div class="plm-cap-num" style="color: var(--plm-chg)">{{ ov.betaCount }}</div>
        <div class="plm-cap-lbl">待打磨 BETA</div>
      </div>
      <div class="plm-cap-ovitem">
        <div class="plm-cap-num" style="color: var(--plm-text-3)">{{ ov.reservedCount }}</div>
        <div class="plm-cap-lbl">预留 RESERVED</div>
      </div>
      <div class="plm-cap-ovitem">
        <div class="plm-cap-num">{{ ov.effectiveCount }}</div>
        <div class="plm-cap-lbl">本租户生效</div>
      </div>
    </div>

    <div class="plm-toolbar">
      <el-select v-model="filterCat" placeholder="全部类别" clearable style="width: 150px">
        <el-option
          v-for="c in categories"
          :key="c"
          :label="`${CATEGORY[c] || c}（${c}）`"
          :value="c"
        />
      </el-select>
      <el-select v-model="filterMaturity" placeholder="全部成熟度" clearable style="width: 190px">
        <el-option label="已实现 GA" value="GA" />
        <el-option label="待打磨 BETA" value="BETA" />
        <el-option label="预留 RESERVED" value="RESERVED" />
      </el-select>
      <span class="plm-cap-count">共 {{ filtered.length }} 条</span>
      <div style="flex: 1"></div>
      <el-button @click="load">刷新</el-button>
    </div>

    <el-table :data="filtered" v-loading="loading" size="small" border stripe>
      <el-table-column label="能力" min-width="210">
        <template #default="{ row }">
          <div>{{ row.name }}</div>
          <div class="plm-mono plm-cap-code">{{ row.capCode }}</div>
        </template>
      </el-table-column>
      <el-table-column label="类别" width="110">
        <template #default="{ row }">
          {{ CATEGORY[row.category] || row.category || '—' }}
        </template>
      </el-table-column>
      <el-table-column label="成熟度" width="180">
        <template #default="{ row }">
          <el-tag :type="(MATURITY[row.maturity] || {}).tag || 'info'" size="small" effect="light">
            {{ (MATURITY[row.maturity] || {}).label || row.maturity }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="开关" width="90" align="center">
        <template #default="{ row }">
          <el-tooltip
            :disabled="row.maturity !== 'RESERVED'"
            content="预留能力语义上不允许开启：结构位在、代码未启用，开了也不生效"
            placement="top"
          >
            <el-switch
              :model-value="row.enabled"
              :disabled="row.maturity === 'RESERVED'"
              @update:model-value="(v) => onToggle(row, v)"
            />
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column label="实际生效" width="100" align="center">
        <template #default="{ row }">
          <span v-if="row.effectiveEnabled" class="plm-mf-on">生效</span>
          <span v-else-if="row.enabled" class="plm-cap-blocked">开关开·未生效</span>
          <span v-else class="plm-cap-off">未生效</span>
        </template>
      </el-table-column>
      <el-table-column label="说明 / 阻塞原因" min-width="300">
        <template #default="{ row }">
          <div class="plm-cap-desc">{{ row.description }}</div>
          <div v-if="row.blockedReason" class="plm-cap-reason">
            {{ row.blockedReason }}
          </div>
          <div v-else-if="row.blockedBy" class="plm-cap-reason">{{ row.blockedBy }}</div>
          <div v-if="row.requiresPluginType" class="plm-cap-req">
            需插件类型 {{ row.requiresPluginType }}
            <el-tag
              :type="row.pluginReady ? 'success' : 'danger'"
              size="small"
              effect="plain"
            >
              {{ row.pluginReady ? '就绪' : '缺实现' }}
            </el-tag>
          </div>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.plm-cap-ov {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}
@media (max-width: 900px) {
  .plm-cap-ov {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.plm-cap-ovitem {
  background: var(--plm-bg-card);
  border: 1px solid var(--plm-border);
  border-radius: var(--plm-radius);
  padding: 12px 14px;
}
.plm-cap-num {
  font-size: 22px;
  font-weight: 600;
  line-height: 1.2;
  font-variant-numeric: tabular-nums;
}
.plm-cap-lbl {
  font-size: 12px;
  color: var(--plm-text-3);
  margin-top: 2px;
}
.plm-cap-count {
  font-size: 12px;
  color: var(--plm-text-3);
  align-self: center;
}
.plm-cap-code {
  font-size: 11px;
  color: var(--plm-text-3);
}
.plm-cap-desc {
  font-size: 12px;
  color: var(--plm-text-2);
  line-height: 1.6;
}
.plm-cap-reason {
  margin-top: 3px;
  font-size: 12px;
  color: var(--plm-chg);
}
.plm-cap-req {
  margin-top: 3px;
  font-size: 12px;
  color: var(--plm-text-3);
}
.plm-cap-blocked {
  color: var(--plm-chg);
  font-size: 12px;
}
.plm-cap-off {
  color: var(--plm-text-3);
  font-size: 12px;
}
</style>
