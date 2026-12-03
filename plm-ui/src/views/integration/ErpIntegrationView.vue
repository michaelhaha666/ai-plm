<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { externalSystemApi, integrationApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * ERP 集成总览（UC-INT-01 / UC-INT-02）。
 *
 * 上半：哪些系统接收下发、走接口还是文件。下半：从 ERP 回读的成本 / 库存 ——
 * ★ 只读投影：成本和库存的主人是 ERP，这里没有编辑入口；采购停用之类进外部状态，
 *   与 PLM 自己的"设计停用"分字段并存。
 */
const systems = ref([])
const proj = ref([])
const total = ref(0)
const keyword = ref('')
const current = ref(1)
const busy = ref('')
// ★ 这两张表都是挂载时异步取数，没有 loading 遮罩时首屏是一块空白表格 ——
//   用户会以为页面坏了而刷新，而刷新只会让它再白一次。
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    systems.value = ((await externalSystemApi.list()) || [])
      .filter((s) => s.outboundBizTypes || s.inboundEnabled)
    const page = await integrationApi.projections({ current: current.value, size: 20, keyword: keyword.value })
    proj.value = page?.records || []
    total.value = page?.total || 0
  } catch (e) { toastError(e) } finally { loading.value = false }
}

async function run(kind) {
  busy.value = kind
  try {
    if (kind === 'scan') {
      const r = await integrationApi.scan()
      ElMessage.success(`发布态 ${r.releasedRevisions} 个版本，补入队 ${r.enqueued} 条（已下发过的被幂等键挡住）`)
    } else if (kind === 'dispatch') {
      const r = await integrationApi.dispatch()
      ElMessage.success(`本次派发 ${r?.dispatched ?? 0} 条`)
    } else {
      const rs = (await integrationApi.pull()) || []
      const text = rs.map((r) => `${r.sysCode}：${r.items} 条 / 写入 ${r.upserted} / 未知物料 ${r.unknownParts}`
        + (r.error ? ' / ' + r.error : '')).join('；')
      ElMessage.success(text || '没有开启回读的系统')
    }
    await load()
  } catch (e) { toastError(e) } finally { busy.value = '' }
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">ERP 集成</h2>
        <PlmPageDesc>
          物料发布、BOM 发布、ECO 关闭时<b>只把发布态对象</b>下发 ERP（事务内入队、事务后派发，ERP 挂了不影响发布）；
          接口未开放时走文件级交换。成本与库存从 ERP 回读为<b>只读投影</b>。
        </PlmPageDesc>
      </div>
      <div>
        <el-button :loading="busy === 'scan'" @click="run('scan')">扫描发布态</el-button>
        <el-button :loading="busy === 'dispatch'" @click="run('dispatch')">立即派发</el-button>
        <el-button type="primary" :loading="busy === 'pull'" @click="run('pull')">立即回读</el-button>
      </div>
    </div>

    <div class="plm-card">
      <div class="plm-card-head"><h3 class="plm-card-title">参与集成的系统</h3></div>
      <div class="plm-card-body plm-card-body--flush">
        <el-table v-loading="loading" :data="systems" size="small">
          <el-table-column label="编码" width="120">
            <template #default="{ row }"><span class="plm-mono">{{ row.sysCode }}</span></template>
          </el-table-column>
          <el-table-column label="名称" prop="name" min-width="140" />
          <el-table-column label="交换方式" width="120">
            <template #default="{ row }">{{ row.exchangeType === 'FILE' ? '文件级交换' : '接口直连' }}</template>
          </el-table-column>
          <el-table-column label="接收下发" width="180">
            <template #default="{ row }">{{ row.outboundBizTypes || '—' }}</template>
          </el-table-column>
          <el-table-column label="回读" width="70">
            <template #default="{ row }">{{ row.inboundEnabled ? '是' : '否' }}</template>
          </el-table-column>
          <el-table-column label="启用" width="70">
            <template #default="{ row }">{{ row.enabled ? '是' : '否' }}</template>
          </el-table-column>
          <template #empty><div class="plm-empty">没有系统接收下发或回读 —— 到「外部系统与引用位」配置</div></template>
        </el-table>
      </div>
    </div>

    <div class="plm-card">
      <div class="plm-card-head" style="gap: 8px">
        <h3 class="plm-card-title">成本 / 库存（只读，由 ERP 维护）</h3>
        <el-input v-model="keyword" placeholder="物料编码 / 名称" clearable style="width: 200px" @change="load" />
        <span class="plm-field-tag">{{ total }} 条</span>
      </div>
      <div class="plm-card-body plm-card-body--flush">
        <el-table v-loading="loading" :data="proj" size="small">
          <el-table-column label="物料" min-width="160">
            <template #default="{ row }"><span class="plm-mono">{{ row.partNumber }}</span> {{ row.partName }}</template>
          </el-table-column>
          <el-table-column label="ERP 料号" width="140">
            <template #default="{ row }"><span class="plm-mono">{{ row.erpItemCode || '—' }}</span></template>
          </el-table-column>
          <el-table-column label="标准成本" width="120">
            <template #default="{ row }">{{ row.stdCost ?? '—' }} {{ row.currency || '' }}</template>
          </el-table-column>
          <el-table-column label="现存量" width="120">
            <template #default="{ row }">{{ row.stockQty ?? '—' }} {{ row.stockUnit || '' }}</template>
          </el-table-column>
          <el-table-column label="来源" width="90" prop="sourceSystem" />
          <el-table-column label="回读时间" width="170">
            <template #default="{ row }"><span class="plm-dim">{{ row.syncedAt }}</span></template>
          </el-table-column>
          <template #empty><div class="plm-empty">还没有回读数据</div></template>
        </el-table>
        <el-pagination v-model:current-page="current" :page-size="20" :total="total"
                       layout="prev, pager, next" style="padding: 8px 12px" @current-change="load" />
      </div>
    </div>
  </div>
</template>
