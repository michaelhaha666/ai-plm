<script setup>
import { computed, ref, watch } from 'vue'
import { aiApi } from '@/api'
import { useAiStatus } from '@/modules/aiStatus'
import AiCitedText from './AiCitedText.vue'

/**
 * BOM 语义异常提示（docs/21 §3.4「BOM 编辑器 / 校验」）。只提示、不改 BOM。
 *
 * <p>每条提示标明来源：<b>规则</b> / <b>统计</b>（代码判，附依据）/ <b>AI</b>（材质与件是否相符，需人工核实）。
 * 按需检查（点了才跑）：统计要扫其它已发布 BOM，材质检查要调模型，不该每次打开页面都跑。
 * 能力关掉 → 整块不出现（AI-D6）。
 */
const props = defineProps({ structureId: { type: String, required: true } })
const ai = useAiStatus()
ai.load()

const loading = ref(false)
const result = ref(null)
const error = ref('')

watch(() => props.structureId, () => {
  result.value = null
  error.value = ''
})

const SRC = { RULE: { label: '规则', type: 'info' }, STAT: { label: '统计', type: 'warning' }, AI: { label: 'AI', type: 'primary' } }
const LEVEL = { HIGH: { label: '高', type: 'danger' }, MEDIUM: { label: '中', type: 'warning' }, LOW: { label: '低', type: 'info' } }
const KIND = {
  NON_POSITIVE_QTY: '用量非正', FRACTION_QTY: '按件计却是小数', UNIT_MISMATCH: '单位不一致', DUPLICATE_CHILD: '重复子件',
  QTY_OUTLIER: '用量反常', MISSING_COMPANION: '疑似漏件', MATERIAL_MISMATCH: '材质与件不符'
}
const ORDER = { HIGH: 0, MEDIUM: 1, LOW: 2 }
/** Most severe findings first. */
const rows = computed(() => [...(result.value?.anomalies || [])].sort((a, b) => ORDER[a.level] - ORDER[b.level]))

/** Runs on demand only; a result belongs to one structure and is cleared when that changes. */
async function run() {
  loading.value = true
  error.value = ''
  try {
    result.value = await aiApi.bomAnomalies(props.structureId)
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div v-if="ai.isOn('bomAnomaly')" class="plm-card" style="margin-bottom: 12px" data-test="ai-bom-anomaly">
    <div class="plm-card-head">
      <h3 class="plm-card-title"><el-icon style="margin-right: 6px; color: var(--plm-ai); vertical-align: -2px"><MagicStick /></el-icon>异常检查</h3>
      <span v-if="!result && !error" class="plm-dim" style="flex: 1; margin: 0 14px; font-size: 12px">
        检查用量反常、疑似漏件、单位和材质是否相符。只提示，不改 BOM。
      </span>
      <div>
        <span v-if="result" class="plm-dim" style="font-size: 12px; margin-right: 8px">
          {{ result.lineCount }} 行 · 规则 {{ result.ruleCount }} · 统计 {{ result.statCount }} · AI {{ result.aiCount }}
        </span>
        <el-button size="small" :loading="loading" @click="run">{{ result ? '重新检查' : '检查' }}</el-button>
      </div>
    </div>
    <div v-if="result || error" class="plm-card-body">
      <el-alert v-if="error" type="error" :title="error" :closable="false" show-icon />
      <template v-if="result">
        <el-alert v-if="result.degraded" type="warning" :closable="false" show-icon :title="result.degradeReason" style="margin-bottom: 8px" />
        <div v-else-if="result.aiNote" class="plm-dim" style="font-size: 12px; margin-bottom: 6px">{{ result.aiNote }}</div>
        <el-table v-if="rows.length" v-loading="loading" :data="rows" border size="small">
          <el-table-column label="行" width="64">
            <template #default="{ row }"><span class="plm-mono">{{ row.lineNumber || '—' }}</span></template>
          </el-table-column>
          <el-table-column label="子件" width="190">
            <template #default="{ row }">
              <div class="plm-mono">{{ row.partNumber }}</div>
              <div class="plm-dim" style="font-size: 12px">{{ row.partName }}</div>
            </template>
          </el-table-column>
          <el-table-column label="类型" width="150">
            <template #default="{ row }">
              <el-tag size="small" :type="LEVEL[row.level]?.type" effect="plain">{{ LEVEL[row.level]?.label }}</el-tag>
              {{ KIND[row.kind] || row.kind }}
            </template>
          </el-table-column>
          <el-table-column label="来源" width="70">
            <template #default="{ row }"><el-tag size="small" :type="SRC[row.source]?.type">{{ SRC[row.source]?.label }}</el-tag></template>
          </el-table-column>
          <el-table-column label="说明" min-width="300">
            <template #default="{ row }">
              <AiCitedText v-if="row.source === 'AI'" :text="row.message" :citations="result.citations || []" />
              <span v-else>{{ row.message }}</span>
              <div v-if="row.kind === 'MISSING_COMPANION' && row.evidence?.examples?.length" class="plm-dim" style="font-size: 12px">
                例：{{ row.evidence.examples.join('、') }}
              </div>
              <div v-if="row.kind === 'QTY_OUTLIER' && row.evidence?.examples?.length" class="plm-dim" style="font-size: 12px">
                参照：{{ row.evidence.examples.join('、') }} 等
              </div>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else description="没有发现异常" :image-size="50" />
        <div v-if="(result.blockedCodes || []).length" style="color: var(--plm-danger); font-size: 12px; margin-top: 4px">
          已拦截不在本 BOM 里的编码：{{ result.blockedCodes.join('、') }}
        </div>
        <div class="plm-dim" style="font-size: 11px; margin-top: 6px">
          统计口径：只看其它父件、已发布、最新大版本的同视图 BOM；用量相差 {{ result.thresholds?.qtyRatio }} 倍以上且样本 ≥ {{ result.thresholds?.minHistory }} 才报；
          共现比例 ≥ {{ (result.thresholds?.companionConfidence || 0) * 100 }}% 才算「常一起用」。阈值为起步值，待客户数据量本底后再定。
        </div>
      </template>
    </div>
  </div>
</template>
