<script setup>
/**
 * BOM 行：新增 / 编辑。
 *
 * 新增与编辑共用一个对话框，但**能做的事实不一样**，这一点必须让用户看见：
 *   · 新增可以指定「插到某行之后」和「行号」
 *   · 编辑**不能换子件**（后端 UpdateBomLineCmd 刻意不含 childPartId），
 *     也不能改行号（行号是整棵树的次序，走上下移动的 reorder 接口）
 *
 * 为什么不做成"看着都能改、改完报错"：换子件在业务上等于"删一行 + 加一行"，
 * 是结构变更，必须留痕。界面上直接把它做成只读并给出说明，
 * 比让用户点一个永远失败的按钮要诚实。
 */
import { ref, computed, watch } from 'vue'
import { ElMessage } from 'element-plus'
import PartPicker from './PartPicker.vue'
import { bomApi, metaApi, partApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtQty } from '@/utils/labels'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  /** 'add' | 'edit' */
  mode: { type: String, default: 'add' },
  structureId: { type: [Number, String], default: null },
  /** 编辑时的行（BomLineVO） */
  line: { type: Object, default: null },
  /** 新增时：插到这一行之后 */
  afterLineId: { type: [Number, String], default: null },
  /** 新增时的父件信息，仅用于对话框标题上下文 */
  parentLabel: { type: String, default: '' }
})

const emit = defineEmits(['update:modelValue', 'saved'])

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

const saving = ref(false)
const units = ref([])
const pickedPart = ref(null)

/** 锁定大版本：勾上则把引用从"跟随最新"改成"锁到当前大版本" */
const lockRevision = ref(false)
const lockTarget = ref(null)

const form = ref(blank())

function blank() {
  return {
    childPartId: null,
    lineNumber: '',
    quantity: 1,
    unit: '',
    findNumber: '',
    referenceDesignatorType: '',
    optional: false,
    phantom: false,
    remark: ''
  }
}

async function loadUnits() {
  if (units.value.length) return
  try {
    units.value = (await metaApi.units()) || []
  } catch (e) {
    toastError(e)
  }
}

watch(
  () => props.modelValue,
  async (open) => {
    if (!open) return
    lockRevision.value = false
    lockTarget.value = null
    pickedPart.value = null
    await loadUnits()

    if (props.mode === 'edit' && props.line) {
      const l = props.line
      form.value = {
        childPartId: l.childPartId,
        lineNumber: l.lineNumber || '',
        quantity: l.quantity ?? 1,
        unit: l.unit || l.childUnit || '',
        findNumber: l.findNumber || '',
        referenceDesignatorType: l.referenceDesignatorType || '',
        optional: !!l.optional,
        phantom: !!l.phantom,
        remark: l.remark || ''
      }
      // 已锁定（childRevisionId 非空）就默认把开关打开，并且不再允许"跟随最新"
      if (l.childRevisionId) {
        lockRevision.value = true
        lockTarget.value = {
          id: l.childRevisionId,
          revision: l.childRevision || l.resolvedRevision || ''
        }
      }
    } else {
      form.value = blank()
    }
  }
)

/** 选完子件：单位默认跟子件主数据走，虚拟件默认跟 source_type 走。
 *  这两条默认值在后端 addLine 里也是同一套口径（前端只是提前显示出来，
 *  不是自己发明规则）。 */
async function onPartChange(p) {
  pickedPart.value = p
  lockTarget.value = null
  lockRevision.value = false
  if (!p) return
  if (!form.value.unit) form.value.unit = p.unit || ''
  form.value.phantom = p.sourceType === 'PHANTOM'
  try {
    const d = await partApi.detail(p.id)
    const rev = d?.currentRevision
    if (rev) {
      lockTarget.value = { id: rev.id, revision: rev.revision }
    }
  } catch {
    /* 拿不到大版本就不提供锁定，不影响新增 */
  }
}

async function submit() {
  if (props.mode === 'add' && !form.value.childPartId) {
    return ElMessage.warning('请先选择子件')
  }
  const f = form.value
  if (f.quantity === null || f.quantity === undefined || Number(f.quantity) < 0) {
    return ElMessage.warning('用量不能为负')
  }
  saving.value = true
  try {
    if (props.mode === 'add') {
      await bomApi.addLine(props.structureId, {
        childPartId: f.childPartId,
        // 空字符串要当成"不给"而不是"给空" —— 后端 @Size(max=20) 对空串是通过的，
        // 但它会把行号写成一个空字符串，之后 reorder 重发行号时那条会被顶掉
        lineNumber: f.lineNumber ? String(f.lineNumber) : null,
        childRevisionId: lockRevision.value && lockTarget.value ? lockTarget.value.id : null,
        quantity: Number(f.quantity),
        unit: f.unit || null,
        findNumber: f.findNumber || null,
        referenceDesignatorType: f.referenceDesignatorType || null,
        optional: !!f.optional,
        phantom: !!f.phantom,
        afterLineId: props.afterLineId || null,
        remark: f.remark || null
      })
      ElMessage.success('已新增 BOM 行')
    } else {
      // 编辑：只回传用户动过的项。后端把 null 当"不改"，所以这里刻意不传 undefined/null
      // 之外的语义 —— 但"要清空"必须传空字符串，所以文本项一律传（空串即清空）
      const patch = {
        quantity: Number(f.quantity),
        unit: f.unit ?? '',
        findNumber: f.findNumber ?? '',
        referenceDesignatorType: f.referenceDesignatorType ?? '',
        optional: !!f.optional,
        phantom: !!f.phantom,
        remark: f.remark ?? ''
      }
      if (lockRevision.value) {
        patch.childRevisionId = lockTarget.value ? lockTarget.value.id : 0
      } else if (props.line?.childRevisionId) {
        // 原来是锁定的，现在取消勾选 → 传 0 表示"解除锁定，回到跟随最新"
        patch.childRevisionId = 0
      }
      await bomApi.updateLine(props.line.id, patch)
      ElMessage.success('已保存')
    }
    emit('saved')
    visible.value = false
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="mode === 'add' ? '新增 BOM 行' : '编辑 BOM 行'"
    width="620px"
    append-to-body
  >
    <div v-if="parentLabel" class="plm-dim" style="margin-bottom: 12px">
      父件：<span class="plm-mono">{{ parentLabel }}</span>
    </div>

    <el-form label-width="104px" @submit.prevent>
      <el-form-item label="子件" :required="mode === 'add'">
        <template v-if="mode === 'add'">
          <PartPicker v-model="form.childPartId" @change="onPartChange" />
        </template>
        <template v-else>
          <!-- 换子件 = 删一行 + 加一行，是结构变更。这里只读并说明原因 -->
          <div>
            <span class="plm-mono">{{ line?.childPartNumber }}</span>
            <span style="margin-left: 8px">{{ line?.childPartName }}</span>
            <div class="plm-dim" style="margin-top: 2px">
              子件不可就地更换 —— 换件在业务上是一次结构变更（删一行 + 加一行），
              要留痕。需要换件请删除本行后重新添加。
            </div>
          </div>
        </template>
      </el-form-item>

      <el-form-item v-if="mode === 'add'" label="行号">
        <el-input
          v-model="form.lineNumber"
          placeholder="留空则自动取本层最大行号 + 10"
          style="width: 240px"
        />
        <span class="plm-dim" style="margin-left: 8px">行号按 10/20/30 留间隔，便于插行</span>
      </el-form-item>

      <el-form-item label="用量" required>
        <el-input-number v-model="form.quantity" :min="0" :precision="4" :step="1" controls-position="right" style="width: 180px" />
        <span v-if="mode === 'edit' && line" class="plm-dim" style="margin-left: 8px">
          当前 {{ fmtQty(line.quantity) }} {{ line.unit }}
        </span>
      </el-form-item>

      <el-form-item label="单位">
        <el-select v-model="form.unit" filterable clearable placeholder="默认取子件主数据单位" style="width: 200px">
          <el-option v-for="u in units" :key="u.unitCode" :label="`${u.name}（${u.unitCode}）`" :value="u.unitCode" />
        </el-select>
      </el-form-item>

      <el-form-item label="引用版本">
        <el-switch v-model="lockRevision" :disabled="mode === 'add' && !pickedPart" />
        <span class="plm-dim" style="margin-left: 10px">
          <template v-if="lockRevision">
            锁定到
            <span class="plm-mono">{{ lockTarget?.revision || '（未知）' }}</span>
            —— 子件升大版本后本行<b>不会</b>自动跟着变
          </template>
          <template v-else>
            跟随子件最新大版本（推荐：绝大多数装配关系是"永远用最新设计"）
          </template>
        </span>
      </el-form-item>

      <el-form-item label="查找号">
        <el-input v-model="form.findNumber" placeholder="图纸上的序号 / 位号段" style="width: 240px" />
      </el-form-item>

      <el-form-item label="位号类型">
        <el-input v-model="form.referenceDesignatorType" placeholder="如 RESISTOR / CONNECTOR" style="width: 240px" />
      </el-form-item>

      <el-form-item label="属性">
        <el-checkbox v-model="form.optional">可选件</el-checkbox>
        <el-checkbox v-model="form.phantom" style="margin-left: 14px">虚拟件</el-checkbox>
        <div class="plm-dim" style="margin-top: 2px; width: 100%">
          虚拟件默认跟随子件主数据的制造来源（虚拟件 → 勾上）；同一物料在不同装配里
          可以一个当虚拟件、一个当实体，所以这里允许显式覆盖。
        </div>
      </el-form-item>

      <el-form-item label="备注">
        <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="500" show-word-limit />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
    </template>
  </el-dialog>
</template>
