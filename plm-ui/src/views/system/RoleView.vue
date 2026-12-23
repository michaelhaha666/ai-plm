<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { sysApi } from '@/api'
import { toastError } from '@/api/request'
import { PERM_BITS } from '@/utils/labels'

/**
 * 角色与权限。角色的权限位 = 租户级基线授权（CONTAINER/0 上的一条 ROLE ACL）。
 *
 * <p>★ 位值来自后端 PermBits，这里只用于勾选框的读写；"当前用户有没有某权限"仍以 /auth/me
 * 下发的权限名为准（stores/auth.js 的 has()），不在前端做位运算判定。
 *
 * <p>PLATFORM 角色（系统管理员）只读：改坏了会导致没人能再配权限，后端也会拒绝（70011）。
 */
const loading = ref(false)
const roles = ref([])

async function load() {
  loading.value = true
  try {
    roles.value = await sysApi.roles()
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

const bitsToList = (bits) => PERM_BITS.filter((p) => (Number(bits) & p.bit) === p.bit).map((p) => p.bit)
const listToBits = (list) => list.reduce((s, b) => s | b, 0)

// ---------------- 新建 / 编辑 ----------------
const dlg = ref({ visible: false, mode: 'create', saving: false, form: {} })

function openCreate() {
  dlg.value = { visible: true, mode: 'create', saving: false,
                form: { roleCode: '', name: '', description: '', perms: [1] } }
}

function openEdit(r) {
  dlg.value = { visible: true, mode: 'edit', saving: false,
                form: { id: r.id, roleCode: r.roleCode, name: r.name, description: r.description,
                        roleType: r.roleType, perms: bitsToList(r.permBits) } }
}

async function save() {
  const f = dlg.value.form
  dlg.value.saving = true
  try {
    if (dlg.value.mode === 'create') {
      await sysApi.createRole({ roleCode: f.roleCode, name: f.name, description: f.description,
                                permBits: listToBits(f.perms) })
    } else {
      await sysApi.updateRole(f.id, { name: f.name, description: f.description })
      if (f.roleType !== 'PLATFORM') await sysApi.setRolePerms(f.id, listToBits(f.perms))
    }
    ElMessage.success('已保存，持有该角色的用户即时生效')
    dlg.value.visible = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    dlg.value.saving = false
  }
}

async function remove(r) {
  try {
    await ElMessageBox.confirm(`删除角色「${r.name}」？`, '删除角色', { type: 'warning' })
    await sysApi.deleteRole(r.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') toastError(e)
  }
}

onMounted(load)

// ---------------- 签署位 → 角色 ----------------
/**
 * 电子签章的签署位绑定：**没有绑定的位谁也签不了**（默认拒绝，和 ACL 的 CONTAINER/0 同口径）。
 *
 * ★ 为什么放在"角色与权限"页而不是字典页：它绑的是权限，不是显示名。
 *   放在字典页等于给了个没人审计的后门（改个字典就能让任何人签批准位）。
 *
 * ★ 管理员（ADMIN）不在任何位上：签章是业务行为，管理员能代签就等于绑定不存在。
 *   要签就让管理员本人挂上对应角色 —— 那是一次显式授权、留痕。
 */
const slots = ref([])
const slotLoading = ref(false)
const slotSaving = ref('')

async function loadSlots() {
  slotLoading.value = true
  try {
    slots.value = await sysApi.docSignSlotRoles()
  } catch (e) {
    toastError(e)
  } finally {
    slotLoading.value = false
  }
}

async function saveSlot(s) {
  slotSaving.value = s.slotCode
  try {
    await sysApi.saveDocSignSlotRole(s.slotCode, s.roleIds)
    ElMessage.success(`「${s.slotName}」位的签署角色已保存，持有这些角色的人即时可签`)
    await loadSlots()
  } catch (e) {
    toastError(e)
  } finally {
    slotSaving.value = ''
  }
}

onMounted(loadSlots)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">角色与权限</h2>
        <PlmPageDesc>
          角色上的权限是租户级基线；对象级的额外授予 / 收回仍走对象上的 ACL。
          系统管理员（平台角色）不可改、不可删；仍有人持有的角色不能删 —— 先在「用户与组织」把人移走。
          每次修改都记审计（人工路径，AI 没有改权限的工具）。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="openCreate">新建角色</el-button>
    </div>

    <el-table :data="roles" v-loading="loading" size="small" border stripe>
      <el-table-column label="编码" width="150">
        <template #default="{ row }"><span class="plm-mono">{{ row.roleCode }}</span></template>
      </el-table-column>
      <el-table-column label="名称" prop="name" width="140" />
      <el-table-column label="类型" width="90">
        <template #default="{ row }">
          <el-tag v-if="row.roleType === 'PLATFORM'" type="danger" size="small">平台</el-tag>
          <el-tag v-else size="small" type="info">业务</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="权限" min-width="300">
        <template #default="{ row }">
          <span v-if="row.roleType === 'PLATFORM'" class="plm-dim">全部（含权限管理）</span>
          <template v-else>
            <el-tag v-for="p in PERM_BITS.filter((x) => bitsToList(row.permBits).includes(x.bit))" :key="p.bit"
                    size="small" style="margin: 0 4px 2px 0">{{ p.label }}</el-tag>
            <span v-if="!Number(row.permBits)" class="plm-dim">（无）</span>
          </template>
        </template>
      </el-table-column>
      <el-table-column label="持有人数" prop="userCount" width="90" align="right" />
      <el-table-column label="说明" prop="description" min-width="160" show-overflow-tooltip />
      <el-table-column label="" width="120" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
          <el-button link type="danger" size="small" :disabled="row.roleType === 'PLATFORM'"
                     @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="plm-card" style="margin-top: 14px" data-test="sign-slot-roles">
      <div class="plm-card-head">
        <h3 class="plm-card-title">签署位与角色</h3>
        <span class="plm-field-tag">电子签章 DOC_SIGN</span>
      </div>
      <div class="plm-card-body" style="padding: 10px 14px 14px">
        <PlmPageDesc>
          只有持有该位绑定角色的用户才能签这一位。<b>没有绑定的位谁也签不了</b> —— 这是有意的默认：
          漏配的代价是"签不了且说得出原因"，而不是"谁都能签批准位"。
          管理员不自动拥有签署权：要签就把对应角色挂到人身上，这是一次留痕的授权动作。
        </PlmPageDesc>
        <div v-loading="slotLoading">
          <div v-for="s in slots" :key="s.slotCode"
               style="display: flex; align-items: center; gap: 10px; padding: 6px 0; border-bottom: 1px dashed var(--el-border-color-lighter)">
            <span style="width: 90px">{{ s.slotName }}</span>
            <span class="plm-mono plm-dim" style="width: 110px; font-size: 12px">{{ s.slotCode }}</span>
            <el-tag v-if="s.requiredForRelease" size="small" effect="plain" type="warning">必签</el-tag>
            <el-tag v-else size="small" effect="plain" type="info">可空</el-tag>
            <el-select v-model="s.roleIds" multiple collapse-tags collapse-tags-tooltip filterable
                       placeholder="选择可签此位的角色" style="flex: 1; min-width: 260px">
              <el-option v-for="r in roles" :key="r.id" :label="r.name" :value="r.id" />
            </el-select>
            <span v-if="!s.roleIds?.length" style="color: var(--el-color-danger); font-size: 12px">没人能签</span>
            <el-button size="small" type="primary" :loading="slotSaving === s.slotCode" @click="saveSlot(s)">保存</el-button>
          </div>
        </div>
      </div>
    </div>

    <el-dialog v-model="dlg.visible" :title="dlg.mode === 'create' ? '新建角色' : '编辑角色'" width="560px">
      <el-form label-width="80px">
        <el-form-item label="编码" required>
          <el-input v-model="dlg.form.roleCode" :disabled="dlg.mode === 'edit'" placeholder="大写字母 / 下划线" />
        </el-form-item>
        <el-form-item label="名称" required><el-input v-model="dlg.form.name" /></el-form-item>
        <el-form-item label="说明"><el-input v-model="dlg.form.description" type="textarea" :rows="2" /></el-form-item>
        <el-form-item label="权限">
          <div v-if="dlg.form.roleType === 'PLATFORM'" class="plm-dim">平台角色的权限不可修改</div>
          <el-checkbox-group v-else v-model="dlg.form.perms">
            <el-checkbox v-for="p in PERM_BITS" :key="p.bit" :value="p.bit" style="width: 120px">
              {{ p.label }}
            </el-checkbox>
          </el-checkbox-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="dlg.saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
