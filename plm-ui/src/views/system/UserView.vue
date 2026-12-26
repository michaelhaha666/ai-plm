<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi, sysApi } from '@/api'
import { useAiStatus } from '@/modules/aiStatus'
import AiDraftPreview from '@/views/ai/AiDraftPreview.vue'
import { toastError } from '@/api/request'
import { fmtTime } from '@/utils/labels'
import { useAuthStore } from '@/stores/auth'

/**
 * Users and organisations: create and edit accounts, assign roles, lock or disable, and reset passwords.
 * Accounts are never deleted here because history refers to them.
 */
const ai = useAiStatus()
ai.load()
/** AI 建议角色（签字位 PERM_CHANGE，上限 L2）：按岗位描述在已有角色里挑 → 草稿；确认才改角色。不含管理员角色、不能给自己 */
const roleDlg = ref(false)
const roleUser = ref(null)
const roleJob = ref('')
const roleBusy = ref(false)
const roleRes = ref(null)
function openRoleSuggest(row) {
  roleUser.value = row
  roleJob.value = ''
  roleRes.value = null
  roleDlg.value = true
}
/** Creates a draft only; roles change after it is confirmed. */
async function runRoleSuggest() {
  if (!roleJob.value.trim()) {
    ElMessage.warning('写一两句岗位描述')
    return
  }
  roleBusy.value = true
  try {
    roleRes.value = await aiApi.roleSuggest(roleUser.value.id, roleJob.value.trim())
  } catch (e) {
    toastError(e)
  } finally {
    roleBusy.value = false
  }
}

/**
 * 用户与组织。左：组织树（点哪个看哪个组织的人）；右：用户表。
 *
 * <p>几条服务端硬规则，页面上提前讲清楚，免得管理员点了才知道：
 * 不能停用 / 锁定自己；不能撤自己的系统管理员角色；租户里最后一个可用管理员不能被停用。
 */
const auth = useAuthStore()

const orgs = ref([])
const roles = ref([])
const selectedOrg = ref(null)
const keyword = ref('')
const loading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref({ current: 1, size: 20 })

/** 平铺 → 树（el-tree 用）。id 保持字符串 */
const orgTree = computed(() => {
  const byId = new Map(orgs.value.map((o) => [o.id, { ...o, children: [] }]))
  const roots = []
  byId.forEach((o) => {
    if (o.parentId && byId.has(o.parentId)) byId.get(o.parentId).children.push(o)
    else roots.push(o)
  })
  return roots
})

async function loadMeta() {
  try {
    ;[orgs.value, roles.value] = await Promise.all([sysApi.orgs(), sysApi.roles()])
  } catch (e) {
    toastError(e)
  }
}

async function load() {
  loading.value = true
  try {
    const r = await sysApi.users({
      current: page.value.current,
      size: page.value.size,
      keyword: keyword.value || undefined,
      orgId: selectedOrg.value || undefined
    })
    rows.value = r.records || []
    total.value = r.total || 0
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function onOrgClick(node) {
  selectedOrg.value = selectedOrg.value === node.id ? null : node.id
  page.value.current = 1
  load()
}

// ---------------- 新建 / 编辑用户 ----------------
const dlg = ref({ visible: false, mode: 'create', saving: false, form: {} })

function openCreate() {
  dlg.value = {
    visible: true,
    mode: 'create',
    saving: false,
    form: { username: '', displayName: '', email: '', phone: '', orgId: selectedOrg.value, roleIds: [], password: '' }
  }
}

function openEdit(u) {
  dlg.value = {
    visible: true,
    mode: 'edit',
    saving: false,
    form: { id: u.id, username: u.username, displayName: u.displayName, email: u.email, phone: u.phone,
            orgId: u.orgId, enabled: u.enabled, locked: u.locked, roleIds: (u.roles || []).map((r) => r.id) }
  }
}

async function save() {
  const f = dlg.value.form
  dlg.value.saving = true
  try {
    if (dlg.value.mode === 'create') {
      await sysApi.createUser(f)
      ElMessage.success('已创建')
    } else {
      await sysApi.updateUser(f.id, { displayName: f.displayName, email: f.email, phone: f.phone,
                                      orgId: f.orgId, enabled: f.enabled, locked: f.locked })
      await sysApi.setUserRoles(f.id, f.roleIds)
      ElMessage.success('已保存')
    }
    dlg.value.visible = false
    await Promise.all([load(), loadMeta()])
  } catch (e) {
    toastError(e)
  } finally {
    dlg.value.saving = false
  }
}

async function resetPwd(u) {
  try {
    const r = await ElMessageBox.prompt(`为 ${u.displayName || u.username} 设置新口令（至少 8 位）`, '重置口令', {
      inputType: 'password',
      inputPattern: /^.{8,}$/,
      inputErrorMessage: '至少 8 位'
    })
    await sysApi.resetPassword(u.id, r.value)
    ElMessage.success('口令已重置，请通过安全渠道告知本人')
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') toastError(e)
  }
}

// ---------------- 新建组织 ----------------
/** Creates an organisation below the selected one, or at the top level. */
async function createOrg() {
  const parent = orgs.value.find((o) => o.id === selectedOrg.value)
  try {
    const { value } = await ElMessageBox.prompt(
      `${parent ? '在「' + parent.name + '」下' : '在顶层'}新建组织。格式：编码 名称（如 DESIGN_2 设计二室）`,
      '新建组织',
      { inputPattern: /^\S+\s+\S.*$/, inputErrorMessage: '格式：编码 空格 名称' }
    )
    const [orgCode, ...rest] = value.trim().split(/\s+/)
    await sysApi.createOrg({ orgCode, name: rest.join(' '), parentId: parent?.id || null })
    ElMessage.success('已创建')
    await loadMeta()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') toastError(e)
  }
}

/** Used to keep administrators from locking or disabling themselves. */
const isSelf = (u) => u.id === auth.user?.id

onMounted(async () => {
  await loadMeta()
  await load()
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">用户与组织</h2>
        <PlmPageDesc>
          用户的权限 = 所挂角色在「角色与权限」里的授权之和，改了即时生效（无需重新登录）。
          不能停用 / 锁定自己，也不能停掉租户里最后一个可用的系统管理员。
        </PlmPageDesc>
      </div>
    </div>

    <el-row :gutter="14">
      <el-col :span="6">
        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">组织</h3>
            <el-button size="small" @click="createOrg">新建</el-button>
          </div>
          <div class="plm-card-body">
            <el-tree :data="orgTree" node-key="id" default-expand-all :expand-on-click-node="false"
                     :props="{ label: 'name', children: 'children' }" highlight-current @node-click="onOrgClick">
              <template #default="{ data }">
                <span :style="{ fontWeight: data.id === selectedOrg ? 600 : 400 }">{{ data.name }}</span>
                <span class="plm-dim" style="margin-left: 6px; font-size: 12px">{{ data.userCount }}</span>
              </template>
            </el-tree>
            <div v-if="selectedOrg" class="plm-dim" style="margin-top: 8px; font-size: 12px">
              再点一次取消筛选
            </div>
          </div>
        </div>
      </el-col>

      <el-col :span="18">
        <div class="plm-toolbar">
          <el-input v-model="keyword" placeholder="用户名 / 姓名" clearable style="width: 220px" @keyup.enter="load" />
          <el-button @click="load">查询</el-button>
          <div style="flex: 1"></div>
          <el-button type="primary" @click="openCreate">新建用户</el-button>
        </div>
        <el-table :data="rows" v-loading="loading" size="small" border stripe>
          <el-table-column label="用户名" width="120">
            <template #default="{ row }"><span class="plm-mono">{{ row.username }}</span></template>
          </el-table-column>
          <el-table-column label="姓名" prop="displayName" width="104" />
          <el-table-column label="组织" prop="orgName" width="110" show-overflow-tooltip />
          <el-table-column label="角色" min-width="140">
            <template #default="{ row }">
              <el-tag v-for="r in row.roles" :key="r.id" size="small" style="margin-right: 4px">{{ r.name }}</el-tag>
              <span v-if="!row.roles?.length" class="plm-dim">（无角色 = 无任何权限）</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="78">
            <template #default="{ row }">
              <el-tag v-if="row.locked" type="danger" size="small">已锁定</el-tag>
              <el-tag v-else-if="!row.enabled" type="info" size="small">已停用</el-tag>
              <el-tag v-else type="success" size="small">正常</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="创建时间" width="150">
            <template #default="{ row }">{{ fmtTime(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="214" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
              <el-button link size="small" @click="resetPwd(row)">重置口令</el-button>
              <el-button v-if="ai.isOn('roleSuggest')" link size="small" @click="openRoleSuggest(row)">AI 建议角色</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-pagination style="margin-top: 10px" layout="total, prev, pager, next" :total="total"
                       :current-page="page.current" :page-size="page.size"
                       @current-change="(p) => { page.current = p; load() }" />
      </el-col>
    </el-row>

    <el-dialog v-model="dlg.visible" :title="dlg.mode === 'create' ? '新建用户' : '编辑用户'" width="520px">
      <el-form label-width="90px">
        <el-form-item label="用户名" required>
          <el-input v-model="dlg.form.username" :disabled="dlg.mode === 'edit'" placeholder="字母开头，登录用" />
        </el-form-item>
        <el-form-item label="姓名"><el-input v-model="dlg.form.displayName" /></el-form-item>
        <el-form-item label="邮箱"><el-input v-model="dlg.form.email" /></el-form-item>
        <el-form-item label="电话"><el-input v-model="dlg.form.phone" /></el-form-item>
        <el-form-item label="组织">
          <el-tree-select v-model="dlg.form.orgId" :data="orgTree" node-key="id" check-strictly clearable
                          :props="{ label: 'name', children: 'children' }" :render-after-expand="false"
                          style="width: 100%" />
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="dlg.form.roleIds" multiple style="width: 100%">
            <el-option v-for="r in roles" :key="r.id" :value="r.id" :label="r.name" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="dlg.mode === 'create'" label="初始口令" required>
          <el-input v-model="dlg.form.password" type="password" show-password placeholder="至少 8 位" />
        </el-form-item>
        <template v-if="dlg.mode === 'edit'">
          <el-form-item label="启用">
            <el-switch v-model="dlg.form.enabled" :disabled="isSelf(dlg.form)" />
            <span v-if="isSelf(dlg.form)" class="plm-dim" style="margin-left: 8px">不能停用自己</span>
          </el-form-item>
          <el-form-item label="锁定">
            <el-switch v-model="dlg.form.locked" :disabled="isSelf(dlg.form)" />
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="dlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="dlg.saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="roleDlg" :title="`AI 建议角色：${roleUser?.username || ''}`" width="760px">
      <p class="plm-dim" style="margin-top: 0">按「最小权限」在已有角色里挑；管理员角色不在候选里，也不能给自己起草。结果是一份草稿，在审阅队列确认后才改角色（权限变更是签字位，确认人负责）。</p>
      <el-input v-model="roleJob" type="textarea" :rows="3" maxlength="2000"
                placeholder="岗位描述，例如：工艺工程师，负责编制制造 BOM 和工艺路线，需要提交变更申请" />
      <el-button type="primary" size="small" style="margin-top: 8px" :loading="roleBusy" @click="runRoleSuggest">建议</el-button>
      <template v-if="roleRes">
        <el-alert v-if="roleRes.degraded" type="warning" :closable="false" :title="roleRes.degradeReason" style="margin-top: 8px" />
        <div v-for="p in roleRes.picks || []" :key="p.roleCode" style="margin-top: 8px; font-size: 13px">
          <el-tag size="small">{{ p.roleName }}</el-tag> <span class="plm-dim">{{ p.reason }}</span>
        </div>
        <AiDraftPreview v-if="roleRes.draft" :draft="roleRes.draft" show-link style="margin-top: 8px" />
        <div v-if="(roleRes.blocked || []).length" style="color: var(--plm-danger); font-size: 12px; margin-top: 4px">已拦截不存在或不允许的角色：{{ roleRes.blocked.join('、') }}</div>
      </template>
    </el-dialog>
  </div>
</template>
