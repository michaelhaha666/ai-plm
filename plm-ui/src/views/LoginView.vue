<script setup>
import { ref } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { toastError } from '@/api/request'
import { APP_NAME, APP_SUBTITLE, APP_TAGLINE } from '@/brand'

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
    ElMessage.success('登录成功')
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
  <div class="plm-login-wrap">
    <div class="plm-login-box">
      <h1 class="plm-login-brand">{{ APP_NAME }}</h1>
      <p class="plm-login-sub">{{ APP_SUBTITLE }} · {{ APP_TAGLINE }}</p>

      <el-form ref="formRef" label-position="top" @submit.prevent="submit">
        <el-form-item label="用户名">
          <el-input
            v-model="form.username"
            size="large"
            placeholder="请输入用户名"
            autocomplete="username"
            @keyup.enter="submit"
          >
            <template #prefix><el-icon><User /></el-icon></template>
          </el-input>
        </el-form-item>

        <el-form-item label="口令">
          <el-input
            v-model="form.password"
            type="password"
            size="large"
            show-password
            placeholder="请输入口令"
            autocomplete="current-password"
            @keyup.enter="submit"
          >
            <template #prefix><el-icon><Lock /></el-icon></template>
          </el-input>
        </el-form-item>

        <el-alert
          v-if="errMsg"
          :title="errMsg"
          type="error"
          :closable="false"
          show-icon
          style="margin-bottom: 14px"
        />

        <el-button
          type="primary"
          size="large"
          style="width: 100%"
          :loading="submitting"
          @click="submit"
        >
          登 录
        </el-button>
      </el-form>

      <div v-if="showSeedHint" class="plm-login-hint">
        <div style="margin-bottom: 6px; font-weight: 600">开发环境预置账号（点击填入）</div>
        <div v-for="s in seeds" :key="s.u" style="margin-top: 3px">
          <a href="#" @click.prevent="useSeed(s)" class="plm-mono">{{ s.u }} / {{ s.p }}</a>
          <span style="margin-left: 8px">{{ s.r }}</span>
        </div>
      </div>
    </div>
  </div>
</template>
