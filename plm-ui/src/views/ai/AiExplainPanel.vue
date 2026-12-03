<script setup>
import { computed, ref, watch } from 'vue'

/**
 * "AI 讲解"面板：嵌在差异页、反查页里（docs/21 §3.4"系统算出结果，AI 解释为什么和意味着什么"）。
 *
 * <p>页面上的表格是代码算出来的<b>权威结果</b>；这块面板只是解释。它不替代表格，也不改表格。
 * 解释里的 [[编码]] 已经过服务端校验（必须出自计算结果），被拦截的用醒目颜色标出来。
 * 按需生成（点了才调模型）：解释要花额度和时间，不该每次打开页面都自动跑。
 *
 * @prop runner  () => Promise<ExplainResult>，由宿主页面给出（带上它手里的 partId / 版本号）
 * @prop resetKey 宿主的"当前对象"标识；变了就清掉旧解释，免得把上一个件的解释挂在新件下面
 */
const props = defineProps({
  title: { type: String, default: 'AI 讲解' },
  hint: { type: String, default: '' },
  runner: { type: Function, required: true },
  resetKey: { type: [String, Number], default: '' }
})

const loading = ref(false)
const result = ref(null)
const error = ref('')

watch(
  () => props.resetKey,
  () => {
    result.value = null
    error.value = ''
  }
)

const segments = computed(() => {
  const text = result.value?.explanation || ''
  const out = []
  // 编码与「已拦截」片段分开切：只把拦截那一段标红，不连累前后的正常文字
  const re = /\[\[([^\[\]\s]{1,64})]]|(〔已拦截：[^〕]*〕)/g
  let last = 0
  let m
  while ((m = re.exec(text))) {
    if (m.index > last) out.push({ t: text.slice(last, m.index) })
    out.push(m[1] ? { code: m[1] } : { blocked: m[2] })
    last = re.lastIndex
  }
  if (last < text.length) out.push({ t: text.slice(last) })
  return out
})

async function run() {
  loading.value = true
  error.value = ''
  try {
    result.value = await props.runner()
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="plm-card" style="margin-bottom: 14px" data-test="ai-explain">
    <div class="plm-card-head">
      <h3 class="plm-card-title"><el-icon style="margin-right: 4px"><MagicStick /></el-icon>{{ title }}</h3>
      <div>
        <span v-if="result && !result.degraded" class="plm-dim plm-mono" style="font-size: 12px; margin-right: 8px">
          {{ result.modelRef }} · {{ result.promptVersion }}
        </span>
        <el-button size="small" :loading="loading" @click="run">{{ result ? '重新生成' : '生成' }}</el-button>
      </div>
    </div>
    <div class="plm-card-body">
      <div v-if="!result && !error && !loading" class="plm-dim">{{ hint || '由 AI 根据下方计算结果写一段说明；表格本身不受影响。' }}</div>
      <div v-if="loading" class="plm-dim">AI 正在阅读计算结果…</div>
      <el-alert v-if="error" type="error" :title="error" :closable="false" show-icon />
      <template v-if="result">
        <el-alert v-if="result.degraded" type="warning" :closable="false" show-icon title="AI 暂不可用"
                  :description="result.degradeReason" />
        <template v-else>
          <div style="white-space: pre-wrap; line-height: 1.8">
            <template v-for="(s, i) in segments" :key="i">
              <span v-if="s.code" class="plm-mono" style="font-weight: 600">{{ s.code }}</span>
              <span v-else-if="s.blocked" class="ai-blocked">{{ s.blocked }}</span>
              <span v-else>{{ s.t }}</span>
            </template>
          </div>
          <el-alert v-if="result.blockedCodes?.length" type="error" :closable="false" show-icon style="margin-top: 10px"
                    :title="`已拦截 ${result.blockedCodes.length} 个不在计算结果中的编码：${result.blockedCodes.join('、')}`"
                    description="AI 提到了计算结果里没有的对象，已从解释中拦下。以下方表格为准。" />
        </template>
      </template>
    </div>
  </div>
</template>

<style scoped>
.ai-blocked {
  color: var(--el-color-danger);
  font-weight: 600;
}
</style>
