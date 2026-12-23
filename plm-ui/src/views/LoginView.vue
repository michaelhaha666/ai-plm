<script setup>
import { ref } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { isDark, toggleTheme } from '@/modules/theme'
import { APP_NAME, APP_SUBTITLE, APP_TAGLINE, APP_VERSION } from '@/brand'
import LoginDrawing from './LoginDrawing.vue'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()

const form = ref({ username: '', password: '' })
const submitting = ref(false)
const errMsg = ref('')
const formRef = ref()

/**
 * 种子账号提示。
 *
 * 只在**开发环境**显示 —— 生产环境在登录框下面列出可用账号是给自己开后门。
 * P1 阶段这三个账号是 V1_5 迁移脚本里预置的，联调时必须能看见，
 * 否则接手的人得翻 SQL 才知道用什么登录。
 */
const showSeedHint = import.meta.env.DEV
const seeds = [
  { u: 'admin', p: 'Abcd@1234', r: '管理员' },
  { u: 'engineer', p: 'Abcd@1234', r: '工程师（旧）' },
  { u: 'viewer', p: 'Abcd@1234', r: '只读' }
]

function useSeed(s) {
  form.value.username = s.u
  form.value.password = s.p
}

async function submit() {
  if (!form.value.username || !form.value.password) {
    errMsg.value = '请输入用户名和口令'
    return
  }
  submitting.value = true
  errMsg.value = ''
  try {
    await auth.login(form.value.username, form.value.password)
    // redirect 由守卫带进来；没有就用默认首页
    const target = route.query.redirect
    await router.replace(typeof target === 'string' && target ? target : '/overview')
  } catch (e) {
    // 登录失败就地显示在表单里，而不是浮一个 toast ——
    // toast 会飘走，用户回头看时已经不知道刚才报了什么。
    errMsg.value = e?.message || '登录失败'
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="lg">
    <section class="lg-sheet" aria-hidden="true"><LoginDrawing /></section>

    <main class="lg-main">
      <button type="button" class="plm-icon-btn lg-theme" :aria-label="isDark ? '切换到浅色' : '切换到深色'" @click="toggleTheme">
        <el-icon :size="17"><component :is="isDark ? 'Sunny' : 'Moon'" /></el-icon>
      </button>
      <div class="plm-login-box">
        <h1 class="lg-brand">{{ APP_NAME }}</h1>
        <p class="lg-sub">{{ APP_SUBTITLE }}，{{ APP_TAGLINE.split(' · ')[0] }}</p>

        <el-form ref="formRef" label-position="top" @submit.prevent="submit">
          <el-form-item label="用户名">
            <el-input v-model="form.username" size="large" placeholder="请输入用户名" autocomplete="username" autofocus
                      @keyup.enter="submit" />
          </el-form-item>
          <el-form-item label="口令">
            <el-input v-model="form.password" type="password" size="large" show-password placeholder="请输入口令"
                      autocomplete="current-password" @keyup.enter="submit" />
          </el-form-item>

          <div v-if="errMsg" class="plm-notice plm-notice--danger" role="alert">
            <el-icon aria-hidden="true"><WarningFilled /></el-icon><span>{{ errMsg }}</span>
          </div>

          <el-button type="primary" size="large" class="lg-submit" :loading="submitting" @click="submit">登 录</el-button>
        </el-form>

        <div v-if="showSeedHint" class="lg-seeds">
          <p>开发环境预置账号，点一下填入</p>
          <div>
            <button v-for="s in seeds" :key="s.u" type="button" @click="useSeed(s)">
              <b class="plm-mono">{{ s.u }}</b><span>{{ s.r }}</span>
            </button>
          </div>
        </div>
      </div>
      <p class="lg-ver">版本 {{ APP_VERSION }}</p>
    </main>
  </div>
</template>

<style scoped>
.lg { display: grid; grid-template-columns: minmax(0, 1.35fr) minmax(420px, 1fr); height: 100%; background: var(--plm-bg-card); }
.lg-sheet { min-width: 0; background: var(--plm-bg-page); border-right: 1px solid var(--plm-border); overflow: hidden; }
.lg-main { position: relative; display: flex; align-items: center; justify-content: center; padding: 32px; overflow-y: auto; }
.lg-theme { position: absolute; top: 20px; right: 20px; }
.plm-login-box { width: 100%; max-width: 340px; }
.lg-brand { margin: 0; font-size: 32px; font-weight: 650; letter-spacing: -.02em; line-height: 1.2; }
.lg-sub { margin: 6px 0 36px; font-size: 14px; color: var(--plm-text-3); }
.lg-submit { width: 100%; margin-top: 8px; }
.lg-seeds { margin-top: 36px; }
.lg-seeds p { margin: 0 0 8px; font-size: 12px; color: var(--plm-text-3); }
.lg-seeds > div { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; }
.lg-seeds button { display: flex; flex-direction: column; align-items: flex-start; gap: 2px; padding: 8px 10px; border: 1px solid var(--plm-border); border-radius: 8px; background: none; font: inherit; color: var(--plm-text-1); cursor: pointer; text-align: left; }
.lg-seeds button:hover { border-color: var(--plm-primary); background: var(--plm-primary-soft); }
.lg-seeds span { font-size: 12px; color: var(--plm-text-3); }
.lg-ver { position: absolute; bottom: 20px; margin: 0; font-size: 12px; color: var(--plm-text-3); }
@media (max-width: 960px) { .lg { grid-template-columns: minmax(0, 1fr); } .lg-sheet { display: none; } }
</style>
