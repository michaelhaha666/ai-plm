<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi, distributionApi, docApi, sysApi } from '@/api'
import { useAiStatus } from '@/modules/aiStatus'
import AiSuggestPanel from '@/views/ai/AiSuggestPanel.vue'
import { toastError } from '@/api/request'
import { ACK_STATE, DIST_CHANNEL, DIST_GRANTEE_TYPE, DIST_STATE, fmtTime, tagOf } from '@/utils/labels'

/**
 * 受控发放（P2+）。
 *
 * <p>★ 这一页管的东西和"权限"是两回事，混在一起就会做成第二个权限系统：
 *      受控副本 = <b>锁了版本的、有编号的、可回收的、要签收的、带密级快照的</b>一份拷贝。
 *      一个人有读权限不代表他手上那一份是受控的；反过来，收回受控副本也不等于撤权限。
 *
 * <p>★★ <b>签收是本人的动作，不用"改文档"权限</b>：车间工人拿到图纸要能签收，
 *      但他不该有改文档的权限。是不是他的副本由服务端判定
 *      （USER 直接比对 / ROLE、ORG 展开），前端只是把按钮显示出来 ——
 *      所以这里没有"隐藏按钮"的逻辑，只有"点了被拒"的处理。
 *
 * <p>★ 回收必须填理由：没理由的回收在台账上无法解释。
 *      reason 参数后端故意设成非必填，好让它落到领域校验（40016）
 *      而不是 Spring 的 10001「参数不合法」—— 后者不告诉用户缺什么、为什么重要。
 *      所以这里在前端就拦，避免让用户先看到一个含糊的报错。
 *
 * <p>★★ <b>已签收的副本照样可以回收</b>（这是受控发放的核心），
 *      所以 ackState 用 RECALLED 之外还保留签收记录，表格里两列都要显示。
 */
const rows = ref([])
const loading = ref(false)
const state = ref('')
const current = ref(null)
const pending = ref([])
const detailVisible = ref(false)
const createVisible = ref(false)

const stats = computed(() => {
  const t = rows.value.reduce((a, r) => a + (r.targetCount || 0), 0)
  const k = rows.value.reduce((a, r) => a + (r.ackedCount || 0), 0)
  const p = rows.value.reduce((a, r) => a + (r.pendingCount || 0), 0)
  return { t, k, p }
})

async function load() {
  loading.value = true
  try {
    rows.value = (await distributionApi.list(state.value ? { state: state.value } : {})) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function loadPending() {
  try {
    pending.value = (await distributionApi.myPending()) || []
  } catch (e) {
    pending.value = []
  }
}

/** 未签收条数：与"导出未签收清单"用同一口径，否则按钮上的数与导出的数对不上 */
const unackedCount = computed(() =>
  (current.value?.targets || []).filter((t) => t.ackState === 'PENDING' || t.ackState === 'DELIVERED').length
)

async function onOpen(row) {
  try {
    current.value = await distributionApi.get(row.id)
    detailVisible.value = true
  } catch (e) {
    toastError(e)
  }
}

function openCreate() {
  form.value = blank()
  createVisible.value = true
  // 三个候选列表分开拉，任意一个失败都不该挡住"先填别的字段"
  Promise.all([loadDocs(), loadActors()]).catch(toastError)
}

async function act(fn, ok) {
  loading.value = true
  try {
    const r = await fn()
    if (r) current.value = r
    if (ok) ElMessage.success(ok)
    await Promise.all([load(), loadPending()])
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

const issue = (row) => act(() => distributionApi.issue(row.id), '已发放：副本进入待签收')
const close = (row) => act(() => distributionApi.close(row.id), '已结案')

/**
 * 导出未签收清单（UC-DOC-05 AC-5）。
 *
 * 出 CSV 而不是只在界面上筛一遍：这份清单的用途是**催签** ——
 * 要能贴进邮件、能打印出来交给文档管理员。界面上的筛选结果带不出去。
 */
async function exportUnacked() {
  if (!current.value) return
  try {
    const list = (await distributionApi.unacked(current.value.id)) || []
    if (!list.length) return ElMessage.info('这份发放单已经全部签收，没有未签收的副本')
    const head = ['副本编号', '对象类型', '对象', '文档', '版本', '状态', '发放时间']
    const q = (v) => `"${String(v ?? '').replace(/"/g, '""')}"`
    const lines = [head.join(',')]
    for (const t of list) {
      lines.push([
        t.copyNo, DIST_GRANTEE_TYPE[t.granteeType] || t.granteeType,
        t.granteeName || t.granteeId || '', t.docNumber || '', t.revisionLabel || '',
        (ACK_STATE[t.ackState] || {}).label || t.ackState,
        t.createdAt ? fmtTime(t.createdAt) : ''
      ].map(q).join(','))
    }
    // ★ BOM 头不能省：Excel 按系统 ANSI 码页打开 UTF-8 CSV 会全列乱码，
    //   而"乱码"在这份清单上的后果是名字认不出来、催签催错人
    const blob = new Blob(['\uFEFF' + lines.join('\r\n')], { type: 'text/csv;charset=utf-8' })
    const a = document.createElement('a')
    a.href = URL.createObjectURL(blob)
    a.download = `未签收清单-${current.value.distNo}.csv`
    a.click()
    URL.revokeObjectURL(a.href)
    ElMessage.success(`已导出 ${list.length} 条未签收副本`)
  } catch (e) {
    toastError(e)
  }
}

async function cancel(row) {
  try {
    await ElMessageBox.confirm('作废整张发放单。已签收未回收的副本会挡住作废。', '作废', { type: 'warning' })
  } catch { return }
  await act(() => distributionApi.cancel(row.id), '已作废')
}

const ack = (t) => act(async () => {
  await distributionApi.ack(t.id)
  return current.value ? await distributionApi.get(current.value.id) : null
}, '已签收')

async function recall(t) {
  let reason = ''
  try {
    const r = await ElMessageBox.prompt('回收理由（必填 —— 没理由的回收在台账上无法解释）',
      `回收副本 ${t.copyNo}`, { inputPattern: /\S+/, inputErrorMessage: '理由不能为空' })
    reason = r.value
  } catch { return }
  await act(async () => {
    await distributionApi.recall(t.id, reason)
    return current.value ? await distributionApi.get(current.value.id) : null
  }, '已回收')
}

async function ackPending(t) {
  await act(async () => {
    await distributionApi.ack(t.id)
    return null
  }, `已签收 ${t.copyNo}`)
  await loadPending()
}

// ---------------- 新建 ----------------
const creating = ref(false)
const form = ref(blank())
function blank() {
  return {
    docId: '', docRevisionId: '', channelCode: 'SYSTEM', remark: '', targets: [],
    granteeType: 'USER', granteeId: '', granteeName: ''
  }
}
const docs = ref([])
const revisions = ref([])
const users = ref([])
const roles = ref([])
const orgs = ref([])

async function loadDocs() {
  const page = await docApi.page({ current: 1, size: 100 })
  docs.value = page?.records || page?.list || []
}

async function loadRevisions() {
  revisions.value = form.value.docId ? ((await docApi.revisions(form.value.docId)) || []) : []
  form.value.docRevisionId = ''
}

async function loadActors() {
  const [u, r, o] = await Promise.all([
    sysApi.users({ current: 1, size: 200 }),
    sysApi.roles(),
    sysApi.orgs()
  ])
  users.value = u?.records || u?.list || u || []
  roles.value = r || []
  orgs.value = o || []
}

const ai = useAiStatus()
ai.load()

/** 采纳 AI 推荐的发放对象：只填进本单的对象列表，发不发仍由人点「发出」 */
function addSuggestedTargets(receipts, chosen) {
  for (const c of chosen) {
    if (!form.value.targets.some((t) => t.granteeType === c.granteeType && String(t.granteeId) === String(c.granteeId))) {
      form.value.targets.push({ granteeType: c.granteeType, granteeId: c.granteeId, granteeName: c.granteeName })
    }
  }
}

/** 发放对象的候选随类型变 —— 前端不认识的类型（新增一种）就直接手填 id */
const granteeOptions = computed(() => {
  switch (form.value.granteeType) {
    case 'USER': return users.value.map((u) => ({ id: String(u.id), name: u.displayName || u.username }))
    case 'ROLE': return roles.value.map((r) => ({ id: String(r.id), name: r.name || r.roleName }))
    case 'ORG': return orgs.value.map((o) => ({ id: String(o.id), name: o.name }))
    default: return []
  }
})

function addTarget() {
  if (!form.value.docRevisionId) {
    ElMessage.warning('先选要发哪一版 —— 发放锁的是版本，不是文档')
    return
  }
  if (!form.value.granteeId) {
    ElMessage.warning('先选一个发放对象')
    return
  }
  const name = (granteeOptions.value.find((o) => o.id === form.value.granteeId) || {}).name
    || form.value.granteeName || form.value.granteeId
  form.value.targets.push({
    docRevisionId: form.value.docRevisionId,
    granteeType: form.value.granteeType,
    granteeId: form.value.granteeId,
    granteeName: name
  })
  form.value.granteeId = ''
  form.value.granteeName = ''
}

async function submit() {
  if (!form.value.targets.length) {
    ElMessage.warning('至少要指定一个发放对象')
    return
  }
  creating.value = true
  try {
    const saved = await distributionApi.create({
      triggerType: 'MANUAL',
      channelCode: form.value.channelCode,
      remark: form.value.remark || null,
      targets: form.value.targets
    })
    ElMessage.success(`已建发放单 ${saved.distNo}（草稿，还要点「发放」）`)
    form.value = blank()
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    creating.value = false
  }
}

onMounted(async () => {
  await Promise.all([load(), loadPending()])
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">受控发放</h2>
        <PlmPageDesc>
          受控副本 = <b>锁版本 + 有编号 + 可回收 + 要签收 + 密级快照</b>的一份拷贝。
          它与"读权限"是两件事：有权限 ≠ 手上这份是受控的；收回副本 ≠ 撤权限。
        </PlmPageDesc>
      </div>
      <div class="plm-page-actions">
        <el-button type="primary" @click="openCreate">新建发放单</el-button>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <el-descriptions :column="3" border size="small" class="mb12">
      <el-descriptions-item label="发放单">{{ rows.length }}</el-descriptions-item>
      <el-descriptions-item label="副本总数">{{ stats.t }}</el-descriptions-item>
      <el-descriptions-item label="待签收">{{ stats.p }}</el-descriptions-item>
    </el-descriptions>

    <el-card v-if="pending.length" shadow="never" class="mb12">
      <template #header><span>待我签收（{{ pending.length }}）</span></template>
      <el-table :data="pending" border size="small">
        <el-table-column prop="copyNo" label="副本编号" width="180" />
        <el-table-column prop="docNumber" label="文档" width="160" />
        <el-table-column prop="docTitle" label="名称" min-width="200" />
        <el-table-column prop="revisionLabel" label="版本" width="80" />
        <el-table-column label="操作" width="100" align="center">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="ackPending(row)">签收</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
    <el-alert v-else type="success" :closable="false" class="mb12">
      <template #title>没有待你签收的副本。</template>
    </el-alert>

    <div class="toolbar">
      <el-select v-model="state" clearable placeholder="全部状态" style="width: 160px" @change="load">
        <el-option v-for="(v, k) in DIST_STATE" :key="k" :label="v.label" :value="k" />
      </el-select>
    </div>

    <el-table :data="rows" v-loading="loading" border size="small" @row-click="onOpen">
      <el-table-column prop="distNo" label="发放单号" width="180" />
      <el-table-column label="状态" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="tagOf(DIST_STATE, row.state).type" size="small">
            {{ tagOf(DIST_STATE, row.state).label }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="渠道" width="110">
        <template #default="{ row }">{{ DIST_CHANNEL[row.channelCode] || row.channelCode || '—' }}</template>
      </el-table-column>
      <el-table-column prop="securityLevelCode" label="密级快照" width="110" />
      <el-table-column label="副本 / 已签收 / 待签收" width="180" align="center">
        <template #default="{ row }">
          {{ row.targetCount }} / <b>{{ row.ackedCount }}</b> / {{ row.pendingCount }}
          <span v-if="row.recalledCount" class="muted">（回收 {{ row.recalledCount }}）</span>
        </template>
      </el-table-column>
      <el-table-column prop="policyCode" label="触发策略" width="140" />
      <el-table-column label="发放时间" width="160">
        <template #default="{ row }">{{ row.issuedAt ? fmtTime(row.issuedAt) : '—' }}</template>
      </el-table-column>
      <el-table-column label="操作" width="220" align="center">
        <template #default="{ row }">
          <el-button link size="small" @click.stop="onOpen(row)">详情</el-button>
          <el-button v-if="row.state === 'DRAFT'" link type="primary" size="small" @click.stop="issue(row)">
            发放
          </el-button>
          <!-- ★ PARTIAL 也要能结案：发放后只要还有人没签收就是 PARTIAL，
               只认 ISSUED 会让"催不动的那几份"永远结不了案 -->
          <el-button v-if="['ISSUED', 'PARTIAL'].includes(row.state)" link type="success" size="small"
                     @click.stop="close(row)">
            结案
          </el-button>
          <el-button v-if="row.state !== 'CANCELLED' && row.state !== 'CLOSED'" link type="danger" size="small"
                     @click.stop="cancel(row)">
            作废
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 详情 -->
    <el-drawer v-model="detailVisible" :title="current ? `发放单 ${current.distNo}` : '发放单'" size="60%">
      <div v-if="current">
        <el-descriptions :column="2" border size="small" class="mb12">
          <el-descriptions-item label="状态">
            <el-tag :type="tagOf(DIST_STATE, current.state).type" size="small">
              {{ tagOf(DIST_STATE, current.state).label }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="渠道">
            {{ DIST_CHANNEL[current.channelCode] || current.channelCode }}
          </el-descriptions-item>
          <el-descriptions-item label="密级快照">{{ current.securityLevelCode || '—' }}</el-descriptions-item>
          <el-descriptions-item label="触发">{{ current.triggerType === 'AUTO' ? '策略自动' : '人工发起' }}</el-descriptions-item>
          <el-descriptions-item label="发放人">
            {{ current.issuedBy || '—' }} {{ current.issuedAt ? fmtTime(current.issuedAt) : '' }}
          </el-descriptions-item>
          <el-descriptions-item label="关联变更">{{ current.changeId || '—' }}</el-descriptions-item>
          <el-descriptions-item label="备注" :span="2">{{ current.remark || '—' }}</el-descriptions-item>
        </el-descriptions>

        <div class="mb12" style="display: flex; align-items: center; gap: 10px">
          <el-button size="small" @click="exportUnacked">导出未签收清单</el-button>
          <span class="muted">
            催签用：只列已发出、还没签收、也还没收回的副本（{{ unackedCount }} 条）
          </span>
        </div>

        <el-table :data="current.targets || []" border size="small">
          <el-table-column prop="copyNo" label="副本编号" width="180" />
          <el-table-column label="对象" min-width="180">
            <template #default="{ row }">
              {{ DIST_GRANTEE_TYPE[row.granteeType] || row.granteeType }} · {{ row.granteeName || row.granteeId }}
            </template>
          </el-table-column>
          <el-table-column prop="docNumber" label="文档" width="150" />
          <el-table-column prop="revisionLabel" label="版本" width="70" />
          <el-table-column label="签收" width="110" align="center">
            <template #default="{ row }">
              <el-tag :type="tagOf(ACK_STATE, row.ackState).type" size="small">
                {{ tagOf(ACK_STATE, row.ackState).label }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="签收人 / 时间" width="180">
            <template #default="{ row }">
              {{ row.ackBy || '—' }}<br /><span class="muted">{{ row.ackAt ? fmtTime(row.ackAt) : '' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="回收" min-width="160">
            <template #default="{ row }">
              <span v-if="row.recallAt" class="muted">{{ fmtTime(row.recallAt) }} · {{ row.recallReason }}</span>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="130" align="center">
            <template #default="{ row }">
              <!-- ★ 判据是副本自己的 DELIVERED（发放后副本就是这个状态），
                   不是发放单的 ISSUED —— 发放单一发出就是 PARTIAL（一份都还没签收），
                   认 ISSUED 会让签收按钮永远不出现 -->
              <el-button v-if="row.ackState === 'DELIVERED'" link type="primary"
                         size="small" @click="ack(row)">签收</el-button>
              <el-button v-if="row.ackState !== 'RECALLED'" link type="danger" size="small"
                         @click="recall(row)">回收</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </el-drawer>

    <!-- 新建 -->
    <el-dialog v-model="createVisible" title="新建发放单" width="760px">
      <el-alert type="info" :closable="false" class="mb12">
        <template #title>
          发放锁的是<b>版本</b>：发给车间的是 A 版，设计随后升到 B 版，
          A 版副本的编号、签收、回收仍然独立可查。
        </template>
      </el-alert>
      <el-form label-width="100px" size="small">
        <el-form-item label="文档">
          <el-select v-model="form.docId" filterable placeholder="选择文档" style="width: 100%"
                     @change="loadRevisions">
            <el-option v-for="d in docs" :key="String(d.id)"
                       :label="`${d.docNumber} ${d.name}`" :value="String(d.id)" />
          </el-select>
        </el-form-item>
        <el-form-item label="发哪一版">
          <el-select v-model="form.docRevisionId" placeholder="先选文档" style="width: 100%">
            <el-option v-for="r in revisions" :key="String(r.id)"
                       :label="`${r.revision}${r.latest ? '（最新）' : ''} · ${r.stateCode || '—'}${r.securityLevelCode ? ' · ' + r.securityLevelCode : ''}`"
                       :value="String(r.id)" />
          </el-select>
        </el-form-item>
        <el-form-item label="渠道">
          <el-select v-model="form.channelCode" style="width: 240px">
            <el-option v-for="(v, k) in DIST_CHANNEL" :key="k" :label="v" :value="k" />
          </el-select>
          <span class="muted ml10">
            邮件 / OA 需要 NOTIFY_CHANNEL 插件，否则后端拒绝（40025）
          </span>
        </el-form-item>
        <el-form-item label="发放对象">
          <el-select v-model="form.granteeType" style="width: 130px">
            <el-option v-for="(v, k) in DIST_GRANTEE_TYPE" :key="k" :label="v" :value="k" />
          </el-select>
          <el-select v-if="granteeOptions.length" v-model="form.granteeId" filterable placeholder="选择"
                     style="width: 220px" class="ml10">
            <el-option v-for="o in granteeOptions" :key="o.id" :label="o.name" :value="o.id" />
          </el-select>
          <template v-else>
            <el-input v-model="form.granteeId" placeholder="对象 id" style="width: 160px" class="ml10" />
            <el-input v-model="form.granteeName" placeholder="外部单位 / 姓名" style="width: 200px" class="ml10" />
          </template>
          <el-button class="ml10" @click="addTarget">加入列表</el-button>
        </el-form-item>
        <el-form-item v-if="ai.isOn('docSecuritySuggest') && form.docId" label=" ">
          <!-- L1 发放对象建议：只从历史发放统计（发过同件文档 / 同类文档的对象），AI 不提新对象 -->
          <AiSuggestPanel :reset-key="form.docId" title="推荐发放对象" multi adopt-text="加入列表" style="width: 100%"
                          hint="按历史：发过关联同一批物料的文档、或同类文档的对象"
                          :runner="() => aiApi.granteeSuggest(form.docId)"
                          :label-of="(c) => `${c.granteeName}（${DIST_GRANTEE_TYPE[c.granteeType] || c.granteeType}）`"
                          @adopted="addSuggestedTargets" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" />
        </el-form-item>
      </el-form>

      <el-table :data="form.targets" border size="small">
        <el-table-column prop="granteeName" label="对象" min-width="180" />
        <el-table-column label="类型" width="110">
          <template #default="{ row }">{{ DIST_GRANTEE_TYPE[row.granteeType] || row.granteeType }}</template>
        </el-table-column>
        <el-table-column prop="docRevisionId" label="版本 id" width="180" />
        <el-table-column label="操作" width="80" align="center">
          <template #default="{ $index }">
            <el-button link type="danger" size="small" @click="form.targets.splice($index, 1)">移除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submit">创建（草稿）</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.page__head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; }
.head-ops { display: flex; gap: 8px; }
.muted { color: var(--plm-text-3); font-size: 12px; }
.mb12 { margin-bottom: 12px; }
.ml10 { margin-left: 10px; }
.toolbar { display: flex; flex-wrap: wrap; gap: 12px; align-items: center; margin-bottom: 12px; }
</style>
