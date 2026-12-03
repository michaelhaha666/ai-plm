<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { metaApi } from '@/api'
import { toastError } from '@/api/request'
import { dataTypeLabel, DATA_TYPE } from '@/utils/labels'

/**
 * 属性定义（IBA）管理。
 *
 * <p>这是"加一个字段"的第一半：在这里定义属性的类型与约束，
 * 第二半是在「软类型配置」里把它挂到某个类型上。两半都做完，
 * 表单里才会出现这个字段。
 *
 * <p>界面上把 {@code searchable} 的作用写在列头提示里，因为它是整个设计里
 * 最"看不见但最贵"的一个开关：不开检索，值就只是装饰 ——
 * 数据在，但按它查不到。这个区别不写清楚，客户会以为"属性有值就能搜"。
 */
const loading = ref(false)
const rows = ref([])
const query = ref({ keyword: '', searchableOnly: false })

/** 数据类型候选。与后端 MD_IBA.data_type 的三方约定保持一致（另一处是 IbaProjection 的 switch） */
const DATA_TYPES = Object.keys(DATA_TYPE)

async function load() {
  loading.value = true
  try {
    rows.value = (await metaApi.listIbas(query.value)) || []
  } catch (e) {
    rows.value = []
    toastError(e)
  } finally {
    loading.value = false
  }
}

// --- 编辑 ---------------------------------------------------------------
const dialog = ref({ open: false, saving: false, mode: 'create', id: null })
const form = ref(emptyForm())
const constraintsText = ref('')
const enumDraft = ref('')

function emptyForm() {
  return {
    ibaCode: '',
    name: '',
    dataType: 'STRING',
    defaultValue: '',
    searchable: false,
    required: false,
    description: '',
    sortOrder: 100
  }
}

const constraintsState = computed(() => {
  const t = (constraintsText.value || '').trim()
  if (!t) return { ok: true, empty: true, msg: '未设置约束' }
  try {
    const p = JSON.parse(t)
    if (p === null || typeof p !== 'object' || Array.isArray(p)) {
      return { ok: false, empty: false, msg: '约束必须是一个 JSON 对象，如 {"min":0}' }
    }
    return { ok: true, empty: false, msg: `已解析：${Object.keys(p).join(' / ') || '（空对象）'}` }
  } catch (e) {
    return { ok: false, empty: false, msg: `JSON 语法错误：${e.message}` }
  }
})

function openCreate() {
  form.value = emptyForm()
  constraintsText.value = ''
  enumDraft.value = ''
  dialog.value = { open: true, saving: false, mode: 'create', id: null }
}

function openEdit(row) {
  form.value = {
    ibaCode: row.ibaCode,
    name: row.name,
    dataType: row.dataType || 'STRING',
    defaultValue: row.defaultValue || '',
    searchable: !!row.searchable,
    required: !!row.required,
    description: row.description || '',
    sortOrder: row.sortOrder ?? 100
  }
  constraintsText.value = row.constraintsJson || ''
  // ENUM 的候选项回填：把 constraints.enum 拆成一行一个，方便编辑
  enumDraft.value = ''
  try {
    const p = JSON.parse(row.constraintsJson || '{}')
    if (Array.isArray(p?.enum)) enumDraft.value = p.enum.join('\n')
  } catch {
    /* 约束本身坏了就不回填枚举，让用户看原文去修 */
  }
  dialog.value = { open: true, saving: false, mode: 'edit', id: row.id }
}

/**
 * 把"每行一个候选项"合并进约束 JSON。
 *
 * 之所以做这个小工具而不是让用户手写数组：枚举值往往是从客户的标准表里拷过来的，
 * 30 个材料牌号手写成一个 JSON 数组，写错一个引号就整段失效，
 * 而且报错信息（"JSON 语法错误"）对业务人员没有指导意义。
 */
function applyEnumDraft() {
  const opts = enumDraft.value
    .split('\n')
    .map((s) => s.trim())
    .filter(Boolean)
  if (!opts.length) {
    ElMessage.warning('候选项为空')
    return
  }
  let base = {}
  try {
    base = JSON.parse(constraintsText.value || '{}')
    if (Array.isArray(base) || typeof base !== 'object' || base === null) base = {}
  } catch {
    base = {}
  }
  base.enum = opts
  constraintsText.value = JSON.stringify(base, null, 2)
  ElMessage.success(`已写入 ${opts.length} 个候选项`)
}

function formatConstraints() {
  const t = (constraintsText.value || '').trim()
  if (!t) return
  try {
    constraintsText.value = JSON.stringify(JSON.parse(t), null, 2)
  } catch (e) {
    ElMessage.error(`JSON 语法错误：${e.message}`)
  }
}

async function submit() {
  if (!form.value.ibaCode || !form.value.name) {
    ElMessage.warning('属性编码与名称必填')
    return
  }
  if (!constraintsState.value.ok) {
    ElMessage.error('约束 JSON 不合法，请先修正')
    return
  }
  dialog.value.saving = true
  try {
    const payload = {
      ibaCode: form.value.ibaCode.trim(),
      name: form.value.name.trim(),
      dataType: form.value.dataType,
      defaultValue: form.value.defaultValue === '' ? null : form.value.defaultValue,
      constraintsJson: (constraintsText.value || '').trim() || null,
      searchable: form.value.searchable,
      required: form.value.required,
      description: form.value.description || null,
      sortOrder: form.value.sortOrder
    }
    if (dialog.value.mode === 'create') {
      await metaApi.createIba(payload)
    } else {
      await metaApi.updateIba(dialog.value.id, payload)
    }
    ElMessage.success(dialog.value.mode === 'create' ? '属性已创建' : '属性已更新')
    dialog.value.open = false
    await load()
  } catch (e) {
    // 典型拒绝："已有值，不允许改数据类型"（IBA_TYPE_MISMATCH）—— 原样透出
    toastError(e)
  } finally {
    dialog.value.saving = false
  }
}

async function toggleEnabled(row, value) {
  try {
    await metaApi.setIbaEnabled(row.id, value)
    ElMessage.success(value ? '已启用' : '已停用')
  } catch (e) {
    toastError(e)
  } finally {
    await load()
  }
}

async function reindex(row) {
  try {
    await ElMessageBox.confirm(
      `重算「${row.name}」全部已有值的检索投影。\n\n` +
        '什么时候需要：把 searchable 由开启改成关闭后又改回来、调整过约束、或怀疑投影与 JSON 漂移。\n' +
        '投影是从 value_json（唯一真相）重算的，不会丢数据。',
      '重算检索投影',
      { confirmButtonText: '重算', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    const r = await metaApi.reindexIba(row.ibaCode)
    ElMessage.success(`已重算 ${r?.reindexed ?? 0} 条`)
    await load()
  } catch (e) {
    toastError(e)
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      `删除属性定义「${row.name}」并解除它在所有类型上的挂载。\n\n` +
        '历史值会保留（版本要可追溯），但表单不再显示该字段。',
      '删除属性',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await metaApi.removeIba(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    toastError(e)
  }
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">属性定义</h2>
        <PlmPageDesc>
          定义可挂在物料上的自定义属性。定义之后还要在「软类型配置」里挂到具体类型上，表单才会出现该字段。
          <strong>「可检索」</strong>决定该属性能否作为查询条件 —— 关闭检索时值仍会保存，但按它查不到。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="openCreate">
        <el-icon style="margin-right: 4px"><Plus /></el-icon>新建属性
      </el-button>
    </div>

    <div class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-body" style="padding: 14px 18px">
        <div style="display: flex; align-items: center; gap: 12px; flex-wrap: wrap">
          <el-input
            v-model="query.keyword"
            placeholder="按编码或名称搜索"
            clearable
            style="width: 240px"
            @keyup.enter="load"
            @clear="load"
          >
            <template #prefix><el-icon><Search /></el-icon></template>
          </el-input>
          <el-checkbox v-model="query.searchableOnly" @change="load">只看可检索</el-checkbox>
          <el-button @click="load">刷新</el-button>
          <span class="plm-field-tag" style="margin-left: auto">共 {{ rows.length }} 个属性</span>
        </div>
      </div>
    </div>

    <div class="plm-card">
      <el-table :data="rows" v-loading="loading" stripe style="width: 100%">
        <el-table-column label="属性" min-width="190">
          <template #default="{ row }">
            <div>{{ row.name }}</div>
            <div class="plm-mono plm-dim">{{ row.ibaCode }}</div>
          </template>
        </el-table-column>
        <el-table-column label="数据类型" width="100">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">{{ dataTypeLabel(row.dataType) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="必填" width="76">
          <template #default="{ row }">
            <span :class="row.required ? '' : 'plm-dim'">{{ row.required ? '是' : '否' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="可检索" width="96">
          <template #default="{ row }">
            <el-tag v-if="row.searchable" size="small" type="success" effect="light">可检索</el-tag>
            <span v-else class="plm-dim">不可检索</span>
          </template>
        </el-table-column>
        <el-table-column label="默认值" width="110">
          <template #default="{ row }">
            <span v-if="row.defaultValue" class="plm-mono">{{ row.defaultValue }}</span>
            <span v-else class="plm-dim">—</span>
          </template>
        </el-table-column>
        <el-table-column label="约束" min-width="180">
          <template #default="{ row }">
            <span v-if="row.constraintsJson" class="plm-mono plm-constraint">{{ row.constraintsJson }}</span>
            <span v-else class="plm-dim">—</span>
          </template>
        </el-table-column>
        <el-table-column label="启用" width="80">
          <template #default="{ row }">
            <el-switch
              :model-value="row.enabled"
              size="small"
              @change="(v) => toggleEnabled(row, v)"
            />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="190" fixed="right">
          <template #default="{ row }">
            <el-button link size="small" @click="openEdit(row)">编辑</el-button>
            <el-button link size="small" @click="reindex(row)">重算投影</el-button>
            <el-button link size="small" type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <div class="plm-empty">暂无属性定义</div>
        </template>
      </el-table>
    </div>

    <!-- 新建 / 编辑 -->
    <el-dialog
      v-model="dialog.open"
      :title="dialog.mode === 'create' ? '新建属性' : '编辑属性'"
      width="640px"
      top="6vh"
      append-to-body
    >
      <el-form label-width="96px" @submit.prevent>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="属性编码" required>
              <el-input
                v-model="form.ibaCode"
                class="plm-mono"
                placeholder="如 MATERIAL"
                maxlength="50"
                :disabled="dialog.mode === 'edit'"
              />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="属性名称" required>
              <el-input v-model="form.name" placeholder="如 材质" maxlength="100" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="数据类型">
              <el-select v-model="form.dataType" style="width: 100%">
                <el-option v-for="t in DATA_TYPES" :key="t" :label="`${DATA_TYPE[t]}（${t}）`" :value="t" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="排序">
              <el-input-number v-model="form.sortOrder" :min="0" :max="9999" controls-position="right" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="默认值">
              <el-input v-model="form.defaultValue" placeholder="可留空" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="开关">
              <div style="display: flex; gap: 18px; align-items: center">
                <el-checkbox v-model="form.required">必填</el-checkbox>
                <el-checkbox v-model="form.searchable">可检索</el-checkbox>
              </div>
            </el-form-item>
          </el-col>
        </el-row>

        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="2" maxlength="500" />
        </el-form-item>

        <el-form-item label="约束">
          <div style="width: 100%">
            <el-input
              v-model="constraintsText"
              type="textarea"
              :rows="4"
              class="plm-mono"
              placeholder='如 {"min":0,"max":1000000} 或 {"regex":"^[A-Z]{2}\\d+$"}'
            />
            <div style="display: flex; align-items: center; gap: 8px; margin-top: 6px">
              <el-tag size="small" :type="constraintsState.ok ? (constraintsState.empty ? 'info' : 'success') : 'danger'" effect="light">
                {{ constraintsState.msg }}
              </el-tag>
              <el-button link size="small" @click="formatConstraints">格式化</el-button>
            </div>
          </div>
        </el-form-item>

        <!-- 枚举候选项快捷编辑，只在 ENUM 类型下出现 -->
        <el-form-item v-if="form.dataType === 'ENUM'" label="候选项">
          <div style="width: 100%">
            <el-input
              v-model="enumDraft"
              type="textarea"
              :rows="5"
              placeholder="每行一个候选值，如：&#10;Q235B&#10;45&#10;40Cr"
            />
            <div style="display: flex; align-items: center; gap: 8px; margin-top: 6px">
              <el-button size="small" @click="applyEnumDraft">写入约束 JSON</el-button>
              <span class="plm-field-tag" style="margin: 0">
                会把候选项写进 constraints.enum，覆盖原有 enum
              </span>
            </div>
          </div>
        </el-form-item>

        <el-alert
          v-if="form.searchable"
          type="success"
          :closable="false"
          show-icon
          title="开启检索后，服务端会自动重算该属性已有值的检索投影，无需手工处理。"
        />
        <el-alert
          v-else
          type="warning"
          :closable="false"
          show-icon
          title="未开启检索：值会正常保存，但不能作为查询条件（按它检索会明确报错，而不是返回空）。"
        />
      </el-form>

      <template #footer>
        <el-button @click="dialog.open = false">取消</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.plm-dim {
  color: var(--plm-text-3);
  font-size: 12.5px;
}
.plm-constraint {
  display: inline-block;
  max-width: 260px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: bottom;
  color: var(--plm-text-2);
}
</style>
