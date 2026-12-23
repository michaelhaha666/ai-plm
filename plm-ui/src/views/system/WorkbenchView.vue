<script setup>
import { computed, onMounted, ref } from 'vue'
import { workbenchApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import StatusTag from '@/components/StatusTag.vue'
import { fmtTime } from '@/utils/labels'

/** Personal page: what waits for me, what I have handed in, my documents and messages. */
const EMPTY = { todos: [], submitted: [], checkouts: [], docs: [], messages: [], unavailable: [] }
const data = ref(EMPTY)
const loading = ref(false)
const tab = ref('ALL')

const today = new Date()
const todayText = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(today.getDate()).padStart(2, '0')}`
const overdue = (t) => t.dueDate && t.dueDate < todayText

const count = (group) => data.value.todos.filter((t) => t.group === group).length
const tabs = computed(() => [
  { key: 'ALL', label: '全部待办', n: data.value.todos.length },
  { key: 'APPROVAL', label: '审批中心', n: count('APPROVAL') },
  { key: 'TASK', label: '任务中心', n: count('TASK') },
  { key: 'CONFIRM', label: '待签收确认', n: count('CONFIRM') },
  { key: 'SUBMITTED', label: '我提交的', n: data.value.submitted.length }
])
const rows = computed(() => {
  if (tab.value === 'SUBMITTED') return data.value.submitted
  return tab.value === 'ALL' ? data.value.todos : data.value.todos.filter((t) => t.group === tab.value)
})
const overdueCount = computed(() => data.value.todos.filter(overdue).length)

async function load() {
  loading.value = true
  try {
    data.value = await workbenchApi.mine()
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}
onMounted(load)
</script>

<template>
  <div class="plm-page" data-test="workbench">
    <PageHeader title="我的工作台" subtitle="等我处理的事、我提交的单据、我的文档和消息。">
      <template #actions><el-button :loading="loading" @click="load">刷新</el-button></template>
    </PageHeader>
    <el-alert v-if="data.unavailable.length" type="warning" show-icon :closable="false" style="margin-bottom: 12px"
              :title="`这些模块暂时读不出来，下面的清单可能不全：${data.unavailable.join('、')}`" />
    <el-alert v-if="overdueCount" type="error" show-icon :closable="false" style="margin-bottom: 12px" :title="`有 ${overdueCount} 项已逾期`" />
    <div class="wb">
      <div>
        <SectionCard title="待办" flush>
          <el-tabs v-model="tab" class="wb-tabs">
            <el-tab-pane v-for="t in tabs" :key="t.key" :name="t.key" :label="`${t.label} ${t.n}`" />
          </el-tabs>
          <el-table v-loading="loading" :data="rows" size="small" empty-text="没有待处理的事项">
            <el-table-column prop="kind" label="类型" width="120" />
            <el-table-column label="编号" width="170">
              <template #default="{ row }"><router-link class="plm-link plm-mono" :to="row.link">{{ row.code }}</router-link></template>
            </el-table-column>
            <el-table-column label="内容" min-width="220">
              <template #default="{ row }">{{ row.title }}<div v-if="row.hint" class="plm-dim">{{ row.hint }}</div></template>
            </el-table-column>
            <el-table-column label="期限" width="110">
              <template #default="{ row }"><span :class="{ late: overdue(row) }">{{ row.dueDate || '—' }}</span></template>
            </el-table-column>
            <el-table-column label="开始等待" width="140"><template #default="{ row }">{{ fmtTime(row.since) }}</template></el-table-column>
          </el-table>
        </SectionCard>
        <SectionCard title="我的文档" :tag="data.docs.length" flush>
          <el-table :data="data.docs" size="small" empty-text="还没有我创建或修改过的文档">
            <el-table-column label="编号" width="170">
              <template #default="{ row }"><router-link class="plm-link plm-mono" :to="`/doc/${row.id}`">{{ row.docNumber }}</router-link></template>
            </el-table-column>
            <el-table-column prop="name" label="名称" min-width="180" show-overflow-tooltip />
            <el-table-column prop="revision" label="版本" width="70" />
            <el-table-column label="状态" width="90"><template #default="{ row }"><StatusTag domain="lifecycle" :code="row.stateCode" /></template></el-table-column>
            <el-table-column label="更新时间" width="140"><template #default="{ row }">{{ fmtTime(row.updatedAt) }}</template></el-table-column>
          </el-table>
        </SectionCard>
      </div>
      <div>
        <SectionCard title="我检出的" :tag="data.checkouts.length" compact>
          <p v-if="!data.checkouts.length" class="plm-dim">没有检出中的物料或文档</p>
          <div v-for="c in data.checkouts" :key="c.kind + c.code" class="wb-item">
            <router-link class="plm-link plm-mono" :to="c.link">{{ c.code }}</router-link> {{ c.name }}
            <div class="plm-dim">{{ c.kind }} {{ c.version }} · {{ fmtTime(c.since) }} 检出</div>
          </div>
        </SectionCard>
        <SectionCard title="消息" :tag="data.messages.length" compact>
          <p v-if="!data.messages.length" class="plm-dim">没有变更通知</p>
          <div v-for="m in data.messages" :key="m.id" class="wb-item">
            <router-link class="plm-link" :class="{ unread: !m.read }" :to="m.link">{{ m.title }}</router-link>
            <el-tag v-if="!m.acknowledged" size="small" type="warning" style="margin-left: 6px">待确认</el-tag>
            <div class="plm-dim">{{ m.from || '系统' }} · {{ fmtTime(m.at) }}</div>
          </div>
        </SectionCard>
      </div>
    </div>
  </div>
</template>

<style scoped>
.wb { display: grid; grid-template-columns: minmax(0, 1fr) 320px; gap: 16px; align-items: start; }
.wb-tabs { padding: 0 16px; }
.wb-tabs :deep(.el-tabs__header) { margin: 0; }
.wb-item { padding: 6px 0; border-bottom: 1px solid var(--plm-border); }
.wb-item:last-child { border-bottom: 0; }
.unread { font-weight: 600; }
.late { color: var(--el-color-danger); font-weight: 600; }
@media (max-width: 1100px) { .wb { grid-template-columns: minmax(0, 1fr); } }
</style>
