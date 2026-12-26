<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { aiApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtTime } from '@/utils/labels'

/**
 * 「AI提升效果」页（docs/21 §3.6，原名"减人指标"）：人工操作占比 + 每类 AI 写操作的升级证据 + 本底快照。
 *
 * <p>所有数都是服务端从审计日志与草稿记录现算的；本页不做任何加工，只负责摆清楚。
 * ★ 证据状态是本页的重点：它回答"这类操作现在能不能按证据升一级"——
 *   没数据 / 样本不足 / 阈值未登记 / 可评估。阈值本身不在这里定，要拿本底和产品负责人、客户一起定。
 */
const days = ref(30)
const loading = ref(false)
const m = ref(null)
const baselines = ref([])
const snapDlg = ref(false)
const snapNote = ref('')
const snapping = ref(false)

const MODULE_LABEL = {
  PART: '物料', BOM: 'BOM', DOC: '文档', CHANGE: '变更', SYS: '系统', MD: '主数据', FOLDER: '文件夹',
  FILE: '文件', CONTAINER: '容器', CHANGE_ISSUE: '问题单', PART_REVISION: '物料版本', ALL: '合计'
}
const EV = {
  NO_DATA: { label: '没有数据', type: 'info', hint: '窗口内这类操作 AI 一次都没做过' },
  INSUFFICIENT: { label: '样本不足', type: 'warning', hint: '有结局的样本少于下限，算出来的比率不足以定阈值' },
  THRESHOLD_MISSING: { label: '阈值未登记', type: 'danger', hint: '样本够了，但升级阈值还没定 —— 不得按证据自动升级' },
  READY: { label: '可评估', type: 'success', hint: '样本够、阈值已登记，可以按证据评估升降级' }
}

/** A dash means "no data", which is not the same as 0%. */
const pct = (v) => (v === null || v === undefined ? '—' : (v * 100).toFixed(1) + '%')
const moduleRows = computed(() => (m.value ? [...m.value.modules, m.value.total] : []))

async function load() {
  loading.value = true
  try {
    const [mm, bl] = await Promise.all([aiApi.metrics(days.value), aiApi.metricBaselines()])
    m.value = mm
    baselines.value = bl || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

/**
 * Stores the current figures as a baseline to compare with later. The note is required because the
 * numbers alone do not say where they came from.
 */
async function snapshot() {
  if (!snapNote.value.trim()) {
    ElMessage.warning('请写明数据来源与用途')
    return
  }
  snapping.value = true
  try {
    await aiApi.snapshotBaseline(days.value, snapNote.value.trim())
    ElMessage.success('已记录本底')
    snapDlg.value = false
    snapNote.value = ''
    baselines.value = (await aiApi.metricBaselines()) || []
  } catch (e) {
    toastError(e)
  } finally {
    snapping.value = false
  }
}

/** 本底列表里的一行摘要：合计人工占比 + 各操作的样本数 */
function baselineBrief(b) {
  const t = b.metrics?.total
  const ops = (b.metrics?.ops || []).filter((o) => o.sampleSize > 0).map((o) => `${o.name} ${o.sampleSize}`)
  return `人工占比 ${pct(t?.humanShare)}（人 ${t?.human ?? 0} / AI ${t?.ai ?? 0}）` + (ops.length ? `；样本：${ops.join('、')}` : '')
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">AI提升效果</h2>
        <p class="plm-page-desc">
          人工操作占比、AI 写操作的修改 / 撤销 / 抽检结果 —— 自治级别按证据升级、各模块定 AI 提升目标的依据。
        </p>
      </div>
      <div>
        <el-select v-model="days" style="width: 120px; margin-right: 8px" @change="load">
          <el-option :value="7" label="近 7 天" />
          <el-option :value="30" label="近 30 天" />
          <el-option :value="90" label="近 90 天" />
        </el-select>
        <el-button :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" @click="snapDlg = true">记录为本底</el-button>
      </div>
    </div>

    <el-alert type="info" :closable="false" show-icon style="margin-bottom: 14px"
              title="数从本库的审计日志与 AI 草稿记录现算。测试脚本、演示数据也会被算进去 —— 用来定生产阈值的本底，必须在客户试运行环境上量，并在记录时写明数据来源。" />

    <div v-if="m" class="plm-card" style="margin-bottom: 14px" data-test="metrics-share">
      <div class="plm-card-head">
        <h3 class="plm-card-title">人工操作占比（近 {{ m.windowDays }} 天，按模块）</h3>
        <span class="plm-dim" style="font-size: 12px">只数写操作；AI 的只读调用、起草草稿不计。分母 = 人 + AI（系统定时任务不算）</span>
      </div>
      <div class="plm-card-body">
        <el-table v-loading="loading" :data="moduleRows" border size="small">
          <el-table-column label="模块" width="120">
            <template #default="{ row }"><b v-if="row.module === 'ALL'">合计</b><span v-else>{{ MODULE_LABEL[row.module] || row.module }}</span></template>
          </el-table-column>
          <el-table-column prop="human" label="人做的" width="100" align="right" />
          <el-table-column prop="ai" label="AI 做的" width="100" align="right" />
          <el-table-column prop="system" label="系统任务" width="100" align="right" />
          <el-table-column label="人工占比" min-width="220">
            <template #default="{ row }">
              <div class="bar-row">
                <div class="bar"><div class="bar-fill" :style="{ width: (row.humanShare ?? 0) * 100 + '%' }" /></div>
                <span class="plm-mono">{{ pct(row.humanShare) }}</span>
              </div>
            </template>
          </el-table-column>
        </el-table>

        <h4 class="sec">按周</h4>
        <el-table v-if="m.weeks.length" v-loading="loading" :data="m.weeks" border size="small">
          <el-table-column label="周" width="150">
            <template #default="{ row }">{{ row.firstDay }} 起</template>
          </el-table-column>
          <el-table-column prop="human" label="人做的" width="100" align="right" />
          <el-table-column prop="ai" label="AI 做的" width="100" align="right" />
          <el-table-column label="人工占比" min-width="200">
            <template #default="{ row }">{{ pct(row.humanShare) }}</template>
          </el-table-column>
        </el-table>
        <el-empty v-else description="窗口内没有写操作" :image-size="60" />
      </div>
    </div>

    <div v-if="m" class="plm-card" style="margin-bottom: 14px" data-test="metrics-ops">
      <div class="plm-card-head">
        <h3 class="plm-card-title">AI 写操作的升级证据</h3>
        <span class="plm-dim" style="font-size: 12px">样本 = 人确认 + 人拒绝 + AI 直接执行；下限 {{ m.minSamples }}</span>
      </div>
      <div class="plm-card-body">
        <el-table :data="m.ops" border size="small">
          <el-table-column label="操作" min-width="150">
            <template #default="{ row }">
              {{ row.name }}
              <div class="plm-dim plm-mono" style="font-size: 11px">{{ row.opCode }}</div>
            </template>
          </el-table-column>
          <el-table-column label="级别" width="90">
            <template #default="{ row }">
              L{{ row.currentLevel }} / 上限 L{{ row.maxLevel }}
              <el-tag v-if="row.signoff" size="small" type="danger" effect="plain">签字位</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="sampleSize" label="样本" width="70" align="right" />
          <el-table-column label="采纳率" width="80" align="right">
            <template #default="{ row }">{{ pct(row.adoptionRate) }}</template>
          </el-table-column>
          <el-table-column label="人工修改率" width="96" align="right">
            <template #default="{ row }">{{ pct(row.modifyRate) }}</template>
          </el-table-column>
          <el-table-column label="撤销率" width="80" align="right">
            <template #default="{ row }">{{ pct(row.undoRate) }}</template>
          </el-table-column>
          <el-table-column label="抽检不合格" width="96" align="right">
            <template #default="{ row }">{{ pct(row.sampleFailRate) }}</template>
          </el-table-column>
          <el-table-column label="人决定用时" width="100" align="right">
            <template #default="{ row }">{{ row.avgDecisionMinutes == null ? '—' : row.avgDecisionMinutes + ' 分' }}</template>
          </el-table-column>
          <el-table-column label="证据状态" width="130">
            <template #default="{ row }">
              <el-tag size="small" :type="EV[row.evidenceStatus]?.type" :title="EV[row.evidenceStatus]?.hint">
                {{ EV[row.evidenceStatus]?.label || row.evidenceStatus }}
              </el-tag>
              <div v-if="row.evidenceStatus === 'INSUFFICIENT'" class="plm-dim" style="font-size: 11px">
                {{ row.sampleSize }} / {{ m.minSamples }}
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <div class="plm-card" data-test="metrics-baselines">
      <div class="plm-card-head">
        <h3 class="plm-card-title">本底记录</h3>
        <span class="plm-dim" style="font-size: 12px">只追加、不可改；定阈值时引用的是其中某一次</span>
      </div>
      <div class="plm-card-body">
        <el-table v-if="baselines.length" :data="baselines" border size="small">
          <el-table-column label="记录时间" width="170">
            <template #default="{ row }">{{ fmtTime(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column label="窗口" width="80">
            <template #default="{ row }">{{ row.windowDays }} 天</template>
          </el-table-column>
          <el-table-column prop="note" label="数据来源与用途" min-width="220" show-overflow-tooltip />
          <el-table-column label="摘要" min-width="280" show-overflow-tooltip>
            <template #default="{ row }">{{ baselineBrief(row) }}</template>
          </el-table-column>
        </el-table>
        <el-empty v-else description="还没有记录过本底" :image-size="60" />
      </div>
    </div>

    <el-dialog v-model="snapDlg" title="记录为本底" width="520">
      <p class="plm-dim" style="margin-top: 0">把当前窗口（近 {{ days }} 天）的全部指标原样存一份。记录后不可修改。</p>
      <el-input v-model="snapNote" type="textarea" :rows="3" maxlength="500" show-word-limit
                placeholder="必填：数据来源与用途，例如「客户试运行第 2~4 周，用于定物料属性填充升 L3 的阈值」" />
      <template #footer>
        <el-button @click="snapDlg = false">取消</el-button>
        <el-button type="primary" :loading="snapping" @click="snapshot">记录</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.sec { margin: 16px 0 8px; font-size: 13px; }
.bar-row { display: flex; align-items: center; gap: 8px; }
.bar { flex: 1; height: 8px; background: var(--el-fill-color-light, var(--plm-neutral-bg)); border-radius: 4px; overflow: hidden; max-width: 260px; }
.bar-fill { height: 100%; background: var(--el-color-primary, var(--plm-primary)); }
</style>
