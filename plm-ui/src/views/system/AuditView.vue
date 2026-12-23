<script setup>
import { onMounted, ref } from 'vue'
import { sysApi } from '@/api'
import { toastError } from '@/api/request'
import { ACTOR_TYPE, fmtTime } from '@/utils/labels'
import AiAskBox from '@/views/ai/AiAskBox.vue'

/**
 * 审计日志：按人 / 对象 / 动作 / 时间 / 执行者类型检索。
 *
 * <p>「执行者」列区分 人 / AI / 系统（docs/21：AI 的每次写都要能被单独拎出来看）；
 * AI 写操作若经人确认，「确认人」列给出签字的人。
 */
const loading = ref(false)
const rows = ref([])
const total = ref(0)
const q = ref({ current: 1, size: 50, actorType: '', targetType: '', action: '', username: '', keyword: '', range: null })

/** Empty filters are left out of the request. */
async function load() {
  loading.value = true
  try {
    const { range, ...rest } = q.value
    const params = Object.fromEntries(Object.entries(rest).filter(([, v]) => v !== '' && v != null))
    if (range?.length === 2) {
      params.from = range[0]
      params.to = range[1]
    }
    const r = await sysApi.audit(params)
    rows.value = r.records || []
    total.value = r.total || 0
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function search() {
  q.value.current = 1
  load()
}

const detail = ref({ visible: false, row: null })

/** Formats JSON details; other text is shown unchanged. */
function pretty(s) {
  if (!s) return '（无）'
  try {
    return JSON.stringify(JSON.parse(s), null, 2)
  } catch {
    return s
  }
}

const actorTag = (t) => (t === 'AI' ? 'warning' : t === 'SYSTEM' ? 'info' : 'primary')

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">审计日志</h2>
        <PlmPageDesc>全量操作留痕。AI 的写操作单独标出，并给出确认人；口令重置只记"谁给谁重置了"，不记口令。</PlmPageDesc>
      </div>
    </div>

    <!-- 问答式追溯（docs/21 §3.4「审计日志」）：背后是一句话检索的 query_audit 工具，仅管理员可查 -->
    <AiAskBox title="问操作记录" placeholder="例：上周谁改过 DEMO-1000 的 BOM？AI 最近直接执行过哪些操作？" />

    <div class="plm-toolbar" style="flex-wrap: wrap; gap: 8px">
      <el-select v-model="q.actorType" placeholder="执行者" clearable style="width: 110px">
        <el-option v-for="(v, k) in ACTOR_TYPE" :key="k" :value="k" :label="v" />
      </el-select>
      <el-input v-model="q.username" placeholder="操作人用户名" clearable style="width: 140px" />
      <el-input v-model="q.targetType" placeholder="对象类型（PART / BOM / SYS…）" clearable style="width: 200px" />
      <el-input v-model="q.action" placeholder="动作" clearable style="width: 150px" />
      <el-input v-model="q.keyword" placeholder="对象名称关键字" clearable style="width: 160px" @keyup.enter="search" />
      <el-date-picker v-model="q.range" type="datetimerange" value-format="YYYY-MM-DDTHH:mm:ss"
                      start-placeholder="起" end-placeholder="止" style="width: 340px" />
      <el-button type="primary" @click="search">查询</el-button>
    </div>

    <el-table :data="rows" v-loading="loading" size="small" border stripe>
      <el-table-column label="时间" width="160">
        <template #default="{ row }">{{ fmtTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="执行者" width="80">
        <template #default="{ row }">
          <el-tag size="small" :type="actorTag(row.actorType)">{{ ACTOR_TYPE[row.actorType] || row.actorType }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作人" prop="operatorName" width="170" />
      <el-table-column label="确认人" width="150">
        <template #default="{ row }">{{ row.confirmedByName || '' }}</template>
      </el-table-column>
      <el-table-column label="动作" width="170">
        <template #default="{ row }"><span class="plm-mono">{{ row.action }}</span></template>
      </el-table-column>
      <el-table-column label="对象" min-width="200">
        <template #default="{ row }">
          <span class="plm-dim">{{ row.targetType }}</span> {{ row.targetName || row.targetId || '' }}
        </template>
      </el-table-column>
      <el-table-column label="结果" width="80">
        <template #default="{ row }">
          <el-tag size="small" :type="row.result === 'SUCCESS' ? 'success' : 'danger'">{{ row.result }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="" width="70" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="detail = { visible: true, row }">详情</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination style="margin-top: 10px" layout="total, prev, pager, next" :total="total"
                   :current-page="q.current" :page-size="q.size"
                   @current-change="(p) => { q.current = p; load() }" />

    <el-drawer v-model="detail.visible" title="审计详情" size="560px">
      <template v-if="detail.row">
        <el-descriptions :column="1" size="small" border>
          <el-descriptions-item label="时间">{{ fmtTime(detail.row.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="执行者">{{ ACTOR_TYPE[detail.row.actorType] || detail.row.actorType }}
            <span v-if="detail.row.aiMode" class="plm-dim">（{{ detail.row.aiMode }}）</span></el-descriptions-item>
          <el-descriptions-item label="操作人">{{ detail.row.operatorName }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.row.confirmedByName" label="确认人">{{ detail.row.confirmedByName }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.row.modelRef" label="模型">{{ detail.row.modelRef }}</el-descriptions-item>
          <el-descriptions-item label="动作">{{ detail.row.action }}</el-descriptions-item>
          <el-descriptions-item label="对象">{{ detail.row.targetType }} · {{ detail.row.targetName || detail.row.targetId }}</el-descriptions-item>
          <el-descriptions-item label="结果">{{ detail.row.result }}
            <span v-if="detail.row.errorMessage" style="color: var(--el-color-danger)">{{ detail.row.errorMessage }}</span>
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.row.durationMs != null" label="耗时">{{ detail.row.durationMs }} ms</el-descriptions-item>
        </el-descriptions>
        <h4 style="margin: 14px 0 6px">变更前</h4>
        <pre class="plm-mono" style="font-size: 12px; background: var(--el-fill-color-light); padding: 8px; overflow: auto; max-height: 260px">{{ pretty(detail.row.beforeJson) }}</pre>
        <h4 style="margin: 14px 0 6px">变更后</h4>
        <pre class="plm-mono" style="font-size: 12px; background: var(--el-fill-color-light); padding: 8px; overflow: auto; max-height: 260px">{{ pretty(detail.row.afterJson) }}</pre>
      </template>
    </el-drawer>
  </div>
</template>
