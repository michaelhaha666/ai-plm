import { ref } from 'vue'

/**
 * 浅色 / 深色主题。
 *
 * 只做一件事：给 <html> 挂 `dark` 类。颜色本身全部在 styles/index.css 的变量里，
 * 组件不需要知道现在是哪一套。首次访问跟随系统；用户手动选过之后以用户为准，记在本机。
 */
const KEY = 'plm.theme'
export const isDark = ref(false)

function stored() {
  try {
    return localStorage.getItem(KEY)
  } catch {
    return null // 隐私模式下 localStorage 不可用：退回跟随系统
  }
}

function apply(dark) {
  isDark.value = dark
  document.documentElement.classList.toggle('dark', dark)
}

export function initTheme() {
  const mq = window.matchMedia?.('(prefers-color-scheme: dark)')
  const s = stored()
  apply(s ? s === 'dark' : !!mq?.matches)
  mq?.addEventListener?.('change', (e) => {
    if (!stored()) apply(e.matches)
  })
}

export function toggleTheme() {
  apply(!isDark.value)
  try {
    localStorage.setItem(KEY, isDark.value ? 'dark' : 'light')
  } catch {
    /* 记不住就只在本次会话生效 */
  }
}
