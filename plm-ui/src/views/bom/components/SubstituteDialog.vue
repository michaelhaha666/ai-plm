<script setup>
/**
 * 行的替代料。
 *
 * 后端把三种替代（行级 / 全局 / 成组）收在一张表里，靠 substitute_kind 区分。
 * 这里**只做行级**的增删，另外两种只读展示 —— 因为它们的语义是
 * "整颗件在全球范围内有等价物"和"整组一起换"，维护入口应当放在
 * 物料主数据和成组替代维护里，而不是藏在某一行 BOM 的弹窗里。
 * 但**看到**它们很重要：判断"这行能不能换"必须同时知道这三类。
 */
import { ref, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PartPicker from './PartPicker.vue'
import EffectivityDialog from './EffectivityDialog.vue'
import { bomApi } from '@/api'
import { toastError } from '@/api/request'
import { SUBSTITUTE_KIND, SUBSTITUTE_TYPE, fmtQty } from '@/utils/labels'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  line: { type: Object, default: null },
  /** 结构是否可编辑（已发布则只能看） */
  editable: { type: Boolean, default: true }
})

const emit = defineEmits(['update:modelValue', 'changed'])

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

const loading = ref(false)
const saving = ref(false)
const rows = ref([])
const candidates = ref([])
const formVisible = ref(false)
/** 行级替代件的生效性（UC-EFF-02 AC-2：两个替代件分别在不同日期生效，按日期展开只出现当天那个） */
const effDlg = ref({ visible: false, sub: null })

const form = ref(blank())

function blank() {
  return {
    substitutePartId: null,
    substituteType: 'EQUIVALENT',
    quantity: 1,
    unit: '',
    priority: 10,
    remark: ''
  }
}

function isLineLevel(r) {
  return r.substituteKind === 'LINE' && r.bomLineId === props.line?.lineId
}

async function load() {
  if (!props.line?.lineId) return
  loading.value = true
  try {
    const [mine, cands] = await Promise.all([
      bomApi.lineSubstitutes(props.line.lineId),
      bomApi.substituteCandidates(props.line.lineId).catch(() => [])
    ])
    rows.value = mine || []
    candidates.value = cands || []
  } catch (e) {
    rows.value = []
    toastError(e)
  } finally {
    loading.value = false
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      formVisible.value = false
      form.value = blank()
      load()
    }
  }
)

function openAdd() {
  form.value = blank()
  form.value.quantity = props.line?.quantity ?? 1
  form.value.unit = props.line?.unit || props.line?.childUnit || ''
  formVisible.value = true
}

async function onPick(p) {
  if (p && !form.value.unit) form.value.unit = p.unit || ''
}

async function submit() {
  if (!form.value.substitutePartId) return ElMessage.warning('请选择替代件')
  if (form.value.substitutePartId === props.line?.childPartId) {
    // 后端也能拒，但在界面上先说清更省事：自替代是圈套，
    // 它会通过所有校验、只在配 BOM 时表现为"用量翻倍"
    return ElMessage.warning('替代件不能是被替代件自己')
  }
  saving.value = true
  try {
    await bomApi.saveSubstitute({
      substituteKind: 'LINE',
      bomLineId: props.line.lineId,
      substitutePartId: form.value.substitutePartId,
      substituteType: form.value.substituteType,
      quantity: Number(form.value.quantity),
      unit: form.value.unit || null,
      priority: Number(form.value.priority),
      remark: form.value.remark || null
    })
    ElMessage.success('已保存替代料')
    formVisible.value = false
    await load()
    emit('changed')
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

async function remove(r) {
  try {
    await ElMessageBox.confirm(
      `删除替代件「${r.substitutePartNumber}」？`,
      '删除替代',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await bomApi.deleteSubstitute(r.substituteKind, r.id)
    ElMessage.success('已删除')
    await load()
    emit('changed')
  } catch (e) {
    toastError(e)
  }
}
</script>

<template>
  <el-dialog v-model="visible" title="替代料" width="820px" append-to-body>
    <div v-if="line" class="plm-dim" style="margin-bottom: 12px">
      第 <span class="plm-mono">{{ line.lineNumber }}</span> 行 ·
      <span class="plm-mono">{{ line.partNumber }}</span> {{ line.partName }} ·
      用量 {{ fmtQty(line.quantity) }} {{ line.unit }}
    </div>

    <div class="plm-toolbar" style="margin-bottom: 12px">
      <el-button size="small" type="primary" :disabled="!editable" @click="openAdd">
        新增行级替代
      </el-button>
      <el-button size="small" :loading="loading" @click="load">刷新</el-button>
      <div class="plm-toolbar-sep" />
      <span class="plm-dim">
        这里列出的是<b>这一行</b>的替代。"全局替代"与"成组替代"也会一并列出，但需在各自入口维护。
      </span>
    </div>

    <el-table :data="rows" v-loading="loading" size="small" border>
      <el-table-column label="口径" width="96">
        <template #default="{ row }">
          {{ SUBSTITUTE_KIND[row.substituteKind] || row.substituteKind }}
          <el-tag v-if="row.memberSide" size="small" effect="plain" style="margin-left: 4px">
            {{ row.memberSide === 'SOURCE' ? '原料侧' : '替代侧' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="替代件" min-width="200">
        <template #default="{ row }">
          <span class="plm-mono">{{ row.substitutePartNumber }}</span>
          <span style="margin-left: 8px">{{ row.substitutePartName }}</span>
        </template>
      </el-table-column>
      <el-table-column label="方式" width="96">
        <template #default="{ row }">
          {{ SUBSTITUTE_TYPE[row.substituteType] || row.substituteType || '—' }}
        </template>
      </el-table-column>
      <el-table-column label="用量" width="92">
        <template #default="{ row }">
          {{ fmtQty(row.quantity) }}
          <span class="plm-dim">{{ row.unit || row.substitutePartUnit }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="priority" label="优先级" width="78" />
      <el-table-column prop="groupCode" label="成组" width="110" show-overflow-tooltip />
      <el-table-column label="生效性" width="84">
        <template #default="{ row }">
          <el-button v-if="isLineLevel(row)" link size="small" type="primary" data-test="sub-eff-btn"
                     @click="effDlg = { visible: true, sub: row }">设置</el-button>
          <span v-else class="plm-dim">—</span>
        </template>
      </el-table-column>
      <el-table-column prop="remark" label="备注" min-width="110" show-overflow-tooltip />
      <el-table-column label="操作" width="80" fixed="right">
        <template #default="{ row }">
          <el-button
            v-if="editable && isLineLevel(row)"
            link
            size="small"
            type="danger"
            @click="remove(row)"
          >
            删除
          </el-button>
          <span v-else class="plm-dim">—</span>
        </template>
      </el-table-column>
      <template #empty>
        <div class="plm-empty">
          这一行没有替代料。若子件有全局替代，会在这里一并出现。
        </div>
      </template>
    </el-table>

    <!-- 新增 -->
    <el-dialog v-model="formVisible" title="新增行级替代" width="560px" append-to-body>
      <el-form label-width="88px" @submit.prevent>
        <el-form-item label="替代件" required>
          <PartPicker v-model="form.substitutePartId" placeholder="搜索替代件" @change="onPick" />
        </el-form-item>
        <el-form-item label="替代方式">
          <el-select v-model="form.substituteType" style="width: 200px">
            <el-option
              v-for="(label, code) in SUBSTITUTE_TYPE"
              :key="code"
              :label="label"
              :value="code"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="用量">
          <el-input-number v-model="form.quantity" :min="0" :precision="4" controls-position="right" style="width: 160px" />
        </el-form-item>
        <el-form-item label="单位">
          <el-input v-model="form.unit" placeholder="默认与原行一致" style="width: 160px" />
        </el-form-item>
        <el-form-item label="优先级">
          <el-input-number v-model="form.priority" :min="0" :step="1" controls-position="right" style="width: 160px" />
          <span class="plm-dim" style="margin-left: 10px">数字小的先用</span>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="500" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>
    <EffectivityDialog
      v-model="effDlg.visible"
      target-type="BOM_SUBSTITUTE"
      :target-id="effDlg.sub?.id"
      :subtitle="effDlg.sub ? `第 ${line?.lineNumber} 行 ${line?.partNumber || ''} 的替代件 ${effDlg.sub.substitutePartNumber} ${effDlg.sub.substitutePartName || ''}` : ''"
      @changed="emit('changed')"
    />
  </el-dialog>
</template>
