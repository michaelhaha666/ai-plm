<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { usageApi, partApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtTime } from '@/utils/labels'

/**
 * 物料使用统计（P2+）。
 *
 * <p>★★ 这一页最容易被做错的地方是"通用件"的判定口径。
 *      通用件看的是 <b>modelCount（跨多少个顶层机型被用）</b>，不是 usageCount（被引用多少次）。
 *      一颗螺钉在一台设备里用了 300 次，usageCount 高达 300，
 *      但它不是通用件 —— 它只是这一台机器上的一个小件。
 *      拿 usageCount 当判据，会把"某台设备用了很多次"误判成"全公司都在用"，
 *      而误判的后果是标准化工作先动了一批根本不该动的件。
 *
 * <p>★★ <b>stale 必须展示</b>：统计天然滞后于 BOM，改一次 BOM 这份数就旧了。
 *      只给数字不给"还算不算数"，用户会把过期统计当成事实去决定"这个件能不能停用"。
 *      所以顶部先报有多少条已过期，并给一个重建按钮。
 *
 * <p>★ 阈值有三层来源（请求 → 能力开关 → 兜底），后端在重建结果里回 thresholdSource，
 *      这里显示出来 —— 用户问"为什么是 3"时，没有这个字段只能去翻代码。
 */
const rows = ref([])
const loading = ref(false)
const rebuilding = ref(false)
const onlyGeneral = ref(false)
const limit = ref(20)
const threshold = ref(null)
const result = ref(null)

const staleCount = computed(() => rows.value.filter((r) => r.stale).length)
const generalCount = computed(() => rows.value.filter((r) => r.generalPart).length)

const THRESHOLD_SOURCE = {
  REQUEST: '本次请求指定',
  CAPABILITY: '能力开关 MD_USAGE_STAT 的配置',
  DEFAULT: '系统兜底值'
}

async function load() {
  loading.value = true
  try {
    rows.value = (await usageApi.top({ limit: limit.value, onlyGeneral: onlyGeneral.value })) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function loadThreshold() {
  try {
    threshold.value = await usageApi.threshold()
  } catch (e) {
    toastError(e)
  }
}

/** Recalculates the statistics of all parts. */
async function rebuild() {
  rebuilding.value = true
  try {
    result.value = await usageApi.rebuild({})
    ElMessage.success(`重建完成：${result.value.partCount} 个物料，${result.value.generalCount} 个通用件`)
    await Promise.all([load(), loadThreshold()])
  } catch (e) {
    toastError(e)
  } finally {
    rebuilding.value = false
  }
}

// ---------------- 单件查询 ----------------
const probe = ref({ visible: false, keyword: '', options: [], selected: '', stat: null })

async function searchParts() {
  const page = await partApi.page({ current: 1, size: 20, keyword: probe.value.keyword || '' })
  probe.value.options = page?.records || page?.list || []
}

async function loadStat() {
  if (!probe.value.selected) return
  try {
    probe.value.stat = await usageApi.stat(probe.value.selected)
  } catch (e) {
    toastError(e)
  }
}

onMounted(() => { load(); loadThreshold() })
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">物料使用统计</h2>
        <PlmPageDesc>
          「这颗件该不该停用、该不该归一化」的数据依据 ——
          单看反查只能回答"被谁用"，统计才回答"用了多少、跨了几个机型"。
        </PlmPageDesc>
      </div>
      <div class="plm-page-actions">
        <el-button :loading="rebuilding" type="primary" @click="rebuild">重建统计</el-button>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <el-descriptions :column="4" border size="small" class="mb12">
      <el-descriptions-item label="通用件阈值（跨机型数 ≥）">
        {{ threshold ?? '—' }}
      </el-descriptions-item>
      <el-descriptions-item label="阈值来源">
        {{ result ? (THRESHOLD_SOURCE[result.thresholdSource] || result.thresholdSource) : '—（重建后显示）' }}
      </el-descriptions-item>
      <el-descriptions-item label="本次列出的通用件">{{ generalCount }}</el-descriptions-item>
      <el-descriptions-item label="已过期的条数">
        <el-tag :type="staleCount ? 'warning' : 'success'" size="small">
          {{ staleCount ? `${staleCount} 条（BOM 已改，数还没重算）` : '0 条' }}
        </el-tag>
      </el-descriptions-item>
    </el-descriptions>

    <el-alert v-if="staleCount" type="warning" :closable="false" class="mb12">
      <template #title>
        有 {{ staleCount }} 条统计已过期。这份数的用途是决定"这颗件能不能停用"，
        <b>过期就等于不能拿来做判断</b> —— 点右上角「重建统计」。
      </template>
    </el-alert>

    <div class="toolbar">
      <el-checkbox v-model="onlyGeneral" @change="load">只看通用件</el-checkbox>
      <el-input-number v-model="limit" :min="5" :max="200" size="small" @change="load" />
      <span class="muted">条</span>
      <el-button @click="probe.visible = true">查某一颗件</el-button>
    </div>

    <el-table :data="rows" v-loading="loading" border size="small">
      <el-table-column prop="partNumber" label="物料编码" width="160" />
      <el-table-column prop="partName" label="名称" min-width="180" />
      <el-table-column prop="modelCount" label="跨机型数" width="110" align="center" />
      <el-table-column prop="usageCount" label="被引用行数" width="110" align="center" />
      <el-table-column label="通用件" width="120" align="center">
        <template #default="{ row }">
          <el-tag :type="row.generalPart ? 'success' : 'info'" size="small">
            {{ row.generalPart ? '是' : '否' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="为什么" min-width="260">
        <template #default="{ row }">
          <span class="muted">{{ row.generalReason || '—' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="最近被用" width="160">
        <template #default="{ row }">{{ row.lastUsedAt ? fmtTime(row.lastUsedAt) : '—' }}</template>
      </el-table-column>
      <el-table-column label="算出来的时间" width="160">
        <template #default="{ row }">
          {{ row.refreshedAt ? fmtTime(row.refreshedAt) : '—' }}
        </template>
      </el-table-column>
      <el-table-column label="还算数吗" width="110" align="center">
        <template #default="{ row }">
          <el-tag :type="row.stale ? 'danger' : 'success'" size="small">
            {{ row.stale ? '已过期' : '有效' }}
          </el-tag>
        </template>
      </el-table-column>
    </el-table>

    <el-alert type="info" :closable="false" class="mt12">
      <template #title>
        「跨机型数」= 这颗件出现在多少个<b>顶层产品型号</b>下；
        「被引用行数」= 在 BOM 行里被挂了多少次。
        <b>通用件按前者判</b> —— 一颗螺钉在一台设备里用 300 次，也不是通用件。
      </template>
    </el-alert>

    <el-dialog v-model="probe.visible" title="查某一颗件" width="560px">
      <div class="toolbar">
        <el-input v-model="probe.keyword" placeholder="物料编码 / 名称关键字" style="width: 260px"
                  @keyup.enter="searchParts" />
        <el-button @click="searchParts">搜索</el-button>
      </div>
      <el-select v-model="probe.selected" filterable style="width: 100%" placeholder="选择物料"
                 @change="loadStat">
        <el-option v-for="p in probe.options" :key="String(p.id)"
                   :label="`${p.partNumber} ${p.name}`" :value="String(p.id)" />
      </el-select>
      <el-descriptions v-if="probe.stat" :column="2" border size="small" class="mt12">
        <el-descriptions-item label="跨机型数">{{ probe.stat.modelCount }}</el-descriptions-item>
        <el-descriptions-item label="被引用行数">{{ probe.stat.usageCount }}</el-descriptions-item>
        <el-descriptions-item label="通用件">
          {{ probe.stat.generalPart ? '是' : '否' }}（阈值 {{ probe.stat.generalThreshold }}）
        </el-descriptions-item>
        <el-descriptions-item label="还算数吗">
          {{ probe.stat.stale ? '已过期，请重建' : '有效' }}
        </el-descriptions-item>
        <el-descriptions-item label="判定说明" :span="2">{{ probe.stat.generalReason || '—' }}</el-descriptions-item>
      </el-descriptions>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.page__head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; }
.head-ops { display: flex; gap: 8px; }
.muted { color: var(--plm-text-3); font-size: 12px; }
.mb12 { margin-bottom: 12px; }
.mt12 { margin-top: 12px; }
.toolbar { display: flex; flex-wrap: wrap; gap: 12px; align-items: center; margin-bottom: 12px; }
</style>
