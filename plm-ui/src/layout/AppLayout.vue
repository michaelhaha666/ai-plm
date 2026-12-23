<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { authApi } from '@/api'
import { toastError } from '@/api/request'
import { APP_NAME, APP_SUBTITLE } from '@/brand'
import { MODULE_STATUS } from '@/modules/registry'
import { useNav } from '@/modules/nav'
import { isDark, toggleTheme } from '@/modules/theme'
import CommandPalette from './CommandPalette.vue'

/**
 * 导航从 **modules/registry.js** 推导（经 modules/nav.js 过滤），不单独维护一份菜单数组：
 * 注册表 → 路由 → 菜单是一条链，只有链头要维护。分组顺序也来自注册表。
 */
const router = useRouter()
const route = useRoute()
const noPerm = computed(() => !!route.meta.module?.perm && !auth.has(route.meta.module.perm))
const { groups, ai, cap, auth } = useNav()

const usableGroups = computed(() => groups.value.filter((g) => g.usable))
const plannedGroups = computed(() => groups.value.filter((g) => !g.usable))

/**
 * 侧栏收起（只留图标）。1200 宽以下默认收起，给内容区让位；用户的选择记在本机。
 * localStorage 可能不可用（隐私模式），读写都兜住。
 */
const COLLAPSE_KEY = 'plm.sidebar.collapsed'
const narrow = window.matchMedia('(max-width: 860px)')
const isMobile = ref(narrow.matches)
narrow.addEventListener('change', (e) => { isMobile.value = e.matches })
const mobileOpen = ref(false)

function initialCollapsed() {
  try {
    const v = localStorage.getItem(COLLAPSE_KEY)
    if (v !== null) return v === '1'
  } catch {
    /* 忽略 */
  }
  return window.innerWidth < 1200
}
const wantCollapsed = ref(initialCollapsed())
/** 手机上是抽屉，永远展开成完整菜单 */
const collapsed = computed(() => wantCollapsed.value && !isMobile.value)
function toggleCollapsed() {
  if (isMobile.value) {
    mobileOpen.value = false
    return
  }
  wantCollapsed.value = !wantCollapsed.value
  try {
    localStorage.setItem(COLLAPSE_KEY, wantCollapsed.value ? '1' : '0')
  } catch {
    /* 忽略 */
  }
}
watch(() => route.path, () => { mobileOpen.value = false })

/** 详情页高亮它所属的列表项，否则侧栏会"什么都不亮" */
const activePath = computed(() => route.meta?.activeMenu || route.path)

/** 当前路由落在哪个组 —— 该组始终展开，否则用户看不到自己在哪 */
const activeGroup = computed(() => groups.value.find((g) => g.items.some((i) => i.path === activePath.value)))
const activeGroupKey = computed(() => activeGroup.value?.key)

/** 面包屑：组 / 列表页 / 详情。单模块同名组（概览）只显示一段 */
const crumbs = computed(() => {
  const out = []
  const g = activeGroup.value
  const parent = g?.items.find((i) => i.path === activePath.value)
  if (g && parent && g.name !== parent.title) out.push({ text: g.name })
  if (parent && parent.path !== route.path) out.push({ text: parent.title, to: parent.path })
  out.push({ text: route.meta?.title || APP_NAME })
  return out
})

/**
 * 折叠状态：只记用户**手动**展开的组。
 *
 * 当前所在组自动展开、离开后自动收回 —— 以前走过的组会一直开着，
 * 逛几个页面之后侧栏就堆成上千像素，"我在哪"反而要滚动去找。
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

const paletteOpen = ref(false)
const shortcut = /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘ K' : 'Ctrl K'
const initial = computed(() => (auth.displayName || '?').trim().slice(0, 1).toUpperCase())

/** 状态小圆点：只标没做完的。已可用的不标 —— 满栏绿点等于没有信息 */
const DOT = {
  PARTIAL: 'var(--plm-chg)',
  PLANNED: 'var(--plm-text-3)',
  RESERVED: 'var(--plm-text-4)'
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
    <aside class="plm-side" :class="{ 'plm-side--collapsed': collapsed, 'plm-side--mobile-open': mobileOpen }" aria-label="主导航">
      <div class="plm-side-brand">
        <template v-if="!collapsed">
          <!-- 标志：法兰端面视图。和登录页的图纸是同一个零件 -->
          <svg class="plm-side-logo" viewBox="0 0 32 32" fill="none" stroke="currentColor" aria-hidden="true">
            <circle cx="16" cy="16" r="13" stroke-width="2.4" /><circle cx="16" cy="16" r="5" stroke-width="2.4" />
            <g fill="currentColor" stroke="none"><circle cx="16" cy="7" r="1.7" /><circle cx="16" cy="25" r="1.7" /><circle cx="7" cy="16" r="1.7" /><circle cx="25" cy="16" r="1.7" /></g>
          </svg>
          <span>{{ APP_NAME }}<small>{{ APP_SUBTITLE }}</small></span>
        </template>
        <button type="button" class="plm-side-toggle" :aria-label="collapsed ? '展开侧栏' : '收起侧栏'"
                :title="collapsed ? '展开侧栏' : '收起侧栏'" @click="toggleCollapsed">
          <el-icon :size="16"><component :is="collapsed ? 'Expand' : 'Fold'" /></el-icon>
        </button>
      </div>

      <!-- 收起态：只列可用模块的图标（规划中的不占这条窄轨） -->
      <nav v-if="collapsed" class="plm-side-nav plm-side-nav--rail">
        <template v-for="(group, gi) in usableGroups" :key="group.key">
          <div v-if="gi" class="plm-side-railsep" aria-hidden="true"></div>
          <el-tooltip v-for="item in group.items.filter((i) => i.usable)" :key="item.path" :content="item.title"
                      placement="right" :show-after="150" :hide-after="0">
            <router-link :to="item.path" class="plm-side-item" :class="{ 'router-link-active': activePath === item.path }"
                         :aria-label="item.title">
              <el-icon :size="17"><component :is="item.icon" /></el-icon>
            </router-link>
          </el-tooltip>
        </template>
      </nav>

      <nav v-else class="plm-side-nav">
        <template v-for="(section, si) in [usableGroups, plannedGroups]" :key="si">
          <div v-if="si === 1 && section.length" class="plm-side-section">规划中</div>
          <template v-for="group in section" :key="group.key">
            <!-- 单模块且同名（如「概览」）：不显示组头，这一项直接按一级排 -->
            <router-link v-if="group.items.length === 1 && group.items[0].title === group.name" :to="group.items[0].path"
                         class="plm-side-item plm-side-item--top"
                         :class="{ 'router-link-active': activePath === group.items[0].path }">
              <el-icon :size="16"><component :is="group.icon" /></el-icon>
              <span class="plm-side-label">{{ group.name }}</span>
            </router-link>
            <template v-else>
              <div
                class="plm-side-group"
                :class="{ 'plm-side-group--open': isOpen(group.key), 'plm-side-group--planned': !group.usable, 'plm-side-group--current': group.key === activeGroupKey }"
                role="button"
                tabindex="0"
                :aria-expanded="isOpen(group.key)"
                @click="toggle(group.key)"
                @keydown.enter.prevent="toggle(group.key)"
                @keydown.space.prevent="toggle(group.key)"
              >
                <el-icon :size="16"><component :is="group.icon" /></el-icon>
                <span>{{ group.name }}</span>
                <span v-if="!isOpen(group.key)" class="plm-side-gcount">{{ group.items.length }}</span>
                <el-icon :size="12" class="plm-side-caret"><ArrowRight /></el-icon>
              </div>

              <template v-if="isOpen(group.key)">
                <router-link
                  v-for="item in group.items"
                  :key="item.path"
                  :to="item.path"
                  class="plm-side-item"
                  :class="{ 'router-link-active': activePath === item.path, 'plm-side-item--planned': !item.usable }"
                >
                  <span class="plm-side-label">{{ item.title }}</span>
                  <i v-if="DOT[item.status]" class="plm-side-dot" :style="{ background: DOT[item.status] }"
                     :title="dotTitle(item.status)"></i>
                </router-link>
              </template>
            </template>
          </template>
        </template>
      </nav>
    </aside>
    <div class="plm-side-mask" @click="mobileOpen = false"></div>

    <!-- 主区 -->
    <div class="plm-main">
      <header class="plm-topbar">
        <button type="button" class="plm-icon-btn plm-side-burger" aria-label="打开菜单" @click="mobileOpen = true">
          <el-icon :size="18"><Menu /></el-icon>
        </button>
        <nav class="plm-crumb" aria-label="当前位置">
          <template v-for="(c, i) in crumbs" :key="i">
            <i v-if="i" aria-hidden="true">/</i>
            <b v-if="i === crumbs.length - 1" aria-current="page">{{ c.text }}</b>
            <span v-else><router-link v-if="c.to" class="plm-crumb-link" :to="c.to">{{ c.text }}</router-link><template v-else>{{ c.text }}</template></span>
          </template>
        </nav>

        <button type="button" class="plm-search-trigger" data-test="ask-ai" aria-label="全局搜索" @click="paletteOpen = true">
          <el-icon :size="15"><Search /></el-icon>
          <span>{{ !auth.isPublicDemo && ai.isOn('search') ? '搜索，或直接问 AI' : '搜索页面、物料、BOM' }}</span>
          <kbd class="plm-kbd">{{ shortcut }}</kbd>
        </button>
        <button type="button" class="plm-icon-btn" :aria-label="isDark ? '切换到浅色' : '切换到深色'"
                :title="isDark ? '切换到浅色' : '切换到深色'" data-test="theme-toggle" @click="toggleTheme">
          <el-icon :size="17"><component :is="isDark ? 'Sunny' : 'Moon'" /></el-icon>
        </button>
        <el-dropdown trigger="click" placement="bottom-end">
          <button type="button" class="plm-user-btn" aria-label="账号菜单">
            <span class="plm-avatar" aria-hidden="true">{{ initial }}</span>
            <span class="plm-user-name">{{ auth.displayName }}</span>
            <el-icon :size="12"><ArrowDown /></el-icon>
          </button>
          <template #dropdown>
            <div class="plm-user-card">
              <strong>{{ auth.displayName }}</strong>
              <span>{{ [auth.orgName, auth.roleNames.join(' / ')].filter(Boolean).join(' · ') }}</span>
            </div>
            <el-dropdown-menu>
              <el-dropdown-item v-if="!auth.isPublicDemo" @click="openPasswordDialog">修改口令</el-dropdown-item>
              <el-dropdown-item @click="confirmLogout">退出登录</el-dropdown-item>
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
          <!-- 直接敲地址或点旧书签进来的无权限页：说清楚要什么权限、找谁，不去请求接口 -->
          <div v-if="noPerm" class="plm-page" data-test="no-perm">
            <EmptyState :title="`你没有「${route.meta.title}」的访问权限`" hint="这一页只对有权限管理职责的角色开放，需要的话请联系系统管理员。" />
            <div style="text-align: center"><el-button type="primary" @click="router.push('/overview')">回到概览</el-button></div>
          </div>
          <component :is="Component" v-else :key="route.path" />
        </router-view>
      </main>
    </div>

    <CommandPalette v-model="paletteOpen" />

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

<style scoped>
.plm-crumb-link { color: inherit; text-decoration: none; }
.plm-crumb-link:hover { color: var(--plm-primary); }
</style>
