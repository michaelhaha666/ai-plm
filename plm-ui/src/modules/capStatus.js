import { ref } from 'vue'
import { metaApi } from '@/api'

/**
 * 非 AI 能力开关的状态（全局共享一份）。
 *
 * <p>与 {@code aiStatus.js} 是同一件事的两个来源：AI 入口走 {@code /api/ai/status}
 * （那里还要带上模型路由、降级原因等），其余能力只关心"生效 / 不生效"，
 * 走 {@code /api/meta/capabilities}。不合并成一个接口，是因为 AI 那份要管理员
 * 也看降级原因，而菜单只需要一个布尔值 —— 塞在一起前端就得先学会忽略一半字段。
 *
 * <p>★ 失败时按"全部生效"兜底而不是"全部关闭"：拿不到状态时把菜单藏起来，
 * 比显示一个点了才报错的入口更糟 —— 用户会以为功能没了（其实是接口挂了）。
 * 与 AI 入口相反（那边按全关兜底），因为 AI 入口藏了还有人工路径，
 * 而业务模块藏了就真的没有替代入口。
 */
const effective = ref(null)
let inflight = null

export function useCapStatus() {
  async function load(force = false) {
    if (effective.value && !force) return effective.value
    if (!inflight) {
      inflight = metaApi
        .capabilities()
        .then((r) => {
          // request 拦截器已剥掉外层 R：这里拿到的就是 { effective: [...] }
          const list = (r || {}).effective || []
          effective.value = new Set(list)
          return effective.value
        })
        .catch(() => {
          effective.value = null
          return null
        })
        .finally(() => {
          inflight = null
        })
    }
    return inflight
  }

  /**
   * 某能力是否生效。拿不到状态时返回 true（按"显示"兜底，理由见类注释）。
   * 没有 capCode 的模块恒为 true —— 没有开关就没有"关掉"这回事。
   */
  function isOn(capCode) {
    if (!capCode) return true
    const s = effective.value
    return !s ? true : s.has(capCode)
  }

  return { effective, load, isOn }
}
