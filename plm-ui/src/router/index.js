import { createRouter, createWebHashHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { titleWith } from '@/brand'
import { ALL_MODULES, DETAIL_ROUTES, MODULE_GROUPS, isPublicDemoRoute } from '@/modules/registry'

/**
 * 路由表 —— **由 modules/registry.js 生成，不手写**。
 *
 * 【为什么改成生成】
 * 以前一条路由一行手写。当模块从 11 个变成一个完整 PLM 的 60 个时，
 * 手写会立刻出两类错，而且都不报错：
 *   ① 注册表里加了模块、路由忘了加 → 菜单点进去白屏（或落进 404 兜底）；
 *   ② 路由加了、注册表忘了 → 页面上有但框架图里没有，两处清单永久不一致。
 * 现在注册表是唯一真相，路由是它的投影，这类错在结构上不可能发生。
 *
 * 【为什么未开发模块也进路由】
 * 它们全部渲染 ModuleFrame（同一个组件，靠 meta.module 区分内容）。
 * 不给它们建路由的话，框架就只是一张"画出来的图"——点不进去、看不到
 * "数据模型已就位"的证据。框架要能点，才叫框架。
 *
 * 【hash 模式】理由见原注释：最终打包成静态文件丢 nginx / 内嵌内网单页分发，
 * history 模式要求服务端回落所有未匹配路径，多一个部署约束就多一种
 * "A 环境好好的、B 环境刷新就 404"的故障。
 */

/** 隐藏页的 activeMenu 在注册表里写的是**模块 key**，这里换成完整路径 */
const PATH_BY_KEY = new Map(ALL_MODULES.map((m) => [m.key, m.fullPath]))

/** 同一个组件实例被复用时的兜底：见 AppLayout 里 router-view 的 :key */
const ModuleFrame = () => import('@/views/module/ModuleFrame.vue')

function buildModuleRoutes() {
  const mods = MODULE_GROUPS.flatMap((g) =>
    g.modules.map((m) => {
      const meta = {
        title: m.title,
        icon: m.icon,
        group: g.name,
        groupKey: g.key,
        // ★ meta 里放**去掉了 component 的副本**：component 是函数，
        //   留在 meta 里会让"meta 是不是纯数据"这件事变得含糊，
        //   而调试时打印 meta 会打出一坨函数，非常干扰。
        module: { ...m, component: undefined }
      }
      if (m.hidden) meta.hidden = true
      if (m.activeMenu) meta.activeMenu = PATH_BY_KEY.get(m.activeMenu) || undefined
      return {
        path: m.path,
        name: m.key,
        component: m.component || ModuleFrame,
        meta
      }
    })
  )

  // 详情页：不进菜单，但不建路由的话列表点不动、刷新 404
  const details = DETAIL_ROUTES.map((d) => ({
    path: d.path,
    name: d.name,
    component: d.component,
    meta: {
      title: d.title,
      hidden: true,
      activeMenu: PATH_BY_KEY.get(d.activeMenu) || undefined
    }
  }))

  return [...mods, ...details]
}

const routes = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/LoginView.vue'),
    meta: { public: true, title: '登录' }
  },
  {
    path: '/',
    component: () => import('@/layout/AppLayout.vue'),
    // 落地页改成「概览」：它是整个产品的驾驶舱（模块地图 + 能力状态 + 数据规模）。
    // 落在物料列表上会让人以为"这个系统就管物料"。
    redirect: '/overview',
    children: buildModuleRoutes()
  },
  {
    // 兜底：手输错地址不至于白屏
    path: '/:pathMatch(.*)*',
    redirect: '/overview'
  }
]

const router = createRouter({
  history: createWebHashHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 })
})

/**
 * 全局守卫：未登录一律打回登录页，并带上 redirect 以便登录后回到原处。
 *
 * 注意这里 await 了 ensureUser()。若跳过这一步，用户在 token 失效后
 * 仍会看到完整的界面骨架（因为 token 字符串还在 localStorage 里），
 * 直到某个接口 401 才被踢出去 —— 那一瞬间的"界面在、但点什么都没反应"
 * 比直接跳登录更让人困惑。
 */
router.beforeEach(async (to) => {
  const auth = useAuthStore()

  if (to.meta.public) {
    // 一键启动可显式显示登录表单，当前会话仍可继续使用。
    if (auth.isLoggedIn && to.name === 'login' && to.query.prompt !== 'login') {
      return { path: '/' }
    }
    return true
  }

  if (!auth.isLoggedIn) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }

  await auth.ensureUser()
  if (!auth.isLoggedIn) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  if (auth.isPublicDemo && !isPublicDemoRoute(to.path)) {
    return { path: '/dashboard' }
  }
  return true
})

router.afterEach((to) => {
  document.title = titleWith(to.meta.title)
})

export default router
