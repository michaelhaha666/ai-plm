import axios from 'axios'
import { ElMessage } from 'element-plus'

/**
 * HTTP 客户端。
 *
 * 后端约定 **HTTP 状态码只表达传输层语义，业务结果一律走响应体的 code**
 * （见 plm-common 的 R 类注释）。所以这里不按 HTTP 状态分支，只按 code 分支。
 *
 * 顺带说明为什么要显式区分「未登录」这一类：
 * token 过期时如果只弹一句错误提示，用户会以为是操作失败而反复点，
 * 正确的处置是**立刻清本地凭证并跳登录页**，所以这里单独识别 70001/70006/70007。
 */
const UNAUTH_CODES = [70001, 70006, 70007]

const request = axios.create({
  baseURL: '/api',
  timeout: 20000
})

const TOKEN_KEY = 'plm.token'
const USER_KEY = 'plm.user'

export function getToken() {
  return localStorage.getItem(TOKEN_KEY) || ''
}

export function setCredentials(token, user) {
  localStorage.setItem(TOKEN_KEY, token || '')
  if (user) {
    localStorage.setItem(USER_KEY, JSON.stringify(user))
  }
}

export function getCachedUser() {
  try {
    return JSON.parse(localStorage.getItem(USER_KEY) || 'null')
  } catch {
    return null
  }
}

export function clearCredentials() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}

/** 跳登录页。用 hash 判断避免重复跳转，也避免在登录页上再跳一次 */
function redirectToLogin() {
  clearCredentials()
  if (!window.location.hash.startsWith('#/login')) {
    const from = window.location.hash.replace(/^#/, '')
    window.location.hash = `#/login?redirect=${encodeURIComponent(from || '/parts')}`
  }
}

request.interceptors.request.use((config) => {
  const token = getToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

request.interceptors.response.use(
  (response) => {
    const body = response.data
    // 非标准响应体（如静态资源、actuator）直接透传
    if (!body || typeof body.code === 'undefined') {
      return body
    }
    if (body.code === 0) {
      return body.data
    }
    if (UNAUTH_CODES.includes(body.code)) {
      redirectToLogin()
      return Promise.reject(new Error(body.message || '登录已失效'))
    }
    // 业务拒绝：保留信息量（后端会写清"需要 CREATE，当前 READ"这类细节），
    // 但**不弹 toast** —— 让调用方决定是弹提示还是就地渲染空态，
    // 否则列表加载失败会连着弹好几次。
    const err = new Error(body.message || `请求失败（${body.code}）`)
    err.code = body.code
    err.traceId = body.traceId
    return Promise.reject(err)
  },
  (error) => {
    const status = error?.response?.status
    let msg = error.message || '网络异常'
    if (status === 404) {
      msg = '接口不存在（404），请确认后端已启动'
    } else if (status >= 500) {
      msg = `服务端异常（${status}）`
    }
    const err = new Error(msg)
    // 5xx 时响应体可能不是 R，追踪号从响应头取（TraceIdFilter 在放行前就设好了）
    err.traceId = error?.response?.headers?.['x-trace-id']
    return Promise.reject(err)
  }
)

/** 系统级错误：用户自己处理不了，要拿追踪号找运维（业务拒绝不带号，免得把"没权限"也弄成像故障） */
const SYSTEM_ERROR_CODES = [10004]

/** 统一弹错。给那些"出错就直接提示、无其他处置"的调用点用 */
export function toastError(e) {
  const base = e?.message || '操作失败'
  const isSystem = !e?.code || SYSTEM_ERROR_CODES.includes(e.code)
  ElMessage.error(isSystem && e?.traceId ? `${base}（追踪号 ${e.traceId}，报错时请附上）` : base)
}

export default request
