<script setup>
import { ref } from 'vue'
import { aiApi } from '@/api'
import { useAiStatus } from '@/modules/aiStatus'
import AiCitedText from './AiCitedText.vue'

/**
 * 就地问 AI 的小输入框（审计页「问答式追溯」、变更单「执行日志问答」）。
 *
 * <p>背后就是一句话检索：只读工具、回答里的编码必须出自工具结果（CitationGuard）。
 * 这里只负责把问题带上下文发出去、把回答摆好 —— 不另起一套 AI 逻辑。
 * 能力关掉（search 不生效）→ 整块不出现，页面上的人工筛选照常可用（AI-D6）。
 *
 * @prop context      加在问题前的上下文（如「关于变更单 ECO000012：」）；用户看不到、也不用自己打
 * @prop placeholder  示例问题
 */
const props = defineProps({
  context: { type: String, default: '' },
  placeholder: { type: String, default: '用一句话问，例如：上周谁改过 DEMO-1000？' },
  title: { type: String, default: '问 AI' }
})
const ai = useAiStatus()
ai.load()

const q = ref('')
const busy = ref(false)
const res = ref(null)
const error = ref('')

/** Sends the question, prefixed with the page context so that "this part" can be resolved. */
async function ask() {
  if (!q.value.trim()) return
  busy.value = true
  error.value = ''
  try {
    res.value = await aiApi.search((props.context || '') + q.value.trim())
  } catch (e) {
    error.value = e.message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div v-if="ai.isOn('search')" class="ask" data-test="ai-ask">
    <div class="ask-row">
      <el-icon><MagicStick /></el-icon>
      <b style="white-space: nowrap">{{ title }}</b>
      <el-input v-model="q" size="small" :placeholder="placeholder" clearable @keyup.enter="ask" />
      <el-button size="small" type="primary" :loading="busy" @click="ask">问</el-button>
    </div>
    <el-alert v-if="error" type="error" :title="error" :closable="false" style="margin-top: 6px" />
    <template v-if="res">
      <el-alert v-if="res.degraded" type="warning" :closable="false" :title="res.degradeReason" style="margin-top: 6px" />
      <div v-else class="ask-ans">
        <AiCitedText :text="res.answer" :citations="res.citations || []" />
        <div class="plm-dim" style="font-size: 12px; margin-top: 4px">
          查了 {{ (res.steps || []).length }} 次：{{ (res.steps || []).map((s) => s.tool).join('、') || '—' }}
          <span v-if="(res.blockedCodes || []).length" style="color: var(--plm-danger)">；已拦截不在查询结果里的编码 {{ res.blockedCodes.join('、') }}</span>
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.ask { border: 1px solid color-mix(in srgb, var(--plm-ai) 24%, transparent); background: var(--plm-ai-bg); border-radius: 4px; padding: 8px 10px; margin-bottom: 12px; }
.ask-row { display: flex; align-items: center; gap: 8px; }
.ask-ans { margin-top: 8px; font-size: 13px; line-height: 1.7; }
</style>
