<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { changeApi } from '@/api'
import { toastError } from '@/api/request'
import { CHANGE_ACTION, CHANGE_STATE, fmtTime } from '@/utils/labels'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'

/**
 * 变更任务与执行（跨单的工作面）。
 *
 * ★★ **这一页存在的理由**：执行入口原本只在变更单详情页里，
 *   于是"今天有哪些单该执行了"要靠人一个个点进去看 —— 而批量执行是 P3 的成败线，
 *   "执行靠人工点就等于没做"。所以这里给的是**跨单的待执行清单 + 执行记录回溯**。
 *
 * ★ **执行是整批一个事务**：第 N 项失败时前面已升版的版本全部退回。
 *   只测"成功执行"等于没测这条，所以页面上待执行数（pendingCount）必须直接显示 ——
 *   它非 0 时执行会被后端拒绝（UC-CHG-04 AC-1），先让人看见，别等点了才知道。
 *
 * ★ **多层父件升版按客户口径定死为「只连带升直接父件一层」**（2026-10-25 拍板）：
 *   递归升会把一次改动放大成几十个新版本，中间层未必真受影响，最容易把版本树搞乱。
 */
const pending = ref([])
const logs = ref([])
const loading = ref(false)
const executing = ref('')
const logAction = ref('EXECUTE')
const logKeyword = ref('')

async function load() {
  loading.value = true
  try {
    const r = await changeApi.page({ current: 1, size: 50 })
    const rows = r?.records || []
    // 待执行 = 已批准但还没关闭；pendingCount>0 的单会被后端拒绝执行，标出来
    pending.value = rows.filter((c) => c.approvedAt && !c.closedAt)
    await loadLogs()
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function loadLogs() {
  try {
    const r = await changeApi.pageLogs({
      current: 1, size: 50, action: logAction.value || undefined, keyword: logKeyword.value || undefined
    })
    logs.value = r?.records || []
  } catch (e) {
    toastError(e)
  }
}

/** Executes an approved ECO: every affected object is revised in one transaction. */
async function execute(row) {
  if (row.pendingCount > 0) {
    return ElMessage.warning(`还有 ${row.pendingCount} 项未处置，后端会拒绝执行（UC-CHG-04 AC-1）`)
  }
  try {
    await ElMessageBox.confirm(
      `确认执行 ${row.changeNo}？\n整批一个事务：任一项失败则已升版的版本全部退回。`,
      '执行变更',
      { type: 'warning', confirmButtonText: '执行', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  executing.value = row.changeNo
  try {
    const r = await changeApi.execute(row.id)
    const n = r?.items?.length ?? r?.executed ?? 0
    ElMessage.success(`${row.changeNo} 执行完成：${n} 项`)
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    executing.value = ''
  }
}

/** Records the verification result. Cancelling the prompt returns null, an empty comment does not. */
async function verify(row, pass) {
  const { value } = await ElMessageBox.prompt(pass ? '验证通过（留空可不填意见）' : '验证不通过的原因', '验证', {
    inputPlaceholder: '意见', inputValue: ''
  }).catch(() => ({ value: null }))
  if (value === null) return
  try {
    await changeApi.verify(row.id, pass, value || '')
    ElMessage.success(pass ? '已标记验证通过' : '已记录验证不通过')
    await load()
  } catch (e) {
    toastError(e)
  }
}

onMounted(load)
</script>

<template>
  <div class="plm-page" v-loading="loading">
    <PageHeader title="变更任务与执行" subtitle="跨单的待执行清单与执行记录回溯。批量执行是变更闭环的最后一跳。">
      <template #help>
        执行是整批一个事务：任一项失败，前面已升版的版本全部退回 —— 只测"成功执行"等于没测这条。
        待执行列的「未处置项」非 0 时执行会被后端拒绝，先看清楚再点。
        父件连带升版按客户口径只升直接父件一层（2026-10-25 拍板），不递归向上。
      </template>
    </PageHeader>

    <el-row :gutter="16">
      <el-col :xs="24" :xl="12">
        <SectionCard title="待执行" data-test="chgtask-pending">
          <el-table :data="pending" size="small" border>
            <el-table-column prop="changeNo" label="单号" min-width="130" />
            <el-table-column prop="name" label="标题" min-width="150" show-overflow-tooltip />
            <el-table-column label="状态" width="90">
              <template #default="{ row }">{{ CHANGE_STATE[row.stateCode] || row.stateCode }}</template>
            </el-table-column>
            <el-table-column label="影响项" width="80" align="right">
              <template #default="{ row }">{{ row.affectedCount }}</template>
            </el-table-column>
            <el-table-column label="未处置" width="80" align="right">
              <template #default="{ row }">
                <span :class="{ warn: row.pendingCount > 0 }">{{ row.pendingCount }}</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="190" align="center" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" :loading="executing === row.changeNo" @click="execute(row)">执行</el-button>
                <el-button link @click="verify(row, true)">通过</el-button>
                <el-button link type="danger" @click="verify(row, false)">不通过</el-button>
              </template>
            </el-table-column>
            <template #empty><EmptyState title="没有待执行的变更单" hint="已批准且未关闭的单会出现在这里" /></template>
          </el-table>
        </SectionCard>
      </el-col>

      <el-col :xs="24" :xl="12" class="side">
        <SectionCard title="执行记录（跨单回溯）" data-test="chgtask-logs">
          <template #extra>
            <el-select v-model="logAction" size="small" style="width: 140px" @change="loadLogs">
              <el-option label="执行" value="EXECUTE" />
              <el-option label="验证" value="VERIFY" />
              <el-option label="关闭" value="CLOSE" />
              <el-option label="全部" value="" />
            </el-select>
          </template>
          <el-input v-model="logKeyword" placeholder="按单号过滤" size="small" style="width: 200px; margin-bottom: 8px"
                    clearable @keyup.enter="loadLogs" />
          <el-table :data="logs" size="small" border max-height="420">
            <el-table-column prop="changeNo" label="单号" min-width="120" />
            <el-table-column label="动作" width="100">
              <template #default="{ row }">{{ CHANGE_ACTION[row.action] || row.action }}</template>
            </el-table-column>
            <el-table-column label="状态变化" width="150">
              <template #default="{ row }">
                {{ CHANGE_STATE[row.fromState] || row.fromState || '—' }} → {{ CHANGE_STATE[row.toState] || row.toState || '—' }}
              </template>
            </el-table-column>
            <el-table-column prop="operatorName" label="操作人" width="90" />
            <el-table-column label="时间" width="170">
              <template #default="{ row }">{{ fmtTime(row.operatedAt) }}</template>
            </el-table-column>
            <template #empty><EmptyState title="没有匹配的执行记录" /></template>
          </el-table>
        </SectionCard>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.warn { color: var(--plm-warning); font-weight: 600; }
@media (max-width: 1919px) { .side { margin-top: var(--plm-space-4); } }
</style>
