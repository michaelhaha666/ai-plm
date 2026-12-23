<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { refApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * 引用位与外部状态（P1.5）。
 *
 * ★★ 这一页存在的理由，是让"接一个新外部系统不用改代码"这句话可验证：
 *   工艺路线、项目任务、质量单都**不落业务表的列**，而是
 *     ① 这里登记一个域（sys_ref_domain）
 *     ② 业务对象上挂引用（sys_object_ref）
 *     ③ 外部系统的状态单独存（sys_object_ext_state）
 *   加第二列、第三列的那一刻，表就被撑成一排稀疏列，而每一列都要发一次版。
 *
 * ★★ 两个必须拦住的操作（后端也拦了，这里是把它变成可理解的动作）：
 *   · 域编码重复 → 拒绝。它会被写进每一行的 domain_code，改了就是孤儿值。
 *   · 域下还有引用 → 不许删。删了以后所有引用都指向一个不存在的域，
 *     症状要等到"某张 BOM 显示不出工艺路线"才现，那时已经说不清
 *     是域被删了还是引用本来就坏。
 *
 * ★ 引用类型（refType）来自域自己的 refTypesJson，前端**不给下拉框枚举** ——
 *   固化一份"界面认识的类型"，客户加一种类型那天它就静默地变成错的。
 */
const domains = ref([])
const loading = ref(false)
const dialog = ref(false)
const saving = ref(false)
const editing = ref(null)
const form = ref(emptyForm())
const refs = ref([])
const activeDomain = ref(null)

function emptyForm() {
  return {
    domainCode: '', name: '', integrationMode: 'REFERENCE',
    isLocalAuthority: false, sysCode: '', refTypesJson: '',
    capabilityCode: '', description: ''
  }
}

const MODE = {
  REFERENCE: '仅引用（数据主权在外）',
  MIRROR: '镜像（本库有副本）',
  SYNC: '双向同步'
}

async function load() {
  loading.value = true
  try {
    domains.value = (await refApi.domains()) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function openNew() {
  editing.value = null
  form.value = emptyForm()
  dialog.value = true
}

async function submit() {
  saving.value = true
  try {
    await refApi.saveDomain({ ...form.value })
    ElMessage.success('外部域已登记 —— 现在就可以给任意对象挂这个域的引用')
    dialog.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

async function toggle(d, enabled) {
  try {
    await refApi.setDomainEnabled(d.id, enabled)
    ElMessage.success(`${d.name}：${enabled ? '启用' : '停用'}（历史引用保留，不删数据）`)
    await load()
  } catch (e) {
    toastError(e)
  }
}

async function remove(d) {
  try {
    await ElMessageBox.confirm(`删除域「${d.name}」？域下还有引用时会被拒绝。`, '删除外部域', { type: 'warning' })
  } catch {
    return
  }
  try {
    await refApi.removeDomain(d.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    toastError(e)
  }
}

function stateTag(s) {
  return { ACTIVE: 'success', INACTIVE: 'info', BLOCKED: 'danger', PENDING: 'warning' }[s] || 'info'
}

const hint = computed(() => {
  if (editing.value) return ''
  return '登记后，任意对象（BOM 行 / 物料版本 / 文档版本 / 变更单）都能挂这个域的引用 —— 代码一行不动。'
})

/**
 * 引用巡检（UC-EXT-03 AC-8）：回源查不到的引用置 STALE 并列在这里 —— 失效要看得见，不能静默挂着。
 * 只有登记了"接口直连"源系统的域才能回源；其余域跳过并说明原因。
 */
const staleRefs = ref([])
const inspecting = ref(false)
async function loadStale() {
  try { staleRefs.value = (await refApi.staleRefs()) || [] } catch { staleRefs.value = [] }
}
/** Asks the source systems whether the referenced objects still exist. */
async function inspectNow() {
  inspecting.value = true
  try {
    const rs = (await refApi.inspect()) || []
    const done = rs.filter((r) => r.checked > 0)
    ElMessage.success(done.length
      ? done.map((r) => `${r.domainCode}：查 ${r.checked} / 失效 ${r.stale} / 恢复 ${r.recovered} / 未知 ${r.unknown}`).join('；')
      : '没有可回源的域（需登记接口直连的源系统）')
    await loadStale()
  } catch (e) { toastError(e) } finally { inspecting.value = false }
}

/** 可引用类型：把 JSON 渲染成名称标签（编码放 title），表格里不再直接摊开一长串 JSON */
function refTypeNames(json) {
  try {
    const arr = JSON.parse(json)
    if (Array.isArray(arr)) {
      return arr.map((x) => (typeof x === 'string' ? { code: x, name: x } : { code: x.code, name: x.name || x.code }))
    }
  } catch {
    /* 解析不了就原样显示 */
  }
  return [{ code: json, name: json }]
}

onMounted(() => { load(); loadStale() })
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">引用位与外部状态</h2>
        <PlmPageDesc>
          外部系统的数据<b>不进业务表的列</b>。登记一个域 = 开一类引用位；挂引用、存外部状态都在独立的关联表里。
        </PlmPageDesc>
      </div>
      <div>
        <el-button type="primary" @click="openNew">登记外部域</el-button>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <el-table v-loading="loading" :data="domains" border size="small" row-key="id">
      <el-table-column prop="domainCode" label="域编码" width="150" />
      <el-table-column prop="name" label="名称" min-width="150" />
      <el-table-column label="集成方式" width="200">
        <template #default="{ row }">{{ MODE[row.integrationMode] || row.integrationMode }}</template>
      </el-table-column>
      <el-table-column label="数据主权" width="110" align="center">
        <template #default="{ row }">
          <el-tag :type="row.isLocalAuthority ? 'success' : 'info'" size="small">
            {{ row.isLocalAuthority ? '在 PLM' : '在外部' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="sysCode" label="外部系统" width="130" />
      <el-table-column label="可引用类型" min-width="180">
        <template #default="{ row }">
          <template v-if="row.refTypesJson">
            <el-tag v-for="t in refTypeNames(row.refTypesJson)" :key="t.code" size="small" effect="plain"
                    style="margin: 0 4px 4px 0" :title="t.code">{{ t.name }}</el-tag>
          </template>
          <span v-else class="muted">不限</span>
        </template>
      </el-table-column>
      <el-table-column label="可用" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="row.available ? 'success' : 'danger'" size="small">
            {{ row.available ? '可用' : '不可用' }}
          </el-tag>
          <div v-if="row.disabledReason" class="why">{{ row.disabledReason }}</div>
        </template>
      </el-table-column>
      <el-table-column label="启用" width="90" align="center">
        <template #default="{ row }">
          <el-switch :model-value="!!row.enabled" @change="v => toggle(row, v)" />
        </template>
      </el-table-column>
      <el-table-column label="操作" width="90" align="center">
        <template #default="{ row }">
          <el-button link type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div style="margin-top: 16px; display: flex; align-items: center; gap: 8px">
      <h3 style="margin: 0; font-size: 14px">失效引用</h3>
      <el-tag size="small" :type="staleRefs.length ? 'danger' : 'success'">{{ staleRefs.length }}</el-tag>
      <span class="muted">源系统里已删除的对象（每天 03:00 自动巡检）</span>
      <span style="flex: 1" />
      <el-button size="small" :loading="inspecting" @click="inspectNow">立即巡检</el-button>
    </div>
    <el-table :data="staleRefs" border size="small" style="margin-top: 8px" data-test="stale-refs">
      <el-table-column prop="domainCode" label="域" width="110" />
      <el-table-column prop="refType" label="类型" width="140" />
      <el-table-column label="编码" min-width="160">
        <template #default="{ row }"><span class="mono">{{ row.refCode }}</span> {{ row.refName || '' }}</template>
      </el-table-column>
      <el-table-column label="挂在" width="180">
        <template #default="{ row }"><span class="mono">{{ row.ownerType }} {{ row.ownerId }}</span></template>
      </el-table-column>
      <el-table-column prop="remark" label="说明" min-width="240" show-overflow-tooltip />
      <template #empty><span class="muted">没有失效引用</span></template>
    </el-table>

    <el-dialog v-model="dialog" title="登记外部域" width="560">
      <el-form :model="form" label-width="110px">
        <el-form-item label="域编码" required>
          <el-input v-model="form.domainCode" placeholder="如 CAPP / PMS / QMS" />
          <div class="hint">创建后不可修改：它会被写进每一行引用，改了就是孤儿值。</div>
        </el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model="form.name" />
        </el-form-item>
        <el-form-item label="集成方式">
          <el-select v-model="form.integrationMode" style="width: 100%">
            <el-option v-for="(v, k) in MODE" :key="k" :label="v" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item label="数据在 PLM">
          <el-switch v-model="form.isLocalAuthority" />
          <div class="hint">主权在本库的域不允许停用（数据就在本库，停用只会让引用指向一个"关着的地方"）。</div>
        </el-form-item>
        <el-form-item label="外部系统编码">
          <el-input v-model="form.sysCode" placeholder="指向「外部系统注册」里的 sysCode，可留空" />
        </el-form-item>
        <el-form-item label="可引用类型">
          <el-input v-model="form.refTypesJson" type="textarea" :rows="3"
                    placeholder='[{"code":"PROCESS_ROUTE","name":"工艺路线"}]' />
          <div class="hint">JSON 数组，给下拉框用。留空 = 不限制类型。</div>
        </el-form-item>
        <el-form-item label="关联能力">
          <el-input v-model="form.capabilityCode" placeholder="如 PROCESS_REF；留空 = 不依赖开关" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.page__head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; }
.muted { color: var(--plm-text-3); font-size: 12px; }
.hint { color: var(--plm-text-3); font-size: 12px; margin-top: 4px; }
.why { color: var(--plm-warning); font-size: 11px; }
.mono { font-family: Consolas, monospace; font-size: 12px; }
</style>
