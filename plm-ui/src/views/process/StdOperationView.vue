<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { metaApi, stdOperationApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * 标准工序库（md_std_operation）—— 可复用的工序模板。
 *
 * <p>★ <b>这一页维护的是模板，不是工艺文件</b>：没有状态闸门、没有审批流，
 * 随时可改。"从标准工序库插入"（在工艺路线详情页）把模板<b>值拷贝</b>成路线
 * 的一道工序，拷完即断开 —— 模板以后怎么改，都不影响已落进受控路线的工序；
 * 追溯看工序 remark 的「来自标准工序 GX-XXX」前缀。
 *
 * <p>★ <b>工序类型下拉来自字典</b>（metaApi.dicts('PROCESS_OP_TYPE')），
 * 不是前端硬编码镜像：工序类型是客户业务词汇（V1_62 已放开 is_system，
 * 客户可自行加"喷丸 / 探伤"），镜像会让客户加的类型在下拉里消失。
 *
 * <p>★ <b>外协模板必须填单件工时</b>：与路线工序同一条硬规则 —— 库里能存、
 * 拷出去被闸门拦住的模板是"半成品"。表单里交协类型时 Tp 必填 > 0。
 */
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const busy = ref('')
const query = reactive({ current: 1, size: 20, keyword: '', opType: '' })

const opTypes = ref([])              // [{dictCode, dictLabel}]，来自字典

const dlg = ref(false)
const editing = ref(null)            // null = 新建
const form = ref(emptyForm())
const formEl = ref(null)

function emptyForm() {
  return {
    opCode: '', opName: '', opType: 'MACHINING', workCenterCode: '',
    setupTimeMin: 0, runTimeMin: 0, batchSize: 1,
    isKeyOp: false, isInspectionOp: false, remark: ''
  }
}

async function load() {
  loading.value = true
  try {
    const r = await stdOperationApi.page({
      current: query.current, size: query.size,
      keyword: query.keyword || undefined, opType: query.opType || undefined
    })
    rows.value = r.records || []
    total.value = r.total || 0
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function loadDicts() {
  try {
    const list = await metaApi.dicts('PROCESS_OP_TYPE')
    opTypes.value = (list || []).map((d) => ({ dictCode: d.dictCode, dictLabel: d.dictLabel }))
  } catch (e) {
    toastError(e)
  }
}

function opTypeLabel(code) {
  const hit = opTypes.value.find((t) => t.dictCode === code)
  return hit ? hit.dictLabel : code
}

function openCreate() {
  editing.value = null
  form.value = emptyForm()
  dlg.value = true
}

function openEdit(row) {
  editing.value = row
  form.value = {
    opCode: row.opCode,
    opName: row.opName || '',
    opType: row.opType || 'MACHINING',
    workCenterCode: row.workCenterCode || '',
    setupTimeMin: row.setupTimeMin ?? 0,
    runTimeMin: row.runTimeMin ?? 0,
    batchSize: row.batchSize ?? 1,
    isKeyOp: !!row.isKeyOp,
    isInspectionOp: !!row.isInspectionOp,
    remark: row.remark || ''
  }
  dlg.value = true
}

/**
 * Creates or updates a standard operation. Outsourced ones need a run time because it determines the
 * lead time.
 */
async function submit() {
  if (!form.value.opCode?.trim() || !form.value.opName?.trim()) {
    ElMessage.warning('请填写标准工序编码与名称')
    return
  }
  if (form.value.opType === 'OUTSOURCE' && !(form.value.runTimeMin > 0)) {
    ElMessage.warning('外协类型的标准工序必须填单件时间（外协是周期最长环节，拷进路线也不能空着）')
    return
  }
  busy.value = 'submit'
  try {
    const payload = {
      opCode: form.value.opCode.trim(),
      opName: form.value.opName.trim(),
      opType: form.value.opType,
      workCenterCode: form.value.workCenterCode?.trim() || null,
      setupTimeMin: form.value.setupTimeMin ?? 0,
      runTimeMin: form.value.runTimeMin ?? 0,
      batchSize: form.value.batchSize ?? 1,
      isKeyOp: !!form.value.isKeyOp,
      isInspectionOp: !!form.value.isInspectionOp,
      remark: form.value.remark?.trim() || null
    }
    if (editing.value) {
      await stdOperationApi.update(editing.value.id, payload)
      ElMessage.success('已更新')
    } else {
      await stdOperationApi.create(payload)
      ElMessage.success('已新建')
    }
    dlg.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = ''
  }
}

/** 拷贝语义 ⇒ 没有任何表引用本条，删除即软删，无"被引用拒删" */
async function doRemove(row) {
  try {
    await ElMessageBox.confirm(
      `确定删除标准工序「${row.opCode} · ${row.opName}」？已通过它插入到路线里的工序不受影响（拷贝语义）。`,
      '删除确认',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  busy.value = 'remove-' + row.id
  try {
    await stdOperationApi.remove(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = ''
  }
}

onMounted(() => {
  loadDicts()
  load()
})
</script>

<template>
  <div class="plm-page" data-test="std-op-view">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">标准工序库</h2>
        <PlmPageDesc>
          跨产品复用的工序模板（工时 / 类型 / 标记）。在工艺路线详情页「从标准工序库插入」，
          插入为<b>值拷贝</b> —— 模板后续修改不影响已建路线。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="openCreate">新建标准工序</el-button>
    </div>

    <div class="plm-flex" style="margin-bottom: 12px; gap: 8px">
      <el-input
        v-model="query.keyword"
        placeholder="编码 / 名称"
        clearable
        style="width: 220px"
        @keyup.enter="query.current = 1; load()"
        @clear="query.current = 1; load()"
      />
      <el-select v-model="query.opType" clearable placeholder="工序类型" style="width: 160px" @change="query.current = 1; load()">
        <el-option v-for="t in opTypes" :key="t.dictCode" :label="t.dictLabel" :value="t.dictCode" />
      </el-select>
      <el-button @click="query.current = 1; load()">查询</el-button>
    </div>

    <el-table v-loading="loading" :data="rows" border size="small">
      <template #empty>
        <div class="plm-empty">
          <p>还没有标准工序</p>
          <p class="plm-dim">先把车间里反复出现的那几道（去毛刺 / 清洗 / 终检…）录进来。</p>
        </div>
      </template>

      <el-table-column prop="opCode" label="编码" min-width="120">
        <template #default="{ row }">
          <span class="plm-mono">{{ row.opCode }}</span>
        </template>
      </el-table-column>

      <el-table-column prop="opName" label="工序名称" min-width="150" />

      <el-table-column prop="opType" label="类型" width="90">
        <template #default="{ row }">
          <el-tag size="small">{{ row.opTypeLabel || opTypeLabel(row.opType) }}</el-tag>
        </template>
      </el-table-column>

      <el-table-column prop="workCenterCode" label="工作中心" width="110">
        <template #default="{ row }">{{ row.workCenterCode || '—' }}</template>
      </el-table-column>

      <el-table-column prop="setupTimeMin" label="Te(分)" width="85" align="right" />
      <el-table-column prop="runTimeMin" label="Tp(分)" width="85" align="right" />
      <el-table-column prop="batchSize" label="批量 n" width="80" align="right" />
      <el-table-column prop="tcMin" label="Tc=Tp+Te/n" width="110" align="right">
        <template #default="{ row }">
          <span class="plm-strong">{{ row.tcMin }}</span>
        </template>
      </el-table-column>

      <el-table-column label="标记" width="120">
        <template #default="{ row }">
          <el-tag v-if="row.isKeyOp" size="small" type="danger">关键</el-tag>
          <el-tag v-if="row.isInspectionOp" size="small" type="warning" style="margin-left: 4px">检验</el-tag>
          <span v-if="!row.isKeyOp && !row.isInspectionOp" class="plm-dim">—</span>
        </template>
      </el-table-column>

      <el-table-column prop="remark" label="备注" min-width="140" show-overflow-tooltip>
        <template #default="{ row }">{{ row.remark || '—' }}</template>
      </el-table-column>

      <el-table-column label="操作" width="130" fixed="right">
        <template #default="{ row }">
          <el-button link size="small" @click="openEdit(row)">编辑</el-button>
          <el-button
            link
            size="small"
            type="danger"
            :loading="busy === 'remove-' + row.id"
            @click="doRemove(row)"
          >
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination
      v-model:current-page="query.current"
      v-model:page-size="query.size"
      :total="total"
      layout="total, prev, pager, next"
      style="margin-top: 12px; justify-content: flex-end"
      @current-change="load"
    />

    <el-dialog v-model="dlg" :title="editing ? '编辑标准工序' : '新建标准工序'" width="560">
      <el-form ref="formEl" label-width="110px">
        <el-form-item label="编码" required>
          <el-input v-model="form.opCode" :disabled="!!editing" placeholder="如 GX-QMC（客户自己的编码体系）" />
          <div v-if="editing" class="plm-dim" style="font-size: 12px; margin-top: 4px">
            编码不可修改；要换编码请新建一条
          </div>
        </el-form-item>

        <el-form-item label="工序名称" required>
          <el-input v-model="form.opName" placeholder="如 去毛刺" />
        </el-form-item>

        <el-form-item label="工序类型" required>
          <el-select v-model="form.opType" style="width: 100%">
            <el-option v-for="t in opTypes" :key="t.dictCode" :label="t.dictLabel" :value="t.dictCode" />
          </el-select>
          <div class="plm-dim" style="font-size: 12px; margin-top: 4px">
            类型来自字典 PROCESS_OP_TYPE，可在「基础数据 → 字典」里扩展（如 喷丸 / 探伤）
          </div>
        </el-form-item>

        <el-form-item label="工作中心">
          <el-input v-model="form.workCenterCode" placeholder="编码引用（主数据在 ERP/MES，不校验存在性）" />
        </el-form-item>

        <el-form-item label="准终时间 Te">
          <el-input-number v-model="form.setupTimeMin" :min="0" :max="100000" :precision="2" />
          <span class="plm-dim" style="margin-left: 8px">分钟 / 批</span>
        </el-form-item>

        <el-form-item label="单件时间 Tp" :required="form.opType === 'OUTSOURCE'">
          <el-input-number v-model="form.runTimeMin" :min="0" :max="100000" :precision="2" />
          <span class="plm-dim" style="margin-left: 8px">分钟 / 件</span>
          <div v-if="form.opType === 'OUTSOURCE'" class="plm-dim" style="font-size: 12px">
            外协工序必填且 > 0（外协是周期最长环节，空着会让排产凭空少几天）
          </div>
        </el-form-item>

        <el-form-item label="摊派批量 n">
          <el-input-number v-model="form.batchSize" :min="1" :max="99999" />
          <span class="plm-dim" style="margin-left: 8px">Tc = Tp + Te/n = {{ form.runTimeMin }} + {{ form.setupTimeMin }}/{{ form.batchSize }}</span>
        </el-form-item>

        <el-form-item label="标记">
          <el-checkbox v-model="form.isKeyOp">关键工序</el-checkbox>
          <el-checkbox v-model="form.isInspectionOp">检验工序（MES 报工强控点）</el-checkbox>
        </el-form-item>

        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dlg = false">取消</el-button>
        <el-button type="primary" :loading="busy === 'submit'" @click="submit">
          {{ editing ? '保存' : '新建' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.plm-empty {
  padding: 22px 0;
}
.plm-mono {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
}
.plm-strong {
  font-weight: 600;
}
</style>
