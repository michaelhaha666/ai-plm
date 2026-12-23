<script setup>
import { ref, computed, watch } from 'vue'
import { ElMessage } from 'element-plus'
import DynamicField from '@/components/DynamicField.vue'
import { dupRuleApi, partApi, metaApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * 新建物料对话框。
 *
 * 这个对话框是两个数据源的拼装：
 * <ul>
 *   <li><b>固定字段</b>（名称/类型/单位/来源/阶段）—— 写在 part 表上的列</li>
 *   <li><b>动态字段</b> —— 由所选软类型挂了哪些 IBA 决定，来自
 *       {@code GET /api/md/types/{typeId}/fields}</li>
 * </ul>
 * 切换类型时动态字段整块换掉。这就是"软类型 + IBA"在界面上的直接体现：
 * 选"机械件"出现材质/表面处理/重量，选"电气件"出现另一套，全是配置驱动的。
 */
const props = defineProps({
  modelValue: { type: Boolean, default: false },
  types: { type: Array, default: () => [] }
})
const emit = defineEmits(['update:modelValue', 'created'])

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

const formRef = ref()
const saving = ref(false)
const fieldsLoading = ref(false)
const fields = ref([])
const fieldErrors = ref({})
const units = ref([])
const stages = ref([])
const sourceTypes = ref([])

const form = ref(emptyForm())
const attributes = ref({})
/** Types a part can have: not those of documents and changes, and not the root type, which is only a category */
const usableTypes = computed(() => props.types.filter((t) => t.enabled !== false && t.rootTypeCode === 'PART' && t.typeCode !== 'PART'))

function emptyForm() {
  return {
    name: '',
    typeId: null,
    unit: '',
    sourceType: 'MAKE',
    stageCode: '',
    description: ''
  }
}

const rules = {
  name: [{ required: true, message: '请输入物料名称', trigger: 'blur' }],
  typeId: [{ required: true, message: '请选择物料类型', trigger: 'change' }]
}

/** 参考数据只在第一次打开时拉一次，之后复用 */
const refsLoaded = ref(false)

async function loadRefs() {
  if (refsLoaded.value) return
  refsLoaded.value = true
  // 三份数据互不依赖，并行拉。任何一个失败不影响另外两个 ——
  // 单开 Promise.all 会让"字典接口 500"导致整个表单打不开。
  const [u, s, st] = await Promise.allSettled([
    metaApi.units(),
    metaApi.stages(),
    metaApi.dicts('PART_SOURCE_TYPE')
  ])
  if (u.status === 'fulfilled') units.value = u.value || []
  if (s.status === 'fulfilled') stages.value = s.value || []
  if (st.status === 'fulfilled') sourceTypes.value = st.value || []
}

/** 切类型 → 重拉字段定义 */
watch(
  () => form.value.typeId,
  async (typeId) => {
    fieldErrors.value = {}
    if (!typeId) {
      fields.value = []
      return
    }
    fieldsLoading.value = true
    try {
      const list = await metaApi.fieldsOf(typeId)
      fields.value = list || []
      // 用默认值预填，但**不清掉用户已经手填的值**（用户可能先填了再改类型再改回来）
      const next = { ...attributes.value }
      for (const f of fields.value) {
        if (
          (next[f.ibaCode] === undefined || next[f.ibaCode] === null || next[f.ibaCode] === '') &&
          f.defaultValue !== null &&
          f.defaultValue !== undefined &&
          f.defaultValue !== ''
        ) {
          next[f.ibaCode] = f.defaultValue
        }
      }
      attributes.value = next
    } catch (e) {
      // 拉字段失败必须显式说，否则用户看到"类型选好了但一个字段都没有"，
      // 会以为这个类型本来就没属性
      fields.value = []
      toastError(e)
    } finally {
      fieldsLoading.value = false
    }
  }
)

// ---------------- 相似件 / 疑似一物多码（只提示、不拦截） ----------------
// 边输边查，防抖 400ms；只认最后一次请求的结果（先发的慢请求晚回来不能覆盖新结果）
const similar = ref([])
let simTimer = null
let simSeq = 0
watch(
  () => [form.value.name, form.value.typeId],
  ([name, typeId]) => {
    clearTimeout(simTimer)
    const n = (name || '').trim()
    if (n.length < 2) {
      similar.value = []
      return
    }
    simTimer = setTimeout(async () => {
      const seq = ++simSeq
      try {
        const r = await partApi.similar({ name: n, typeId: typeId || undefined, limit: 5 })
        if (seq === simSeq) similar.value = r || []
      } catch {
        if (seq === simSeq) similar.value = []
      }
    }, 400)
  }
)
// Result of the duplicate rule of this kind of part. The server applies the same rule when the part is created
const ruleHit = ref(null)
let ruleTimer = null
let ruleSeq = 0
watch(
  () => [form.value.name, form.value.typeId, form.value.unit, form.value.sourceType, JSON.stringify(attributes.value)],
  () => {
    clearTimeout(ruleTimer)
    const seq = ++ruleSeq
    ruleHit.value = null
    if (!visible.value || !form.value.name?.trim() || !form.value.typeId) return
    ruleTimer = setTimeout(async () => {
      try {
        const r = await dupRuleApi.check({ name: form.value.name, typeId: form.value.typeId, unit: form.value.unit, sourceType: form.value.sourceType, attributes: stripEmpty(attributes.value) })
        if (seq === ruleSeq && r?.matches?.length) ruleHit.value = r
      } catch {
        // Only a hint: the server checks again on saving
      }
    }, 500)
  }
)
const hasDuplicate = computed(() => similar.value.some((s) => s.level === 'DUPLICATE'))
function openSimilar(s) {
  // 新窗口打开：不打断正在填的表单
  window.open(`#/parts/${s.id}`, '_blank')
}

watch(visible, async (v) => {
  if (v) {
    similar.value = []
    form.value = emptyForm()
    attributes.value = {}
    fields.value = []
    fieldErrors.value = {}
    await loadRefs().catch(() => {
      // ★ 静默是**刻意的**，不要改成弹 toast：这个 catch 跑在弹窗刚打开时，
      //   弹一个"加载失败"会让用户以为是自己上一次操作错了。
      //   参考数据（分类 / 单位 / 软类型）取不到时表单照样能填，
      //   必填下拉为空最终会被后端拒绝并给出明确原因 —— 比整页打不开好。
      //   （留空 catch 不写这段注释 = 下一个维护者无法区分"忘了处理"和"有意降级"。）
    })
    // 只停用一个类型时就默认选它，省一次点击
    const enabled = usableTypes.value
    if (enabled.length === 1) {
      form.value.typeId = enabled[0].id
    }
  }
})

/**
 * 前端只做"必填有没有填"这一类**即时**校验，值合法性（枚举候选、数值范围、
 * 正则）一律交给后端 IbaProjection 判 —— 那是唯一权威，且投影与校验在同一处，
 * 前端复刻一份必然会与后端漂移（比如后端给数值加了精度限制而前端不知道）。
 */
function validateRequired() {
  const errs = {}
  for (const f of fields.value) {
    if (!f.required) continue
    const v = attributes.value[f.ibaCode]
    if (v === undefined || v === null || v === '' || (typeof v === 'number' && Number.isNaN(v))) {
      errs[f.ibaCode] = `${f.name} 是必填项`
    }
  }
  fieldErrors.value = errs
  return Object.keys(errs).length === 0
}

function stripEmpty(map) {
  const out = {}
  for (const [k, v] of Object.entries(map || {})) {
    // null / 空串不下发：后端把空串视为"未填"，但显式传 null 会让
    // "更新"场景无法区分"不改"和"清空"。这里统一不发，避免歧义。
    if (v === null || v === undefined || v === '') continue
    out[k] = v
  }
  return out
}

async function submit() {
  // validate() 失败时 Promise reject，成功时 resolve(true)。
  // 用 .catch(() => false) 而不是 .catch(() => Promise.reject())：
  // 后者会让异常穿透 submit()，变成"点了没反应、控制台里一个红报错"。
  const valid = await formRef.value?.validate().catch(() => false)
  if (valid === false) {
    return
  }
  if (!validateRequired()) {
    ElMessage.warning('有必填属性未填写')
    return
  }
  saving.value = true
  try {
    const payload = {
      name: form.value.name,
      typeId: form.value.typeId,
      unit: form.value.unit || null,
      sourceType: form.value.sourceType || null,
      stageCode: form.value.stageCode || null,
      description: form.value.description || null,
      attributes: stripEmpty(attributes.value)
    }
    const detail = await partApi.create(payload)
    ElMessage.success(`已创建：${detail?.header?.partNumber || ''}`)
    visible.value = false
    emit('created', detail)
  } catch (e) {
    // 业务拒绝（如"类型未绑定策略"）要原样透出后端的说明，
    // 那是使用者唯一能据以修配置的信息
    toastError(e)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <el-dialog v-model="visible" title="新建物料" width="720px" top="6vh" append-to-body>
    <el-form ref="formRef" :model="form" :rules="rules" label-width="88px" @submit.prevent>
      <div style="display: grid; grid-template-columns: 1fr 1fr; gap: 0 20px">
        <el-form-item label="物料名称" prop="name" class="plm-field-full" style="grid-column: 1 / -1">
          <el-input v-model="form.name" maxlength="200" placeholder="如：主传动轴" />
          <div v-if="similar.length" class="plm-similar" :class="{ dup: hasDuplicate }" data-test="similar-parts">
            <div class="plm-similar-head">
              {{ hasDuplicate ? '⚠ 库里可能已有同一物料（一物多码）' : '库里有相似的物料' }}，建新件前请确认：
            </div>
            <div v-for="s in similar" :key="s.id" class="plm-similar-row">
              <el-tag size="small" :type="s.level === 'DUPLICATE' ? 'danger' : 'warning'" effect="plain">
                {{ s.level === 'DUPLICATE' ? '疑似重复' : Math.round(s.score * 100) + '%' }}
              </el-tag>
              <a class="plm-link plm-mono" @click="openSimilar(s)">{{ s.partNumber }}</a>
              <span>{{ s.name }}</span>
              <span class="plm-dim">{{ s.typeName }} · {{ s.reasons.join('；') }}</span>
            </div>
          </div>
        </el-form-item>

        <el-alert v-if="ruleHit" :type="ruleHit.action === 'BLOCK' ? 'error' : 'warning'" :closable="false" style="grid-column: 1 / -1; margin-bottom: 12px" data-test="dup-rule-hit"
          :title="`按查重规则「${ruleHit.ruleName}」，已有相同物料：${ruleHit.matches.map((m) => m.partNumber + ' ' + m.name).join('、')}${ruleHit.action === 'BLOCK' ? '。规则不允许重复新建' : ''}`" />

        <el-form-item label="物料类型" prop="typeId">
          <el-select v-model="form.typeId" placeholder="请选择" style="width: 100%">
            <el-option
              v-for="t in usableTypes"
              :key="t.id"
              :label="t.name"
              :value="t.id"
            >
              <span>{{ t.name }}</span>
              <span class="plm-field-tag">{{ t.typeCode }}</span>
            </el-option>
          </el-select>
        </el-form-item>

        <el-form-item label="单位">
          <el-select v-model="form.unit" clearable filterable placeholder="请选择" style="width: 100%">
            <el-option
              v-for="u in units"
              :key="u.id"
              :label="`${u.name}（${u.unitCode}）`"
              :value="u.unitCode"
            />
            <el-option v-if="!units.length" disabled label="（无单位数据，请检查 md_unit）" value="__none__" />
          </el-select>
        </el-form-item>

        <el-form-item label="制造来源">
          <el-select v-model="form.sourceType" clearable placeholder="默认自制" style="width: 100%">
            <el-option v-for="d in sourceTypes" :key="d.dictCode" :label="d.dictLabel" :value="d.dictCode" />
          </el-select>
        </el-form-item>

        <el-form-item label="研发阶段">
          <el-select v-model="form.stageCode" clearable placeholder="请选择" style="width: 100%">
            <el-option v-for="s in stages" :key="s.id" :label="s.name" :value="s.stageCode" />
          </el-select>
        </el-form-item>
      </div>

      <el-form-item label="备注">
        <el-input v-model="form.description" type="textarea" :rows="2" maxlength="1000" show-word-limit />
      </el-form-item>

      <!-- 动态属性区。标签里显示 ibaCode，让用户知道这个字段是"配置出来的" -->
      <div class="plm-form-section">
        <div class="plm-form-section-title">
          属性
          <span class="plm-field-tag">
            由「{{ types.find((t) => t.id === form.typeId)?.name || '所选类型' }}」的字段配置决定
          </span>
        </div>

        <div v-if="!form.typeId" class="plm-empty" style="padding: 24px 0">
          请先选择物料类型，属性字段会据此自动出现
        </div>
        <div v-else-if="fieldsLoading" class="plm-empty" style="padding: 24px 0">正在加载字段定义…</div>
        <div v-else-if="!fields.length" class="plm-empty" style="padding: 24px 0">
          该类型还没有挂任何属性。可在「系统配置 → 软类型配置」里挂上
        </div>
        <div v-else class="plm-field-grid">
          <DynamicField
            v-for="f in fields"
            :key="f.ibaId"
            :field="f"
            v-model="attributes[f.ibaCode]"
            :error="fieldErrors[f.ibaCode] || ''"
          />
        </div>

        <el-alert
          v-if="Object.keys(fieldErrors).length"
          type="error"
          :closable="false"
          show-icon
          style="margin-top: 8px"
        >
          <template #title>
            <span v-for="(msg, code) in fieldErrors" :key="code" style="display: block">{{ msg }}</span>
          </template>
        </el-alert>
      </div>
    </el-form>

    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">创建</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.plm-similar {
  width: 100%;
  margin-top: 6px;
  padding: 6px 10px;
  border-radius: 4px;
  background: var(--el-color-warning-light-9);
  font-size: 12px;
  line-height: 1.9;
}
.plm-similar.dup {
  background: var(--el-color-danger-light-9);
}
.plm-similar-head {
  font-weight: 500;
}
.plm-similar-row {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
}
.plm-form-section {
  margin-top: 6px;
  padding-top: 14px;
  border-top: 1px dashed var(--plm-border-strong);
}
.plm-form-section-title {
  margin-bottom: 12px;
  font-size: 13px;
  font-weight: 600;
  color: var(--plm-text-1);
}
</style>
