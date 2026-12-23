<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { policyApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * 访问策略（密级 / 发放 / 打印 / 水印 / 下载，五类共用一张表）。
 *
 * ★★ 这个页面唯一真正重要的是 **「命中测试」面板**。
 *   策略一旦配了多条，"哪条生效"就成了猜谜：优先级小的先、命中即停，
 *   运维改了一条却看不到生效，因为被另一条更高优先级的盖住了。
 *   —— 本轮实测就是这样：新策略 priority=100 时被种子里的无条件兜底策略
 *   **完全盖住**（一条都轮不到），改成 priority=1 才生效。
 *   而那种故障的表现是"我明明配了水印，怎么没打"，排查会一路指向水印插件，
 *   而不是指向"另一条策略把它盖了"。
 *
 *   所以这个面板不是调试功能，是**排障手段**，必须做成常态可见的。
 *
 * ★ 页面刻意不把 condition / action 做成表单控件。
 *   这两块的内容由实现自解释，做成固定控件等于把策略的语义写死在界面上 ——
 *   客户要加一种条件就得等发版，正好违背"策略是数据"。
 */
const policies = ref([])
const loading = ref(false)
const filterType = ref('')

const TYPES = [
  { value: 'SECURITY', label: '密级' },
  { value: 'DISTRIBUTION', label: '受控发放' },
  { value: 'PRINT', label: '打印管控' },
  { value: 'WATERMARK', label: '水印' },
  { value: 'DOWNLOAD', label: '下载管控' }
]
const typeLabel = (t) => TYPES.find((x) => x.value === t)?.label || t

const rows = computed(() =>
  filterType.value ? policies.value.filter((p) => p.policyType === filterType.value) : policies.value)

// --- 命中测试 -----------------------------------------------------------
const evalType = ref('WATERMARK')
const evalCtx = ref('{\n  "docCategory": "DRAWING",\n  "securityLevel": "SECRET"\n}')
const evalResult = ref(null)
const evalLoading = ref(false)

/** Evaluates the policies for a sample context without side effects. */
async function runEval() {
  let ctx
  try {
    ctx = JSON.parse(evalCtx.value || '{}')
  } catch (e) {
    return ElMessage.warning('上下文不是合法 JSON：' + e.message)
  }
  evalLoading.value = true
  evalResult.value = null
  try {
    evalResult.value = await policyApi.evaluate({
      policyType: evalType.value, targetScope: 'DOCUMENT', context: ctx
    })
  } catch (e) {
    toastError(e)
  } finally {
    evalLoading.value = false
  }
}

// --- 增删改 -------------------------------------------------------------
const dialog = ref(false)
const saving = ref(false)
const editingId = ref(null)
const form = ref(emptyForm())

function emptyForm() {
  return {
    policyCode: '', name: '', policyType: 'WATERMARK', targetScope: 'DOCUMENT',
    conditionJson: '{}', actionJson: '{}', priority: 100,
    requireApproval: false, stopOnHit: true, enabled: true, description: ''
  }
}

async function load() {
  loading.value = true
  try {
    policies.value = (await policyApi.list()) || []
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
    policyCode: row.policyCode, name: row.name || '', policyType: row.policyType,
    targetScope: row.targetScope || 'DOCUMENT',
    conditionJson: row.conditionJson || '{}', actionJson: row.actionJson || '{}',
    priority: row.priority ?? 100,
    requireApproval: !!row.requireApproval, stopOnHit: row.stopOnHit !== false,
    enabled: row.enabled !== false, description: row.description || ''
  }
  dialog.value = true
}

async function submit() {
  const f = form.value
  if (!f.policyCode || !f.name) return ElMessage.warning('策略编码与名称必填')
  saving.value = true
  try {
    const payload = { ...f }
    if (editingId.value) {
      await policyApi.update(editingId.value, payload)
      ElMessage.success('已更新 —— 记得用命中测试确认它真的生效')
    } else {
      await policyApi.create(payload)
      ElMessage.success('已创建 —— 记得用命中测试确认它真的生效')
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
    await policyApi.setEnabled(row.id, value)
    ElMessage.success(value ? '已启用' : '已停用（配置还在，只是这会儿不生效）')
    await load()
  } catch (e) { toastError(e) }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`删除策略「${row.name}」。`, '删除策略',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' })
  } catch { return }
  try {
    await policyApi.remove(row.id)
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
        <h2 class="plm-page-title">访问策略</h2>
        <PlmPageDesc>
          密级 / 发放 / 打印 / 水印 / 下载五类共用一张表、一个形状：「在什么条件下，做什么动作」。
          条件与动作都是 JSON —— 加一种策略类型不用改表、不用改接口。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="openAdd">
        <el-icon style="margin-right: 4px"><Plus /></el-icon>新建策略
      </el-button>
    </div>

    <!-- ★ 命中测试：放在最上面，它是这个页面存在的理由 -->
    <div class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-head">
        <h3 class="plm-card-title">命中测试</h3>
        <el-button size="small" type="primary" :loading="evalLoading" @click="runEval">求值</el-button>
      </div>
      <div class="plm-card-body">
        <el-row :gutter="12">
          <el-col :span="6">
            <el-select v-model="evalType" style="width: 100%">
              <el-option v-for="t in TYPES" :key="t.value" :label="t.label" :value="t.value" />
            </el-select>
          </el-col>
          <el-col :span="18">
            <el-input v-model="evalCtx" type="textarea" :rows="3" />
          </el-col>
        </el-row>

        <div v-if="evalResult" style="margin-top: 12px">
          <el-descriptions :column="3" size="small" border>
            <el-descriptions-item label="该类型启用策略数">
              {{ evalResult.enabledPolicyCount }}
              <span class="plm-dim">（配置还在几条）</span>
            </el-descriptions-item>
            <el-descriptions-item label="本次命中">
              {{ (evalResult.hits || []).length }}
              <span class="plm-dim">（这次真用上几条）</span>
            </el-descriptions-item>
            <el-descriptions-item label="因能力关闭暂停">
              {{ evalResult.pausedPolicyCount }}
            </el-descriptions-item>
          </el-descriptions>

          <el-table :data="evalResult.hits || []" size="small" style="width: 100%; margin-top: 10px">
            <el-table-column label="优先级" width="80">
              <template #default="{ row }"><span class="plm-mono">{{ row.priority }}</span></template>
            </el-table-column>
            <el-table-column label="策略" min-width="200">
              <template #default="{ row }">
                {{ row.name }}
                <span class="plm-mono plm-dim">{{ row.policyCode }}</span>
              </template>
            </el-table-column>
            <el-table-column label="命中即停" width="90">
              <template #default="{ row }">
                <el-tag v-if="row.stopOnHit" size="small" effect="plain">是</el-tag>
                <span v-else class="plm-dim">叠加</span>
              </template>
            </el-table-column>
            <el-table-column label="该条给的动作" min-width="220">
              <template #default="{ row }"><span class="plm-mono plm-dim">{{ JSON.stringify(row.action) }}</span></template>
            </el-table-column>
            <template #empty>
              <div class="plm-empty">
                一条都没命中。<b>这不是"没配"</b> —— 上面"启用策略数"若大于 0，
                说明配置还在，只是这次的上下文没对上，或被更高优先级的策略盖住了。
              </div>
            </template>
          </el-table>

          <el-alert
            v-if="evalResult.notes && evalResult.notes.length" type="info" :closable="false"
            style="margin-top: 10px" :title="evalResult.notes.join('；')"
          />
        </div>
        <div v-else class="plm-dim" style="font-size: 12px; margin-top: 10px">
          求值<b>不产生副作用</b>（不会真去打水印），只回答"会做什么"。
        </div>
      </div>
    </div>

    <!-- 清单 -->
    <div class="plm-card">
      <div class="plm-card-head">
        <h3 class="plm-card-title">策略</h3>
        <el-select v-model="filterType" clearable placeholder="全部类型" size="small" style="width: 150px">
          <el-option v-for="t in TYPES" :key="t.value" :label="t.label" :value="t.value" />
        </el-select>
      </div>
      <div class="plm-card-body plm-card-body--flush">
        <el-table :data="rows" v-loading="loading" size="small" style="width: 100%">
          <el-table-column label="优先级" width="80">
            <template #default="{ row }"><span class="plm-mono">{{ row.priority }}</span></template>
          </el-table-column>
          <el-table-column label="编码" width="170">
            <template #default="{ row }"><span class="plm-mono">{{ row.policyCode }}</span></template>
          </el-table-column>
          <el-table-column label="名称" min-width="160">
            <template #default="{ row }">{{ row.name }}</template>
          </el-table-column>
          <el-table-column label="类型" width="100">
            <template #default="{ row }">
              <el-tag size="small" effect="plain">{{ typeLabel(row.policyType) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="条件" min-width="200">
            <template #default="{ row }"><span class="plm-mono plm-dim">{{ row.conditionJson }}</span></template>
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
          <template #empty><div class="plm-empty">这一类还没有策略</div></template>
        </el-table>
      </div>
    </div>

    <el-dialog v-model="dialog" :title="editingId ? '编辑策略' : '新建策略'" width="560px" append-to-body>
      <el-form label-width="110px" @submit.prevent>
        <el-form-item label="策略编码" required>
          <el-input v-model="form.policyCode" :disabled="!!editingId" placeholder="如 DOC_WM_SECRET" maxlength="64" />
        </el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model="form.name" maxlength="100" />
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="类型" required>
              <el-select v-model="form.policyType" style="width: 100%">
                <el-option v-for="t in TYPES" :key="t.value" :label="t.label" :value="t.value" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="优先级">
              <el-input-number v-model="form.priority" :min="0" :max="9999" controls-position="right" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="条件 JSON">
          <el-input v-model="form.conditionJson" type="textarea" :rows="3" />
          <div class="plm-dim" style="font-size: 11.5px; margin-top: 4px">
            留空对象 <span class="plm-mono">{}</span> = <b>无条件命中</b>（兜底策略）
          </div>
        </el-form-item>
        <el-form-item label="动作 JSON" required>
          <el-input v-model="form.actionJson" type="textarea" :rows="3" />
        </el-form-item>
        <el-form-item label="行为">
          <el-checkbox v-model="form.stopOnHit">命中即停（不继续匹配更低优先级的策略）</el-checkbox>
          <el-checkbox v-model="form.requireApproval">需要审批</el-checkbox>
        </el-form-item>
      </el-form>
      <el-alert
        type="warning" :closable="false" show-icon
        title="优先级小者先、命中即停。新配的策略如果被一条更低优先级数值（更靠前）的兜底策略盖住，它一条都轮不到 —— 配完务必用上面的「命中测试」确认一次。那种故障的表现是「我明明配了却没生效」，排查方向通常错到插件上去。"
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
