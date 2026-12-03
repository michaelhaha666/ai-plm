import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import * as ElementPlusIcons from '@element-plus/icons-vue'

// 顺序要紧：先加载 Element Plus 自带样式，再加载我们的样式覆盖它。
// 反过来的话 :root 里的 CSS 变量会被 Element Plus 覆盖回去，
// 表现为"主色改了但按钮还是默认蓝"这种找不到原因的现象。
import 'element-plus/dist/index.css'
import './styles/index.css'

import App from './App.vue'
import router from './router'
import { ALL_MODULES, MODULE_GROUPS, MODULE_STATUS } from './modules/registry'
import PlmPageDesc from './components/PlmPageDesc.vue'

const app = createApp(App)

/**
 * 把模块注册表挂到 window，供**调试与自动化**使用。
 *
 * 为什么值得这么做：注册表里少写一个 component 字段（比如把 `overview`
 * 的真页面漏掉），路由会静默兜底到 ModuleFrame —— 页面不报错、标题也在、
 * 只是内容完全不对。这类错误只有"断言页面上该有什么"才能发现，而断言
 * 需要一个可靠的模块清单来源。让 E2E 去**扒侧栏 DOM** 是不可靠的
 * （分组折叠时扒不到），所以直接读注册表。
 *
 * 安全性：这里只有模块名、路径、状态这些静态产品元数据，没有业务数据、
 * 没有密钥、没有用户信息。挂出来不构成信息暴露。
 */
window.__PLM__ = {
  modules: ALL_MODULES,
  groups: MODULE_GROUPS,
  statusMeta: MODULE_STATUS
}

// 图标全量注册。Element Plus 的按需引入需要 unplugin 插件配合，
// 而本项目图标用量不大（十几个），全量注册换来"模板里直接写 <el-icon><Search/></el-icon>"
// 的便利，也省掉一层可能出错的构建配置。
for (const [name, component] of Object.entries(ElementPlusIcons)) {
  app.component(name, component)
}

// 页面说明：默认两行、可展开（见 components/PlmPageDesc.vue）。全局注册，各页直接写 <PlmPageDesc>
app.component('PlmPageDesc', PlmPageDesc)

app.use(createPinia())
app.use(router)
app.use(ElementPlus, { locale: zhCn })

app.mount('#app')
