<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { processApi, stdOperationApi } from '@/api'
import { toastError } from '@/api/request'
import EmptyState from '@/components/EmptyState.vue'
import PartPicker from '@/views/bom/components/PartPicker.vue'
import OpResourcePanel from './OpResourcePanel.vue'
import {
  ITEM_ROLE, OP_TYPE, ROUTE_TYPE,
  fmtMin, fmtQty, fmtRate, fmtTime, itemRoleLabel, opTypeLabel, routeStateLabel, routeTypeLabel, siteLabel
} from '@/utils/labels'
import { statusOf } from '@/utils/status'

/**
 * 工艺路线详情 —— 三层结构的主工作面（docs/31 UC-PR-02/03/04）。
 *
 * <p>★ 三条不能在界面上含糊的口径：
 *
 * <p>1) <b>只有「编制中」可改</b>。发布之后的路线是车间正在执行的制造依据，
 *      后台改一刀，纸质文件与实际执行就对不上，审计上无法交代。
 *      所以这里不是"禁用几个按钮"就够了 —— 后端每个写方法都各判一次。
 *
 * <p>2) <b>损耗率与净用量分开</b>。折进数量之后，"2 个"里有多少是报废余量
 *      就再也拆不出来了：采购按折后买、工艺按折前算，两边永远对不上账。
 *      所以界面上是两个格子，不是合并后的一个数。
 *
 * <p>3) <b>单件工时 Tc 是算出来的</b>（Tc = Tp + Te/n），界面上写成只读，
 *      不让人输。存成列的话，"改了批量忘了改 Tc"会长期躺在库里。
 */
const route = useRoute()
const router = useRouter()

const routeCode = computed(() => String(route.params.routeCode || ''))
const detail = ref(null)
const loading = ref(false)
const activeOpId = ref('')

const operations = computed(() => detail.value?.operations || [])
const editable = computed(() => detail.value?.stateCode === 'INWORK')

const activeOp = computed(
  () => operations.value.find((o) => String(o.id) === String(activeOpId.value)) || null
)

async function load() {
  if (!routeCode.value) return
  loading.value = true
  try {
    detail.value = await processApi.detail(routeCode.value)
    const ops = detail.value?.operations || []
    if (!ops.some((o) => String(o.id) === String(activeOpId.value))) {
      activeOpId.value = ops.length ? String(ops[0].id) : ''
    }
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

watch(routeCode, load)
onMounted(load)

// ---------------- 工序 ----------------
const opDlg = ref(false)
const opBusy = ref(false)

function blankOp() {
  return {
    id: '',
    opNo: '', opName: '', opType: 'MACHINING', workCenterCode: '',
    setupTimeMin: 0, runTimeMin: 0, batchSize: 1,
    isKeyOp: false, isInspectionOp: false, sourcePartId: null, outPartId: null, remark: ''
  }
}
const opForm = ref(blankOp())

function openOpCreate() {
  opForm.value = blankOp()
  opDlg.value = true
}

function openOpEdit(op) {
  opForm.value = {
    id: String(op.id),
    opNo: op.opNo ?? '',
    opName: op.opName ?? '',
    opType: op.opType ?? 'MACHINING',
    workCenterCode: op.workCenterCode ?? '',
    setupTimeMin: op.setupTimeMin ?? 0,
    runTimeMin: op.runTimeMin ?? 0,
    batchSize: op.batchSize ?? 1,
    isKeyOp: !!op.isKeyOp,
    isInspectionOp: !!op.isInspectionOp,
    sourcePartId: op.sourcePartId ?? null,
    outPartId: op.outPartId ?? null,
    remark: op.remark ?? ''
  }
  opDlg.value = true
}

/** 外协工序的工时是硬要求：外协周期最长，不填会让排产凭空少几天 */
const needTime = computed(() => opForm.value.opType === 'OUTSOURCE')
const timeMissing = computed(
  () => needTime.value && Number(opForm.value.runTimeMin || 0) <= 0 && Number(opForm.value.setupTimeMin || 0) <= 0
)

async function submitOp() {
  if (!opForm.value.opNo?.trim() || !opForm.value.opName?.trim()) {
    ElMessage.warning('工序号与工序名称都要填')
    return
  }
  if (timeMissing.value) {
    ElMessage.warning('外协工序必须填工时（准终时间或单件时间）')
    return
  }
  opBusy.value = true
  try {
    const payload = {
      opNo: opForm.value.opNo.trim(),
      opName: opForm.value.opName.trim(),
      opType: opForm.value.opType,
      workCenterCode: opForm.value.workCenterCode?.trim() || null,
      setupTimeMin: opForm.value.setupTimeMin ?? 0,
      runTimeMin: opForm.value.runTimeMin ?? 0,
      batchSize: opForm.value.batchSize ?? 1,
      isKeyOp: !!opForm.value.isKeyOp,
      isInspectionOp: !!opForm.value.isInspectionOp,
      sourcePartId: opForm.value.sourcePartId || null,
      outPartId: opForm.value.outPartId || null,
      remark: opForm.value.remark?.trim() || null
    }
    if (opForm.value.id) {
      await processApi.updateOperation(routeCode.value, opForm.value.id, payload)
    } else {
      await processApi.addOperation(routeCode.value, payload)
    }
    ElMessage.success('已保存')
    opDlg.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    opBusy.value = false
  }
}

async function onOpDelete(op) {
  try {
    await ElMessageBox.confirm(
      `删除工序「${op.opNo} ${op.opName}」—— 它下面的 ${(op.steps || []).length} 个工步和 ` +
      `${(op.lines || []).length} 条 PBOM 行会一起作废（后端级联软删，不留孤儿）。`,
      '删除工序', { type: 'warning' }
    )
  } catch { return }
  try {
    await processApi.deleteOperation(routeCode.value, op.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    toastError(e)
  }
}

// ---------------- 从标准工序库插入（值拷贝：拷完即断开，模板后续修改不影响本路线） ----------------

const stdDlg = ref(false)
const stdRows = ref([])
const stdLoading = ref(false)
const stdKeyword = ref('')
const stdOpNo = ref('')            // 留空 = 自动分配（当前最大号 + 10）
const stdBusy = ref('')

async function openStdPicker() {
  stdDlg.value = true
  stdOpNo.value = ''
  await loadStd()
}

async function loadStd() {
  stdLoading.value = true
  try {
    stdRows.value = await stdOperationApi.all({ keyword: stdKeyword.value || undefined })
  } catch (e) {
    toastError(e)
  } finally {
    stdLoading.value = false
  }
}

async function insertStd(row) {
  stdBusy.value = 'insert-' + row.id
  try {
    const r = await processApi.addOperationFromStd(
      routeCode.value, row.id, stdOpNo.value?.trim() || undefined)
    ElMessage.success(`已插入为工序 ${r?.opNo ?? ''}（来自标准工序 ${row.opCode}）`)
    stdDlg.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    stdBusy.value = ''
  }
}

// ---------------- 工步 ----------------
const stepDlg = ref(false)
const stepBusy = ref(false)
const stepForm = ref(blankStep())

function blankStep() {
  return { id: '', stepNo: '', stepText: '', paramJson: '', toolCode: '', gaugeCode: '' }
}

function openStepCreate() {
  if (!activeOp.value) return ElMessage.warning('先在左侧选一道工序')
  stepForm.value = blankStep()
  stepDlg.value = true
}

function openStepEdit(s) {
  stepForm.value = {
    id: String(s.id),
    stepNo: s.stepNo ?? '',
    stepText: s.stepText ?? '',
    paramJson: s.paramJson ?? '',
    toolCode: s.toolCode ?? '',
    gaugeCode: s.gaugeCode ?? ''
  }
  stepDlg.value = true
}

async function submitStep() {
  if (!stepForm.value.stepNo?.trim()) {
    ElMessage.warning('工步号要填')
    return
  }
  if (stepForm.value.paramJson?.trim()) {
    try {
      JSON.parse(stepForm.value.paramJson)
    } catch {
      ElMessage.warning('工艺参数不是合法 JSON，形如 {"转速":800,"切深":0.5}')
      return
    }
  }
  stepBusy.value = true
  try {
    const payload = {
      stepNo: stepForm.value.stepNo.trim(),
      stepText: stepForm.value.stepText?.trim() || null,
      paramJson: stepForm.value.paramJson?.trim() || null,
      toolCode: stepForm.value.toolCode?.trim() || null,
      gaugeCode: stepForm.value.gaugeCode?.trim() || null
    }
    if (stepForm.value.id) {
      await processApi.updateStep(routeCode.value, stepForm.value.id, payload)
    } else {
      await processApi.addStep(routeCode.value, activeOp.value.id, payload)
    }
    ElMessage.success('已保存')
    stepDlg.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    stepBusy.value = false
  }
}

async function onStepDelete(s) {
  try {
    await processApi.deleteStep(routeCode.value, s.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    toastError(e)
  }
}

// ---------------- PBOM 行 ----------------
const lineDlg = ref(false)
const lineBusy = ref(false)
const lineForm = ref(blankLine())

function blankLine() {
  return {
    id: '', lineNumber: '', childPartId: null, childRevisionId: null,
    quantity: 1, unit: '', scrapRate: 0, itemRole: 'NORMAL', findNumber: '', remark: ''
  }
}

function openLineCreate() {
  if (!activeOp.value) return ElMessage.warning('先在左侧选一道工序 —— PBOM 行挂工序')
  lineForm.value = blankLine()
  lineDlg.value = true
}

function openLineEdit(l) {
  lineForm.value = {
    id: String(l.id),
    lineNumber: l.lineNumber ?? '',
    childPartId: l.childPartId ?? null,
    childRevisionId: l.childRevisionId ?? null,
    quantity: l.quantity ?? 1,
    unit: l.unit ?? '',
    scrapRate: l.scrapRate ?? 0,
    itemRole: l.itemRole ?? 'NORMAL',
    findNumber: l.findNumber ?? '',
    remark: l.remark ?? ''
  }
  lineDlg.value = true
}

/** 子件选出来后把单位带过来，省一次手输也少一次单位写错 */
function onChildPicked(row) {
  if (row && !lineForm.value.unit && row.unit) lineForm.value.unit = row.unit
}

const scrapInvalid = computed(() => {
  const n = Number(lineForm.value.scrapRate ?? 0)
  return Number.isNaN(n) || n < 0 || n > 1
})

async function submitLine() {
  if (!lineForm.value.childPartId) {
    ElMessage.warning('先选子件物料')
    return
  }
  if (scrapInvalid.value) {
    ElMessage.warning('损耗率必须在 0~1 之间（3% 填 0.03）')
    return
  }
  lineBusy.value = true
  try {
    const payload = {
      operationId: activeOp.value?.id ?? (lineForm.value.id ? null : null),
      lineNumber: lineForm.value.lineNumber?.trim() || null,
      childPartId: lineForm.value.childPartId,
      childRevisionId: lineForm.value.childRevisionId || null,
      quantity: lineForm.value.quantity ?? 1,
      unit: lineForm.value.unit?.trim() || null,
      scrapRate: lineForm.value.scrapRate ?? 0,
      itemRole: lineForm.value.itemRole || 'NORMAL',
      findNumber: lineForm.value.findNumber?.trim() || null,
      remark: lineForm.value.remark?.trim() || null
    }
    if (!payload.operationId) {
      // 编辑态：operationId 从原行继承，后端按 lineId 定位；这里不需要改挂工序
      delete payload.operationId
    }
    if (lineForm.value.id) {
      await processApi.updateLine(routeCode.value, lineForm.value.id, payload)
    } else {
      await processApi.addLine(routeCode.value, payload)
    }
    ElMessage.success('已保存')
    lineDlg.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    lineBusy.value = false
  }
}

async function onLineDelete(l) {
  try {
    await processApi.deleteLine(routeCode.value, l.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    toastError(e)
  }
}

// ---------------- 状态流转 ----------------
const transDlg = ref(false)
const transOptions = ref([])
const transLoading = ref(false)
const transBusy = ref(false)

async function openTransition() {
  transOptions.value = []
  transDlg.value = true
  transLoading.value = true
  try {
    transOptions.value = (await processApi.transitions(detail.value?.stateCode)) || []
  } catch (e) {
    toastError(e)
  } finally {
    transLoading.value = false
  }
}

async function doTransition(opt) {
  transBusy.value = true
  try {
    await processApi.transition(routeCode.value, opt.toState)
    ElMessage.success(`已流转到「${opt.toStateName}」`)
    transDlg.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    transBusy.value = false
  }
}

// ---------------- 表头改名（只有编制中可改） ----------------
const renameDlg = ref(false)
const renameBusy = ref(false)
const renameForm = ref({ routeName: '', remark: '' })

function openRename() {
  renameForm.value = { routeName: detail.value?.routeName || '', remark: detail.value?.remark || '' }
  renameDlg.value = true
}

async function submitRename() {
  renameBusy.value = true
  try {
    await processApi.update(routeCode.value, {
      routeName: renameForm.value.routeName?.trim() || null,
      remark: renameForm.value.remark?.trim() || null
    })
    ElMessage.success('已保存')
    renameDlg.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    renameBusy.value = false
  }
}
</script>

<template>
  <div class="plm-page" data-test="process-route-detail">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">
          <span class="plm-mono">{{ detail?.routeCode || '…' }}</span>
          <el-tag v-if="detail" :type="statusOf('lifecycle', detail.stateCode).tag" size="small" class="plm-tag-gap">
            {{ routeStateLabel(detail.stateCode) }}
          </el-tag>
        </h2>
        <p class="plm-page-desc">
          {{ detail?.routeName }}
          <template v-if="detail">
            <span class="plm-dim">
              · {{ detail.partNumber }} {{ detail.partName }}（{{ detail.partRevision }} 版）
              · {{ routeTypeLabel(detail.routeType) }} · 站点 {{ siteLabel(detail.siteCode) }}
              · 路线版本 {{ detail.versionLabel }}
            </span>
          </template>
        </p>
      </div>
      <div>
        <el-button v-if="editable" @click="openRename">改名 / 备注</el-button>
        <el-button @click="openTransition">状态流转</el-button>
        <el-button @click="router.push({ name: 'process-transform', query: { routeCode: routeCode } })">
          EBOM → PBOM
        </el-button>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-if="!editable" class="plm-notice plm-notice--warning">
      <el-icon><Lock /></el-icon>
      <span>
        这条路线当前是「{{ routeStateLabel(detail?.stateCode) }}」，<b>结构只读</b>。
        要改就走状态流转退回到「编制中」，或在变更单里升路线版本 ——
        制造依据一旦发布，就不能在不留痕的情况下被改。
      </span>
    </div>

    <div class="pr-cols">
      <!-- 左：工序 -->
      <div class="plm-card">
        <div class="plm-card-head">
          <h3 class="plm-card-title">工序（{{ operations.length }}）</h3>
          <div class="plm-flex" style="gap: 8px">
            <el-button v-if="editable" size="small" @click="openStdPicker">从标准工序库插入</el-button>
            <el-button v-if="editable" size="small" type="primary" @click="openOpCreate">加工序</el-button>
          </div>
        </div>
        <div class="plm-card-body plm-card-body--flush">
          <el-table :data="operations" v-loading="loading" border size="small" highlight-current-row
                    @current-change="(r) => r && (activeOpId = String(r.id))">
            <el-table-column prop="opNo" label="工序号" width="80">
              <template #default="{ row }"><span class="plm-cell-code">{{ row.opNo }}</span></template>
            </el-table-column>
            <el-table-column prop="opName" label="工序名称" min-width="140" show-overflow-tooltip />
            <el-table-column label="类型" width="90">
              <template #default="{ row }">{{ opTypeLabel(row.opType) }}</template>
            </el-table-column>
            <el-table-column prop="workCenterCode" label="工作中心" width="120" show-overflow-tooltip />
            <el-table-column label="Te/Tp" width="110" align="right">
              <template #default="{ row }">
                <span class="plm-mono">{{ fmtMin(row.setupTimeMin) }} / {{ fmtMin(row.runTimeMin) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="×n" width="56" align="right">
              <template #default="{ row }">{{ row.batchSize ?? 1 }}</template>
            </el-table-column>
            <el-table-column label="Tc" width="80" align="right">
              <template #default="{ row }"><b class="plm-mono">{{ fmtMin(row.tcMin) }}</b></template>
            </el-table-column>
            <el-table-column label="标记" width="90">
              <template #default="{ row }">
                <el-tag v-if="row.isKeyOp" size="small" type="danger">关键</el-tag>
                <el-tag v-if="row.isInspectionOp" size="small" type="warning">检验</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="110" fixed="right">
              <template #default="{ row }">
                <el-button link size="small" :disabled="!editable" @click="openOpEdit(row)">编辑</el-button>
                <el-button link size="small" type="danger" :disabled="!editable" @click="onOpDelete(row)">
                  删除
                </el-button>
              </template>
            </el-table-column>
            <template #empty>
              <EmptyState title="还没有工序" hint="加工序时工序号留间隔（10/20/30），方便以后插站" />
            </template>
          </el-table>
        </div>
      </div>

      <!-- 右：工步 + PBOM 行 -->
      <div class="pr-right">
        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">
              工步<template v-if="activeOp"> · {{ activeOp.opNo }}</template>
              （{{ (activeOp?.steps || []).length }}）
            </h3>
            <el-button v-if="editable && activeOp" size="small" type="primary" @click="openStepCreate">
              加工步
            </el-button>
          </div>
          <div class="plm-card-body plm-card-body--flush">
            <p v-if="!activeOp" class="plm-empty">在左侧选一道工序</p>
            <el-table v-else :data="activeOp.steps" border size="small" max-height="220">
              <el-table-column prop="stepNo" label="步号" width="70" />
              <el-table-column prop="stepText" label="作业内容" min-width="220" show-overflow-tooltip />
              <el-table-column prop="toolCode" label="工装" width="110" show-overflow-tooltip />
              <el-table-column prop="gaugeCode" label="量具" width="110" show-overflow-tooltip />
              <el-table-column label="操作" width="110">
                <template #default="{ row }">
                  <el-button link size="small" :disabled="!editable" @click="openStepEdit(row)">编辑</el-button>
                  <el-button link size="small" type="danger" :disabled="!editable" @click="onStepDelete(row)">
                    删除
                  </el-button>
                </template>
              </el-table-column>
              <template #empty>
                <EmptyState title="这道工序还没编工步" hint="工步是现场作业指导的正文，按动作顺序编号" />
              </template>
            </el-table>
          </div>
        </div>

        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">
              PBOM 行<template v-if="activeOp"> · {{ activeOp.opNo }}</template>
              （{{ (activeOp?.lines || []).length }}）
            </h3>
            <el-button v-if="editable && activeOp" size="small" type="primary" @click="openLineCreate">
              挂物料
            </el-button>
          </div>
          <div class="plm-card-body plm-card-body--flush">
            <p v-if="!activeOp" class="plm-empty">在左侧选一道工序</p>
            <el-table v-else :data="activeOp.lines" border size="small" max-height="260">
              <el-table-column prop="lineNumber" label="行号" width="70" />
              <el-table-column prop="childPartNumber" label="子件编码" width="150" />
              <el-table-column prop="childPartName" label="名称" min-width="160" show-overflow-tooltip />
              <el-table-column label="净用量" width="90" align="right">
                <template #default="{ row }"><span class="plm-mono">{{ fmtQty(row.quantity) }}</span></template>
              </el-table-column>
              <el-table-column prop="unit" label="单位" width="60" />
              <el-table-column label="损耗" width="80" align="right">
                <template #default="{ row }"><span class="plm-mono">{{ fmtRate(row.scrapRate) }}</span></template>
              </el-table-column>
              <el-table-column label="角色" width="90">
                <template #default="{ row }">{{ itemRoleLabel(row.itemRole) }}</template>
              </el-table-column>
              <el-table-column prop="findNumber" label="位号" width="110" show-overflow-tooltip />
              <el-table-column label="操作" width="110">
                <template #default="{ row }">
                  <el-button link size="small" :disabled="!editable" @click="openLineEdit(row)">编辑</el-button>
                  <el-button link size="small" type="danger" :disabled="!editable" @click="onLineDelete(row)">
                    删除
                  </el-button>
                </template>
              </el-table-column>
              <template #empty>
                <EmptyState title="这道工序还没挂物料" hint="PBOM 行挂工序，同一个件可以在多道工序各投一次" />
              </template>
            </el-table>
          </div>
        </div>
      </div>
    </div>

    <OpResourcePanel v-if="detail?.id" :route-id="String(detail.id)" :operations="operations" :editable="editable" style="margin-top: 16px" />

    <!-- 工序表单 -->
    <el-dialog v-model="opDlg" :title="opForm.id ? '编辑工序' : '新增工序'" width="620px">
      <el-form label-width="112px" size="small">
        <el-form-item label="工序号" required>
          <el-input v-model="opForm.opNo" placeholder="10 / 20 / 30，留间隔便于插站" />
        </el-form-item>
        <el-form-item label="工序名称" required>
          <el-input v-model="opForm.opName" placeholder="如 粗铣底面" />
        </el-form-item>
        <el-form-item label="工序类型">
          <el-select v-model="opForm.opType" style="width: 100%">
            <el-option v-for="(v, k) in OP_TYPE" :key="k" :label="v" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item label="准终时间 Te">
          <el-input-number v-model="opForm.setupTimeMin" :min="0" :precision="2" :step="1" />
          <span class="plm-dim" style="margin-left: 8px">分钟 · 一批一次</span>
        </el-form-item>
        <el-form-item label="单件时间 Tp">
          <el-input-number v-model="opForm.runTimeMin" :min="0" :precision="2" :step="1" />
          <span class="plm-dim" style="margin-left: 8px">分钟 · 一件一次</span>
        </el-form-item>
        <el-form-item label="摊派批量 n">
          <el-input-number v-model="opForm.batchSize" :min="1" :step="1" />
          <span class="plm-dim" style="margin-left: 8px">Tc = Tp + Te / n（算出来的，不存）</span>
        </el-form-item>
        <el-form-item v-if="needTime && timeMissing" label="">
          <span class="plm-danger-text" style="font-size: 12px">
            外协工序必须填工时 —— 外协是周期最长环节，不填会让排产凭空少几天
          </span>
        </el-form-item>
        <el-form-item label="工作中心编码">
          <el-input v-model="opForm.workCenterCode" placeholder="主数据在 ERP/MES，这里只存引用" />
        </el-form-item>
        <el-form-item label="标记">
          <el-checkbox v-model="opForm.isKeyOp" label="关键工序" />
          <el-checkbox v-model="opForm.isInspectionOp" label="检验工序" style="margin-left: 12px" />
        </el-form-item>
        <el-form-item label="投料 / 产出">
          <div style="display: flex; gap: 8px; width: 100%">
            <PartPicker v-model="opForm.sourcePartId" placeholder="投什么料（可空）" @change="onChildPicked" />
            <PartPicker v-model="opForm.outPartId" placeholder="产出什么（工艺件在此产生，可空）" />
          </div>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="opForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="opDlg = false">取消</el-button>
        <el-button type="primary" :loading="opBusy" @click="submitOp">保存</el-button>
      </template>
    </el-dialog>

    <!-- 从标准工序库插入：值拷贝（拷完即断开），工序号留空自动分配 -->
    <el-dialog v-model="stdDlg" title="从标准工序库插入" width="720px">
      <p class="plm-dim" style="margin: 0 0 10px">
        插入为<b>值拷贝</b>：拷完即与模板断开，模板后续修改不影响本路线；
        追溯记在工序备注（「来自标准工序 GX-XXX」）。工序号留空 = 自动分配（当前最大号 + 10）。
      </p>
      <div class="plm-flex" style="gap: 8px; margin-bottom: 10px">
        <el-input
          v-model="stdKeyword"
          placeholder="编码 / 名称"
          clearable
          style="width: 200px"
          @keyup.enter="loadStd"
          @clear="loadStd"
        />
        <el-button @click="loadStd">查询</el-button>
        <el-input v-model="stdOpNo" placeholder="工序号（留空自动分配）" style="width: 180px; margin-left: auto" />
      </div>
      <el-table v-loading="stdLoading" :data="stdRows" border size="small" max-height="340">
        <el-table-column prop="opCode" label="编码" width="100">
          <template #default="{ row }"><span class="plm-cell-code">{{ row.opCode }}</span></template>
        </el-table-column>
        <el-table-column prop="opName" label="名称" min-width="120" show-overflow-tooltip />
        <el-table-column label="类型" width="80">
          <template #default="{ row }">{{ row.opTypeLabel || opTypeLabel(row.opType) }}</template>
        </el-table-column>
        <el-table-column prop="workCenterCode" label="工作中心" width="100" show-overflow-tooltip>
          <template #default="{ row }">{{ row.workCenterCode || '—' }}</template>
        </el-table-column>
        <el-table-column label="Te/Tp" width="100" align="right">
          <template #default="{ row }">
            <span class="plm-mono">{{ fmtMin(row.setupTimeMin) }} / {{ fmtMin(row.runTimeMin) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="标记" width="90">
          <template #default="{ row }">
            <el-tag v-if="row.isKeyOp" size="small" type="danger">关键</el-tag>
            <el-tag v-if="row.isInspectionOp" size="small" type="warning">检验</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="80" fixed="right">
          <template #default="{ row }">
            <el-button
              link
              size="small"
              type="primary"
              :loading="stdBusy === 'insert-' + row.id"
              @click="insertStd(row)"
            >
              插入
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState title="没有匹配的标准工序"
                      hint="先在「工艺 → 工序与工作中心」维护标准工序库" />
        </template>
      </el-table>
    </el-dialog>

    <!-- 工步表单 -->
    <el-dialog v-model="stepDlg" :title="stepForm.id ? '编辑工步' : '新增工步'" width="620px">
      <el-form label-width="112px" size="small">
        <el-form-item label="工步号" required>
          <el-input v-model="stepForm.stepNo" placeholder="1 / 2 / 3，按动作顺序" />
        </el-form-item>
        <el-form-item label="作业内容">
          <el-input v-model="stepForm.stepText" type="textarea" :rows="3"
                    placeholder="现场作业指导正文，如：以底面定位，粗铣上平面，留 0.5mm 余量" />
        </el-form-item>
        <el-form-item label="工艺参数">
          <el-input v-model="stepForm.paramJson" type="textarea" :rows="2"
                    placeholder='JSON，如 {"转速":800,"进给":120,"切深":0.5}' />
        </el-form-item>
        <el-form-item label="工装编码">
          <el-input v-model="stepForm.toolCode" placeholder="只存引用，不校验 —— 工装库在 MES" />
        </el-form-item>
        <el-form-item label="量具编码">
          <el-input v-model="stepForm.gaugeCode" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="stepDlg = false">取消</el-button>
        <el-button type="primary" :loading="stepBusy" @click="submitStep">保存</el-button>
      </template>
    </el-dialog>

    <!-- PBOM 行表单 -->
    <el-dialog v-model="lineDlg" :title="lineForm.id ? '编辑 PBOM 行' : '新增 PBOM 行'" width="620px">
      <div class="plm-notice plm-notice--info" style="margin-bottom: 14px">
        <el-icon><InfoFilled /></el-icon>
        <span>
          行挂在<b>工序</b>上。子件必须是<b>已发布</b>状态，否则后端拒绝（30039）；
          损耗率单独一格，不要折进用量。
        </span>
      </div>
      <el-form label-width="112px" size="small">
        <el-form-item label="子件物料" required>
          <PartPicker v-model="lineForm.childPartId" placeholder="搜索已发布的物料" @change="onChildPicked" />
        </el-form-item>
        <el-form-item label="行号">
          <el-input v-model="lineForm.lineNumber" placeholder="留空 = 自动取下一个" />
        </el-form-item>
        <el-form-item label="净用量" required>
          <el-input-number v-model="lineForm.quantity" :min="0" :precision="3" :step="1" />
        </el-form-item>
        <el-form-item label="单位">
          <el-input v-model="lineForm.unit" placeholder="如 件 / kg / m" />
        </el-form-item>
        <el-form-item label="损耗率">
          <el-input-number v-model="lineForm.scrapRate" :min="0" :max="1" :precision="4" :step="0.01" />
          <span class="plm-dim" style="margin-left: 8px">0~1，3% 填 0.03</span>
        </el-form-item>
        <el-form-item label="行角色">
          <el-select v-model="lineForm.itemRole" style="width: 100%">
            <el-option v-for="(v, k) in ITEM_ROLE" :key="k" :label="v" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item label="位号">
          <el-input v-model="lineForm.findNumber" placeholder="如 R1,R2 / 件号标注" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="lineForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="lineDlg = false">取消</el-button>
        <el-button type="primary" :loading="lineBusy" @click="submitLine">保存</el-button>
      </template>
    </el-dialog>

    <!-- 改名 -->
    <el-dialog v-model="renameDlg" title="路线改名 / 备注" width="520px">
      <el-form label-width="88px" size="small">
        <el-form-item label="路线名称">
          <el-input v-model="renameForm.routeName" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="renameForm.remark" type="textarea" :rows="3" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="renameDlg = false">取消</el-button>
        <el-button type="primary" :loading="renameBusy" @click="submitRename">保存</el-button>
      </template>
    </el-dialog>

    <!-- 流转 -->
    <el-dialog v-model="transDlg" :title="`状态流转 · ${detail?.routeCode || ''}`" width="480px">
      <p class="plm-dim" style="margin-top: 0">
        当前状态：<el-tag size="small" :type="statusOf('lifecycle', detail?.stateCode).tag">
          {{ routeStateLabel(detail?.stateCode) }}
        </el-tag>
      </p>
      <div v-loading="transLoading">
        <div v-for="opt in transOptions" :key="opt.toState" class="pr-row">
          <span>
            <b>{{ opt.toStateName }}</b>
            <span class="plm-dim"> · {{ opt.toState }}</span>
          </span>
          <el-button size="small"
                     :type="opt.toState === 'OBSOLETE' || opt.toState === 'ARCHIVED' ? 'danger' : 'primary'"
                     :loading="transBusy" @click="doTransition(opt)">
            {{ opt.transitionType === 'DEMOTE' ? '退回' : '流转' }}
          </el-button>
        </div>
        <el-empty v-if="!transLoading && !transOptions.length" description="当前状态下没有可用的流转路径" />
      </div>
      <template #footer>
        <el-button @click="transDlg = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.pr-cols {
  display: flex;
  gap: var(--plm-space-4);
  align-items: flex-start;
}
.pr-cols > .plm-card {
  flex: 1 1 46%;
  min-width: 420px;
}
.pr-right {
  flex: 1 1 54%;
  min-width: 420px;
  display: flex;
  flex-direction: column;
  gap: var(--plm-space-4);
}
.pr-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 9px 12px;
  border: 1px solid var(--plm-border);
  border-radius: var(--plm-radius-sm);
  margin-bottom: 8px;
}
</style>
