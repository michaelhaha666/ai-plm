<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtTime } from '@/utils/labels'

/**
 * API 密钥（PLM-MCP 的接入凭证；docs/03 §3.4、docs/21 §3.5）。
 *
 * <p>三条要让管理员一眼看懂的规矩：
 * <ol>
 *   <li><b>Key 不是身份，是"以谁的身份运行"</b>：外部 AI 拿这把 Key 能做的，永远不超过绑定用户本人；</li>
 *   <li><b>明文只出现一次</b>：签发后弹窗里给一次，关掉就再也看不到（库里只有摘要）；</li>
 *   <li>吊销立即生效；绑定用户被停用，Key 也立即失效。</li>
 * </ol>
 */
const loading = ref(false)
const rows = ref([])
const users = ref([])

const issueVisible = ref(false)
const form = ref({ keyName: '', userId: '', expiresInDays: 90, scopes: '' })
const issuing = ref(false)
/** Limits being edited; an empty value means no limit. */
const limits = ref(null)
/** 刚签发出来的明文，只在这个弹窗里显示一次 */
const issued = ref(null)

async function load() {
  loading.value = true
  try {
    rows.value = (await aiApi.keys()) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function openIssue() {
  form.value = { keyName: '', userId: '', expiresInDays: 90, scopes: '' }
  issueVisible.value = true
  if (!users.value.length) {
    try {
      users.value = (await aiApi.keyUserOptions()) || []
    } catch (e) {
      toastError(e)
    }
  }
}

/** Issues a key. The response is the only time the plain key is available. */
async function submitIssue() {
  if (!form.value.keyName.trim() || !form.value.userId) {
    ElMessage.warning('名称与"以谁的身份运行"都必填')
    return
  }
  issuing.value = true
  try {
    issued.value = await aiApi.issueKey({
      keyName: form.value.keyName.trim(),
      userId: form.value.userId, // 字符串原样传，不 Number()（docs/20 坑 11）
      expiresInDays: form.value.expiresInDays || null,
      scopes: form.value.scopes.trim() || null,
      ratePerMinute: form.value.ratePerMinute || null,
      dailyQuota: form.value.dailyQuota || null,
      purpose: 'MCP_AGENT'
    })
    issueVisible.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    issuing.value = false
  }
}

async function saveLimits() {
  issuing.value = true
  try {
    await aiApi.keyLimits(limits.value.id, { ratePerMinute: limits.value.ratePerMinute || null, dailyQuota: limits.value.dailyQuota || null })
    limits.value = null
    ElMessage.success('已保存，立即生效')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    issuing.value = false
  }
}

async function copyToken() {
  try {
    await navigator.clipboard.writeText(issued.value.token)
    ElMessage.success('已复制')
  } catch {
    ElMessage.warning('浏览器不允许自动复制，请手动选中复制')
  }
}

async function revoke(row) {
  try {
    const r = await ElMessageBox.prompt(`吊销「${row.keyName}」后立即失效，不可恢复。理由：`, '吊销 API Key', {
      inputPattern: /\S/,
      inputErrorMessage: '请填写理由',
      type: 'warning'
    })
    await aiApi.revokeKey(row.id, r.value)
    ElMessage.success('已吊销')
    await load()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') toastError(e)
  }
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">API 密钥</h2>
        <PlmPageDesc>
          外部 AI（PLM-MCP，端点 <span class="plm-mono">POST /mcp</span>）的接入凭证。Key 以绑定用户的身份运行，
          能看到 / 能调用的工具与该用户本人完全一致；明文只在签发时显示一次。
        </PlmPageDesc>
      </div>
    </div>

    <div class="plm-toolbar">
      <el-button type="primary" @click="openIssue">签发新 Key</el-button>
      <div style="flex: 1"></div>
      <el-button @click="load">刷新</el-button>
    </div>

    <el-table :data="rows" v-loading="loading" size="small" border stripe>
      <el-table-column label="名称" min-width="180" prop="keyName" />
      <el-table-column label="以谁的身份运行" width="140">
        <template #default="{ row }">{{ row.username || row.userId }}</template>
      </el-table-column>
      <el-table-column label="前缀" width="150">
        <template #default="{ row }"><span class="plm-mono">{{ row.tokenPrefix }}…</span></template>
      </el-table-column>
      <el-table-column label="工具白名单" min-width="160">
        <template #default="{ row }"><span class="plm-mono plm-dim">{{ row.scopes || '（按用户权限，不额外限制）' }}</span></template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag v-if="row.active" type="success" size="small">有效</el-tag>
          <el-tag v-else-if="row.revokedAt" type="info" size="small">已吊销</el-tag>
          <el-tag v-else type="warning" size="small">已过期</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="调用次数" width="90" prop="callCount" />
      <el-table-column label="今日用量 / 每日额度" width="150">
        <template #default="{ row }">{{ row.usedToday }} / {{ row.dailyQuota || '不限' }}<div v-if="Number(row.rejectedToday)" class="plm-danger-text">超限被拒 {{ row.rejectedToday }}</div></template>
      </el-table-column>
      <el-table-column label="每分钟上限" width="100">
        <template #default="{ row }">{{ row.ratePerMinute || '不限' }}</template>
      </el-table-column>
      <el-table-column label="最近使用" width="170">
        <template #default="{ row }">{{ row.lastUsedAt ? fmtTime(row.lastUsedAt) : '—' }}</template>
      </el-table-column>
      <el-table-column label="过期" width="170">
        <template #default="{ row }">{{ row.expiresAt ? fmtTime(row.expiresAt) : '长期' }}</template>
      </el-table-column>
      <el-table-column label="" width="110">
        <template #default="{ row }">
          <el-button v-if="row.active" link size="small" data-test="key-limits" @click="limits = { id: row.id, keyName: row.keyName, ratePerMinute: row.ratePerMinute, dailyQuota: row.dailyQuota }">限额</el-button>
          <el-button v-if="!row.revokedAt" link type="danger" size="small" @click="revoke(row)">吊销</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="issueVisible" title="签发 API Key" width="520px">
      <el-form label-width="120px">
        <el-form-item label="名称" required>
          <el-input v-model="form.keyName" placeholder="写清用途与使用人，如「张三-只读检索」" />
        </el-form-item>
        <el-form-item label="以谁的身份运行" required>
          <el-select v-model="form.userId" filterable placeholder="选择用户" style="width: 100%">
            <el-option v-for="u in users" :key="u.id" :value="u.id" :label="`${u.displayName || u.username}（${u.username}）`" />
          </el-select>
        </el-form-item>
        <el-form-item label="有效期（天）">
          <el-input-number v-model="form.expiresInDays" :min="1" :max="366" />
        </el-form-item>
        <el-form-item label="每分钟上限"><el-input-number v-model="form.ratePerMinute" :min="1" :precision="0" placeholder="不限" /></el-form-item>
        <el-form-item label="每日额度"><el-input-number v-model="form.dailyQuota" :min="1" :precision="0" placeholder="不限" /></el-form-item>
        <el-form-item label="工具白名单">
          <el-input v-model="form.scopes" placeholder="可选，逗号分隔，如 search_parts,get_part；留空 = 按用户权限" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="issueVisible = false">取消</el-button>
        <el-button type="primary" :loading="issuing" @click="submitIssue">签发</el-button>
      </template>
    </el-dialog>

    <el-dialog :model-value="!!limits" :title="`调用限额：${limits?.keyName}`" width="440px" @close="limits = null">
      <el-form v-if="limits" label-width="110px">
        <el-form-item label="每分钟上限"><el-input-number v-model="limits.ratePerMinute" :min="1" :precision="0" placeholder="不限" /></el-form-item>
        <el-form-item label="每日额度"><el-input-number v-model="limits.dailyQuota" :min="1" :precision="0" placeholder="不限" /></el-form-item>
        <p class="plm-dim">留空表示不限。超过后调用会被拒绝，并告诉对方多久后再试。</p>
      </el-form>
      <template #footer><el-button @click="limits = null">取消</el-button><el-button type="primary" :loading="issuing" @click="saveLimits">保存</el-button></template>
    </el-dialog>

    <el-dialog :model-value="!!issued" title="Key 已签发" width="560px" :close-on-click-modal="false"
               @close="issued = null">
      <el-alert type="warning" :closable="false" show-icon
                title="明文只显示这一次" description="关闭后无法再查看（系统只保存摘要）。请现在复制并交给使用方妥善保管。" />
      <div class="plm-mono" style="margin: 16px 0; padding: 10px; background: var(--plm-bg-2, var(--plm-bg-subtle)); word-break: break-all"
           data-test="issued-token">{{ issued?.token }}</div>
      <template #footer>
        <el-button @click="copyToken">复制</el-button>
        <el-button type="primary" @click="issued = null">我已保存，关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>
