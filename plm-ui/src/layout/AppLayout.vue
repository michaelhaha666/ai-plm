<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { authApi } from '@/api'
import { toastError } from '@/api/request'
import { APP_NAME, APP_SUBTITLE } from '@/brand'
import { MODULE_GROUPS, MODULE_STATUS, isPublicDemoRoute } from '@/modules/registry'
import { useAiStatus } from '@/modules/aiStatus'
import { useCapStatus } from '@/modules/capStatus'

/**
 * 导航从 **modules/registry.js** 推导，不单独维护一份菜单数组。
 *
 * 这是有意的：菜单和路由分成两处写，是所有后台系统里最常见的"改了 A 忘了改 B"——
 * 加了页面但没加菜单（用户找不到入口），或删了页面但菜单还在（点进去白屏）。
 * 现在注册表 → 路由 → 菜单是一条链，只有链头要维护。
 *
 * 分组顺序也来自注册表（组的先后是有语义的：概览 → 产品 → 结构 → 文档 → … → 系统），
 * 不再靠 `GROUP_ORDER` 硬编码，也不再靠 `path.startsWith('config')` 兜底
 * —— 后者曾经把 5 个 BOM 页面整批归进「主数据」，不报错、只是归类错。
 */
const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const ai = useAiStatus()
const cap = useCapStatus()

/** 可用的模块状态：其余（PLANNED 已规划 / RESERVED 有意预留）在侧栏里弱化，不和可用模块抢视线 */
const USABLE = new Set(['READY', 'PARTIAL'])

/**
 * 侧栏分组：只保留有可见模块的组。
 * 组内可用模块排前面、规划中的排后面并弱化；一个可用模块都没有的组整组挪到底部「规划中」分区。
 * 分组本身不删、不改名（框架 E2E 按组名核对侧栏完整性）。
 */
const groups = computed(() =>
  MODULE_GROUPS.map((g) => {
    const items = g.modules
      // AI 入口跟能力开关走（AI-D6）：不生效就不出现在菜单里，而不是点进去才报"未启用"。
      // 非 AI 模块同样有 capCode（打印控制 / 发放 / 成组替代 …）—— 此前只看 aiEntry，
      // 于是"能力关了菜单还在、点进去才报错"对这些模块一样成立（docs/29 半成品清单 EXT 域）。
      .filter((m) => !m.hidden && (!m.aiEntry || ai.isOn(m.aiEntry)) && cap.isOn(m.capCode))
      .filter((m) => !auth.isPublicDemo || isPublicDemoRoute(m.path))
      .map((m) => ({
        key: m.key,
        path: '/' + m.path.replace(/^\//, ''),
        title: m.title,
        icon: m.icon,
        status: m.status,
        usable: USABLE.has(m.status)
      }))
    // 稳定排序：可用在前，其余保持注册表里的先后
    items.sort((a, b) => Number(b.usable) - Number(a.usable))
    return { key: g.key, name: g.name, icon: g.icon, items, usable: items.some((i) => i.usable) }
  }).filter((g) => g.items.length > 0)
)
const usableGroups = computed(() => groups.value.filter((g) => g.usable))
const plannedGroups = computed(() => groups.value.filter((g) => !g.usable))

/**
 * 侧栏收起（只留图标）。1200 宽以下默认收起，给内容区让位；用户的选择记在本机。
 * localStorage 可能不可用（隐私模式），读写都兜住。
 */
const COLLAPSE_KEY = 'plm.sidebar.collapsed'
function initialCollapsed() {
  try {
    const v = localStorage.getItem(COLLAPSE_KEY)
    if (v !== null) return v === '1'
  } catch {
    /* 忽略 */
  }
  return typeof window !== 'undefined' && window.innerWidth < 1200
}
const collapsed = ref(initialCollapsed())
function toggleCollapsed() {
  collapsed.value = !collapsed.value
  try {
    localStorage.setItem(COLLAPSE_KEY, collapsed.value ? '1' : '0')
  } catch {
    /* 忽略 */
  }
}

/** 详情页高亮它所属的列表项，否则侧栏会"什么都不亮" */
const activePath = computed(() => route.meta?.activeMenu || route.path)

/** 当前路由落在哪个组 —— 该组必须始终展开，否则用户看不到自己在哪 */
const activeGroupKey = computed(() => {
  const g = groups.value.find((g) => g.items.some((i) => i.path === activePath.value))
  return g?.key
})

/**
 * 折叠状态。
 *
 * 为什么必须能折叠：一个完整 PLM 是 11 组 / 60 项，全展开的侧栏有上千像素高，
 * 滚动找一项比折叠后点击慢得多。默认只展开**当前所在组** ——
 * 这样"我在哪"永远可见，同时首屏不会被 60 项淹没。
 *
 * 用普通对象而不是 Set：Set 的响应式虽然能用，但调试时打印出来不直观，
 * 而这个状态出问题时（比如某组永远展不开）恰恰要靠肉眼核对。
 */
const openMap = ref({})

function isOpen(key) {
  if (key === activeGroupKey.value) return true
  return !!openMap.value[key]
}

function toggle(key) {
  if (key === activeGroupKey.value) return
  openMap.value = { ...openMap.value, [key]: !openMap.value[key] }
}

// 切换路由时把新进入的组展开（其它组保持用户手动设的状态）
watch(activeGroupKey, (k) => {
  if (k && openMap.value[k] === undefined) openMap.value = { ...openMap.value, [k]: true }
})

/** 状态小圆点：让"这个模块到哪一步了"在侧栏就能一眼看出来 */
const DOT = {
  READY: 'var(--plm-add)',
  PARTIAL: 'var(--plm-chg)',
  PLANNED: 'var(--plm-text-3)',
  RESERVED: '#c3c9d6'
}

const dotTitle = (s) => (MODULE_STATUS[s] || {}).hint || s

// --- 改口令 -------------------------------------------------------------
const pwdVisible = ref(false)
const pwdSaving = ref(false)
const pwdForm = ref({ oldPassword: '', newPassword: '', confirmPassword: '' })
const pwdRef = ref()

function openPasswordDialog() {
  pwdForm.value = { oldPassword: '', newPassword: '', confirmPassword: '' }
  pwdVisible.value = true
}

async function submitPassword() {
  const f = pwdForm.value
  if (!f.oldPassword) return ElMessage.warning('请输入当前口令')
  if (!f.newPassword || f.newPassword.length < 6) {
    return ElMessage.warning('新口令至少 6 位')
  }
  if (f.newPassword !== f.confirmPassword) {
    return ElMessage.warning('两次输入的新口令不一致')
  }
  pwdSaving.value = true
  try {
    await authApi.changePassword(f.oldPassword, f.newPassword)
    ElMessage.success('口令已修改，请重新登录')
    pwdVisible.value = false
    logout()
  } catch (e) {
    toastError(e)
  } finally {
    pwdSaving.value = false
  }
}

/** 顶栏"问 AI"：只在一句话检索可用时出现；回车带着问题去检索页 */
const askText = ref('')
function askAi() {
  const q = askText.value.trim()
  if (!q) return
  askText.value = ''
  router.push({ path: '/ai/search', query: { q } })
}

onMounted(() => {
  ai.load()
  cap.load()
})

function logout() {
  auth.logout()
  router.push({ name: 'login' })
}

async function confirmLogout() {
  try {
    await ElMessageBox.confirm('确定要退出登录吗？', '退出登录', {
      confirmButtonText: '退出',
      cancelButtonText: '取消',
      type: 'warning'
    })
    logout()
  } catch {
    /* 用户取消 */
  }
}
</script>

<template>
  <div class="plm-layout">
    <!-- 侧栏 -->
    <aside class="plm-side" :class="{ 'plm-side--collapsed': collapsed }" aria-label="主导航">
      <div class="plm-side-brand">
        <span v-if="!collapsed">
          {{ APP_NAME }}
          <small>{{ APP_SUBTITLE }}</small>
        </span>
        <button type="button" class="plm-side-toggle" :aria-label="collapsed ? '展开侧栏' : '收起侧栏'"
                :title="collapsed ? '展开侧栏' : '收起侧栏'" @click="toggleCollapsed">
          <el-icon :size="16"><component :is="collapsed ? 'Expand' : 'Fold'" /></el-icon>
        </button>
      </div>

      <!-- 收起态：只列可用模块的图标（规划中的不占这条窄轨） -->
      <nav v-if="collapsed" class="plm-side-nav plm-side-nav--rail">
        <template v-for="group in usableGroups" :key="group.key">
          <router-link
            v-for="item in group.items.filter((i) => i.usable)"
            :key="item.path"
            :to="item.path"
            class="plm-side-item"
            :class="{ 'router-link-active': activePath === item.path }"
            :title="item.title"
            :aria-label="item.title"
          >
            <el-icon :size="16"><component :is="item.icon" /></el-icon>
          </router-link>
        </template>
      </nav>

      <nav v-else class="plm-side-nav">
        <template v-for="(section, si) in [usableGroups, plannedGroups]" :key="si">
          <div v-if="si === 1 && section.length" class="plm-side-section">规划中</div>
          <template v-for="group in section" :key="group.key">
            <!-- 单模块且同名（如「概览」）不显示组头，避免"一个标题下面一项"的空壳感 -->
            <div
              v-if="!(group.items.length === 1 && group.items[0].title === group.name)"
              class="plm-side-group"
              :class="{ 'plm-side-group--open': isOpen(group.key), 'plm-side-group--planned': !group.usable }"
              role="button"
              tabindex="0"
              :aria-expanded="isOpen(group.key)"
              @click="toggle(group.key)"
              @keydown.enter.prevent="toggle(group.key)"
              @keydown.space.prevent="toggle(group.key)"
            >
              <el-icon :size="12" class="plm-side-caret">
                <ArrowRight />
              </el-icon>
              <span>{{ group.name }}</span>
              <span v-if="!isOpen(group.key)" class="plm-side-gcount">{{ group.items.length }}</span>
            </div>

            <template v-if="isOpen(group.key)">
              <router-link
                v-for="item in group.items"
                :key="item.path"
                :to="item.path"
                class="plm-side-item"
                :class="{ 'router-link-active': activePath === item.path, 'plm-side-item--planned': !item.usable }"
              >
                <el-icon :size="15"><component :is="item.icon" /></el-icon>
                <span class="plm-side-label">{{ item.title }}</span>
                <i
                  class="plm-side-dot"
                  :style="{ background: DOT[item.status] || DOT.PLANNED }"
                  :title="dotTitle(item.status)"
                ></i>
              </router-link>
            </template>
          </template>
        </template>
      </nav>
    </aside>

    <!-- 主区 -->
    <div class="plm-main">
      <header class="plm-topbar">
        <el-input v-if="!auth.isPublicDemo && ai.isOn('search')" v-model="askText" size="small" clearable
                  placeholder="问 AI：如 减速机总成由哪些零件组成？" style="width: 320px; margin-right: auto"
                  data-test="ask-ai" @keyup.enter="askAi">
          <template #prefix><el-icon><MagicStick /></el-icon></template>
        </el-input>
        <span v-if="auth.orgName" class="plm-topbar-user" style="color: var(--plm-text-3)">
          {{ auth.orgName }}
        </span>
        <span class="plm-topbar-user">
          <strong>{{ auth.displayName }}</strong>
          <span v-if="auth.roleNames.length" style="color: var(--plm-text-3)">
            （{{ auth.roleNames.join(' / ') }}）
          </span>
        </span>

        <el-dropdown trigger="click">
          <span class="plm-topbar-user" style="cursor: pointer">
            账号 <el-icon :size="12"><ArrowDown /></el-icon>
          </span>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item v-if="!auth.isPublicDemo" @click="openPasswordDialog">修改口令</el-dropdown-item>
              <el-dropdown-item divided @click="confirmLogout">退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </header>

      <main class="plm-content">
        <router-view v-slot="{ Component }">
          <!--
            ★ :key 是必需的。约 45 个未开发模块共用 ModuleFrame 这一个组件，
              不带 key 时 vue-router 会复用同一个实例 —— setup 只跑一次，
              组件内部任何"只在初始化时执行"的逻辑都不会重跑。
              这正是本项目已经踩过的坑（深链 query 只在 onMounted 读一次）。
              加上 key 之后，换模块必然重建组件，"忘记写 watch"这类问题
              从"偶发"变成"不可能"。
          -->
          <component :is="Component" :key="route.path" />
        </router-view>
      </main>
    </div>

    <!-- 改口令 -->
    <el-dialog v-model="pwdVisible" title="修改口令" width="420px" append-to-body>
      <el-form ref="pwdRef" label-width="88px" @submit.prevent>
        <el-form-item label="当前口令" required>
          <el-input v-model="pwdForm.oldPassword" type="password" show-password />
        </el-form-item>
        <el-form-item label="新口令" required>
          <el-input v-model="pwdForm.newPassword" type="password" show-password />
        </el-form-item>
        <el-form-item label="确认口令" required>
          <el-input v-model="pwdForm.confirmPassword" type="password" show-password />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="pwdVisible = false">取消</el-button>
        <el-button type="primary" :loading="pwdSaving" @click="submitPassword">
          确定
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
