<script setup>
/**
 * 插件管理 —— 一表覆盖 6 类 SPI。
 *
 * 关键一列是 **resolvable（当前能不能解析出实现）**：
 * 插件表里有一行，不等于这个实现真的存在 —— implRef 指向的 Bean 可能没被
 * 装配进来（比如换了个部署包）。只看"已登记"会得出"水印能用"的结论，
 * 而实际调用时才发现拿不到实现。所以这一列必须独立显示，
 * 它和"已启用"是两个维度：**登记 / 启用 / 可解析**，三个都满足才真的能用。
 */
import { computed, onMounted, ref } from 'vue'
import { adminApi } from '@/api'
import { toastError } from '@/api/request'

const rows = ref([])
const loading = ref(false)
const filterType = ref('')

const TYPE_LABEL = {
  CONVERTER: '转换器',
  SIGNATURE: '电子签章',
  NOTIFY_CHANNEL: '通知通道',
  WATERMARK: '水印',
  IMPORT_VALIDATOR: '导入校验',
  MD_PROVIDER: '主数据提供者'
}

const types = computed(() => {
  const s = new Set(rows.value.map((r) => r.pluginType).filter(Boolean))
  return [...s].sort()
})

const filtered = computed(() =>
  rows.value.filter((r) => !filterType.value || r.pluginType === filterType.value)
)

/** 三个维度都满足才算"真能用" */
function usability(row) {
  if (!row.enabled) return { text: '未启用', cls: 'plm-cap-off' }
  if (!row.resolvable) return { text: '启用但实现缺失', cls: 'plm-mf-bad' }
  return { text: '可用', cls: 'plm-mf-on' }
}

async function load() {
  loading.value = true
  try {
    rows.value = (await adminApi.plugins()) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">插件管理</h2>
        <PlmPageDesc>
          一张表覆盖 6 类 SPI。新增一种实现 = 插一行数据，调用方不改。
          「可解析」与「已启用」是两个维度，都满足才真的可用。
        </PlmPageDesc>
      </div>
    </div>

    <div class="plm-toolbar">
      <el-select v-model="filterType" placeholder="全部类型" clearable style="width: 180px">
        <el-option
          v-for="t in types"
          :key="t"
          :label="`${TYPE_LABEL[t] || t}（${t}）`"
          :value="t"
        />
      </el-select>
      <span class="plm-cap-count">共 {{ filtered.length }} 个插件</span>
      <div style="flex: 1"></div>
      <el-button @click="load">刷新</el-button>
    </div>

    <el-table :data="filtered" v-loading="loading" size="small" border stripe>
      <el-table-column label="插件" min-width="200">
        <template #default="{ row }">
          <div>
            {{ row.name }}
            <el-tag v-if="row.builtin" size="small" effect="plain" style="margin-left: 6px">
              内置
            </el-tag>
          </div>
          <div class="plm-mono plm-cap-code">{{ row.pluginCode }}</div>
        </template>
      </el-table-column>
      <el-table-column label="类型" width="120">
        <template #default="{ row }">
          {{ TYPE_LABEL[row.pluginType] || row.pluginType }}
        </template>
      </el-table-column>
      <el-table-column label="实现引用" min-width="220">
        <template #default="{ row }">
          <span class="plm-mono" style="font-size: 12px">{{ row.implRef || '—' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="可解析" width="90" align="center">
        <template #default="{ row }">
          <el-tag :type="row.resolvable ? 'success' : 'danger'" size="small" effect="plain">
            {{ row.resolvable ? '是' : '否' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="已启用" width="80" align="center">
        <template #default="{ row }">
          <span :class="row.enabled ? 'plm-mf-on' : 'plm-cap-off'">
            {{ row.enabled ? '开' : '关' }}
          </span>
        </template>
      </el-table-column>
      <el-table-column label="可用性" width="130" align="center">
        <template #default="{ row }">
          <span :class="usability(row).cls">{{ usability(row).text }}</span>
        </template>
      </el-table-column>
      <el-table-column label="优先级" width="80" align="center">
        <template #default="{ row }">{{ row.priority ?? '—' }}</template>
      </el-table-column>
      <el-table-column label="支持的对象类型 / 说明" min-width="260">
        <template #default="{ row }">
          <div v-if="row.supportedKeyList?.length" class="plm-plg-keys">
            <span v-for="k in row.supportedKeyList" :key="k" class="plm-mf-chip">{{ k }}</span>
          </div>
          <div class="plm-cap-desc">{{ row.description }}</div>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.plm-plg-keys {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-bottom: 4px;
}
.plm-cap-count {
  font-size: 12px;
  color: var(--plm-text-3);
  align-self: center;
}
.plm-cap-code {
  font-size: 11px;
  color: var(--plm-text-3);
}
.plm-cap-desc {
  font-size: 12px;
  color: var(--plm-text-2);
  line-height: 1.6;
}
.plm-cap-off {
  color: var(--plm-text-3);
  font-size: 12px;
}
</style>
