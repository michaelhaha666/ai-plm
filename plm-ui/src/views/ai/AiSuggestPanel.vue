<script setup>
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { aiApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * L1「建议」面板（docs/21 §3.6：AI 给候选、人选择采纳）。物料分类 / 密级 / 发放对象共用。
 *
 * <p>候选上标出来源（AI / 相似件 / 同件文档 …）与理由；人点「采纳」才执行（服务端走领域服务、审计记人），
 * 点「都不采纳」也会记下 —— 采纳率是这一级能否升级的唯一证据，不选同样是证据。
 *
 * @prop runner    () => Promise<{suggestionId, candidates, degraded, degradeReason, blocked…}>
 * @prop labelOf   (candidate) => 主文字
 * @prop multi     多选（发放对象）；单选时每个候选一个「采纳」按钮
 * @prop resetKey  宿主对象变了就清空
 * @emits adopted  (receipts, chosenCandidates) —— 宿主据此刷新页面或填表
 */
const props = defineProps({
  title: { type: String, required: true },
  hint: { type: String, default: '' },
  runner: { type: Function, required: true },
  labelOf: { type: Function, required: true },
  multi: { type: Boolean, default: false },
  adoptText: { type: String, default: '采纳' },
  resetKey: { type: [String, Number], default: '' }
})
const emit = defineEmits(['adopted'])

const loading = ref(false)
const busy = ref(false)
const res = ref(null)
const decided = ref('')
const picked = ref([])

const SOURCE = { AI: 'AI', KNN: '相似件', CODE: '历史统计', SAME_PART_DOCS: '同件文档', FOLDER: '同文件夹' }

watch(() => props.resetKey, () => {
  res.value = null
  decided.value = ''
  picked.value = []
})

async function run() {
  loading.value = true
  decided.value = ''
  picked.value = []
  try {
    res.value = await props.runner()
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

/** Adopts the chosen candidates by index; the parent receives both the receipts and the candidates. */
async function adopt(indices) {
  if (!indices.length) return
  busy.value = true
  try {
    const receipts = await aiApi.adoptSuggestion(res.value.suggestionId, indices)
    decided.value = 'ADOPTED'
    ElMessage.success('已采纳')
    emit('adopted', receipts, indices.map((i) => res.value.candidates[i]))
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = false
  }
}

/** Records the rejection, which counts towards the acceptance rate. */
async function dismiss() {
  busy.value = true
  try {
    await aiApi.dismissSuggestion(res.value.suggestionId)
    decided.value = 'DISMISSED'
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="sugg" data-test="ai-suggest">
    <div class="sugg-head">
      <el-icon><MagicStick /></el-icon>
      <b>{{ title }}</b>
      <span class="plm-dim" style="font-size: 12px; flex: 1">{{ hint }}</span>
      <el-button size="small" :loading="loading" @click="run">{{ res ? '重新建议' : '给建议' }}</el-button>
    </div>
    <template v-if="res">
      <el-alert v-if="res.degraded" type="warning" :closable="false" :title="res.degradeReason" style="margin-top: 6px" />
      <el-empty v-if="!(res.candidates || []).length" description="没有可给的建议" :image-size="40" />
      <div v-for="(c, i) in res.candidates || []" :key="i" class="cand">
        <el-checkbox v-if="multi && !decided" v-model="picked" :value="i" />
        <div style="flex: 1; min-width: 0">
          <div>
            <b>{{ labelOf(c) }}</b>
            <el-tag v-for="s in c.sources || []" :key="s" size="small" :type="s === 'AI' ? 'primary' : 'info'" effect="plain" class="gap">
              {{ SOURCE[s] || s }}
            </el-tag>
            <span v-if="c.score != null" class="plm-dim" style="font-size: 12px">{{ Math.round(c.score * 100) }}%</span>
          </div>
          <div class="plm-dim" style="font-size: 12px; white-space: pre-wrap">{{ c.reason }}</div>
        </div>
        <el-button v-if="!multi && !decided" size="small" type="primary" plain :loading="busy" @click="adopt([i])">{{ adoptText }}</el-button>
      </div>
      <div v-if="(res.candidates || []).length && !decided" style="margin-top: 6px; display: flex; gap: 8px">
        <el-button v-if="multi" size="small" type="primary" :disabled="!picked.length" :loading="busy" @click="adopt(picked)">
          {{ adoptText }}（{{ picked.length }}）
        </el-button>
        <el-button size="small" :loading="busy" @click="dismiss">都不采纳</el-button>
      </div>
      <div v-if="decided" class="plm-dim" style="font-size: 12px; margin-top: 4px">
        {{ decided === 'ADOPTED' ? '已采纳（记为人的操作，可在审计日志查到）' : '已记为不采纳' }}
      </div>
      <div v-if="(res.blocked || res.blockedCodes || []).length" style="color: var(--plm-danger); font-size: 12px; margin-top: 4px">
        已拦截 AI 给出的不存在的选项：{{ (res.blocked || res.blockedCodes).join('、') }}
      </div>
    </template>
  </div>
</template>

<style scoped>
.sugg { border: 1px solid color-mix(in srgb, var(--plm-ai) 24%, transparent); background: var(--plm-ai-bg); border-radius: 4px; padding: 8px 10px; margin: 8px 0; }
.sugg-head { display: flex; align-items: center; gap: 8px; }
.cand { display: flex; align-items: center; gap: 8px; padding: 6px 0; border-bottom: 1px dashed var(--plm-border); }
.cand:last-of-type { border-bottom: none; }
.gap { margin-left: 4px; }
</style>
