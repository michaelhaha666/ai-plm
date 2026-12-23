<script setup>
import { computed } from 'vue'

/**
 * 动态字段控件。
 *
 * <p><b>这个组件是"表单自动出现字段"的落点</b>：它只认后端下发的 {@code TypeFieldVO}
 * （dataType / required / defaultValue / constraintsJson），不认识任何具体字段名。
 * 于是客户在"属性定义"里加一个属性、挂到类型上，刷新页面表单就多一个控件 ——
 * 前端一行都不用改，更不用发版。
 *
 * <p>反之，若把每个字段写成固定的一行 {@code <el-form-item label="材质">}，
 * 那"可扩展属性"就只是数据库里的概念，界面依然是死的。
 *
 * <h3>为什么不用 el-form-item 而是自己写标签</h3>
 * 最初用 {@code el-form-item} 直接放进 {@code label-width="88px"} 的外层表单，
 * 再套一层 CSS grid。实测排版崩了：标签列被挤压到约 20px，
 * 字段名变成逐字竖排（"材 质"、"表 面 处 理"）。原因是 el-form-item 内部是 flex，
 * 而属性说明文字很长，控件一侧抢走了宽度，label 就只能折行。
 *
 * <p>属性要显示的信息比普通表单项多（字段名 + 编码 + 可检索标记 + 必填 + 说明 + 错误），
 * 塞进 el-form-item 的 label/content 两格本来就不够用。所以这里自带布局：
 * 标签在上、控件在下、说明与错误再往下，宽度完全由 grid 决定，不受外层表单影响。
 */
const props = defineProps({
  field: { type: Object, required: true },
  modelValue: { default: null },
  disabled: { type: Boolean, default: false },
  /** 服务端或本地的校验错误文本；非空时高亮 */
  error: { type: String, default: '' }
})
const emit = defineEmits(['update:modelValue'])

/** 约束。解析失败当"没有约束"处理，不让一个坏 JSON 把整张表单搞崩 */
const constraints = computed(() => {
  const raw = props.field?.constraintsJson
  if (!raw) return {}
  try {
    const parsed = JSON.parse(raw)
    return parsed && typeof parsed === 'object' ? parsed : {}
  } catch {
    return {}
  }
})

const dataType = computed(() => (props.field?.dataType || 'STRING').toUpperCase())

/** ENUM 的候选值。后端在种子数据里从 md_dict 算出来，所以这里不必再查字典 */
const enumOptions = computed(() => {
  const list = constraints.value.enum
  return Array.isArray(list) ? list : []
})

const min = computed(() => (typeof constraints.value.min === 'number' ? constraints.value.min : undefined))
const max = computed(() => (typeof constraints.value.max === 'number' ? constraints.value.max : undefined))
const precision = computed(() =>
  typeof constraints.value.precision === 'number' ? constraints.value.precision : undefined
)

const value = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

/**
 * 布尔值要区分"未填"与"填了 false"。
 * el-switch 只有两态，所以用 null 表示未填，界面上明确写成"未设置"，
 * 否则用户没法判断这个件到底有没有明确填过"否"。
 */
const boolValue = computed({
  get: () => (props.modelValue === true || props.modelValue === false ? props.modelValue : null),
  set: (v) => emit('update:modelValue', v)
})

/** 提示文字：说明优先，没有说明时给一句该类型的格式提示 */
const hint = computed(() => {
  if (props.field?.description) return props.field.description
  if (dataType.value === 'DATE') return '格式 YYYY-MM-DD'
  if (dataType.value === 'DATETIME') return '格式 YYYY-MM-DD HH:mm:ss'
  return ''
})
</script>

<template>
  <div class="plm-dyn" :class="{ 'plm-dyn--error': !!error }">
    <div class="plm-dyn-label">
      <span class="plm-dyn-name">{{ field.name }}</span>
      <span v-if="field.required" class="plm-dyn-req" title="必填">*</span>
      <span class="plm-field-tag">{{ field.ibaCode }}</span>
      <span v-if="field.searchable" class="plm-field-tag" title="该属性可作为查询条件">可检索</span>
    </div>

    <!-- 枚举：候选值来自 constraints.enum（后端从字典算出） -->
    <el-select
      v-if="dataType === 'ENUM'"
      v-model="value"
      :disabled="disabled"
      clearable
      filterable
      placeholder="请选择"
      style="width: 100%"
    >
      <el-option v-for="opt in enumOptions" :key="opt" :label="opt" :value="opt" />
      <!-- 候选为空说明 seed 段没跑或字典为空。明确提示，不要给一个点不开的空下拉 -->
      <el-option v-if="!enumOptions.length" disabled label="（未配置候选值，请检查 md_dict）" value="__none__" />
    </el-select>

    <!-- 布尔 -->
    <div v-else-if="dataType === 'BOOLEAN'" class="plm-dyn-bool">
      <el-switch v-model="boolValue" :disabled="disabled" />
      <span class="plm-field-tag" style="margin: 0">
        {{ modelValue === true ? '是' : modelValue === false ? '否' : '未设置' }}
      </span>
      <el-button
        v-if="modelValue !== null && modelValue !== undefined && !disabled"
        link
        size="small"
        @click="emit('update:modelValue', null)"
      >
        清除
      </el-button>
    </div>

    <!-- 整数 / 小数 -->
    <el-input-number
      v-else-if="dataType === 'INTEGER' || dataType === 'DECIMAL'"
      v-model="value"
      :disabled="disabled"
      :min="min"
      :max="max"
      :precision="dataType === 'INTEGER' ? 0 : precision"
      :step="dataType === 'INTEGER' ? 1 : undefined"
      controls-position="right"
      placeholder="请输入数值"
      style="width: 100%"
    />

    <!-- 日期 / 时间 -->
    <el-date-picker
      v-else-if="dataType === 'DATE'"
      v-model="value"
      :disabled="disabled"
      type="date"
      value-format="YYYY-MM-DD"
      placeholder="选择日期"
      style="width: 100%"
    />
    <el-date-picker
      v-else-if="dataType === 'DATETIME'"
      v-model="value"
      :disabled="disabled"
      type="datetime"
      value-format="YYYY-MM-DD HH:mm:ss"
      placeholder="选择日期时间"
      style="width: 100%"
    />

    <!-- 其余（STRING / URL / REFERENCE）统一文本框 -->
    <el-input v-else v-model="value" :disabled="disabled" clearable placeholder="请输入" />

    <div v-if="hint && !error" class="plm-dyn-hint">{{ hint }}</div>
    <div v-if="error" class="plm-dyn-err">{{ error }}</div>
  </div>
</template>

<style scoped>
.plm-dyn {
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0; /* 关键：允许在 grid 里收缩，否则长文本会把整列撑出容器 */
  padding-bottom: 14px;
}
.plm-dyn-label {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
  min-height: 20px;
  font-size: 12.5px;
  color: var(--plm-text-2);
}
.plm-dyn-name {
  font-weight: 500;
  color: var(--plm-text-1);
}
.plm-dyn-req {
  color: var(--plm-danger);
  font-weight: 600;
  line-height: 1;
}
.plm-dyn-bool {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 32px;
}
/* 说明与错误各占一行，长文本折行而不是把控件挤扁 */
.plm-dyn-hint {
  font-size: 11.5px;
  line-height: 1.5;
  color: var(--plm-text-3);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.plm-dyn-err {
  font-size: 11.5px;
  line-height: 1.5;
  color: var(--plm-danger);
}
.plm-dyn--error :deep(.el-select__wrapper),
.plm-dyn--error :deep(.el-input__wrapper) {
  box-shadow: 0 0 0 1px var(--plm-danger) inset;
}
</style>
