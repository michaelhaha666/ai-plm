import { computed } from 'vue'
import { useAuthStore } from '@/stores/auth'
import { MODULE_GROUPS, isPublicDemoRoute } from '@/modules/registry'
import { useAiStatus } from '@/modules/aiStatus'
import { useCapStatus } from '@/modules/capStatus'

/** 可用的模块状态：其余（PLANNED 已规划 / RESERVED 有意预留）在导航里弱化，不和可用模块抢视线 */
const USABLE = new Set(['READY', 'PARTIAL'])

/**
 * 当前用户看得见的导航。侧栏和命令面板共用这一份 ——
 * 两处各过滤一遍的话，迟早会出现"侧栏没有、面板却能搜到"的入口。
 *
 * 分组本身不删、不改名（框架 E2E 按组名核对侧栏完整性）。
 */
export function useNav() {
  const auth = useAuthStore()
  const ai = useAiStatus()
  const cap = useCapStatus()

  const groups = computed(() =>
    MODULE_GROUPS.map((g) => {
      const items = g.modules
        // AI 入口和其余能力都跟开关走：不生效就不出现，而不是点进去才报"未启用"
        .filter((m) => !m.hidden && (!m.aiEntry || ai.isOn(m.aiEntry)) && cap.isOn(m.capCode))
        // 没权限的管理页不出现在导航里，而不是点进去弹一串「没有权限」
        .filter((m) => !m.perm || auth.has(m.perm))
        .filter((m) => !auth.isPublicDemo || isPublicDemoRoute(m.path))
        .map((m) => ({
          key: m.key,
          path: '/' + m.path.replace(/^\//, ''),
          title: m.title,
          icon: m.icon,
          status: m.status,
          group: g.name,
          usable: USABLE.has(m.status)
        }))
      // 稳定排序：可用在前，其余保持注册表里的先后
      items.sort((a, b) => Number(b.usable) - Number(a.usable))
      return { key: g.key, name: g.name, icon: g.icon, items, usable: items.some((i) => i.usable) }
    }).filter((g) => g.items.length > 0)
  )
  return { groups, ai, cap, auth }
}
