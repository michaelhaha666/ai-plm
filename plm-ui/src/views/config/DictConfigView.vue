<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { dictAdminApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * 基础字典维护。
 *
 * ★★ 这个页面和另外三个配置页有一个根本不同：**字典里有代码依赖的行**。
 *   md_dict(CHANGE_TRANSITION) 是审批链本身，md_dict(CHANGE_IMPACT_STRATEGY)
 *   是处置策略的分派表 —— 它们不是"给用户选的数据"，是**流程的载体**。
 *   删掉一行 = 审批链断一节，而故障现象会伪装成"这个动作不支持"，
 *   指向不到"是谁把字典项删了"。
 *
 *   所以：
 *     · 系统内置项（isSystem）在界面上**禁用删除与停用按钮**，而不是点了才报错。
 *       让人点了才收到报错，等于让他先撞一次才知道那是墙。
 *     · dictCode 创建后**不可编辑**。它会被写进业务行的列值（part.source_type 之类），
 *       改了老数据就是孤儿值：界面上只剩裸编码，没人知道它曾经叫什么。
 *
 * ★ 页面刻意不做"字典类型的新增"。类型是从 md_dict.dict_type 上自然长出来的，
 *   建一个类型 = 建它的第一项。专门做一个"建空类型"的按钮只会造出永远空着的类型。
 */
const types = ref([])
const activeType = ref(null)
const items = ref([])
const loading = ref(false)

const activeMeta = computed(() => types.value.find((t) => t.dictType === activeType.value) || null)

// --- 数据 ---------------------------------------------------------------
async function loadTypes() {
  loading.value = true
  try {
    types.value = (await dictAdminApi.listTypes()) || []
    if (!activeType.value && types.value.length) activeType.value = types.value[0].dictType
    await loadItems()
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function loadItems() {
  if (!activeType.value) { items.value = []; return }
  try {
    items.value = (await dictAdminApi.listAll(activeType.value)) || []
  } catch (e) {
    items.value = []
    toastError(e)
  }
}

function pick(t) { activeType.value = t.dictType; loadItems() }

// --- 新增 / 编辑 --------------------------------------------------------
const dialog = ref(false)
const saving = ref(false)
const editingId = ref(null)
const form = ref(emptyForm())

function emptyForm() { return { dictType: '', dictCode: '', dictLabel: '', extJson: '', sortOrder: null } }

function openAdd() {
  editingId.value = null
  const max = items.value.reduce((m, i) => Math.max(m, i.sortOrder || 0), 0)
  form.value = { ...emptyForm(), dictType: activeType.value || '', sortOrder: max + 10 }
  dialog.value = true
}

function openEdit(row) {
  editingId.value = row.id
  form.value = {
    dictType: row.dictType,
    dictCode: row.dictCode,
    dictLabel: row.dictLabel || '',
    extJson: row.extJson || '',
    sortOrder: row.sortOrder
  }
  dialog.value = true
}

/** 扩展属性：前端只提示像不像 JSON，真正的判定在后端（审批链靠这一列驱动） */
function jsonHint(v) {
  if (!v) return { ok: true, text: '留空' }
  try { JSON.parse(v); return { ok: true, text: 'JSON 合法' } } catch (e) {
    return { ok: false, text: '不是合法 JSON：' + e.message }
  }
}

async function submit() {
  const f = form.value
  if (!f.dictType) return ElMessage.warning('字典类型必填')
  if (!editingId.value && !f.dictCode) return ElMessage.warning('字典编码必填')
  if (f.extJson && !jsonHint(f.extJson).ok) return ElMessage.warning('扩展属性不是合法 JSON')
  saving.value = true
  try {
    if (editingId.value) {
      // ★ 只提交允许改的字段：dictType / dictCode / isSystem 后端不接受修改
      await dictAdminApi.update(editingId.value, {
        dictLabel: f.dictLabel.trim() || f.dictCode.trim(),
        extJson: f.extJson || null,
        sortOrder: f.sortOrder
      })
      ElMessage.success('已更新')
    } else {
      await dictAdminApi.create({
        dictType: f.dictType.trim(),
        dictCode: f.dictCode.trim(),
        dictLabel: f.dictLabel.trim() || f.dictCode.trim(),
        extJson: f.extJson || null,
        sortOrder: f.sortOrder
      })
      ElMessage.success('已创建')
      activeType.value = f.dictType.trim()
    }
    dialog.value = false
    await loadTypes()
    await loadItems()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  if (row.isSystem) return
  try {
    await ElMessageBox.confirm(
      `删除「${row.dictLabel}（${row.dictCode}）」。若已有业务数据引用了这个编码，界面上那些行会变成裸编码 —— 更安全的做法是「停用」而不是删除。`,
      '删除字典项', { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { return }
  try {
    await dictAdminApi.remove(row.id)
    ElMessage.success('已删除')
    await loadTypes()
    await loadItems()
  } catch (e) { toastError(e) }
}

async function toggle(row, value) {
  if (row.isSystem) return
  try {
    await dictAdminApi.update(row.id, { enabled: value })
    ElMessage.success(value ? '已启用' : '已停用')
    await loadTypes()
    await loadItems()
  } catch (e) { toastError(e) }
}

/** 整类重排：一次提交顺序，不留中间态 */
async function move(row, delta) {
  const idx = items.value.findIndex((i) => i.id === row.id)
  const j = idx + delta
  if (j < 0 || j >= items.value.length) return
  const ids = items.value.map((i) => i.id)
  ;[ids[idx], ids[j]] = [ids[j], ids[idx]]
  try {
    await dictAdminApi.reorder(activeType.value, ids)
    await loadItems()
  } catch (e) { toastError(e) }
}

onMounted(loadTypes)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">基础字典</h2>
        <PlmPageDesc>
          所有下拉框的数据源，AI 的"探字典"也走这里。
          <b>带「系统内置」标记的项删不掉也停不掉</b> —— 它们是流程的载体
          （审批链、处置策略），删一条等于把流程拆掉一节。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="openAdd">
        <el-icon style="margin-right: 4px"><Plus /></el-icon>新建字典项
      </el-button>
    </div>

    <el-row :gutter="14">
      <el-col :span="6">
        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">字典类型</h3>
            <span class="plm-field-tag">{{ types.length }} 类</span>
          </div>
          <div class="plm-card-body" style="padding: 8px" v-loading="loading">
            <div
              v-for="t in types" :key="t.dictType" class="plm-dt-item"
              :class="{ 'plm-dt-item--active': t.dictType === activeType }" @click="pick(t)"
            >
              <div class="plm-dt-name">
                <span class="plm-mono">{{ t.dictType }}</span>
                <el-tag v-if="t.systemCount > 0" size="small" type="warning" effect="plain">
                  内置 {{ t.systemCount }}
                </el-tag>
              </div>
              <div class="plm-dt-code plm-dim">
                {{ t.itemCount }} 项<template v-if="t.disabledCount > 0"> · 停用 {{ t.disabledCount }}</template>
              </div>
            </div>
            <div v-if="!types.length" class="plm-empty">暂无字典</div>
          </div>
        </div>
      </el-col>

      <el-col :span="18">
        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">
              字典项
              <span v-if="activeType" class="plm-field-tag plm-mono">{{ activeType }}</span>
            </h3>
            <span v-if="activeMeta?.systemCount > 0" class="plm-dim" style="font-size: 12px">
              本类有 {{ activeMeta.systemCount }} 项系统内置，不可删除/停用
            </span>
          </div>
          <div class="plm-card-body plm-card-body--flush">
            <el-table :data="items" size="small" style="width: 100%">
              <el-table-column label="序" width="110">
                <template #default="{ row, $index }">
                  <span class="plm-mono plm-dim">{{ row.sortOrder }}</span>
                  <el-button link size="small" :disabled="$index === 0" @click="move(row, -1)">↑</el-button>
                  <el-button link size="small" :disabled="$index === items.length - 1" @click="move(row, 1)">↓</el-button>
                </template>
              </el-table-column>
              <el-table-column label="编码" width="150">
                <template #default="{ row }">
                  <span class="plm-mono">{{ row.dictCode }}</span>
                  <el-tag v-if="row.isSystem" size="small" type="warning" effect="plain" style="margin-left: 6px">系统内置</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="显示名" min-width="150">
                <template #default="{ row }">{{ row.dictLabel }}</template>
              </el-table-column>
              <el-table-column label="扩展属性" min-width="180">
                <template #default="{ row }">
                  <span v-if="row.extJson" class="plm-mono plm-dim plm-ext">{{ row.extJson }}</span>
                  <span v-else class="plm-dim">—</span>
                </template>
              </el-table-column>
              <el-table-column label="状态" width="110">
                <template #default="{ row }">
                  <el-switch
                    v-model="row.enabled" :disabled="row.isSystem"
                    @change="(v) => toggle(row, v)"
                  />
                </template>
              </el-table-column>
              <el-table-column label="操作" width="120" fixed="right">
                <template #default="{ row }">
                  <el-button link size="small" @click="openEdit(row)">编辑</el-button>
                  <el-button link size="small" type="danger" :disabled="row.isSystem" @click="remove(row)">删除</el-button>
                </template>
              </el-table-column>
              <template #empty><div class="plm-empty">这一类还没有字典项</div></template>
            </el-table>
          </div>
        </div>
      </el-col>
    </el-row>

    <el-dialog v-model="dialog" :title="editingId ? '编辑字典项' : '新建字典项'" width="520px" append-to-body>
      <el-form label-width="100px" @submit.prevent>
        <el-form-item label="字典类型" required>
          <el-input v-model="form.dictType" :disabled="!!editingId" placeholder="如 MATERIAL" maxlength="50" />
          <div v-if="!editingId" class="plm-dim" style="font-size: 11.5px; margin-top: 4px">
            类型没有单独的登记表 —— 填一个新类型名就等于新建这一类
          </div>
        </el-form-item>
        <el-form-item label="字典编码" required>
          <el-input v-model="form.dictCode" :disabled="!!editingId" placeholder="如 Q235" maxlength="50" />
          <div v-if="editingId" class="plm-dim" style="font-size: 11.5px; margin-top: 4px">
            编码创建后不可改 —— 它会被写进业务行的列值，改了老数据就是孤儿值。要换编码就删掉旧的再建一条。
          </div>
        </el-form-item>
        <el-form-item label="显示名">
          <el-input v-model="form.dictLabel" placeholder="留空 = 用编码本身" maxlength="100" />
        </el-form-item>
        <el-form-item label="扩展属性">
          <el-input v-model="form.extJson" type="textarea" :rows="3" placeholder='如 {"standard":"GB/T 700"}' />
          <div :class="jsonHint(form.extJson).ok ? 'plm-ok' : 'plm-bad'" style="font-size: 11.5px; margin-top: 4px">
            {{ jsonHint(form.extJson).text }}
          </div>
          <div class="plm-dim" style="font-size: 11.5px; margin-top: 2px">
            审批链的 to / needComment 就存在这一列里。写坏不是"这条不可用"，
            而是某个审批动作<b>静默地不可执行</b> —— 所以后端在入库前就拦。
          </div>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sortOrder" :min="0" :max="9999" controls-position="right" style="width: 160px" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.plm-dt-item { padding: 9px 12px; border-radius: var(--plm-radius-sm); cursor: pointer; transition: background 0.12s; }
.plm-dt-item:hover { background: var(--plm-bg-subtle); }
.plm-dt-item--active { background: var(--plm-primary-soft); }
.plm-dt-name { display: flex; align-items: center; gap: 6px; font-size: 12.5px; color: var(--plm-text-1); }
.plm-dt-code { margin-top: 2px; font-size: 11.5px; }
.plm-dim { color: var(--plm-text-3); }
.plm-ok { color: var(--el-color-success); }
.plm-bad { color: var(--el-color-danger); }
.plm-ext { font-size: 12px; word-break: break-all; }
</style>
