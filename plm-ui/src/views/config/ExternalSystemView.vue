<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { externalSystemApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * 外部系统注册（ERP / APS / MES / CAD）。
 *
 * ★★ 这个页面有一条不可让步的规矩：**密钥只进不出**。
 *   接口读出来的只有 secretConfigured（配没配）和 secretHint（末 4 位），
 *   根本没有密钥本体。所以：
 *     · 编辑时密钥输入框**永远是空的**，不要回填（包括不要回填 secretHint）
 *     · 留空提交 = 不改；输入新值 = 换密钥
 *   如果界面把 `****3f7a` 回填进去再原样提交，等于把提示串当成新密钥写进库，
 *   而症状是"集成突然开始 401"，且没人会把这跟"我刚才只是改了个名称"联系起来。
 *
 *   为什么连脱敏后的主体都不能给：一旦回给浏览器，它就出现在前端状态、
 *   抓包记录、用户截屏、浏览器开发者工具里 ——
 *   这些地方的泄露**没有任何一条能靠改数据库收回**，而库里的密钥至少还能换。
 */
const systems = ref([])
const loading = ref(false)

const dialog = ref(false)
const saving = ref(false)
const editingId = ref(null)
const form = ref(emptyForm())

const AUTH_TYPES = [
  { value: 'NONE', label: '无需认证' },
  { value: 'BASIC', label: 'Basic' },
  { value: 'TOKEN', label: 'Token' },
  { value: 'OAUTH2', label: 'OAuth2' }
]

function emptyForm() {
  return {
    sysCode: '', name: '', baseUrl: '', authType: 'NONE',
    authUsername: '', authSecret: '', description: '',
    secretConfigured: false, secretHint: null,
    exchangeType: 'API', exchangeDir: '', outbound: [], inboundEnabled: false
  }
}

async function load() {
  loading.value = true
  try {
    systems.value = (await externalSystemApi.list()) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function openAdd() {
  editingId.value = null
  form.value = emptyForm()
  dialog.value = true
}

function openEdit(row) {
  editingId.value = row.id
  form.value = {
    sysCode: row.sysCode, name: row.name || '', baseUrl: row.baseUrl || '',
    authType: row.authType || 'NONE', authUsername: row.authUsername || '',
    // ★ 密钥**不回填**：接口没给本体，这里若是把 secretHint 塞进去，
    //   用户一点保存就会把 "****3f7a" 当成新密钥写进库
    authSecret: '',
    description: row.description || '',
    secretConfigured: !!row.secretConfigured, secretHint: row.secretHint,
    exchangeType: row.exchangeType || 'API', exchangeDir: row.exchangeDir || '',
    outbound: row.outboundBizTypes ? row.outboundBizTypes.split(',') : [],
    inboundEnabled: !!row.inboundEnabled
  }
  dialog.value = true
}

async function submit() {
  const f = form.value
  if (!f.sysCode) return ElMessage.warning('系统编码必填')
  // 文件级交换没有服务地址（它的"地址"是交换目录）
  if (f.exchangeType === 'API' && !f.baseUrl) return ElMessage.warning('接口直连模式下服务地址必填')
  if (f.authType !== 'NONE' && !editingId.value && !f.authSecret) {
    return ElMessage.warning('认证方式为 ' + f.authType + ' 时必须给出凭证')
  }
  saving.value = true
  try {
    const payload = {
      sysCode: f.sysCode, name: f.name, baseUrl: f.baseUrl,
      authType: f.authType, authUsername: f.authUsername || null,
      description: f.description,
      exchangeType: f.exchangeType, exchangeDir: f.exchangeDir || '',
      // 空串 = 不再接收下发（后端按"显式清空"处理）
      outboundBizTypes: f.outbound.join(','), inboundEnabled: f.inboundEnabled
    }
    // ★ 只有真的填了才带 authSecret：不填 = 报文里不出这个字段 = 后端判定"不改"
    if (f.authSecret) {
      payload.authSecret = f.authSecret
    }
    if (editingId.value) {
      await externalSystemApi.update(editingId.value, payload)
      ElMessage.success('已更新')
    } else {
      await externalSystemApi.create({ ...payload, authSecret: f.authSecret })
      ElMessage.success('已创建')
    }
    dialog.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

async function toggle(row, value) {
  try {
    await externalSystemApi.setEnabled(row.id, value)
    ElMessage.success(value ? '已启用' : '已停用')
    await load()
  } catch (e) { toastError(e) }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      `删除外部系统「${row.name}」。删除会连库里的凭证一起抹掉 —— 留着一台"已删除系统"的密钥在库里没有任何用途，而它仍是一次拖库就能拿到的东西。`,
      '删除外部系统', { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { return }
  try {
    await externalSystemApi.remove(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) { toastError(e) }
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">外部系统</h2>
        <PlmPageDesc>
          ERP / APS / MES / CAD 的接入登记。
          <b>密钥只进不出</b> —— 接口从不下发密钥本体，只回"配没配"和末 4 位。
          编辑时密钥框留空即表示"不修改"。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="openAdd">
        <el-icon style="margin-right: 4px"><Plus /></el-icon>注册系统
      </el-button>
    </div>

    <div class="plm-card">
      <div class="plm-card-head">
        <h3 class="plm-card-title">已登记</h3>
        <span class="plm-field-tag">{{ systems.length }} 台</span>
      </div>
      <div class="plm-card-body plm-card-body--flush">
        <el-table :data="systems" v-loading="loading" size="small" style="width: 100%">
          <el-table-column label="编码" width="150">
            <template #default="{ row }"><span class="plm-mono">{{ row.sysCode }}</span></template>
          </el-table-column>
          <el-table-column label="名称" min-width="150">
            <template #default="{ row }">{{ row.name }}</template>
          </el-table-column>
          <el-table-column label="服务地址" min-width="220">
            <template #default="{ row }"><span class="plm-mono plm-dim">{{ row.baseUrl }}</span></template>
          </el-table-column>
          <el-table-column label="交换" width="150">
            <template #default="{ row }">
              <el-tag size="small" :type="row.exchangeType === 'FILE' ? 'warning' : 'info'" effect="light">
                {{ row.exchangeType === 'FILE' ? '文件级交换' : '接口直连' }}
              </el-tag>
              <div class="plm-dim" style="font-size: 12px">
                {{ row.outboundBizTypes ? '下发 ' + row.outboundBizTypes : '不收下发' }}{{ row.inboundEnabled ? ' · 回读' : '' }}
              </div>
            </template>
          </el-table-column>
          <el-table-column label="认证" width="90">
            <template #default="{ row }"><span class="plm-dim">{{ row.authType }}</span></template>
          </el-table-column>
          <el-table-column label="凭证" width="150">
            <template #default="{ row }">
              <el-tag v-if="row.secretConfigured" size="small" type="success" effect="light">
                已配置 {{ row.secretHint }}
              </el-tag>
              <el-tag v-else-if="row.authType !== 'NONE'" size="small" type="danger" effect="light">
                ★ 未配置
              </el-tag>
              <span v-else class="plm-dim">—</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-switch v-model="row.enabled" @change="(v) => toggle(row, v)" />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="120" fixed="right">
            <template #default="{ row }">
              <el-button link size="small" @click="openEdit(row)">编辑</el-button>
              <el-button link size="small" type="danger" @click="remove(row)">删除</el-button>
            </template>
          </el-table-column>
          <template #empty><div class="plm-empty">还没有登记任何外部系统</div></template>
        </el-table>
      </div>
    </div>

    <el-dialog v-model="dialog" :title="editingId ? '编辑外部系统' : '注册外部系统'" width="520px" append-to-body>
      <el-form label-width="100px" @submit.prevent>
        <el-form-item label="系统编码" required>
          <el-input v-model="form.sysCode" :disabled="!!editingId" placeholder="如 ERP" maxlength="64" />
          <div v-if="editingId" class="plm-dim" style="font-size: 11.5px; margin-top: 4px">
            编码创建后不可改 —— 集成日志记着它，改名等于让历史日志指向一个不存在的编码
          </div>
        </el-form-item>
        <el-form-item label="名称"><el-input v-model="form.name" maxlength="128" /></el-form-item>
        <el-form-item label="交换方式">
          <el-radio-group v-model="form.exchangeType">
            <el-radio-button value="API">接口直连</el-radio-button>
            <el-radio-button value="FILE">文件级交换</el-radio-button>
          </el-radio-group>
          <div class="plm-dim" style="font-size: 12px; line-height: 1.5">
            对方接口未开放时选文件级交换：下发写到交换目录 out/，回读从 in/ 取，功能不变（UC-INT-01 AC-5）。
          </div>
        </el-form-item>
        <el-form-item v-if="form.exchangeType === 'FILE'" label="交换目录">
          <el-input v-model="form.exchangeDir" placeholder="留空 = 服务器默认 exchange/<系统编码>（绝对路径）" />
        </el-form-item>
        <el-form-item label="接收下发">
          <el-checkbox-group v-model="form.outbound">
            <el-checkbox value="PART_MASTER">物料主数据</el-checkbox>
            <el-checkbox value="BOM">BOM</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <el-form-item label="回读成本库存">
          <el-switch v-model="form.inboundEnabled" />
        </el-form-item>
        <el-form-item label="服务地址" :required="form.exchangeType === 'API'">
          <el-input v-model="form.baseUrl" placeholder="https://erp.example.com/api" maxlength="512" />
        </el-form-item>
        <el-form-item label="认证方式">
          <el-select v-model="form.authType" style="width: 100%">
            <el-option v-for="a in AUTH_TYPES" :key="a.value" :label="a.label" :value="a.value" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="form.authType !== 'NONE'" label="账号">
          <el-input v-model="form.authUsername" maxlength="128" />
        </el-form-item>
        <el-form-item v-if="form.authType !== 'NONE'" label="密钥">
          <el-input v-model="form.authSecret" type="password" show-password autocomplete="new-password" />
          <div class="plm-dim" style="font-size: 11.5px; margin-top: 4px">
            <template v-if="editingId">
              留空 = <b>不修改</b>；输入新值 = 换密钥。
              <span v-if="form.secretConfigured">当前已配置（{{ form.secretHint }}）</span>
              <span v-else>当前<b>未配置</b></span>
            </template>
            <template v-else>必填 —— 没有凭证的注册只会让"为什么连不上"更晚被发现</template>
          </div>
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="2" maxlength="512" />
        </el-form-item>
      </el-form>
      <el-alert
        type="info" :closable="false" show-icon
        title="密钥不会被任何接口读出来（页面上也因此永远是空的）。这是刻意的：密钥一旦回到浏览器，就出现在前端状态、抓包记录、用户截屏和开发者工具里 —— 这些地方的泄露没有任何一条能靠改数据库收回，而库里的密钥至少还能换。"
      />
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.plm-dim { color: var(--plm-text-3); }
</style>
