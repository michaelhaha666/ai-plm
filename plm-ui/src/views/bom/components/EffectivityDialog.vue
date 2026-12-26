<script setup>
/**
 * 某一行 BOM 的生效性（P2 验收 4）。
 *
 * 挂载目标用宽泛的 targetType + targetId（这里是 BOM_LINE + lineId），
 * 与后端路由一致 —— 生效性迟早要挂到替代料、文档发放上，
 * 界面上少写一个专用端点，后面就少一次"这里为什么没有"。
 *
 * ★ 界面上必须把**三态语义**写出来：未给的维度 = 不隐藏。
 * 用户在"日期"里只填了开始日期、没填结束日期，他需要知道这代表
 * "从那天起一直有效"，而不是"系统没读到、先不生效"。这两种理解
 * 在界面上看起来一模一样，但导出的 BOM 差一整颗件。
 */
import { ref, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bomApi } from '@/api'
import { toastError } from '@/api/request'
import { EFFECTIVITY_TYPE } from '@/utils/labels'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  line: { type: Object, default: null },
  /**
   * 挂载目标。默认 BOM_LINE + line.lineId；替代件传 BOM_SUBSTITUTE + 替代件 id（UC-EFF-02 AC-2），
   * 此时 subtitle 写明"哪一行的哪个替代件"
   */
  targetType: { type: String, default: 'BOM_LINE' },
  targetId: { type: [String, Number], default: null },
  subtitle: { type: String, default: '' }
})

// ★ id 一律按字符串传（坑 11：前端 id 永不 Number()）
const tid = computed(() => props.targetId ?? props.line?.lineId ?? null)

const emit = defineEmits(['update:modelValue', 'changed'])

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

const loading = ref(false)
const saving = ref(false)
const list = ref([])
const formVisible = ref(false)
const editingId = ref(null)

const form = ref(blank())

function blank() {
  return {
    effectivityType: 'DATE',
    name: '',
    effectivityCode: '',
    startDate: null,
    endDate: null,
    startSerial: '',
    endSerial: '',
    startLot: '',
    endLot: '',
    isExclusion: false,
    remark: ''
  }
}

async function load() {
  if (!tid.value) return
  loading.value = true
  try {
    list.value = (await bomApi.effectivityOf(props.targetType, tid.value)) || []
  } catch (e) {
    list.value = []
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
      editingId.value = null
      form.value = blank()
      load()
    }
  }
)

function openAdd() {
  editingId.value = null
  form.value = blank()
  formVisible.value = true
}

function openEdit(e) {
  editingId.value = e.id
  form.value = {
    effectivityType: e.effectivityType,
    name: e.name || '',
    effectivityCode: e.effectivityCode || '',
    startDate: e.startDate || null,
    endDate: e.endDate || null,
    startSerial: e.startSerial || '',
    endSerial: e.endSerial || '',
    startLot: e.startLot || '',
    endLot: e.endLot || '',
    isExclusion: !!e.isExclusion,
    remark: e.remark || ''
  }
  formVisible.value = true
}

/** Sends only the range fields of the selected type; leftovers of another type would be stored as well. */
async function submit() {
  const f = form.value
  const payload = {
    effectivityType: f.effectivityType,
    name: f.name || null,
    effectivityCode: f.effectivityCode || null,
    targetType: props.targetType,
    targetId: tid.value,
    isExclusion: !!f.isExclusion,
    remark: f.remark || null,
    startDate: null,
    endDate: null,
    startSerial: null,
    endSerial: null,
    startLot: null,
    endLot: null
  }
  if (f.effectivityType === 'DATE') {
    payload.startDate = f.startDate || null
    payload.endDate = f.endDate || null
  } else if (f.effectivityType === 'SERIAL') {
    payload.startSerial = f.startSerial || null
    payload.endSerial = f.endSerial || null
  } else if (f.effectivityType === 'LOT') {
    payload.startLot = f.startLot || null
    payload.endLot = f.endLot || null
  }
  if (
    f.effectivityType === 'DATE' &&
    !payload.startDate &&
    !payload.endDate
  ) {
    return ElMessage.warning('至少填一个日期，否则这条生效性永远无法判定')
  }
  saving.value = true
  try {
    if (editingId.value) {
      await bomApi.updateEffectivity(editingId.value, payload)
      ElMessage.success('已更新')
    } else {
      await bomApi.saveEffectivity(payload)
      ElMessage.success('已挂载生效性')
    }
    formVisible.value = false
    await load()
    emit('changed')
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

async function remove(e) {
  try {
    await ElMessageBox.confirm(
      `删除生效性「${e.label || e.name || e.effectivityType}」？删除后本行在所有日期/序列号下都会出现。`,
      '删除生效性',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await bomApi.deleteEffectivity(e.id)
    ElMessage.success('已删除')
    await load()
    emit('changed')
  } catch (err) {
    toastError(err)
  }
}
</script>

<template>
  <el-dialog v-model="visible" :title="targetType === 'BOM_SUBSTITUTE' ? '替代件生效性' : '行生效性'"
             width="720px" append-to-body>
    <div v-if="subtitle" class="plm-dim" style="margin-bottom: 12px">{{ subtitle }}</div>
    <div v-else-if="line" class="plm-dim" style="margin-bottom: 12px">
      第 <span class="plm-mono">{{ line.lineNumber }}</span> 行 ·
      <span class="plm-mono">{{ line.partNumber }}</span> {{ line.partName }}
    </div>

    <div class="plm-toolbar" style="margin-bottom: 12px">
      <el-button size="small" type="primary" @click="openAdd">新增生效性</el-button>
      <el-button size="small" :loading="loading" @click="load">刷新</el-button>
      <div class="plm-toolbar-sep" />
      <span class="plm-dim">
        未填的维度表示"无从判断"—— 匹配时<b>不会</b>因此隐藏这一行（三态语义）
      </span>
    </div>

    <el-table :data="list" v-loading="loading" size="small" border>
      <el-table-column label="类型" width="88">
        <template #default="{ row }">
          {{ EFFECTIVITY_TYPE[row.effectivityType]?.label || row.effectivityType }}
        </template>
      </el-table-column>
      <el-table-column prop="label" label="生效范围" min-width="180" show-overflow-tooltip />
      <el-table-column label="排除" width="72">
        <template #default="{ row }">
          <el-tag v-if="row.isExclusion" size="small" type="danger" effect="light">排除</el-tag>
          <span v-else class="plm-dim">包含</span>
        </template>
      </el-table-column>
      <el-table-column prop="name" label="名称" width="140" show-overflow-tooltip />
      <el-table-column prop="remark" label="备注" min-width="120" show-overflow-tooltip />
      <el-table-column label="操作" width="120" fixed="right">
        <template #default="{ row }">
          <el-button link size="small" @click="openEdit(row)">编辑</el-button>
          <el-button link size="small" type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <div class="plm-empty">
          这一行没有挂生效性 —— 即在任何日期/序列号下都存在。
        </div>
      </template>
    </el-table>

    <!-- 新增/编辑 -->
    <el-dialog
      v-model="formVisible"
      :title="editingId ? '编辑生效性' : '新增生效性'"
      width="520px"
      append-to-body
    >
      <el-form label-width="96px" @submit.prevent>
        <el-form-item label="粒度" required>
          <el-radio-group v-model="form.effectivityType">
            <el-radio-button value="DATE">日期</el-radio-button>
            <el-radio-button value="SERIAL">序列号</el-radio-button>
            <el-radio-button value="LOT">批次</el-radio-button>
            <el-radio-button value="UNIT">单台</el-radio-button>
          </el-radio-group>
        </el-form-item>

        <template v-if="form.effectivityType === 'DATE'">
          <el-form-item label="开始日期">
            <el-date-picker
              v-model="form.startDate"
              type="datetime"
              value-format="YYYY-MM-DDTHH:mm:ss"
              placeholder="留空 = 不限开始"
              style="width: 100%"
            />
          </el-form-item>
          <el-form-item label="结束日期">
            <el-date-picker
              v-model="form.endDate"
              type="datetime"
              value-format="YYYY-MM-DDTHH:mm:ss"
              placeholder="留空 = 一直有效"
              style="width: 100%"
            />
          </el-form-item>
        </template>

        <template v-else-if="form.effectivityType === 'SERIAL'">
          <el-form-item label="起始序列号">
            <el-input v-model="form.startSerial" placeholder="如 SN-100" />
          </el-form-item>
          <el-form-item label="结束序列号">
            <el-input v-model="form.endSerial" placeholder="留空 = 之后一直有效" />
          </el-form-item>
        </template>

        <template v-else-if="form.effectivityType === 'LOT'">
          <el-form-item label="起始批次">
            <el-input v-model="form.startLot" />
          </el-form-item>
          <el-form-item label="结束批次">
            <el-input v-model="form.endLot" placeholder="留空 = 之后一直有效" />
          </el-form-item>
        </template>

        <template v-else>
          <el-form-item label="单台/机号">
            <el-input v-model="form.startSerial" placeholder="机组号 / 工号" />
            <div class="plm-dim" style="margin-top: 2px">
              UNIT 粒度按具体一台设备/一台机器判定，用于"首台装 A、后续装 B"这类场景。
            </div>
          </el-form-item>
        </template>

        <el-form-item label="排除生效">
          <el-switch v-model="form.isExclusion" />
          <span class="plm-dim" style="margin-left: 10px">
            打开后语义反转为"该区间内<b>失效</b>"，用于"先按 A 做、这段时间不要 A"
          </span>
        </el-form-item>

        <el-form-item label="名称">
          <el-input v-model="form.name" placeholder="如：2026 年改型" />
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
  </el-dialog>
</template>
