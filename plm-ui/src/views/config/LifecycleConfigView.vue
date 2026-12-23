<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { lifecycleApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * 生命周期模板配置。
 *
 * ★ 这个页面存在的理由不是"让状态机能画出来"，而是**让状态机可维护**。
 *   各域的流转引擎（物料 / 文档升状态）本来就在读 md_lifecycle_transition ——
 *   也就是说引擎一直是数据驱动的，缺的只是"谁来维护这份数据"。
 *   在此之前要加一个状态只能写 SQL，而"能写 SQL 才能改配置"等于没有配置。
 *
 * ★ 两条刻意的克制：
 *   1. **不给可视化状态机编辑器**。那等于重做一个低代码平台 ——
 *      列表 + 表单足够表达"状态"和"从哪到哪"，而画图的收益在配置场景里远小于成本。
 *   2. **isReleased / isFrozen 显示为「闸门」而不是「标签」**。
 *      它们是行为开关：isReleased 决定该状态下对象能不能改，
 *      isFrozen 决定能不能解冻回去。显示成普通布尔列会让人以为只是个标记。
 */
const templates = ref([])
const activeId = ref(null)
const loading = ref(false)
const detail = ref(null)
/** 行内删除的就地防重复（模板 / 状态 / 流转边共用一把锁，反正一次只删一个） */
const busy = ref('')

const activeTpl = computed(() => templates.value.find((t) => t.id === activeId.value) || null)
const states = computed(() => detail.value?.states || [])
const transitions = computed(() => detail.value?.transitions || [])

/** 状态编码 → 显示名，流转表里只存编码，界面上不能只给编码 */
const stateLabel = computed(() => {
  const m = {}
  states.value.forEach((s) => { m[s.stateCode] = s.displayName || s.stateCode })
  return m
})

const TRANSITION_TYPES = [
  { value: 'PROMOTE', label: '晋升' },
  { value: 'DEMOTE', label: '降级' },
  { value: 'RELEASE', label: '发布' },
  { value: 'OBSOLETE', label: '作废' }
]
const transitionLabel = (t) =>
  TRANSITION_TYPES.find((x) => x.value === t)?.label || t || '—'

// --- 数据 ---------------------------------------------------------------
async function loadTemplates() {
  loading.value = true
  try {
    templates.value = (await lifecycleApi.list()) || []
    if (!activeId.value && templates.value.length) activeId.value = templates.value[0].id
    await loadDetail()
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function loadDetail() {
  if (!activeId.value) { detail.value = null; return }
  try {
    detail.value = await lifecycleApi.detail(activeId.value)
  } catch (e) {
    detail.value = null
    toastError(e)
  }
}

function pick(id) {
  activeId.value = id
  loadDetail()
}

// --- 新建模板 -----------------------------------------------------------
const tplDialog = ref(false)
const tplSaving = ref(false)
const tplForm = ref(emptyTpl())

function emptyTpl() {
  // ★ initialStateCode / initialStateName 是**必填**：
  //   md_lifecycle_template.initial_state_code 是 NOT NULL 且无默认值，
  //   后端把「建模板 + 建初始状态」做成同一件事，前端跟着一起提交。
  return { templateCode: '', name: '', description: '', initialStateCode: 'INWORK', initialStateName: '设计中' }
}

async function createTpl() {
  const f = tplForm.value
  if (!f.templateCode || !f.name) return ElMessage.warning('模板编码与名称必填')
  if (!f.initialStateCode) return ElMessage.warning('必须给出初始状态 —— 没有初始状态的模板会让对象出生在一个走不出去的状态里')
  tplSaving.value = true
  try {
    const created = await lifecycleApi.create({
      templateCode: f.templateCode.trim(),
      name: f.name.trim(),
      description: f.description || null,
      initialStateCode: f.initialStateCode.trim(),
      initialStateName: (f.initialStateName || '').trim() || f.initialStateCode.trim()
    })
    ElMessage.success('模板已创建，初始状态随模板一起建好了')
    tplDialog.value = false
    tplForm.value = emptyTpl()
    await loadTemplates()
    if (created?.id) activeId.value = created.id
    await loadDetail()
  } catch (e) {
    toastError(e)
  } finally {
    tplSaving.value = false
  }
}

// --- 状态 ---------------------------------------------------------------
const stateDialog = ref(false)
const stateSaving = ref(false)
const stateEditingId = ref(null)
const stateForm = ref(emptyState())

function emptyState() {
  return { stateCode: '', displayName: '', isFrozen: false, isReleased: false, sortOrder: 10 }
}

function openAddState() {
  stateEditingId.value = null
  const max = states.value.reduce((m, s) => Math.max(m, s.sortOrder || 0), 0)
  stateForm.value = { ...emptyState(), sortOrder: max + 10 }
  stateDialog.value = true
}

function openEditState(row) {
  stateEditingId.value = row.id
  stateForm.value = {
    stateCode: row.stateCode,
    displayName: row.displayName || '',
    isFrozen: !!row.isFrozen,
    isReleased: !!row.isReleased,
    sortOrder: row.sortOrder || 10
  }
  stateDialog.value = true
}

async function submitState() {
  const f = stateForm.value
  if (!f.stateCode) return ElMessage.warning('状态编码必填')
  stateSaving.value = true
  try {
    const payload = {
      stateCode: f.stateCode.trim(),
      displayName: (f.displayName || '').trim() || f.stateCode.trim(),
      isFrozen: !!f.isFrozen,
      isReleased: !!f.isReleased,
      sortOrder: f.sortOrder
    }
    if (stateEditingId.value) {
      await lifecycleApi.updateState(activeId.value, stateEditingId.value, payload)
      ElMessage.success('状态已更新')
    } else {
      await lifecycleApi.addState(activeId.value, payload)
      ElMessage.success('状态已添加')
    }
    stateDialog.value = false
    await loadDetail()
  } catch (e) {
    toastError(e)
  } finally {
    stateSaving.value = false
  }
}

async function removeState(row) {
  if (busy.value) return
  busy.value = 'state-' + row.id
  try {
    await ElMessageBox.confirm(
      `删除状态「${row.displayName || row.stateCode}」。有对象正处于该状态、或它是初始状态时，后端会拒绝 —— 拒绝是对的：删掉会造出「状态机没了状态还在」的孤儿。`,
      '删除状态',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { busy.value = ''; return }
  try {
    await lifecycleApi.removeState(activeId.value, row.id)
    ElMessage.success('已删除')
    await loadDetail()
  } catch (e) { toastError(e) } finally { busy.value = '' }
}

// --- 流转边 -------------------------------------------------------------
const transDialog = ref(false)
const transSaving = ref(false)
const transForm = ref(emptyTrans())

function emptyTrans() {
  return { fromStateCode: '', toStateCode: '', transitionType: 'PROMOTE', requiredRoleId: null }
}

async function submitTrans() {
  const f = transForm.value
  if (!f.fromStateCode || !f.toStateCode) return ElMessage.warning('源状态与目标状态都要选')
  if (f.fromStateCode === f.toStateCode) return ElMessage.warning('源状态与目标状态不能相同（自环边没有意义）')
  transSaving.value = true
  try {
    await lifecycleApi.addTransition(activeId.value, {
      fromStateCode: f.fromStateCode,
      toStateCode: f.toStateCode,
      transitionType: f.transitionType,
      requiredRoleId: f.requiredRoleId || null
    })
    ElMessage.success('流转已添加')
    transDialog.value = false
    transForm.value = emptyTrans()
    await loadDetail()
  } catch (e) {
    toastError(e)
  } finally {
    transSaving.value = false
  }
}

async function removeTrans(row) {
  if (busy.value) return
  busy.value = 'trans-' + row.id
  try {
    await lifecycleApi.removeTransition(activeId.value, row.id)
    ElMessage.success('已删除')
    await loadDetail()
  } catch (e) { toastError(e) } finally { busy.value = '' }
}

// --- 删模板 -------------------------------------------------------------
async function removeTpl() {
  if (!activeTpl.value) return
  if (busy.value) return
  busy.value = 'tpl'
  const used = detail.value?.usageCount || 0
  try {
    await ElMessageBox.confirm(
      used > 0
        ? `该模板正被 ${used} 个对象引用，删除会被后端拒绝。请先把这些对象迁到别的模板。`
        : `删除模板「${activeTpl.value.name}」，它的状态与流转边会一起清掉。`,
      '删除模板',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { busy.value = ''; return }
  try {
    await lifecycleApi.remove(activeId.value)
    ElMessage.success('已删除')
    activeId.value = null
    await loadTemplates()
  } catch (e) { toastError(e) } finally { busy.value = '' }
}

onMounted(loadTemplates)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">生命周期模板</h2>
        <PlmPageDesc>
          状态与流转都是数据：加一个状态、加一条流转边，改一行数据即可，不用发版。
          各域的升状态动作<b>本来就在读这张表</b> —— 这里改完，下一个流转请求就按新的走。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="tplDialog = true">
        <el-icon style="margin-right: 4px"><Plus /></el-icon>新建模板
      </el-button>
    </div>

    <el-row :gutter="14">
      <el-col :span="6">
        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">模板</h3>
            <span class="plm-field-tag">{{ templates.length }} 个</span>
          </div>
          <div class="plm-card-body" style="padding: 8px" v-loading="loading">
            <div
              v-for="t in templates" :key="t.id" class="plm-lc-item"
              :class="{ 'plm-lc-item--active': t.id === activeId }"
              @click="pick(t.id)"
            >
              <div class="plm-lc-name">{{ t.name }}</div>
              <div class="plm-lc-code plm-mono">
                {{ t.templateCode }}
                <span v-if="t.initialStateCode" class="plm-dim"> · 初始 {{ t.initialStateCode }}</span>
              </div>
            </div>
            <div v-if="!templates.length" class="plm-empty">暂无模板</div>
          </div>
        </div>
      </el-col>

      <el-col :span="18">
        <div v-if="!activeTpl" class="plm-card"><div class="plm-card-body plm-empty">请先在左侧选择一个模板</div></div>

        <template v-else>
          <!-- 状态 -->
          <div class="plm-card">
            <div class="plm-card-head">
              <h3 class="plm-card-title">
                状态
                <span class="plm-field-tag">{{ activeTpl.name }}</span>
              </h3>
              <div>
                <el-button size="small" type="primary" @click="openAddState">
                  <el-icon style="margin-right: 4px"><Plus /></el-icon>加状态
                </el-button>
                <el-button size="small" type="danger" plain :loading="busy === 'tpl'" @click="removeTpl">删除模板</el-button>
              </div>
            </div>
            <div class="plm-card-body plm-card-body--flush">
              <el-table :data="states" size="small" style="width: 100%">
                <el-table-column label="序" width="60">
                  <template #default="{ row }"><span class="plm-mono plm-dim">{{ row.sortOrder }}</span></template>
                </el-table-column>
                <el-table-column label="状态编码" width="150">
                  <template #default="{ row }">
                    <span class="plm-mono">{{ row.stateCode }}</span>
                    <el-tag v-if="row.stateCode === activeTpl.initialStateCode" size="small" effect="plain" style="margin-left: 6px">初始</el-tag>
                  </template>
                </el-table-column>
                <el-table-column label="显示名" min-width="140">
                  <template #default="{ row }">{{ row.displayName || row.stateCode }}</template>
                </el-table-column>
                <el-table-column label="闸门" width="200">
                  <template #default="{ row }">
                    <el-tag v-if="row.isReleased" size="small" type="success" effect="light">已发布·不可改</el-tag>
                    <el-tag v-else-if="row.isFrozen" size="small" type="warning" effect="light">冻结·可解冻</el-tag>
                    <span v-else class="plm-dim">可编辑</span>
                  </template>
                </el-table-column>
                <el-table-column label="操作" width="120" fixed="right">
                  <template #default="{ row }">
                    <el-button link size="small" @click="openEditState(row)">编辑</el-button>
                    <el-button link size="small" type="danger" :loading="busy === 'state-' + row.id"
                               @click="removeState(row)">删除</el-button>
                  </template>
                </el-table-column>
              </el-table>
            </div>
          </div>

          <!-- 流转 -->
          <div class="plm-card" style="margin-top: 14px">
            <div class="plm-card-head">
              <h3 class="plm-card-title">流转（从哪到哪）</h3>
              <el-button size="small" type="primary" @click="transDialog = true; transForm = emptyTrans()">
                <el-icon style="margin-right: 4px"><Plus /></el-icon>加流转
              </el-button>
            </div>
            <div class="plm-card-body plm-card-body--flush">
              <el-table :data="transitions" size="small" style="width: 100%">
                <el-table-column label="从" min-width="150">
                  <template #default="{ row }">{{ stateLabel[row.fromStateCode] || row.fromStateCode }}</template>
                </el-table-column>
                <el-table-column label="" width="40" align="center"><template #default><span class="plm-dim">→</span></template></el-table-column>
                <el-table-column label="到" min-width="150">
                  <template #default="{ row }">{{ stateLabel[row.toStateCode] || row.toStateCode }}</template>
                </el-table-column>
                <el-table-column label="类型" width="100">
                  <template #default="{ row }"><span class="plm-dim">{{ transitionLabel(row.transitionType) }}</span></template>
                </el-table-column>
                <el-table-column label="角色限制" width="120">
                  <template #default="{ row }">
                    <span v-if="row.requiredRoleId" class="plm-mono plm-dim">{{ row.requiredRoleId }}</span>
                    <span v-else class="plm-dim">不限</span>
                  </template>
                </el-table-column>
                <el-table-column label="操作" width="90" fixed="right">
                  <template #default="{ row }">
                    <el-button link size="small" type="danger" :loading="busy === 'trans-' + row.id"
                               @click="removeTrans(row)">删除</el-button>
                  </template>
                </el-table-column>
                <template #empty>
                  <div class="plm-empty">还没有流转边。没有流转边的模板 = 对象建出来之后只能停在初始状态。</div>
                </template>
              </el-table>
            </div>
          </div>

          <el-alert
            v-if="(detail?.usageCount || 0) > 0" type="info" :closable="false" show-icon
            style="margin-top: 12px"
            :title="`有 ${detail.usageCount} 个对象正在使用这个模板，因此不能删除。这是刻意的：删掉模板会造出「状态机没了状态还在」的孤儿。`"
          />
        </template>
      </el-col>
    </el-row>

    <!-- 新建模板 -->
    <el-dialog v-model="tplDialog" title="新建生命周期模板" width="480px" append-to-body>
      <el-form label-width="100px" @submit.prevent>
        <el-form-item label="模板编码" required>
          <el-input v-model="tplForm.templateCode" placeholder="如 PART_LC" maxlength="50" />
        </el-form-item>
        <el-form-item label="模板名称" required>
          <el-input v-model="tplForm.name" placeholder="如 物料生命周期" maxlength="100" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="tplForm.description" type="textarea" :rows="2" maxlength="500" />
        </el-form-item>
        <el-divider content-position="left" style="margin: 4px 0 18px">初始状态</el-divider>
        <el-form-item label="状态编码" required>
          <el-input v-model="tplForm.initialStateCode" placeholder="如 INWORK" maxlength="50" />
        </el-form-item>
        <el-form-item label="状态名称" required>
          <el-input v-model="tplForm.initialStateName" placeholder="如 设计中" maxlength="100" />
        </el-form-item>
      </el-form>
      <el-alert
        type="info" :closable="false" show-icon
        title="初始状态必须和模板一起给出：initial_state_code 是 NOT NULL 且无默认值，而没有初始状态的模板会让对象出生在一个走不出去的状态里。所以后端把两件事做成了同一个事务。"
      />
      <template #footer>
        <el-button @click="tplDialog = false">取消</el-button>
        <el-button type="primary" :loading="tplSaving" @click="createTpl">创建</el-button>
      </template>
    </el-dialog>

    <!-- 状态 -->
    <el-dialog v-model="stateDialog" :title="stateEditingId ? '编辑状态' : '新增状态'" width="460px" append-to-body>
      <el-form label-width="100px" @submit.prevent>
        <el-form-item label="状态编码" required>
          <el-input v-model="stateForm.stateCode" :disabled="!!stateEditingId" placeholder="如 UNDER_REVIEW" maxlength="50" />
          <div v-if="stateEditingId" class="plm-dim" style="font-size: 11.5px; margin-top: 4px">
            编码创建后不可改 —— 它会被写进业务行的状态列，改了老数据就成了孤儿值
          </div>
        </el-form-item>
        <el-form-item label="显示名">
          <el-input v-model="stateForm.displayName" placeholder="如 评审中" maxlength="100" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="stateForm.sortOrder" :min="0" :max="9999" controls-position="right" style="width: 160px" />
        </el-form-item>
        <el-form-item label="闸门">
          <el-checkbox v-model="stateForm.isReleased">已发布（该状态下对象不可修改）</el-checkbox>
          <el-checkbox v-model="stateForm.isFrozen">冻结（可解冻回去）</el-checkbox>
          <div class="plm-dim" style="font-size: 11.5px; margin-top: 4px">
            这两个是<b>行为闸门</b>不是显示标签：发布只能靠升版退出，冻结可以解冻回去。
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="stateDialog = false">取消</el-button>
        <el-button type="primary" :loading="stateSaving" @click="submitState">确定</el-button>
      </template>
    </el-dialog>

    <!-- 流转 -->
    <el-dialog v-model="transDialog" title="新增流转" width="460px" append-to-body>
      <el-form label-width="100px" @submit.prevent>
        <el-form-item label="从状态" required>
          <el-select v-model="transForm.fromStateCode" style="width: 100%">
            <el-option v-for="s in states" :key="s.stateCode" :label="`${s.displayName || s.stateCode}（${s.stateCode}）`" :value="s.stateCode" />
          </el-select>
        </el-form-item>
        <el-form-item label="到状态" required>
          <el-select v-model="transForm.toStateCode" style="width: 100%">
            <el-option v-for="s in states" :key="s.stateCode" :label="`${s.displayName || s.stateCode}（${s.stateCode}）`" :value="s.stateCode" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="transForm.transitionType" style="width: 100%">
            <el-option v-for="t in TRANSITION_TYPES" :key="t.value" :label="t.label" :value="t.value" />
          </el-select>
        </el-form-item>
      </el-form>
      <el-alert
        type="info" :closable="false" show-icon
        title="流转的两端必须是本模板自己的状态 —— 跨模板的边一旦存在，状态机就废了（后端会拒绝，这里只是提前说清楚）。"
      />
      <template #footer>
        <el-button @click="transDialog = false">取消</el-button>
        <el-button type="primary" :loading="transSaving" @click="submitTrans">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.plm-lc-item { padding: 9px 12px; border-radius: var(--plm-radius-sm); cursor: pointer; transition: background 0.12s; }
.plm-lc-item:hover { background: var(--plm-bg-subtle); }
.plm-lc-item--active { background: var(--plm-primary-soft); }
.plm-lc-name { font-size: 13px; color: var(--plm-text-1); }
.plm-lc-code { margin-top: 2px; font-size: 11.5px; color: var(--plm-text-3); }
.plm-dim { color: var(--plm-text-3); }
</style>
