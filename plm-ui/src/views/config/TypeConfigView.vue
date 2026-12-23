<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { metaApi } from '@/api'
import { toastError } from '@/api/request'
import { dataTypeLabel } from '@/utils/labels'

/**
 * 软类型配置。
 *
 * 这个页面就是"客户自己定义表单"的操作台：左边选类型，右边挂属性。
 * 挂完属性，新建物料时对应的控件就会自动出现 —— 全程不需要开发介入，
 * 也不需要发版。这是把「客户字段清单」从代码里挪进数据库之后，必须配上的界面，
 * 否则"可扩展"只存在于 SQL 里，业务人员根本用不到。
 */
const types = ref([])
const ibas = ref([])
const loadingTypes = ref(false)
const loadingFields = ref(false)
const fields = ref([])

const activeTypeId = ref(null)
const activeType = computed(() => types.value.find((t) => t.id === activeTypeId.value) || null)

/** 尚未挂到当前类型上的属性 —— 已经挂了的再挂一次是"覆写"，容易误操作，所以先过滤掉 */
const bindableIbas = computed(() => {
  const bound = new Set(fields.value.map((f) => f.ibaId))
  return ibas.value.filter((i) => !bound.has(i.id))
})

// --- 新建类型 -----------------------------------------------------------
const typeDialog = ref(false)
const typeSaving = ref(false)
const typeForm = ref(emptyTypeForm())

function emptyTypeForm() {
  return { typeCode: '', name: '', typeKind: 'SOFT_TYPE', description: '' }
}

async function loadTypes() {
  loadingTypes.value = true
  try {
    types.value = (await metaApi.listTypes()) || []
    if (!activeTypeId.value && types.value.length) {
      activeTypeId.value = types.value.find((t) => t.enabled !== false)?.id ?? types.value[0].id
    }
  } catch (e) {
    toastError(e)
  } finally {
    loadingTypes.value = false
  }
}

async function loadIbas() {
  try {
    ibas.value = (await metaApi.listIbas({})) || []
  } catch (e) {
    toastError(e)
  }
}

async function loadFields() {
  if (!activeTypeId.value) {
    fields.value = []
    return
  }
  loadingFields.value = true
  try {
    fields.value = (await metaApi.fieldsOf(activeTypeId.value)) || []
  } catch (e) {
    fields.value = []
    toastError(e)
  } finally {
    loadingFields.value = false
  }
}

function onTypeChange() {
  loadFields()
  resetBind()
}

async function createType() {
  const f = typeForm.value
  if (!f.typeCode || !f.name) {
    ElMessage.warning('类型编码与名称必填')
    return
  }
  typeSaving.value = true
  try {
    const created = await metaApi.createType({
      typeCode: f.typeCode.trim(),
      name: f.name.trim(),
      typeKind: f.typeKind,
      description: f.description || null
    })
    ElMessage.success('类型已创建')
    typeDialog.value = false
    typeForm.value = emptyTypeForm()
    await loadTypes()
    if (created?.id) {
      activeTypeId.value = created.id
      await loadFields()
    }
  } catch (e) {
    toastError(e)
  } finally {
    typeSaving.value = false
  }
}

// --- 挂属性 -------------------------------------------------------------
const bind = ref({ open: false, saving: false })
const bindForm = ref(emptyBindForm())

function emptyBindForm() {
  return {
    ibaId: null,
    // 三态用字符串表达：'' = 继承 md_iba 的定义；'1' / '0' = 覆写
    requiredOverride: '',
    searchableOverride: '',
    defaultValue: '',
    sortOrder: 100
  }
}

function resetBind() {
  bindForm.value = emptyBindForm()
}

const selectedIba = computed(() => ibas.value.find((i) => i.id === bindForm.value.ibaId) || null)

/** 三态覆写 → 后端要的 null / true / false。空串必须变成 null 而不是 false */
function toTri(v) {
  if (v === '' || v === null || v === undefined) return null
  return v === '1' || v === true
}

async function submitBind() {
  if (!bindForm.value.ibaId) {
    ElMessage.warning('请选择要挂载的属性')
    return
  }
  bind.value.saving = true
  try {
    await metaApi.bindIba(activeTypeId.value, {
      ibaId: bindForm.value.ibaId,
      required: toTri(bindForm.value.requiredOverride),
      searchable: toTri(bindForm.value.searchableOverride),
      defaultValue: bindForm.value.defaultValue === '' ? null : bindForm.value.defaultValue,
      sortOrder: bindForm.value.sortOrder
    })
    ElMessage.success('已挂载')
    bind.value.open = false
    resetBind()
    await loadFields()
  } catch (e) {
    toastError(e)
  } finally {
    bind.value.saving = false
  }
}

/** 对已挂载的字段改覆写值 —— 复用同一个 bind 接口（重复挂钩 = 更新覆写值） */
async function editBind(row) {
  bindForm.value = {
    ibaId: row.ibaId,
    requiredOverride: row.required ? '1' : '0',
    searchableOverride: row.searchable ? '1' : '0',
    defaultValue: row.defaultValue || '',
    sortOrder: row.sortOrder
  }
  bind.value.open = true
}

async function unbind(row) {
  try {
    await ElMessageBox.confirm(
      `解绑后「${row.name}」不再出现在该类型的表单里。已填写的属性值不会丢失（历史版本要保留），但表单不再显示它。`,
      '解绑属性',
      { confirmButtonText: '解绑', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await metaApi.unbindIba(activeTypeId.value, row.ibaId)
    ElMessage.success('已解绑')
    await loadFields()
  } catch (e) {
    toastError(e)
  }
}

onMounted(async () => {
  await Promise.all([loadTypes(), loadIbas()])
  await loadFields()
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">软类型配置</h2>
        <PlmPageDesc>
          选一个类型，把属性挂上去。挂载后新建物料时对应的字段会自动出现 ——
          不需要改代码，也不需要发版。同一属性挂到不同类型可以有不同必填要求（覆写）。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="typeDialog = true">
        <el-icon style="margin-right: 4px"><Plus /></el-icon>新建类型
      </el-button>
    </div>

    <el-row :gutter="14">
      <!-- 左：类型列表 -->
      <el-col :span="7">
        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">类型</h3>
            <span class="plm-field-tag">{{ types.length }} 个</span>
          </div>
          <div class="plm-card-body" style="padding: 8px" v-loading="loadingTypes">
            <div
              v-for="t in types"
              :key="t.id"
              class="plm-type-item"
              :class="{ 'plm-type-item--active': t.id === activeTypeId }"
              @click="activeTypeId = t.id; onTypeChange()"
            >
              <div class="plm-type-name">
                {{ t.name }}
                <el-tag v-if="t.typeKind === 'OOTB'" size="small" effect="plain">内置</el-tag>
                <el-tag v-if="t.enabled === false" size="small" type="info" effect="plain">已停用</el-tag>
              </div>
              <div class="plm-type-code plm-mono">{{ t.typeCode }}</div>
            </div>
            <div v-if="!types.length" class="plm-empty">暂无类型</div>
          </div>
        </div>
      </el-col>

      <!-- 右：字段 -->
      <el-col :span="17">
        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">
              字段定义
              <span v-if="activeType" class="plm-field-tag">{{ activeType.name }}</span>
            </h3>
            <el-button size="small" type="primary" :disabled="!activeTypeId" @click="bind.open = true">
              <el-icon style="margin-right: 4px"><Plus /></el-icon>挂载属性
            </el-button>
          </div>
          <div class="plm-card-body plm-card-body--flush">
            <el-table :data="fields" v-loading="loadingFields" style="width: 100%">
              <el-table-column label="排序" width="70">
                <template #default="{ row }">
                  <span class="plm-mono plm-dim">{{ row.sortOrder }}</span>
                </template>
              </el-table-column>
              <el-table-column label="字段" min-width="180">
                <template #default="{ row }">
                  <div>{{ row.name }}</div>
                  <div class="plm-mono plm-dim">{{ row.ibaCode }}</div>
                </template>
              </el-table-column>
              <el-table-column label="数据类型" width="100">
                <template #default="{ row }">
                  <span class="plm-dim">{{ dataTypeLabel(row.dataType) }}</span>
                </template>
              </el-table-column>
              <el-table-column label="必填" width="80">
                <template #default="{ row }">
                  <el-tag v-if="row.required" size="small" type="danger" effect="light">必填</el-tag>
                  <span v-else class="plm-dim">选填</span>
                </template>
              </el-table-column>
              <el-table-column label="可检索" width="90">
                <template #default="{ row }">
                  <el-tag v-if="row.searchable" size="small" type="success" effect="light">可检索</el-tag>
                  <span v-else class="plm-dim">—</span>
                </template>
              </el-table-column>
              <el-table-column label="默认值" width="110">
                <template #default="{ row }">
                  <span v-if="row.defaultValue" class="plm-mono">{{ row.defaultValue }}</span>
                  <span v-else class="plm-dim">—</span>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="120" fixed="right">
                <template #default="{ row }">
                  <el-button link size="small" @click="editBind(row)">改覆写</el-button>
                  <el-button link size="small" type="danger" @click="unbind(row)">解绑</el-button>
                </template>
              </el-table-column>
              <template #empty>
                <div class="plm-empty">
                  该类型还没挂任何属性。<br />
                  <span class="plm-dim">新建物料时表单里不会出现自定义字段，直到这里挂上。</span>
                </div>
              </template>
            </el-table>
          </div>
        </div>
      </el-col>
    </el-row>

    <!-- 新建类型 -->
    <el-dialog v-model="typeDialog" title="新建软类型" width="440px" append-to-body>
      <el-form label-width="90px" @submit.prevent>
        <el-form-item label="类型编码" required>
          <el-input v-model="typeForm.typeCode" placeholder="如 MECHANICAL_PART" maxlength="50" />
        </el-form-item>
        <el-form-item label="类型名称" required>
          <el-input v-model="typeForm.name" placeholder="如 机械件" maxlength="100" />
        </el-form-item>
        <el-form-item label="类型类别">
          <el-select v-model="typeForm.typeKind" style="width: 100%">
            <el-option label="软类型（可自定义）" value="SOFT_TYPE" />
            <el-option label="内置" value="OOTB" />
          </el-select>
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="typeForm.description" type="textarea" :rows="2" maxlength="500" />
        </el-form-item>
      </el-form>
      <el-alert
        type="info"
        :closable="false"
        show-icon
        style="margin-top: 4px"
        title="新建的类型默认未绑定编码规则与生命周期模板 —— 需要另配 md_type_policy 之后才能在该类型下建物料，否则创建时会明确报「类型未绑定策略」。"
      />
      <template #footer>
        <el-button @click="typeDialog = false">取消</el-button>
        <el-button type="primary" :loading="typeSaving" @click="createType">创建</el-button>
      </template>
    </el-dialog>

    <!-- 挂载 / 改覆写 -->
    <el-dialog v-model="bind.open" title="挂载属性到类型" width="520px" append-to-body>
      <el-form label-width="100px" @submit.prevent>
        <el-form-item label="属性" required>
          <el-select
            v-model="bindForm.ibaId"
            filterable
            placeholder="选择属性定义"
            style="width: 100%"
            :disabled="!!fields.find((f) => f.ibaId === bindForm.ibaId)"
          >
            <el-option
              v-for="i in bindableIbas"
              :key="i.id"
              :label="`${i.name}（${i.ibaCode}）`"
              :value="i.id"
            />
            <el-option v-if="bindForm.ibaId" :key="'cur'" :label="`${fields.find(f => f.ibaId === bindForm.ibaId)?.name || ''}（当前已挂，改覆写）`" :value="bindForm.ibaId" />
            <el-option v-if="!bindableIbas.length && !bindForm.ibaId" disabled label="（所有属性都已挂载）" value="__none__" />
          </el-select>
        </el-form-item>

        <el-form-item label="必填">
          <el-select v-model="bindForm.requiredOverride" style="width: 100%">
            <el-option label="继承属性定义" value="" />
            <el-option label="覆写为：必填" value="1" />
            <el-option label="覆写为：选填" value="0" />
          </el-select>
          <div class="plm-field-tag" style="margin: 4px 0 0">
            属性自身定义：{{ selectedIba ? (selectedIba.required ? '必填' : '选填') : '—' }}
          </div>
        </el-form-item>

        <el-form-item label="可检索">
          <el-select v-model="bindForm.searchableOverride" style="width: 100%">
            <el-option label="继承属性定义" value="" />
            <el-option label="覆写为：可检索" value="1" />
            <el-option label="覆写为：不可检索" value="0" />
          </el-select>
          <div class="plm-field-tag" style="margin: 4px 0 0">
            属性自身定义：{{ selectedIba ? (selectedIba.searchable ? '可检索' : '不可检索') : '—' }}
          </div>
        </el-form-item>

        <el-form-item label="默认值">
          <el-input v-model="bindForm.defaultValue" placeholder="留空 = 继承属性定义" />
        </el-form-item>

        <el-form-item label="排序">
          <el-input-number v-model="bindForm.sortOrder" :min="0" :max="9999" controls-position="right" style="width: 160px" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="bind.open = false">取消</el-button>
        <el-button type="primary" :loading="bind.saving" @click="submitBind">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.plm-type-item {
  padding: 9px 12px;
  border-radius: var(--plm-radius-sm);
  cursor: pointer;
  transition: background 0.12s;
}
.plm-type-item:hover {
  background: var(--plm-bg-subtle);
}
.plm-type-item--active {
  background: var(--plm-primary-soft);
}
.plm-type-name {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--plm-text-1);
}
.plm-type-code {
  margin-top: 2px;
  font-size: 11.5px;
  color: var(--plm-text-3);
}
.plm-dim {
  color: var(--plm-text-3);
}
</style>
