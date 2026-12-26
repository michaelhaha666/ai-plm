<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { externalSystemApi, integrationSettingsApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'

/**
 * 外部对接参数（系统配置项）：ERP 连接、电子签章 CA、可信时间戳。
 *
 * 这些参数要等外部系统就绪后由客户提供，所以默认是空的 —— 空着时功能按降级方式运行
 * （ERP 走文件级交换、签章用内置图片签章、不打时间戳），不报错。
 *
 * ★ 密钥只进不出：ERP 的凭证框编辑时永远是空的，留空 = 不改（同外部系统登记页）。
 */
const erp = ref(null)
const erpForm = ref({})
const plugins = ref([])
const pluginForms = ref({})
const loading = ref(false)
const saving = ref('')

const AUTH_TYPES = [
  { value: 'NONE', label: '无需认证' },
  { value: 'BASIC', label: 'Basic（账号 + 密码）' },
  { value: 'TOKEN', label: 'Token' }
]

/** The seed data contains sample addresses; they must not look like a real configuration. */
function isPlaceholderUrl(u) {
  return !u || u.startsWith('file://')
}

async function load() {
  loading.value = true
  try {
    const systems = (await externalSystemApi.list()) || []
    erp.value = systems.find((s) => s.sysCode === 'ERP') || null
    if (erp.value) {
      erpForm.value = {
        exchangeType: erp.value.exchangeType || 'FILE',
        baseUrl: isPlaceholderUrl(erp.value.baseUrl) ? '' : erp.value.baseUrl,
        authType: erp.value.authType || 'NONE',
        authUsername: erp.value.authUsername || '',
        authSecret: '',
        exchangeDir: erp.value.exchangeDir || ''
      }
    }
    plugins.value = (await integrationSettingsApi.plugins()) || []
    const f = {}
    for (const p of plugins.value) {
      f[p.pluginCode] = Object.fromEntries(p.fields.map((x) => [x.key, x.value || '']))
    }
    pluginForms.value = f
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

/** Saves the ERP connection. An empty secret field keeps the stored secret. */
async function saveErp() {
  const f = erpForm.value
  if (f.exchangeType === 'API' && !f.baseUrl) return ElMessage.warning('接口直连需要填写 ERP 接口地址')
  saving.value = 'ERP'
  try {
    const payload = {
      exchangeType: f.exchangeType,
      authType: f.authType,
      authUsername: f.authUsername || null,
      exchangeDir: f.exchangeDir || ''
    }
    if (f.baseUrl) payload.baseUrl = f.baseUrl
    if (f.authSecret) payload.authSecret = f.authSecret
    await externalSystemApi.update(erp.value.id, payload)
    ElMessage.success('ERP 对接参数已保存')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = ''
  }
}

async function savePlugin(p) {
  saving.value = p.pluginCode
  try {
    await integrationSettingsApi.savePlugin(p.pluginCode, pluginForms.value[p.pluginCode])
    ElMessage.success(`${p.name} 参数已保存`)
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = ''
  }
}

onMounted(load)
</script>

<template>
  <div class="plm-page" v-loading="loading">
    <PageHeader title="外部对接参数" subtitle="ERP、电子签章 CA、可信时间戳的连接参数。外部系统就绪前可以先空着，功能按降级方式运行。">
      <template #help>
        空着时的行为：ERP 走文件级交换（下发写交换目录 out/，回读读 in/）；电子签章用内置图片签章；签署不打时间戳。
        填好并启用后立即生效，不用重启。密钥 / 口令不在这里保存明文：ERP 凭证只进不出，CA 口令放在 CA 侧或服务器环境变量里。
      </template>
    </PageHeader>

    <el-row :gutter="16">
      <el-col :xs="24" :lg="12">
        <SectionCard title="ERP 对接" data-test="settings-erp">
          <template #extra>
            <el-tag v-if="erp" size="small" :type="erpForm.exchangeType === 'API' ? 'success' : 'info'" effect="light">
              {{ erpForm.exchangeType === 'API' ? '接口直连' : '文件级交换（降级）' }}
            </el-tag>
          </template>
          <EmptyState v-if="!erp" title="还没有登记 ERP 系统" hint="在「外部系统与引用位」里登记编码为 ERP 的系统" />
          <el-form v-else label-position="top" @submit.prevent>
            <el-form-item label="交换方式">
              <el-radio-group v-model="erpForm.exchangeType">
                <el-radio-button value="FILE">文件级交换</el-radio-button>
                <el-radio-button value="API">接口直连</el-radio-button>
              </el-radio-group>
            </el-form-item>
            <el-form-item v-if="erpForm.exchangeType === 'API'" label="ERP 接口地址" required>
              <el-input v-model="erpForm.baseUrl" placeholder="如 https://erp.example.com/api（ERP 测试环境地址）" />
            </el-form-item>
            <el-form-item v-else label="交换目录">
              <el-input v-model="erpForm.exchangeDir" placeholder="留空 = 服务器默认目录 exchange/ERP（绝对路径）" />
            </el-form-item>
            <template v-if="erpForm.exchangeType === 'API'">
              <el-form-item label="认证方式">
                <el-select v-model="erpForm.authType" style="width: 100%">
                  <el-option v-for="a in AUTH_TYPES" :key="a.value" :label="a.label" :value="a.value" />
                </el-select>
              </el-form-item>
              <el-form-item v-if="erpForm.authType === 'BASIC'" label="账号">
                <el-input v-model="erpForm.authUsername" autocomplete="off" />
              </el-form-item>
              <el-form-item v-if="erpForm.authType !== 'NONE'" label="密码 / Token">
                <el-input v-model="erpForm.authSecret" type="password" show-password autocomplete="new-password"
                          :placeholder="erp.secretConfigured ? `已配置 ${erp.secretHint}，留空 = 不修改` : '尚未配置'" />
              </el-form-item>
            </template>
            <el-button type="primary" :loading="saving === 'ERP'" @click="saveErp">保存 ERP 参数</el-button>
          </el-form>
        </SectionCard>
      </el-col>

      <el-col :xs="24" :lg="12" class="plm-settings-side">
        <SectionCard v-for="p in plugins" :key="p.pluginCode" :title="p.name" :data-test="'settings-' + p.pluginCode">
          <template #extra>
            <el-tag size="small" :type="p.configured ? 'success' : 'info'" effect="light">
              {{ p.configured ? '已配置' : '未配置' }}
            </el-tag>
            <el-tag size="small" :type="p.enabled ? 'success' : 'info'" effect="plain">
              {{ p.enabled ? '已启用' : '未启用' }}
            </el-tag>
          </template>
          <el-form label-position="top" @submit.prevent>
            <el-form-item v-for="f in p.fields" :key="f.key" :label="f.label">
              <el-input v-model="pluginForms[p.pluginCode][f.key]" :placeholder="f.hint" />
            </el-form-item>
            <el-button type="primary" :loading="saving === p.pluginCode" @click="savePlugin(p)">保存</el-button>
            <span class="plm-dim" style="margin-left: 8px">启用 / 停用在「插件管理」里切换</span>
          </el-form>
        </SectionCard>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.plm-dim {
  color: var(--plm-text-3);
  font-size: var(--plm-fs-aux);
}
@media (max-width: 1199px) {
  .plm-settings-side {
    margin-top: var(--plm-space-4);
  }
}
</style>
