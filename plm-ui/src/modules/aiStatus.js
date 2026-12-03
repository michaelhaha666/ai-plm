import { ref } from 'vue'
import { aiApi } from '@/api'

/**
 * AI 入口状态（全局共享一份）。
 *
 * <p>AI-D6：每个 AI 入口都必须能被能力开关关掉，关掉后入口消失、人工路径完整。
 * 判定只看后端的 {@code effective}（已启用 + 依赖满足 + 运行环境就绪），前端不自己拼条件 ——
 * 否则"能力关了按钮还在"或"能力开着按钮没了"这类不一致没人会发现。
 *
 * <p>失败时当作"全关"：拿不到状态就不显示 AI 入口，比显示一个点了才报错的按钮好。
 */
const status = ref(null)
let inflight = null

export function useAiStatus() {
  async function load(force = false) {
    if (status.value && !force) return status.value
    if (!inflight) {
      inflight = aiApi
        .status()
        .then((s) => (status.value = s))
        .catch(() => (status.value = null))
        .finally(() => (inflight = null))
    }
    return inflight
  }

  /** key：search / attrFill / diffSummary / whereUsedExplain / mcp / ecrDraft / changeSummary / noticeCompose / impactExplain / briefing / bomAnomaly / classifySuggest / docSecuritySuggest / importMap / importTemplate / roleSuggest / integrationDiagnose */
  function isOn(key) {
    const s = status.value
    return !!(s && s.core?.effective && s[key]?.effective)
  }

  /** 入口在、但站内模型暂不可用（点了会得到降级提示）—— 用来在入口旁给一句提醒 */
  function modelHint() {
    const r = status.value?.route
    return r && !r.available ? r.reason : null
  }

  return { status, load, isOn, modelHint }
}
