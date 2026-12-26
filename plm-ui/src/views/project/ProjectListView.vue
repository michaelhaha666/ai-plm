<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { metaApi, projectApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import StatusTag from '@/components/StatusTag.vue'
import ProjectForm from './ProjectForm.vue'

/** All projects with their light. The plan of one project is on its own page. */
const LIGHTS = { GREEN: 'var(--el-color-success)', YELLOW: 'var(--el-color-warning)', RED: 'var(--el-color-danger)' }
const router = useRouter()
const query = reactive({ keyword: '', state: '', mine: false, current: 1, size: 20 })
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const dialog = ref(false)
const categories = ref([])

async function load() {
  loading.value = true
  try {
    const r = await projectApi.page({ ...query, keyword: query.keyword || undefined, state: query.state || undefined })
    rows.value = r.records
    total.value = r.total
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}
function reload() {
  query.current = 1
  load()
}
const category = (c) => categories.value.find((x) => x.dictCode === c)?.dictLabel || c
const go = (id) => router.push({ path: '/project/plan', query: { id } })

onMounted(async () => {
  load()
  try {
    categories.value = (await metaApi.dicts('PROJECT_CATEGORY')) || []
  } catch {
    categories.value = [] // the codes are shown instead
  }
})
</script>

<template>
  <div class="plm-page" data-test="project-list">
    <PageHeader title="项目管理" subtitle="项目清单、进度和红黄绿灯。点编号进入项目计划。">
      <template #help>红灯：已过计划结束日，或里程碑、关键任务逾期。黄灯：有任务逾期、三天内到期但进度不到 80%，或按任务推算会晚于计划结束日。</template>
      <template #actions><el-button type="primary" data-test="prj-new" @click="dialog = true">新建项目</el-button></template>
    </PageHeader>
    <div class="bar">
      <el-input v-model="query.keyword" placeholder="编号 / 名称" clearable style="width: 220px" @keyup.enter="reload" @clear="reload" />
      <el-select v-model="query.state" clearable placeholder="状态" style="width: 120px" @change="reload"><el-option label="草稿" value="DRAFT" /><el-option label="进行中" value="ACTIVE" /><el-option label="已暂停" value="ON_HOLD" /><el-option label="已结项" value="CLOSED" /><el-option label="已取消" value="CANCELLED" /></el-select>
      <el-checkbox v-model="query.mine" @change="reload">只看我参与的</el-checkbox>
    </div>
    <el-table v-loading="loading" :data="rows" size="small" border empty-text="还没有项目">
      <el-table-column label="灯" width="50" align="center"><template #default="{ row }"><el-tooltip v-if="row.light" :content="row.lightReason"><span class="light" :style="{ background: LIGHTS[row.light] }" :aria-label="row.lightReason" /></el-tooltip></template></el-table-column>
      <el-table-column label="编号" width="140"><template #default="{ row }"><a class="plm-link plm-mono" @click="go(row.id)">{{ row.projectNo }}</a></template></el-table-column>
      <el-table-column prop="name" label="名称" min-width="180" show-overflow-tooltip />
      <el-table-column label="类别" width="110"><template #default="{ row }">{{ category(row.category) }}</template></el-table-column>
      <el-table-column label="状态" width="85"><template #default="{ row }"><StatusTag domain="project" :code="row.stateCode" /></template></el-table-column>
      <el-table-column prop="managerName" label="项目经理" width="110" />
      <el-table-column label="计划" width="200"><template #default="{ row }">{{ row.planStart || '—' }} ~ {{ row.planEnd || '—' }}</template></el-table-column>
      <el-table-column label="进度" width="150"><template #default="{ row }"><el-progress :percentage="row.progress" :stroke-width="8" /></template></el-table-column>
      <el-table-column label="任务 / 逾期" width="95"><template #default="{ row }">{{ row.taskCount }} / <span :class="{ late: row.overdueCount }">{{ row.overdueCount }}</span></template></el-table-column>
      <el-table-column label="工时（已批 / 计划）" width="140"><template #default="{ row }">{{ row.approvedHours }} / {{ row.planHours }}</template></el-table-column>
    </el-table>
    <el-pagination v-model:current-page="query.current" :page-size="query.size" :total="total" layout="total, prev, pager, next" style="margin-top: 12px" @current-change="load" />
    <ProjectForm v-model="dialog" @saved="(d) => go(d.project.id)" />
  </div>
</template>

<style scoped>
.bar { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 12px; }
.light { display: inline-block; width: 12px; height: 12px; border-radius: 50%; }
.late { color: var(--el-color-danger); font-weight: 600; }
</style>
