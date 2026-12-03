<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { partApi, processApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtMin, fmtTime, itemRoleLabel, opTypeLabel, routeStateLabel, routeTypeLabel, siteLabel } from '@/utils/labels'
import { statusOf } from '@/utils/status'

/**
 * 工艺路线列表（docs/31 UC-PR-01）。
 *
 * <p>★ 这一页看起来是个普通列表，真正要传达的是两条口径：
 *
 * <p>1) <b>路线挂「物料大版本」不挂「物料」</b> —— 列里同时给出编码与 A/B 版。
 *      同一个件 A 版还在产线上跑，B 版改了个孔；工艺如果挂在物料上，
 *      改 B 版工艺就把 A 版的工艺也改了，而 A 版此刻正在被车间执行。
 *
 * <p>2) <b>一条路线 ≠ 一份工艺</b> —— 类型（主线/返修/试制/替代）与站点进唯一键，
 *      所以「一个版本一条主线」是真的生效的约束，不是界面上的提示语。
 *      列表里因此把 type + site 放在同一列，让人一眼看出"这两行为什么不冲突"。
 */
const router = useRouter()

const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const loading = ref(false)

const filter = ref({ keyword: '', stateCode: '', routeType: '' })

/** 状态筛选的候选：只有这五种是模板 3003 真实登记过的，不写"全部"这种第六种 */
const STATE_OPTIONS = [
  { value: 'INWORK', label: '编制中' },
  { value: 'UNDER_REVIEW', label: '审批中' },
  { value: 'RELEASED', label: '已发布' },
  { value: 'OBSOLETE', label: '已废弃' },
  { value: 'ARCHIVED', label: '已归档' }
]

const TYPE_OPTIONS = [
  { value: 'MAIN', label: '主线' },
  { value: 'REWORK', label: '返修线' },
  { value: 'PROTO', label: '试制线' },
  { value: 'ALT', label: '替代线' }
]

async function load() {
  loading.value = true
  try {
    const res = await processApi.page({
      current: page.value,
      size: size.value,
      keyword: filter.value.keyword || undefined,
      stateCode: filter.value.stateCode || undefined,
      routeType: filter.value.routeType || undefined
    })
    rows.value = res?.records || []
    total.value = res?.total || 0
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function onSearch() {
  page.value = 1
  load()
}

function openRoute(row) {
  router.push({ name: 'process-route-detail', params: { routeCode: row.routeCode } })
}

// ---------------- 新建 ----------------
const createDlg = ref(false)
const creating = ref(false)
const revOptions = ref([])
const revKeyword = ref('')
const createForm = ref(blank())

function blank() {
  return { partRevisionId: '', routeCode: '', routeName: '', routeType: 'MAIN', siteCode: '', remark: '' }
}

async function searchRevisions() {
  try {
    revOptions.value = (await processApi.revisionOptions(revKeyword.value || '', 30)) || []
  } catch (e) {
    toastError(e)
  }
}

function openCreate() {
  createForm.value = blank()
  revKeyword.value = ''
  revOptions.value = []
  createDlg.value = true
  searchRevisions()
}

function onRevPicked(revId) {
  const r = revOptions.value.find((x) => x.revisionId === revId)
  if (r && !createForm.value.routeCode) {
    // 默认名给"编码 + 版本 + 类型"，人再改 —— 现场最常搜的就是这一串
    createForm.value.routeName = `${r.partNumber} ${r.revision} 版${routeTypeLabel(r && createForm.value.routeType)}`
  }
}

async function submitCreate() {
  if (!createForm.value.partRevisionId) {
    ElMessage.warning('先选一个物料大版本')
    return
  }
  creating.value = true
  try {
    const created = await processApi.create({
      partRevisionId: createForm.value.partRevisionId,
      routeCode: createForm.value.routeCode?.trim() || null,
      routeName: createForm.value.routeName?.trim() || null,
      routeType: createForm.value.routeType,
      siteCode: createForm.value.siteCode?.trim() || null,
      remark: createForm.value.remark?.trim() || null
    })
    ElMessage.success(`已建路线 ${created.routeCode}`)
    createDlg.value = false
    openRoute(created)
  } catch (e) {
    toastError(e)
  } finally {
    creating.value = false
  }
}

// ---------------- 状态流转 ----------------
const transDlg = ref(false)
const transRow = ref(null)
const transOptions = ref([])
const transLoading = ref(false)
const transBusy = ref(false)

async function openTransition(row) {
  transRow.value = row
  transOptions.value = []
  transDlg.value = true
  transLoading.value = true
  try {
    transOptions.value = (await processApi.transitions(row.stateCode)) || []
  } catch (e) {
    toastError(e)
  } finally {
    transLoading.value = false
  }
}

async function doTransition(opt) {
  transBusy.value = true
  try {
    await processApi.transition(transRow.value.routeCode, opt.toState)
    ElMessage.success(`已流转到「${opt.toStateName}」`)
    transDlg.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    transBusy.value = false
  }
}

async function onDelete(row) {
  try {
    await ElMessageBox.confirm(
      `删除路线「${row.routeName}」（${row.routeCode}）。只有「编制中」的路线可以删除，` +
      `已发布的请走「废弃」—— 那是留给审计的说法。`,
      '删除工艺路线', { type: 'warning' }
    )
  } catch { return }
  try {
    await processApi.remove(row.routeCode)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    toastError(e)
  }
}

onMounted(load)
</script>

<template>
  <div class="plm-page" data-test="process-route-list">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">工艺路线</h2>
        <p class="plm-page-desc">
          一条路线 = <b>物料大版本 × 类型 × 站点</b>。路线下面是工序，工序下面是工步，
          PBOM 行挂在<b>工序</b>上（不是挂在父件上）—— 同一个零件总装投一次、测试站再投一次，挂父件表达不出来。
        </p>
      </div>
      <div>
        <el-button type="primary" @click="openCreate">新建路线</el-button>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="plm-card">
      <div class="plm-card-body">
        <div class="plm-toolbar">
          <el-input v-model="filter.keyword" placeholder="路线编码 / 名称" clearable style="width: 220px"
                    @keyup.enter="onSearch" />
          <el-select v-model="filter.stateCode" placeholder="状态" clearable style="width: 130px">
            <el-option v-for="o in STATE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
          <el-select v-model="filter.routeType" placeholder="类型" clearable style="width: 130px">
            <el-option v-for="o in TYPE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
          <el-button type="primary" @click="onSearch">查询</el-button>
          <span class="plm-dim">共 {{ total }} 条</span>
        </div>
      </div>
    </div>

    <div class="plm-card">
      <div class="plm-card-body plm-card-body--flush">
        <el-table :data="rows" v-loading="loading" border size="small" stripe>
          <el-table-column prop="routeCode" label="路线编码" width="160">
            <template #default="{ row }"><span class="plm-cell-code">{{ row.routeCode }}</span></template>
          </el-table-column>
          <el-table-column prop="routeName" label="路线名称" min-width="200" show-overflow-tooltip />
          <el-table-column label="物料" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">
              {{ row.partNumber }} <span class="plm-dim">{{ row.partName }}</span>
            </template>
          </el-table-column>
          <el-table-column label="版本" width="80">
            <template #default="{ row }"><span class="plm-mono">{{ row.partRevision }}</span></template>
          </el-table-column>
          <el-table-column label="类型 / 站点" width="140">
            <template #default="{ row }">
              {{ routeTypeLabel(row.routeType) }}
              <span class="plm-dim">· {{ siteLabel(row.siteCode) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="statusOf('lifecycle', row.stateCode).tag" size="small">
                {{ routeStateLabel(row.stateCode) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="operationCount" label="工序数" width="80" align="right" />
          <el-table-column label="单件累计(分)" width="120" align="right">
            <template #default="{ row }"><span class="plm-mono">{{ fmtMin(row.totalTcMin) }}</span></template>
          </el-table-column>
          <el-table-column label="路线版本" width="90">
            <template #default="{ row }"><span class="plm-mono">{{ row.versionLabel }}</span></template>
          </el-table-column>
          <el-table-column label="发布时间" width="160">
            <template #default="{ row }">{{ fmtTime(row.publishedAt) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="190" fixed="right">
            <template #default="{ row }">
              <el-button link size="small" type="primary" @click="openRoute(row)">打开</el-button>
              <el-button link size="small" @click="openTransition(row)">流转</el-button>
              <el-button link size="small" type="danger" @click="onDelete(row)">删除</el-button>
            </template>
          </el-table-column>
          <template #empty>
            <EmptyState title="还没有工艺路线" hint="点右上角「新建路线」，先选一个已发布的物料大版本" />
          </template>
        </el-table>

        <div style="padding: 12px 18px">
          <el-pagination v-model:current-page="page" v-model:page-size="size" :total="total"
                         :page-sizes="[20, 50, 100]" layout="total, sizes, prev, pager, next"
                         @current-change="load" @size-change="onSearch" />
        </div>
      </div>
    </div>

    <!-- 新建 -->
    <el-dialog v-model="createDlg" title="新建工艺路线" width="560px">
      <div class="plm-notice plm-notice--info" style="margin-bottom: 14px">
        <el-icon><InfoFilled /></el-icon>
        <span>
          只列出<b>已发布</b>的物料大版本 —— 工艺策划的依据是定稿图纸。
          同一版本的「同类型 + 同站点」只能有一条，重复会被后端拒绝（30031）。
        </span>
      </div>
      <el-form label-width="104px" size="small">
        <el-form-item label="物料大版本" required>
          <el-select v-model="createForm.partRevisionId" filterable remote reserve-keyword
                     :remote-method="(kw) => { revKeyword = kw; searchRevisions() }"
                     placeholder="输入编码或名称搜索" style="width: 100%" @change="onRevPicked">
            <el-option v-for="r in revOptions" :key="String(r.revisionId)" :value="r.revisionId"
                       :label="`${r.partNumber} ${r.name ?? r.partName ?? ''} · ${r.revision} 版`">
              <div style="display: flex; align-items: baseline; gap: 8px">
                <span class="plm-mono">{{ r.partNumber }}</span>
                <span style="flex: 1; overflow: hidden; text-overflow: ellipsis">{{ r.partName }}</span>
                <span class="plm-dim">{{ r.revision }} 版{{ r.hasRoute ? ' · 已有路线' : '' }}</span>
              </div>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="路线类型">
          <el-select v-model="createForm.routeType" style="width: 100%">
            <el-option v-for="o in TYPE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="站点 / 产线">
          <el-input v-model="createForm.siteCode" placeholder="留空 = 通用（未分站点）" />
        </el-form-item>
        <el-form-item label="路线编码">
          <el-input v-model="createForm.routeCode" placeholder="留空 = 按规则 9110 自动发号" />
        </el-form-item>
        <el-form-item label="路线名称">
          <el-input v-model="createForm.routeName" placeholder="留空 = 物料 + 版本 + 类型" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="createForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createDlg = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <!-- 流转 -->
    <el-dialog v-model="transDlg" :title="`状态流转 · ${transRow?.routeCode || ''}`" width="480px">
      <p class="plm-dim" style="margin-top: 0">
        当前状态：<el-tag size="small" :type="statusOf('lifecycle', transRow?.stateCode).tag">
          {{ routeStateLabel(transRow?.stateCode) }}
        </el-tag>
      </p>
      <div v-loading="transLoading">
        <template v-if="transOptions.length">
          <div v-for="opt in transOptions" :key="opt.toState" class="pr-row">
            <span>
              <b>{{ opt.toStateName }}</b>
              <span class="plm-dim"> · {{ opt.toState }}</span>
            </span>
            <el-button size="small" :type="opt.toState === 'OBSOLETE' || opt.toState === 'ARCHIVED' ? 'danger' : 'primary'"
                     :loading="transBusy" @click="doTransition(opt)">
              {{ opt.transitionType === 'DEMOTE' ? '退回' : '流转' }}
            </el-button>
          </div>
        </template>
        <el-empty v-else-if="!transLoading" description="当前状态下没有可用的流转路径" />
      </div>
      <template #footer>
        <el-button @click="transDlg = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.pr-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 9px 12px;
  border: 1px solid var(--plm-border);
  border-radius: var(--plm-radius-sm);
  margin-bottom: 8px;
}
</style>
