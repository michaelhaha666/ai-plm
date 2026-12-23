<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { llmSettingsApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'

/**
 * 模型配置（地址 / 名称 / 密钥 / 单价 + 用量与预算）。
 *
 * ★★ **密钥只进不出**：输入框永远是空的，填了才改。读回来的只有"已设置 + 末四位"。
 *   页面能写密钥已经够了 —— 一旦接口能把密钥原样回给前端，它就会出现在 DOM、
 *   浏览器内存、抓包和截图里，而"能改"从来不需要"能看"。
 *
 * ★★ **两种来源对应两种真实的合规要求**，不是技术偏好：
 *   · 环境变量：密钥完全不落库，但改了要重启；合规要求"密钥绝不进数据库"的客户用它。
 *   · 加密存库：主密钥在环境变量 PLM_SECRET_KEY 里、库里只有密文，
 *     改完即时生效；代价是数据库备份里存在（解不开的）密文。
 *
 * ★ **保存不等于生效**：保存只改登记行。真正生效要满足三件事 ——
 *   插件已启用、实现可解析、密钥能取到。所以每条都直接显示"就绪 / 不就绪 + 原因"，
 *   而不是让人猜。
 */
const settings = ref(null)
const usage = ref(null)
const loading = ref(false)
const saving = ref('')
const testing = ref('')
const savingBudget = ref(false)
const budgetLimit = ref(null)
/** pluginCode → { baseUrl, model, maxTokens, priceInput, priceOutput, secretMode, envVar, secretValue } */
const forms = reactive({})
/** pluginCode → 最近一次连通性自检结果 */
const probes = reactive({})

const SOURCES = [
  { value: 'ENV', label: '环境变量（不落库）' },
  { value: 'DB', label: '加密存库（改完即生效）' }
]

/** Converts a model to form values. The secret is never sent to the browser, so its field starts empty. */
function toForm(m) {
  return {
    baseUrl: m.baseUrl || '',
    model: m.model || '',
    maxTokens: m.maxTokens ?? 4096,
    priceInput: m.priceInputPerMTokCny ?? null,
    priceOutput: m.priceOutputPerMTokCny ?? null,
    secretMode: m.secretSource === 'DB' ? 'DB' : 'ENV',
    envVar: m.envVar || '',
    secretValue: ''
  }
}

async function load() {
  loading.value = true
  try {
    settings.value = await llmSettingsApi.settings()
    for (const m of settings.value?.models || []) {
      forms[m.pluginCode] = toForm(m)
    }
    usage.value = await llmSettingsApi.usage()
    budgetLimit.value = usage.value?.limitCny ?? null
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

/** Saves one model. An empty secret field keeps the stored secret. */
async function save(m) {
  const f = forms[m.pluginCode]
  saving.value = m.pluginCode
  try {
    const secretMode = f.secretMode === 'DB' && !settings.value.cipherAvailable ? 'KEEP' : f.secretMode
    const payload = {
      baseUrl: f.baseUrl.trim(),
      model: f.model.trim(),
      maxTokens: f.maxTokens,
      priceInputPerMTokCny: f.priceInput,
      priceOutputPerMTokCny: f.priceOutput,
      secretMode,
      envVar: secretMode === 'ENV' ? f.envVar.trim() : null,
      secretValue: secretMode === 'DB' && f.secretValue ? f.secretValue.trim() : null
    }
    await llmSettingsApi.save(m.pluginCode, payload)
    ElMessage.success(`${m.name} 已保存（立即生效，不用重启）`)
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = ''
  }
}

/**
 * 连通性自检。
 *
 * ★ 结果是"这一条"的，不是"当前在用的那一条"的 —— 后端按登记编码精确取实现，
 *   不走路由（走路由会挑优先级最高的那条，测了别人还全绿，比测不通更危险）。
 */
async function test(m) {
  testing.value = m.pluginCode
  try {
    const r = await llmSettingsApi.test(m.pluginCode)
    probes[m.pluginCode] = r
    if (r?.ok) {
      ElMessage.success(`连通：${r.model || m.model} · ${r.durationMs}ms`)
    } else {
      ElMessage.warning(`不通：${r?.problem || '未知原因'}`)
    }
  } catch (e) {
    toastError(e)
  } finally {
    testing.value = ''
  }
}

async function clearSecret(m) {
  try {
    await ElMessageBox.confirm(
      `确认删除 ${m.name} 在数据库里存的密钥？删除后模型调用会立刻失败，直到重新录入。`,
      '删除密钥',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await llmSettingsApi.clearSecret(m.pluginCode)
    ElMessage.success('已删除，模型调用将立即失败直到重新录入')
    await load()
  } catch (e) {
    toastError(e)
  }
}

async function saveBudget() {
  savingBudget.value = true
  try {
    await llmSettingsApi.saveBudget(budgetLimit.value === '' ? null : budgetLimit.value)
    ElMessage.success('月度预算已保存')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    savingBudget.value = false
  }
}

function money(v) {
  if (v === null || v === undefined) return '—'
  return Number(v).toFixed(2)
}

onMounted(load)
</script>

<template>
  <div class="plm-page" v-loading="loading">
    <PageHeader title="模型配置" subtitle="模型地址 / 名称 / 密钥 / 单价，以及本月用量与预算。改完立即生效 —— 插件注册表刻意不缓存。">
      <template #help>
        密钥只进不出：这里的密钥框永远是空的，填了才更新，读回来只有末四位。
        两种来源 —— 环境变量（密钥完全不落库，改了要重启）与加密存库
        （库里只存 AES-256-GCM 密文，主密钥在环境变量 PLM_SECRET_KEY 里，改完即时生效）。
        没配单价且设了预算时，系统宁可拒发也不猜花费。
      </template>
    </PageHeader>

    <el-alert v-if="settings && !settings.cipherAvailable" type="warning" :closable="false" show-icon class="mb12"
              title="「加密存库」这一档现在不可用"
              :description="`${settings.cipherProblem}。环境变量方式不受影响；要用加密存库，请在服务端设置 PLM_SECRET_KEY（32 字节随机值）后重启。`" />

    <el-row :gutter="16">
      <el-col :xs="24" :lg="16">
        <EmptyState v-if="!settings?.models?.length" title="还没有登记任何模型"
                    hint="在 sys_plugin 里插入一行 plugin_type=LLM_PROVIDER 即可新增一家模型" />

        <SectionCard v-for="m in settings?.models || []" :key="m.pluginCode" :title="m.name"
                     :data-test="'llm-' + m.pluginCode">
          <template #extra>
            <el-tag size="small" effect="light" :type="m.inUse ? 'success' : 'info'">
              {{ m.inUse ? '当前在用（内部密级）' : '未选中' }}
            </el-tag>
            <el-tag size="small" effect="light" :type="m.enabled ? 'success' : 'info'">
              {{ m.enabled ? '已启用' : '未启用' }}
            </el-tag>
            <el-tag size="small" effect="plain" :type="m.ready ? 'success' : 'danger'">
              {{ m.ready ? '就绪' : '不就绪' }}
            </el-tag>
          </template>

          <el-alert v-if="m.problem" type="warning" :closable="false" show-icon class="mb12"
                    :title="m.problem" />

          <el-form label-position="top" @submit.prevent>
            <el-row :gutter="12">
              <el-col :span="14">
                <el-form-item label="模型地址">
                  <el-input v-model="forms[m.pluginCode].baseUrl" placeholder="https://api.deepseek.com" />
                </el-form-item>
              </el-col>
              <el-col :span="10">
                <el-form-item label="模型名称">
                  <el-input v-model="forms[m.pluginCode].model" placeholder="deepseek-chat" />
                </el-form-item>
              </el-col>
            </el-row>

            <el-row :gutter="12">
              <el-col :span="8">
                <el-form-item label="单次最大 token">
                  <el-input-number v-model="forms[m.pluginCode].maxTokens" :min="64" :max="32768" :step="512"
                                   style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="8">
                <el-form-item label="输入单价（元/百万 token）">
                  <el-input-number v-model="forms[m.pluginCode].priceInput" :min="0" :precision="2" :step="0.5"
                                   style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="8">
                <el-form-item label="输出单价（元/百万 token）">
                  <el-input-number v-model="forms[m.pluginCode].priceOutput" :min="0" :precision="2" :step="0.5"
                                   style="width: 100%" />
                </el-form-item>
              </el-col>
            </el-row>

            <el-form-item v-if="!m.requiresApiKey">
              <span class="plm-dim">这一类模型不需要密钥（本地部署 / 回归用的脚本模型），跳过密钥配置。</span>
            </el-form-item>

            <template v-else>
              <el-form-item label="密钥来源">
                <el-radio-group v-model="forms[m.pluginCode].secretMode">
                  <el-radio-button v-for="s in SOURCES" :key="s.value" :value="s.value"
                                   :disabled="s.value === 'DB' && !settings.cipherAvailable">{{ s.label }}</el-radio-button>
                </el-radio-group>
              </el-form-item>

              <el-form-item v-if="forms[m.pluginCode].secretMode === 'ENV'" label="环境变量名">
                <el-input v-model="forms[m.pluginCode].envVar" placeholder="DEEPSEEK_API_KEY" class="mono" />
                <div class="plm-dim hint">
                  密钥写在进程环境里，改了要重启后端。
                  <template v-if="m.secretConfigured">当前已取到值。</template>
                  <template v-else>当前<b>没取到</b>值 —— 环境变量没设，或者设了但服务没重启。</template>
                </div>
              </el-form-item>

              <el-form-item v-else label="API Key">
                <div class="secret-row">
                  <el-input v-model="forms[m.pluginCode].secretValue" type="password" show-password
                            :disabled="!settings.cipherAvailable"
                            autocomplete="new-password" class="mono"
                            :placeholder="m.secretConfigured ? (m.secretHint || '已设置') + '，留空 = 不修改' : '尚未录入'" />
                  <el-button link type="danger" :disabled="!m.secretConfigured" @click="clearSecret(m)">删除</el-button>
                </div>
                <div class="plm-dim hint">
                  存的是 AES-256-GCM 密文，主密钥在服务端环境变量里 —— 数据库备份带走了也解不开。
                  切换来源时若要改成存库，必须同时填入密钥。
                </div>
              </el-form-item>
            </template>

            <el-form-item v-if="m.dataLevels?.length" label="可接收的数据密级">
              <el-tag v-for="l in m.dataLevels" :key="l" size="small" effect="plain" class="mr6">{{ l }}</el-tag>
            </el-form-item>

            <div class="actions">
              <el-button type="primary" :loading="saving === m.pluginCode" @click="save(m)">保存</el-button>
              <el-button :loading="testing === m.pluginCode" @click="test(m)">测试连通性</el-button>
              <span class="plm-dim">测试使用已保存的配置。启用和停用在「插件管理」中切换。</span>
            </div>

            <el-alert v-if="probes[m.pluginCode]" class="mb12" :closable="false"
                      :type="probes[m.pluginCode].ok ? 'success' : 'error'"
                      :title="probes[m.pluginCode].ok
                        ? `通：${probes[m.pluginCode].model || m.model} · ${probes[m.pluginCode].durationMs}ms`
                        : `不通：${probes[m.pluginCode].problem || '未知原因'}`"
                      :description="probes[m.pluginCode].reply || undefined" />
          </el-form>
        </SectionCard>
      </el-col>

      <el-col :xs="24" :lg="8" class="plm-settings-side">
        <SectionCard title="本月用量与预算" data-test="llm-usage">
          <el-descriptions :column="1" size="small" border>
            <el-descriptions-item label="统计起点">{{ usage?.monthBegin || '—' }}</el-descriptions-item>
            <el-descriptions-item label="调用次数">{{ usage?.calls ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="token 合计">{{ usage?.tokens ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="已花费（元）">{{ money(usage?.spentCny) }}</el-descriptions-item>
            <el-descriptions-item label="月度上限（元）">{{ money(usage?.limitCny) }}</el-descriptions-item>
          </el-descriptions>

          <el-alert v-if="usage && usage.limitCny === null && usage.spentCny" type="info" :closable="false"
                    class="hint-block" title="还没有设月度上限" description="设一个上限后，超了会自动停发 AI 请求。" />

          <el-form label-position="top" class="budget-form" @submit.prevent>
            <el-form-item label="月度预算上限（元）">
              <el-input-number v-model="budgetLimit" :min="0" :precision="2" :step="50" style="width: 100%"
                               placeholder="留空 = 不设上限" />
            </el-form-item>
            <el-button type="primary" :loading="savingBudget" @click="saveBudget">保存预算</el-button>
          </el-form>
        </SectionCard>

        <SectionCard title="按模型分开看" data-test="llm-usage-by-model">
          <el-table :data="usage?.byModel || []" size="small" border>
            <el-table-column prop="pluginCode" label="模型" min-width="120" />
            <el-table-column prop="calls" label="调用" width="72" align="right" />
            <el-table-column label="token" width="96" align="right">
              <template #default="{ row }">{{ (row.promptTokens || 0) + (row.completionTokens || 0) }}</template>
            </el-table-column>
            <el-table-column label="花费" width="90" align="right">
              <template #default="{ row }">{{ money(row.costCny) }}</template>
            </el-table-column>
            <template #empty>
              <EmptyState title="本月还没有调用记录" hint="只记成功的调用 —— 失败的不计费，记进来会让已花费虚高" />
            </template>
          </el-table>
        </SectionCard>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.mb12 { margin-bottom: 12px; }
.hint { font-size: 12px; line-height: 1.6; }
.hint-block { margin: 8px 0; }
.mono { font-family: var(--plm-font-mono, ui-monospace, Consolas, monospace); }
.secret-row { display: flex; align-items: center; gap: 8px; width: 100%; }
.actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.mr6 { margin-right: 6px; }
.budget-form { margin-top: 8px; }
.plm-dim { color: var(--plm-text-3); font-size: var(--plm-fs-aux); }
@media (max-width: 1199px) {
  .plm-settings-side { margin-top: var(--plm-space-4); }
}
</style>
