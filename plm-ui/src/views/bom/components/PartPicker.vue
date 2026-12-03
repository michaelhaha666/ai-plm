<script setup>
/**
 * 物料选择器（远端搜索下拉）。
 *
 * 为什么不把物料全量拉到前端再本地过滤：物料主数据会长到十万级，
 * 而那正是 PLM 的正常体量。全量拉取在演示库上很快、到客户现场第一次
 * 打开页面就卡死，且这种问题只在客户环境暴露。
 *
 * 组件用 v-model 双向绑定**选中的 partId**（数字或 null），另外通过
 * change 事件抛出**整行 PartVO** —— 调用方通常需要 partNumber / unit /
 * sourceType 这几个字段做默认值（比如"单位默认取子件主数据的单位"），
 * 而只拿到一个 id 的话还得再发一次请求。
 */
import { ref, watch } from 'vue'
import { partApi } from '@/api'

const props = defineProps({
  modelValue: { type: [Number, String], default: null },
  placeholder: { type: String, default: '输入编码或名称搜索物料' },
  disabled: { type: Boolean, default: false },
  clearable: { type: Boolean, default: true },
  /** 额外筛选：按物料类型 */
  typeId: { type: [Number, String], default: null }
})

const emit = defineEmits(['update:modelValue', 'change'])

const loading = ref(false)
const options = ref([])
const selected = ref(null)

/** 末次请求序号。远端搜索的响应不保证按发出顺序返回，
 *  慢的旧请求盖掉快的新请求会让下拉里出现"搜 A 却看到 B 的结果" */
let seq = 0

async function remoteSearch(keyword) {
  const my = ++seq
  loading.value = true
  try {
    const params = { current: 1, size: 20 }
    if (keyword) params.keyword = keyword
    if (props.typeId) params.typeId = props.typeId
    const res = await partApi.page(params)
    if (my !== seq) return
    options.value = res?.records || []
  } catch {
    if (my !== seq) return
    options.value = []
  } finally {
    if (my === seq) loading.value = false
  }
}

function onVisible(open) {
  if (open) remoteSearch('')
}

function onChange(id) {
  const row = options.value.find((r) => r.id === id) || null
  selected.value = row
  emit('update:modelValue', id ?? null)
  emit('change', row)
}

/** 外部直接设值（如编辑已有行时回填）：把已选中的那一条补齐显示，
 *  否则下拉会显示成一个裸 id —— 用户看不出它是哪个物料 */
async function resolveById(id) {
  if (!id) {
    selected.value = null
    return
  }
  if (options.value.some((o) => o.id === id)) {
    selected.value = options.value.find((o) => o.id === id)
    return
  }
  try {
    const detail = await partApi.detail(id)
    if (detail?.header) {
      selected.value = detail.header
      if (!options.value.some((o) => o.id === detail.header.id)) {
        options.value = [detail.header, ...options.value]
      }
    }
  } catch {
    selected.value = null
  }
}

watch(
  () => props.modelValue,
  (v) => {
    if (!v) {
      selected.value = null
    } else if (selected.value?.id !== v) {
      resolveById(v)
    }
  },
  { immediate: true }
)

defineExpose({ selected })
</script>

<template>
  <el-select
    class="plm-part-picker"
    :model-value="modelValue"
    filterable
    remote
    reserve-keyword
    :remote-method="remoteSearch"
    :loading="loading"
    :disabled="disabled"
    :clearable="clearable"
    :placeholder="placeholder"
    style="width: 100%"
    @visible-change="onVisible"
    @change="onChange"
  >
    <el-option v-for="p in options" :key="p.id" :label="`${p.partNumber} ${p.name}`" :value="p.id">
      <div style="display: flex; align-items: baseline; gap: 8px">
        <span class="plm-mono">{{ p.partNumber }}</span>
        <span style="flex: 1; overflow: hidden; text-overflow: ellipsis">{{ p.name }}</span>
        <span class="plm-dim">{{ p.typeName }} · {{ p.currentVersion || '—' }}</span>
      </div>
    </el-option>

    <template #empty>
      <div style="padding: 12px 14px; color: var(--plm-text-3); font-size: 12.5px">
        {{ loading ? '搜索中…' : '没有匹配的物料。可按编码或名称的部分关键字搜索。' }}
      </div>
    </template>
  </el-select>
</template>
