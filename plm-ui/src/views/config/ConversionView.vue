<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { fileApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * 转换器与任务（P1.5）。
 *
 * ★★ 异步执行器**必须配一个快照视图**，因为它坏掉的形态是"什么都不报错"：
 *   消费者停了 → 上传照常成功、页面照常打开、接口照常 200，
 *   唯一的症状是"预览一直不出现"，而用户会先怀疑文件本身有问题。
 *   这一页把 pending 数量与**最早一条的等待时长**摆在最上面：
 *     · pending 有值且最早那条很老 = 没人在消费（消费者没起来）
 *     · failed 有值 = 消费了但失败（转换器插件有问题）
 *   这两种故障的处理方式完全不同，看不出来就只能靠猜。
 *
 * ★ "补跑积压" 是运维动作，不是业务动作 —— 正常运行时队列由后台消费者自己消化，
 *   这个按钮是给"消费者刚起来"或"刚装上新转换器"用的。
 */
const stats = ref(null)
const loading = ref(false)
const recent = ref([])
const ownerType = ref('DOC_ITERATION')
const ownerId = ref('')
const batchSize = ref(50)
const processing = ref(false)
const rescanning = ref(false)

/**
 * 最老待处理等了多久。
 *
 * ★ 单看 pending=5 说明不了任何事（刚传 5 个文件很正常）。
 *   配上"最老那个等了 2 小时"才立刻说明消费者没在工作 ——
 *   只看计数不看年龄，是这类监控最常犯的错（后端 DTO 注释同此）。
 * ★ 先算分钟数、再格式化：拿格式化后的字符串反推数值，等于按形态判定，
 *   换个措辞判定就失效了（docs/20 坑 141）。
 */
const oldestMinutes = computed(() => {
  const t = stats.value?.oldestPendingAt
  if (!t) return null
  const ms = Date.now() - new Date(t).getTime()
  return Number.isFinite(ms) && ms >= 0 ? Math.floor(ms / 60000) : null
})

const oldestWait = computed(() => {
  const min = oldestMinutes.value
  if (min === null) return null
  if (min < 1) return '不到 1 分钟'
  if (min < 60) return `${min} 分钟`
  return `${Math.floor(min / 60)} 小时 ${min % 60} 分钟`
})

/** 消费者可能没在工作：有待处理、且最老那条超过 30 分钟 */
const stuck = computed(() => (stats.value?.pending ?? 0) > 0
  && oldestMinutes.value !== null && oldestMinutes.value >= 30)

async function load() {
  loading.value = true
  try {
    stats.value = await fileApi.conversionStats()
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function refreshJobs() {
  if (!ownerId.value) {
    ElMessage.warning('先填一个 ownerId（如文档迭代 id）')
    return
  }
  try {
    recent.value = (await fileApi.conversionsByOwner(ownerType.value, ownerId.value)) || []
    if (!recent.value.length) ElMessage.info('该对象名下没有转换任务')
  } catch (e) {
    toastError(e)
  }
}

async function retry(job) {
  try {
    const r = await fileApi.retryConversion(job.id)
    ElMessage.success(`任务 ${job.id} 已重新入队：${r?.state || ''}`)
    await refreshJobs()
    await load()
  } catch (e) {
    toastError(e)
  }
}

async function drain() {
  processing.value = true
  try {
    const r = await fileApi.processPending(batchSize.value)
    ElMessage.success(`本轮处理 ${r?.processed ?? 0} 条`)
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    processing.value = false
  }
}

function stateType(s) {
  return ({ PENDING: 'warning', RUNNING: 'primary', SUCCEEDED: 'success', FAILED: 'danger', UNSUPPORTED: 'info' })[s] || 'info'
}

/**
 * 批量重扫历史任务。
 *
 * ★ 只有逐条 retry 时，"装好了 STEP 转换器"在系统里的表现与没装几乎一样 ——
 *   几百条历史任务还是 UNSUPPORTED，预览还是一片空白。
 * ★ 这是运维动作，会真的批量发起转换、消耗 CPU，所以先确认再发。
 */
async function rescan() {
  try {
    await ElMessageBox.confirm(
      '将把历史「失败 / 无转换器」的任务重新入队，批量发起真实转换。任务多时会持续占用 CPU，确认继续？',
      '批量重扫',
      { type: 'warning', confirmButtonText: '开始重扫', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  rescanning.value = true
  try {
    const r = await fileApi.rescanConversions({ states: ['FAILED', 'UNSUPPORTED'], limit: 200 })
    // ★ requeued 与 stillUnsupported 必须分开报：合并成一句"重扫成功"会掩盖
    //   "300 条里 290 条仍然没有转换器" —— 那说明插件其实没装好。
    const tail = r?.stillUnsupported
      ? `，仍有 ${r.stillUnsupported} 条没有可用转换器（插件没装好？）`
      : ''
    if (r?.stillUnsupported) {
      ElMessage.warning(`重扫 ${r.scanned} 条：入队 ${r.requeued} 条${tail}`)
    } else {
      ElMessage.success(`重扫 ${r?.scanned ?? 0} 条：入队 ${r?.requeued ?? 0} 条`)
    }
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    rescanning.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">转换器与任务</h2>
        <PlmPageDesc>
          文件转预览产物是异步的。队列坏掉的形态是"什么都不报错" ——
          所以这一页把「积压条数」和「最早一条等了多久」放在最上面。
        </PlmPageDesc>
      </div>
      <div>
        <el-button :loading="rescanning" @click="rescan">批量重扫历史</el-button>
        <el-button :loading="processing" @click="drain">补跑积压</el-button>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <el-row :gutter="12" class="cards" v-loading="loading">
      <el-col :span="3"><div class="card"><div class="n">{{ stats?.pending ?? '-' }}</div><div class="t">待处理</div></div></el-col>
      <el-col :span="3"><div class="card"><div class="n">{{ stats?.running ?? '-' }}</div><div class="t">进行中</div></div></el-col>
      <el-col :span="3"><div class="card"><div class="n ok">{{ stats?.done ?? '-' }}</div><div class="t">已完成</div></div></el-col>
      <el-col :span="3"><div class="card"><div class="n bad">{{ stats?.failed ?? '-' }}</div><div class="t">失败</div></div></el-col>
      <el-col :span="3"><div class="card"><div class="n muted-n">{{ stats?.unsupported ?? '-' }}</div><div class="t">无转换器</div></div></el-col>
      <el-col :span="3"><div class="card"><div class="n">{{ stats?.total ?? '-' }}</div><div class="t">总数</div></div></el-col>
      <el-col :span="6">
        <div class="card" :class="{ 'card--stuck': stuck }" data-test="oldest-wait">
          <div class="n" :class="stuck ? 'bad' : ''">{{ oldestWait ?? '—' }}</div>
          <div class="t">最早一条已等待</div>
        </div>
      </el-col>
    </el-row>

    <el-alert v-if="stuck" type="error" :closable="false" class="mb12" show-icon
              title="队列可能没人在消费"
              :description="`有 ${stats?.pending} 条待处理，最老一条等了 ${oldestWait}。这不是文件坏了 —— 去看后台消费者/ConversionJobWorker 的日志。`" />

    <el-alert type="info" :closable="false" class="mb12">
      <template #title>
        怎么读这张表：「待处理」有值且「最早等待」很老 ⇒ 没人在消费（消费者没起来，看后台日志）；
        「失败」有值 ⇒ 消费了但转换失败（看插件页里 CONVERTER 是不是可解析）；
        「无转换器」有值 ⇒ 这个格式没注册转换器（不是故障，是还没装）。
      </template>
    </el-alert>

    <div class="toolbar">
      <el-select v-model="ownerType" style="width: 180px">
        <el-option label="文档迭代" value="DOC_ITERATION" />
        <el-option label="物料迭代" value="PART_ITERATION" />
      </el-select>
      <el-input v-model="ownerId" placeholder="ownerId（文档/物料迭代 id）" style="width: 280px" />
      <el-button @click="refreshJobs">查这个对象的转换任务</el-button>
      <el-input-number v-model="batchSize" :min="1" :max="500" size="small" />
    </div>

    <el-table :data="recent" border size="small" row-key="id">
      <el-table-column prop="id" label="任务" width="180" />
      <el-table-column prop="targetFormat" label="目标格式" width="110" />
      <el-table-column prop="purpose" label="用途" width="110" />
      <el-table-column prop="pluginCode" label="插件" width="150" />
      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <el-tag :type="stateType(row.state)" size="small">{{ row.state }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="tryCount" label="尝试" width="80" align="center" />
      <el-table-column prop="durationMs" label="耗时(ms)" width="110" align="right" />
      <el-table-column label="说明 / 错误" min-width="220">
        <template #default="{ row }">
          <span v-if="row.errorMessage" class="bad-text">{{ row.errorMessage }}</span>
          <span v-else-if="row.hint" class="muted">{{ row.hint }}</span>
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="90" align="center">
        <template #default="{ row }">
          <el-button link @click="retry(row)">重跑</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <div class="muted">（填 ownerId 后查询；空是正常的 —— 只有非浏览器直出格式才会产生转换任务）</div>
      </template>
    </el-table>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.page__head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; }
.muted { color: var(--plm-text-3); font-size: 12px; }
.cards { margin: 12px 0; }
.card { border: 1px solid var(--plm-border); border-radius: 6px; padding: 12px; text-align: center; }
.card .n { font-size: 22px; font-weight: 600; }
.card .n.ok { color: var(--plm-success); }
.card .n.bad { color: var(--plm-danger); }
.card .muted-n { color: var(--plm-text-3); }
.card--stuck { border-color: var(--plm-danger); background: var(--plm-danger-bg); }
.card .t { color: var(--plm-text-3); font-size: 12px; margin-top: 4px; }
.toolbar { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; margin: 12px 0; flex-wrap: wrap; }
.bad-text { color: var(--plm-danger); font-size: 12px; }
.mb12 { margin-bottom: 12px; }
</style>
