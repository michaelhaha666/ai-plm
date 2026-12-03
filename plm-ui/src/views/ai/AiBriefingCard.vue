<script setup>
import { computed, onMounted, ref } from 'vue'
import { aiApi } from '@/api'
import { useAiStatus } from '@/modules/aiStatus'
import AiCitedText from './AiCitedText.vue'

/**
 * 工作台「今日简报」（docs/21 §3.4：AI 每日简报 —— 待我审批、我的检出、即将超期、异常）。
 *
 * <p>待办清单（下方小标签）是代码按当前用户权限算的<b>权威事实</b>；上面那段话是 AI 排的轻重缓急。
 * 同一天事实没变时服务端直接复用上一次的简报（cached），打开页面不重复花额度；
 * 「重新生成」才强制再写一次。能力关掉 → 整张卡片不出现（AI-D6）。
 */
const ai = useAiStatus()
const loading = ref(false)
const data = ref(null)
const error = ref('')

const CHIPS = [
  ['overdue', '已超期', 'danger'],
  ['overdueTasks', '超期任务', 'danger'],
  ['countersignPending', '待补签', 'danger'],
  ['toApprove', '待我审批', 'warning'],
  ['dueSoon', '即将到期', 'warning'],
  ['dueSoonTasks', '任务即将到期', 'warning'],
  ['myChanges', '我的变更', ''],
  ['myTasks', '我的任务', ''],
  ['myCheckouts', '我的检出', ''],
  ['toAcknowledge', '待签收副本', '']
]
const chips = computed(() => {
  const f = data.value?.facts || {}
  const out = CHIPS.filter(([k]) => (f[k] || []).length).map(([k, label, type]) => ({ k, label, type: type || undefined, n: f[k + 'Total'] || f[k].length }))
  if (f.aiDraftsToConfirm) out.push({ k: 'ai1', label: 'AI 草稿待确认', type: 'info', n: f.aiDraftsToConfirm })
  if (f.aiSamplesToReview) out.push({ k: 'ai2', label: 'AI 抽检待复核', type: 'info', n: f.aiSamplesToReview })
  return out
})

async function run(refresh = false) {
  loading.value = true
  error.value = ''
  try {
    data.value = await aiApi.briefing(refresh)
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  await ai.load()
  if (ai.isOn('briefing')) run(false)
})
</script>

<template>
  <div v-if="ai.isOn('briefing')" class="plm-card" style="margin-bottom: 14px" data-test="ai-briefing">
    <div class="plm-card-head">
      <h3 class="plm-card-title"><el-icon style="margin-right: 4px"><MagicStick /></el-icon>今日简报</h3>
      <div>
        <span v-if="data" class="plm-dim" style="font-size: 12px; margin-right: 8px">
          {{ data.date }} ·
          <template v-if="data.source === 'AI'">AI 撰写{{ data.cached ? '（今日已生成，事实未变）' : '' }}</template>
          <template v-else>系统汇总</template>
        </span>
        <el-button size="small" :loading="loading" @click="run(true)">重新生成</el-button>
      </div>
    </div>
    <div class="plm-card-body">
      <div v-if="loading && !data" class="plm-dim">正在汇总你的待办…</div>
      <el-alert v-if="error" type="error" :title="error" :closable="false" show-icon />
      <template v-if="data">
        <el-alert v-if="data.degraded" type="warning" :closable="false" show-icon :title="data.degradeReason" style="margin-bottom: 8px" />
        <div style="font-size: 13px; line-height: 1.8"><AiCitedText :text="data.text" :citations="data.citations || []" /></div>
        <div v-if="chips.length" style="margin-top: 8px">
          <el-tag v-for="c in chips" :key="c.k" size="small" :type="c.type" effect="plain" style="margin: 0 6px 4px 0">
            {{ c.label }} {{ c.n }}
          </el-tag>
        </div>
        <div v-if="(data.blockedCodes || []).length" style="color: #f56c6c; font-size: 12px; margin-top: 4px">
          已拦截不在待办事实里的编码：{{ data.blockedCodes.join('、') }}
        </div>
      </template>
    </div>
  </div>
</template>
