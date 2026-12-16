import { defineStore } from 'pinia'
import { authApi } from '@/api'
import {
  getToken,
  setCredentials,
  getCachedUser,
  clearCredentials
} from '@/api/request'

/**
 * 登录态。
 *
 * 一个刻意的设计取舍：**用户信息以 localStorage 缓存为"首屏可用值"，
 * 但以 /api/auth/me 为"权威值"**。
 *
 * 原因：刷新页面时如果什么都不显示、等接口回来再渲染，会看到布局闪一下；
 * 而如果只信 localStorage，用户被管理员改了角色后，界面上的按钮会一直
 * 按旧权限显示（点了才报无权限）。所以两边都要，且以后者为准。
 */
export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: getToken(),
    /** 缓存值，可能过期 */
    user: getCachedUser(),
    /** 是否已经用 /auth/me 校准过 */
    verified: false,
    loading: false
  }),

  getters: {
    isLoggedIn: (s) => !!s.token,
    displayName: (s) => s.user?.displayName || s.user?.username || '',
    orgName: (s) => s.user?.orgName || '',
    roleNames: (s) => s.user?.roleNames || [],
    isPublicDemo: (s) => s.user?.roles?.includes('PUBLIC_DEMO') ?? false,
    /** 权限名列表，如 ['READ','CHECKOUT','CREATE_REVISION','CREATE'] */
    permissions: (s) => s.user?.permissions || []
  },

  actions: {
    /**
     * 是否具备某权限。
     *
     * 判据是**后端下发的权限名**而不是位运算 —— 见 CurrentUserVO 的注释：
     * 让前端做位运算等于把 PermBits 的位序复制一份到前端，位序一改两边就不一致。
     */
    has(perm) {
      return this.permissions.includes(perm)
    },

    async login(username, password) {
      this.loading = true
      try {
        const result = await authApi.login({ username, password })
        this.token = result.token
        this.user = result.user
        this.verified = true
        setCredentials(result.token, result.user)
        return result
      } finally {
        this.loading = false
      }
    },

    /** 用服务端校准一次；失败时清空登录态由拦截器负责跳登录 */
    async fetchMe() {
      const user = await authApi.me()
      this.user = user
      this.verified = true
      setCredentials(this.token, user)
      return user
    },

    /**
     * 保证用户信息是权威的。路由守卫调用。
     *
     * 只在"有 token 但没校准过"时才发请求 —— 否则每次切路由都要打一次
     * /auth/me，页面间跳转会明显变卡。
     */
    async ensureUser() {
      if (!this.token || this.verified) {
        return this.user
      }
      try {
        return await this.fetchMe()
      } catch {
        this.logout()
        return null
      }
    },

    logout() {
      this.token = ''
      this.user = null
      this.verified = false
      clearCredentials()
    }
  }
})
