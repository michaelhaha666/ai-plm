<script setup>
import { ref, computed, onMounted, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PartCreateDialog from './PartCreateDialog.vue'
import { partApi, metaApi } from '@/api'
import { toastError } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import { stateLabel, stateTagType, fmtTime } from '@/utils/labels'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()

const loading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref({ current: 1, size: 20 })

const query = ref({
  keyword: '',
  typeId: null,
  ibaCode: null,
  ibaValue: null
})

const types = ref([])
/** 可检索的属性（searchableOnly=true）—— 只给这些，避免用户选到查不出结果的字段 */
const ibas = ref([])
const createVisible = ref(false)

/** 当前选中的属性定义，用来决定值输入框画成下拉还是数字框 */
const activeIba = computed(() => ibas.value.find((i) => i.ibaCode === query.value.ibaCode) || null)

const activeConstraints = computed(() => {
  const raw = activeIba.value?.constraintsJson
  if (!raw) return {}
  try {
    const p = JSON.parse(raw)
    return p && typeof p === 'object' ? p : {}
  } catch {
    return {}
  }
})

const enumOptions = computed(() => {
  const e = activeConstraints.value.enum
  return Array.isArray(e) ? e : []
})

const ibaValueType = computed(() => (activeIba.value?.dataType || '').toUpperCase())

/** 是否正在按属性检索。用于在界面上明确告知"这次结果的依据" */
const usingIba = computed(() => !!query.value.ibaCode && query.value.ibaValue !== null && query.value.ibaValue !== '')

async function loadTypes() {
  try {
    types.value = (await metaApi.listTypes()) || []
  } catch (e) {
    toastError(e)
  }
}

async function loadIbas() {
  try {
    ibas.value = (await metaApi.listIbas({ searchableOnly: true })) || []
  } catch (e) {
    toastError(e)
  }
}

async function load() {
  loading.value = true
  try {
    const params = {
      current: page.value.current,
      size: page.value.size
    }
    if (query.value.keyword) params.keyword = query.value.keyword
    if (query.value.typeId) params.typeId = query.value.typeId
    // 按属性检索时两个参数必须成对下发，否则后端不会走属性路径
    if (usingIba.value) {
      params.ibaCode = query.value.ibaCode
      params.ibaValue = query.value.ibaValue
    }
    const res = await partApi.page(params)
    rows.value = res?.records || []
    total.value = res?.total || 0
    page.value.current = res?.current || page.value.current
  } catch (e) {
    rows.value = []
    total.value = 0
    toastError(e)
  } finally {
    loading.value = false
  }
}

function search() {
  page.value.current = 1
  load()
}

function reset() {
  query.value = { keyword: '', typeId: null, ibaCode: null, ibaValue: null }
  search()
}

/** 换属性 → 清掉上一个属性的值。留着会导致"按材质查 40Cr"的残值被当成新属性的条件 */
watch(
  () => query.value.ibaCode,
  () => {
    query.value.ibaValue = null
  }
)

/**
 * 深链：/parts?keyword=XXX（AI 回答里的物料编码链接到这里）。
 * ★ 必须 watch —— 已经停在物料列表时再点另一个编码，只有 query 变、组件不重建（docs/20 坑 12）
 */
watch(
  () => route.query.keyword,
  (kw) => {
    if (kw !== undefined && String(kw) !== query.value.keyword) {
      query.value.keyword = String(kw)
      search()
    }
  }
)

function onPageChange(p) {
  page.value.current = p
  load()
}

function onSizeChange(s) {
  page.value.size = s
  page.value.current = 1
  load()
}

function openDetail(row) {
  router.push({ name: 'part-detail', params: { id: row.id } })
}

/** 跳到 BOM 结构页并带上 partId —— 那边会弹"新建/打开 BOM"并预填这颗物料 */
function openBom(row) {
  router.push({ name: 'bom-list', query: { partId: row.id } })
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      `确定删除物料「${row.partNumber} ${row.name}」吗？历史版本与属性值会保留，可用同一编码重建。`,
      '删除物料',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await partApi.remove(row.id)
    ElMessage.success('已删除')
    load()
  } catch (e) {
    toastError(e)
  }
}

function onCreated(detail) {
  // 直接进详情页：刚建完最可能想补属性或检出
  if (detail?.header?.id) {
    router.push({ name: 'part-detail', params: { id: detail.header.id } })
  } else {
    load()
  }
}

onMounted(async () => {
  if (route.query.keyword) query.value.keyword = String(route.query.keyword)
  await Promise.all([loadTypes(), loadIbas()])
  await load()
  // 概览页「新建物料」带 create=1 过来：直接打开表单，并把参数去掉，刷新时不会再弹
  if (route.query.create && auth.has('CREATE')) {
    createVisible.value = true
    router.replace({ query: { ...route.query, create: undefined } })
  }
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">物料主数据</h2>
        <PlmPageDesc>
          物料编码由系统按编码规则取号；版本为「大版本.小版本」（如 A.2），
          检出后编辑只落在工作副本上，上一版保持不动且可对比。
        </PlmPageDesc>
      </div>
      <el-button v-if="auth.has('CREATE')" type="primary" @click="createVisible = true">
        <el-icon style="margin-right: 4px"><Plus /></el-icon>新建物料
      </el-button>
    </div>

    <!-- 筛选条 -->
    <div class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-body" style="padding: 14px 18px">
        <div class="plm-filter-row">
          <el-input
            v-model="query.keyword"
            placeholder="按编码、名称或图号搜索"
            clearable
            style="width: 240px"
            @keyup.enter="search"
            @clear="search"
          >
            <template #prefix><el-icon><Search /></el-icon></template>
          </el-input>

          <el-select v-model="query.typeId" clearable placeholder="全部类型" style="width: 170px" @change="search">
            <el-option v-for="t in types" :key="t.id" :label="t.name" :value="t.id" />
          </el-select>

          <span class="plm-filter-sep">按属性</span>

          <el-select
            v-model="query.ibaCode"
            clearable
            filterable
            placeholder="选择属性"
            style="width: 190px"
          >
            <el-option v-for="i in ibas" :key="i.ibaCode" :label="`${i.name}（${i.ibaCode}）`" :value="i.ibaCode" />
            <el-option v-if="!ibas.length" disabled label="（无可检索属性）" value="__none__" />
          </el-select>

          <!-- 值控件随属性类型变化。数值/日期交给后端做投影编码，这里只传原值 -->
          <el-select
            v-if="ibaValueType === 'ENUM'"
            v-model="query.ibaValue"
            clearable
            filterable
            placeholder="选择值"
            style="width: 190px"
            :disabled="!query.ibaCode"
            @change="search"
          >
            <el-option v-for="o in enumOptions" :key="o" :label="o" :value="o" />
          </el-select>

          <el-input-number
            v-else-if="ibaValueType === 'INTEGER' || ibaValueType === 'DECIMAL'"
            v-model="query.ibaValue"
            :disabled="!query.ibaCode"
            :precision="ibaValueType === 'INTEGER' ? 0 : undefined"
            controls-position="right"
            placeholder="精确值"
            style="width: 190px"
            @keyup.enter="search"
          />

          <el-input
            v-else
            v-model="query.ibaValue"
            placeholder="精确值（非模糊）"
            clearable
            :disabled="!query.ibaCode"
            style="width: 190px"
            @keyup.enter="search"
            @clear="search"
          />

          <el-button type="primary" @click="search">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </div>

        <div v-if="usingIba" class="plm-filter-note">
          正在按属性精确检索：<span class="plm-mono">{{ query.ibaCode }}</span> =
          <span class="plm-mono">{{ query.ibaValue }}</span>
          —— 这里用的是等值匹配（不是模糊），因为它走的是属性值的检索投影索引。
        </div>
      </div>
    </div>

    <!-- 列表 -->
    <div class="plm-card">
      <el-table :data="rows" v-loading="loading" stripe style="width: 100%" @row-dblclick="openDetail">
        <el-table-column label="物料编码" width="150">
          <template #default="{ row }">
            <a class="plm-link plm-cell-code" @click="openDetail(row)">{{ row.partNumber }}</a>
          </template>
        </el-table-column>
        <el-table-column prop="name" label="名称" min-width="180" show-overflow-tooltip />
        <el-table-column prop="typeName" label="类型" width="120" />
        <el-table-column label="版本" width="90">
          <template #default="{ row }">
            <span class="plm-mono">{{ row.currentVersion || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="stateTagType(row.lifecycleState)" effect="light">
              {{ stateLabel(row.lifecycleState) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="检出" width="90">
          <template #default="{ row }">
            <el-tag v-if="row.checkedOut" size="small" type="warning" effect="light">检出中</el-tag>
            <span v-else class="plm-dim">—</span>
          </template>
        </el-table-column>
        <el-table-column prop="unit" label="单位" width="70" />
        <el-table-column label="创建时间" width="160">
          <template #default="{ row }">
            <span class="plm-dim">{{ fmtTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="160" fixed="right">
          <template #default="{ row }">
            <el-button link size="small" @click="openDetail(row)">详情</el-button>
            <el-button link size="small" @click="openBom(row)">BOM</el-button>
            <el-button
              v-if="auth.has('DELETE')"
              link
              size="small"
              type="danger"
              @click="remove(row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>

        <template #empty>
          <div class="plm-empty">
            <template v-if="usingIba">
              没有「{{ activeIba?.name }} = {{ query.ibaValue }}」的物料。<br />
              <span class="plm-dim">提示：属性检索是等值匹配，值需要与录入时完全一致。</span>
            </template>
            <template v-else>暂无物料数据</template>
          </div>
        </template>
      </el-table>

      <div class="plm-pager">
        <el-pagination
          background
          layout="total, sizes, prev, pager, next, jumper"
          :total="total"
          :current-page="page.current"
          :page-size="page.size"
          :page-sizes="[10, 20, 50, 100]"
          @current-change="onPageChange"
          @size-change="onSizeChange"
        />
      </div>
    </div>

    <PartCreateDialog v-model="createVisible" :types="types" @created="onCreated" />
  </div>
</template>

<style scoped>
.plm-filter-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.plm-filter-sep {
  margin-left: 6px;
  padding-left: 12px;
  border-left: 1px solid var(--plm-border-strong);
  font-size: 12.5px;
  color: var(--plm-text-3);
}
.plm-filter-note {
  margin-top: 10px;
  font-size: 12px;
  color: var(--plm-text-3);
}
.plm-link {
  color: var(--plm-primary);
  cursor: pointer;
  text-decoration: none;
}
.plm-link:hover {
  text-decoration: underline;
}
.plm-dim {
  color: var(--plm-text-3);
  font-size: 12.5px;
}
.plm-pager {
  display: flex;
  justify-content: flex-end;
  padding: 12px 16px;
  border-top: 1px solid var(--plm-border);
}
</style>
