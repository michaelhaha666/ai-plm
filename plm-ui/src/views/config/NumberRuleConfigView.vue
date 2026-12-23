<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { numberRuleApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * 编码规则配置（规则 + 段）。
 *
 * ★★ 这个页面上最重要的东西是 **preview（编码样例）**。
 *   段顺序拼错、分隔符多一个少一个，光看段列表**看不出来** ——
 *   每一行单看都对，拼起来才错。而这类错误要等到建第二个物料撞唯一键才暴露，
 *   那时候报的错是"编码已存在"，完全指向不到"你配的规则拼错了"。
 *   所以样例必须放在最显眼的位置，且每次改段都会变。
 *
 * ★ 第二个要点：**本页只管配置，不管发号**。
 *   发号要推进流水段游标（current_value），必须在事务里加锁 ——
 *   两个请求同时读到 5、各自算出 6 再写回，就会发出两个一样的编码。
 *   游标因此在界面上是**只读**的，改它等于手动拨号。
 */
const rules = ref([])
const activeId = ref(null)
const loading = ref(false)
const detail = ref(null)

const activeRule = computed(() => rules.value.find((r) => r.id === activeId.value) || null)
const segments = computed(() => detail.value?.segments || [])

const SEGMENT_TYPES = [
  { value: 'CONST', label: '常量段', hint: '固定字面值，如 PART' },
  { value: 'SEPARATOR', label: '分隔段', hint: '分隔符，如 -' },
  { value: 'YEAR', label: '年', hint: '如 2026' },
  { value: 'MONTH', label: '月', hint: '如 10' },
  { value: 'DAY', label: '日', hint: '如 18' },
  { value: 'SERIAL', label: '流水段', hint: '递增序号，补零宽度可配' },
  { value: 'SEQ_OF_TYPE', label: '类型内序号', hint: '每个分类各自计数；请同时加一个「分类码」段，否则不同分类会轮流用掉同一批号' },
  { value: 'CLASS_CODE', label: '分类码', hint: '物料所属分类的编码；固定值用于没有分类的物料' }
]
const segLabel = (t) => SEGMENT_TYPES.find((x) => x.value === t)?.label || t

// --- 数据 ---------------------------------------------------------------
async function loadRules() {
  loading.value = true
  try {
    rules.value = (await numberRuleApi.list()) || []
    if (!activeId.value && rules.value.length) activeId.value = rules.value[0].id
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
    detail.value = await numberRuleApi.detail(activeId.value)
  } catch (e) {
    detail.value = null
    toastError(e)
  }
}

function pick(id) { activeId.value = id; loadDetail() }

// --- 规则 ---------------------------------------------------------------
const ruleDialog = ref(false)
const ruleSaving = ref(false)
const ruleEditingId = ref(null)
const ruleForm = ref(emptyRule())

function emptyRule() { return { ruleCode: '', name: '', applicableType: '', enabled: true } }

function openAddRule() {
  ruleEditingId.value = null
  ruleForm.value = emptyRule()
  ruleDialog.value = true
}

function openEditRule(row) {
  ruleEditingId.value = row.id
  ruleForm.value = {
    ruleCode: row.ruleCode, name: row.name || '',
    applicableType: row.applicableType || '', enabled: row.enabled !== false
  }
  ruleDialog.value = true
}

async function submitRule() {
  const f = ruleForm.value
  if (!f.ruleCode) return ElMessage.warning('规则编码必填')
  ruleSaving.value = true
  try {
    const payload = {
      ruleCode: f.ruleCode.trim(), name: f.name.trim(),
      applicableType: f.applicableType || null, enabled: !!f.enabled
    }
    if (ruleEditingId.value) {
      await numberRuleApi.update(ruleEditingId.value, payload)
      ElMessage.success('已更新')
    } else {
      const created = await numberRuleApi.create(payload)
      ElMessage.success('已创建 —— 接下来给它加段')
      if (created?.id) activeId.value = created.id
    }
    ruleDialog.value = false
    await loadRules()
  } catch (e) {
    toastError(e)
  } finally {
    ruleSaving.value = false
  }
}

async function removeRule() {
  if (!activeRule.value) return
  try {
    await ElMessageBox.confirm(
      `删除编码规则「${activeRule.value.name || activeRule.value.ruleCode}」，它的段会一起清掉。若正被软类型引用，后端会拒绝。`,
      '删除编码规则', { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { return }
  try {
    await numberRuleApi.remove(activeId.value)
    ElMessage.success('已删除')
    activeId.value = null
    await loadRules()
  } catch (e) { toastError(e) }
}

// --- 段 -----------------------------------------------------------------
const segDialog = ref(false)
const segSaving = ref(false)
const segEditingId = ref(null)
const segForm = ref(emptySeg())

function emptySeg() {
  return { segmentType: 'CONST', fixedValue: '', dateFormat: '', serialLength: 4, serialStart: 1, sortOrder: 10 }
}

function openAddSeg() {
  segEditingId.value = null
  const max = segments.value.reduce((m, s) => Math.max(m, s.sortOrder || 0), 0)
  segForm.value = { ...emptySeg(), sortOrder: max + 10 }
  segDialog.value = true
}

function openEditSeg(row) {
  segEditingId.value = row.id
  segForm.value = {
    segmentType: row.segmentType,
    fixedValue: row.fixedValue || '',
    dateFormat: row.dateFormat || '',
    serialLength: row.serialLength || 4,
    serialStart: row.serialStart || 1,
    sortOrder: row.sortOrder || 10
  }
  segDialog.value = true
}

async function submitSeg() {
  const f = segForm.value
  if (!f.segmentType) return ElMessage.warning('段类型必填')
  segSaving.value = true
  try {
    const payload = {
      segmentType: f.segmentType,
      fixedValue: f.fixedValue || null,
      dateFormat: f.dateFormat || null,
      serialLength: f.serialLength || null,
      serialStart: f.serialStart || null,
      sortOrder: f.sortOrder
    }
    if (segEditingId.value) {
      await numberRuleApi.updateSegment(activeId.value, segEditingId.value, payload)
      ElMessage.success('段已更新')
    } else {
      await numberRuleApi.addSegment(activeId.value, payload)
      ElMessage.success('段已添加')
    }
    segDialog.value = false
    await loadDetail()
  } catch (e) {
    toastError(e)
  } finally {
    segSaving.value = false
  }
}

async function removeSeg(row) {
  try {
    await ElMessageBox.confirm(
      `删除「${segLabel(row.segmentType)}」段。若它是本规则最后一个流水段，后端会拒绝 —— 没有流水段的规则每次都生成同一个编码，第二个物料就会撞上第一个。`,
      '删除段', { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { return }
  try {
    await numberRuleApi.removeSegment(activeId.value, row.id)
    ElMessage.success('已删除')
    await loadDetail()
  } catch (e) { toastError(e) }
}

onMounted(loadRules)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">编码规则</h2>
        <PlmPageDesc>
          一条编码 = 若干段按顺序拼出来（常量 / 分隔 / 日期 / 流水）。
          <b>这里只管配置，发号不在这里</b> —— 发号要推进流水段游标，必须在事务里加锁，
          否则两个请求会拿到同一个号，而编码是物料的身份证。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="openAddRule">
        <el-icon style="margin-right: 4px"><Plus /></el-icon>新建规则
      </el-button>
    </div>

    <el-row :gutter="14">
      <el-col :span="6">
        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">规则</h3>
            <span class="plm-field-tag">{{ rules.length }} 条</span>
          </div>
          <div class="plm-card-body" style="padding: 8px" v-loading="loading">
            <div
              v-for="r in rules" :key="r.id" class="plm-nr-item"
              :class="{ 'plm-nr-item--active': r.id === activeId }" @click="pick(r.id)"
            >
              <div class="plm-nr-name">{{ r.name || r.ruleCode }}</div>
              <div class="plm-nr-code plm-mono">{{ r.ruleCode }}</div>
            </div>
            <div v-if="!rules.length" class="plm-empty">暂无规则</div>
          </div>
        </div>
      </el-col>

      <el-col :span="18">
        <div v-if="!activeRule" class="plm-card"><div class="plm-card-body plm-empty">请先在左侧选择一条规则</div></div>

        <template v-else>
          <!-- ★ 编码样例：本页最重要的信息 -->
          <div class="plm-card">
            <div class="plm-card-head">
              <h3 class="plm-card-title">编码样例</h3>
              <div>
                <el-button size="small" type="primary" @click="openAddSeg">
                  <el-icon style="margin-right: 4px"><Plus /></el-icon>加段
                </el-button>
                <el-button size="small" @click="openEditRule(activeRule)">改规则</el-button>
                <el-button size="small" type="danger" plain @click="removeRule">删除规则</el-button>
              </div>
            </div>
            <div class="plm-card-body">
              <div class="plm-preview">
                <span class="plm-dim">下一个会生成的编码：</span>
                <span class="plm-mono plm-preview-code">{{ detail?.preview || '（还没有段）' }}</span>
              </div>
              <div class="plm-dim" style="font-size: 11.5px; margin-top: 8px">
                样例按当前时间试算，流水位取「当前值 + 1」—— 它回答的是"我配完会得到什么"，
                不是"上次生成了什么"。段顺序拼错、分隔符多一个少一个，看这里一眼就发现。
              </div>
            </div>
          </div>

          <div class="plm-card" style="margin-top: 14px">
            <div class="plm-card-head">
              <h3 class="plm-card-title">段（按序拼接）</h3>
              <span class="plm-field-tag">{{ segments.length }} 段</span>
            </div>
            <div class="plm-card-body plm-card-body--flush">
              <el-table :data="segments" size="small" style="width: 100%">
                <el-table-column label="序" width="60">
                  <template #default="{ row }"><span class="plm-mono plm-dim">{{ row.sortOrder }}</span></template>
                </el-table-column>
                <el-table-column label="类型" width="120">
                  <template #default="{ row }">
                    <el-tag size="small" effect="plain">{{ segLabel(row.segmentType) }}</el-tag>
                  </template>
                </el-table-column>
                <el-table-column label="取值" min-width="180">
                  <template #default="{ row }">
                    <span v-if="row.segmentType === 'SERIAL'" class="plm-mono">
                      宽度 {{ row.serialLength || 1 }} · 起始 {{ row.serialStart }}
                    </span>
                    <span v-else-if="row.fixedValue !== null && row.fixedValue !== ''" class="plm-mono">{{ row.fixedValue }}</span>
                    <span v-else-if="row.dateFormat" class="plm-mono">{{ row.dateFormat }}</span>
                    <span v-else class="plm-dim">运行时决定</span>
                  </template>
                </el-table-column>
                <el-table-column label="当前游标" width="110">
                  <template #default="{ row }">
                    <span v-if="row.segmentType === 'SERIAL'" class="plm-mono plm-dim">{{ row.currentValue }}</span>
                    <span v-else class="plm-dim">—</span>
                  </template>
                </el-table-column>
                <el-table-column label="重置" width="100">
                  <template #default="{ row }"><span class="plm-dim">{{ row.resetPolicy || 'NEVER' }}</span></template>
                </el-table-column>
                <el-table-column label="操作" width="120" fixed="right">
                  <template #default="{ row }">
                    <el-button link size="small" @click="openEditSeg(row)">编辑</el-button>
                    <el-button link size="small" type="danger" @click="removeSeg(row)">删除</el-button>
                  </template>
                </el-table-column>
                <template #empty>
                  <div class="plm-empty">还没有段。加一个 CONST（如 PART）+ 分隔 + 流水段试试。</div>
                </template>
              </el-table>
            </div>
          </div>
        </template>
      </el-col>
    </el-row>

    <!-- 规则 -->
    <el-dialog v-model="ruleDialog" :title="ruleEditingId ? '编辑编码规则' : '新建编码规则'" width="480px" append-to-body>
      <el-form label-width="100px" @submit.prevent>
        <el-form-item label="规则编码" required>
          <el-input v-model="ruleForm.ruleCode" :disabled="!!ruleEditingId" placeholder="如 PART_NUMBER" maxlength="50" />
          <div v-if="ruleEditingId" class="plm-dim" style="font-size: 11.5px; margin-top: 4px">编码创建后不可改</div>
        </el-form-item>
        <el-form-item label="名称"><el-input v-model="ruleForm.name" maxlength="100" /></el-form-item>
        <el-form-item label="适用类型">
          <el-input v-model="ruleForm.applicableType" placeholder="留空 = 通用；如 PART" maxlength="50" />
        </el-form-item>
        <el-form-item label="启用"><el-switch v-model="ruleForm.enabled" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ruleDialog = false">取消</el-button>
        <el-button type="primary" :loading="ruleSaving" @click="submitRule">确定</el-button>
      </template>
    </el-dialog>

    <!-- 段 -->
    <el-dialog v-model="segDialog" :title="segEditingId ? '编辑段' : '新增段'" width="480px" append-to-body>
      <el-form label-width="100px" @submit.prevent>
        <el-form-item label="段类型" required>
          <el-select v-model="segForm.segmentType" style="width: 100%">
            <el-option v-for="t in SEGMENT_TYPES" :key="t.value" :label="`${t.label} —— ${t.hint}`" :value="t.value" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="segForm.segmentType === 'CONST' || segForm.segmentType === 'SEPARATOR'" label="字面值">
          <el-input v-model="segForm.fixedValue" :placeholder="segForm.segmentType === 'SEPARATOR' ? '如 -' : '如 PART'" maxlength="100" />
        </el-form-item>
        <el-form-item v-if="['YEAR', 'MONTH', 'DAY'].includes(segForm.segmentType)" label="日期格式">
          <el-input v-model="segForm.dateFormat" placeholder="如 yyyy / MM / dd" maxlength="20" />
        </el-form-item>
        <el-form-item v-if="['SERIAL', 'SEQ_OF_TYPE'].includes(segForm.segmentType)" label="补零宽度">
          <el-input-number v-model="segForm.serialLength" :min="1" :max="12" controls-position="right" style="width: 160px" />
        </el-form-item>
        <el-form-item v-if="['SERIAL', 'SEQ_OF_TYPE'].includes(segForm.segmentType)" label="起始值">
          <el-input-number v-model="segForm.serialStart" :min="0" controls-position="right" style="width: 160px" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="segForm.sortOrder" :min="0" :max="9999" controls-position="right" style="width: 160px" />
        </el-form-item>
      </el-form>
      <el-alert
        type="info" :closable="false" show-icon
        title="流水段的「当前游标」不在界面上改 —— 它是发号的进度，改它等于手动拨号，会让两个物料拿到同一个编码。"
      />
      <template #footer>
        <el-button @click="segDialog = false">取消</el-button>
        <el-button type="primary" :loading="segSaving" @click="submitSeg">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.plm-nr-item { padding: 9px 12px; border-radius: var(--plm-radius-sm); cursor: pointer; transition: background 0.12s; }
.plm-nr-item:hover { background: var(--plm-bg-subtle); }
.plm-nr-item--active { background: var(--plm-primary-soft); }
.plm-nr-name { font-size: 13px; color: var(--plm-text-1); }
.plm-nr-code { margin-top: 2px; font-size: 11.5px; color: var(--plm-text-3); }
.plm-dim { color: var(--plm-text-3); }
.plm-preview { display: flex; align-items: center; gap: 10px; }
.plm-preview-code {
  font-size: 20px; font-weight: 600; letter-spacing: 1px;
  color: var(--plm-primary); padding: 4px 12px;
  background: var(--plm-primary-soft); border-radius: var(--plm-radius-sm);
}
</style>
