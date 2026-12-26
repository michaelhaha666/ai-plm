<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { aiApi, changeApi, noticeApi, sysApi } from '@/api'
import { useAiStatus } from '@/modules/aiStatus'
import { toastError } from '@/api/request'
import { fmtDate, fmtTime } from '@/utils/labels'
import { useAuthStore } from '@/stores/auth'
import NoticePrintDialog from './NoticePrintDialog.vue'
import { STOCK_POLICIES } from './noticeHtml'

/**
 * 变更通知单（UC-CHG-06）—— 变更生效之后对外发布的那一张纸。
 *
 * ★ 它回答的问题与 ECO 不同：ECO 是"改了什么、谁去改"，通知单是
 *   「<b>从什么时候起、谁要照此执行</b>」。所以生效性是表单里第一块、且必填。
 *
 * ★ 收件人优先用<b>通知组</b>：组是规则（CCB + 发起人 + 受影响对象负责人），
 *   签发那一刻才解析。建单前先预览"会通知到谁、为什么" —— 发出去才发现漏了人，
 *   比发之前多看一眼贵得多。
 *
 * ★ 回执四档要分开显示：发出去了（SENT）/ 看过了（READ）/ 签收了（ACKED）/ 没送到（FAILED）。
 *   "没送到"是我们的故障，"没签收"是对方的事，要找的人完全不同。
 */
const route = useRoute()
const auth = useAuthStore()
const ai = useAiStatus()
const composing = ref(false)
const composeSource = ref('')

const tab = ref('mine')
const mine = ref([])
const loadingMine = ref(false)

// 按 ECO 查看
const ecoKeyword = ref('')
const ecoOptions = ref([])
const eco = ref(null)
const ecoNotices = ref([])
const loadingEco = ref(false)

// 详情
const drawer = ref(false)
const notice = ref(null)
const acting = ref(null)

// 新建
const createDlg = ref(false)
const creating = ref(false)
const form = ref(blank())
const groups = ref([])
const userOptions = ref([])
const userKeyword = ref('')

const TYPES = [
  { v: 'EXECUTED', l: '执行通知（已执行，照此生效）' },
  { v: 'PLANNED', l: '计划执行（提前告知）' },
  { v: 'PENDING', l: '事先告知（待定）' }
]
const CHANNELS = [
  { v: 'SYSTEM', l: '站内签收（无需插件）' },
  { v: 'EMAIL', l: '邮件（需 NOTIFY_CHANNEL 插件，不可用时自动退回站内）' },
  { v: 'OA', l: 'OA（需 NOTIFY_CHANNEL 插件，不可用时自动退回站内）' },
  { v: 'PRINT', l: '纸质发放（线下）' }
]
const STATE = { DRAFT: '草稿', ISSUED: '已发布', PARTIAL: '部分签收', CLOSED: '全部签收' }
const STATE_TYPE = { DRAFT: 'info', ISSUED: 'primary', PARTIAL: 'warning', CLOSED: 'success' }
const ACK = { PENDING: '未发出', SENT: '已送达', READ: '已阅读', ACKED: '已签收', FAILED: '发送失败' }
const ACK_TYPE = { PENDING: 'info', SENT: 'primary', READ: 'warning', ACKED: 'success', FAILED: 'danger' }

const printOpen = ref(false)

function blank() {
  return {
    title: '',
    noticeType: 'EXECUTED',
    content: '',
    effectiveFrom: '',
    fromSerial: '',
    fromBatch: '',
    stockPolicy: '',
    channelCode: 'SYSTEM',
    groupIds: [],
    userIds: [],
    externals: '',
    attachments: ''
  }
}

const isDraft = computed(() => notice.value?.state === 'DRAFT')
const effectivity = computed(() => {
  try {
    return notice.value?.effectivityJson ? JSON.parse(notice.value.effectivityJson) : null
  } catch {
    return null
  }
})
const previewMembers = computed(() => {
  const seen = new Map()
  for (const g of groups.value) {
    if (!form.value.groupIds.includes(g.id)) continue
    for (const m of g.resolved || []) {
      if (!seen.has(m.userId)) seen.set(m.userId, { ...m, group: g.name })
    }
  }
  return [...seen.values()]
})

async function loadMine() {
  loadingMine.value = true
  try {
    mine.value = (await noticeApi.mine()) || []
  } catch (e) {
    toastError(e)
  } finally {
    loadingMine.value = false
  }
}

async function searchEco() {
  try {
    const r = await changeApi.page({ current: 1, size: 20, changeType: 'ECO', keyword: ecoKeyword.value || undefined })
    ecoOptions.value = r.records || []
  } catch (e) {
    toastError(e)
  }
}

async function pickEco(id) {
  if (!id) return
  loadingEco.value = true
  try {
    const d = await changeApi.detail(id)
    eco.value = d.header
    if (!ecoOptions.value.some((x) => x.id === d.header.id)) ecoOptions.value.unshift(d.header)
    ecoNotices.value = (await noticeApi.ofChange(id)) || []
  } catch (e) {
    toastError(e)
  } finally {
    loadingEco.value = false
  }
}

async function openNotice(id) {
  try {
    const n = await noticeApi.get(id)
    markMine(n)
    notice.value = n
    drawer.value = true
  } catch (e) {
    toastError(e)
  }
}

/**
 * 标出"哪几行是我的"（USER 回执与当前用户 id 比对；ROLE 回执在"我收到的"里由后端展开）。
 * ★ 只用于显示按钮；真正的判定在后端（别人的回执点了也会被拒）。
 */
function markMine(n) {
  const myUserId = currentUserId()
  for (const r of n.recipients || []) {
    r._mine = r.recipientType === 'USER' && myUserId != null && String(r.recipientId) === String(myUserId)
  }
}

/** ★ id 按字符串比（雪花 ID 超出 JS 安全整数，docs/20 坑 11） */
function currentUserId() {
  return auth.user?.id ?? null
}

async function refreshNotice() {
  if (!notice.value) return
  await loadMine()
  await openNotice(notice.value.id)
  if (eco.value) ecoNotices.value = (await noticeApi.ofChange(eco.value.id)) || []
}

async function doIssue() {
  acting.value = 'issue'
  try {
    const n = await noticeApi.issue(notice.value.id)
    ;(n.warnings || []).forEach((w) => ElMessage.warning({ message: w, duration: 6000 }))
    ElMessage.success('已发布：送达 ' + n.sentCount + ' / ' + n.recipientCount + (n.failedCount ? '，失败 ' + n.failedCount : ''))
    await refreshNotice()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = null
  }
}

async function doRead(r) {
  // ★ 已读回执会落库，重复点击就会写重复回执 —— 必须挡
  if (acting.value) return
  acting.value = 'read-' + r.id
  try {
    await noticeApi.read(r.id)
    await refreshNotice()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = ''
  }
}

async function doAck(r) {
  acting.value = 'ack-' + r.id
  try {
    await noticeApi.ack(r.id)
    ElMessage.success('已签收')
    await refreshNotice()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = null
  }
}

/** AC-5：导出未签收清单（含发送失败的 —— 那是我们欠的） */
async function exportUnacked() {
  try {
    const rows = (await noticeApi.unacked(notice.value.id)) || []
    if (!rows.length) {
      ElMessage.success('全部已签收，没有需要导出的')
      return
    }
    const esc = (v) => '"' + String(v ?? '').replace(/"/g, '""') + '"'
    const lines = [['收件人', '类型', '来源通知组', '通道', '回执', '送达时间', '失败原因'].map(esc).join(',')]
    for (const r of rows) {
      lines.push([r.recipientName, r.recipientType, r.groupName, r.channelCode, ACK[r.ackState] || r.ackState,
        fmtTime(r.sentAt), r.failReason].map(esc).join(','))
    }
    // BOM：Excel 打开 UTF-8 CSV 不带 BOM 会乱码
    const blob = new Blob(['﻿' + lines.join('\r\n')], { type: 'text/csv;charset=utf-8' })
    const a = document.createElement('a')
    a.href = URL.createObjectURL(blob)
    a.download = notice.value.noticeNo + '-未签收.csv'
    a.click()
    URL.revokeObjectURL(a.href)
  } catch (e) {
    toastError(e)
  }
}

async function openCreate() {
  if (!eco.value) {
    ElMessage.warning('先选一张 ECO：通知单只能挂在执行单上（ECR 阶段发通知，发出去的是一份可能不会发生的变更）')
    return
  }
  form.value = blank()
  composeSource.value = ''
  form.value.title = eco.value.changeNo + ' 变更通知：' + (eco.value.name || '')
  form.value.noticeType = ['IMPLEMENTING', 'VERIFYING', 'CLOSED'].includes(eco.value.stateCode) ? 'EXECUTED' : 'PLANNED'
  createDlg.value = true
  try {
    groups.value = (await noticeApi.groups(eco.value.id)) || []
    // 按变更范围自动建议的组预先勾上（通知组的「适用范围」）；没有任何建议时退回默认组
    const suggested = groups.value.filter((g) => g.suggested).map((g) => g.id)
    const def = groups.value.find((g) => g.groupCode === 'NG_CHANGE_DEFAULT')
    form.value.groupIds = suggested.length ? suggested : def ? [def.id] : []
  } catch (e) {
    toastError(e)
  }
}

/**
 * AI 起草正文（L0：只填表单、不落库；P3 AI 验收 ④"人工修改后才发出"）。
 * 模型不可用时后端给代码拼的模板正文（source=TEMPLATE），同样只是草稿。
 * 生效日期 / 批次留【】占位 —— 这一句是通知单的本质，必须由发通知的人填。
 */
async function composeByAi() {
  if (!eco.value) return
  composing.value = true
  try {
    const r = await aiApi.noticeDraft(eco.value.id)
    if (r.title && !form.value.title.trim()) form.value.title = r.title
    if (r.text) form.value.content = r.text
    composeSource.value = r.source || ''
    if (r.degraded) ElMessage.warning(r.degradeReason)
    if ((r.blockedCodes || []).length) ElMessage.warning('已拦截不在变更单里的编码：' + r.blockedCodes.join('、'))
  } catch (e) {
    toastError(e)
  } finally {
    composing.value = false
  }
}

async function searchUsers() {
  try {
    const r = await sysApi.users({ current: 1, size: 20, keyword: userKeyword.value || undefined })
    userOptions.value = r.records || r || []
  } catch {
    // 没有用户管理读权限时点名不可用 —— 通知组仍然可用，不阻塞
    userOptions.value = []
  }
}

async function submitCreate() {
  const f = form.value
  if (!f.title.trim()) {
    ElMessage.warning('通知单标题不能为空')
    return
  }
  if (!f.effectiveFrom && !f.fromSerial && !f.fromBatch) {
    ElMessage.warning('生效性至少填一项（生效日期 / 起始序列号 / 起始批次）—— 通知单回答的就是「从什么时候起」')
    return
  }
  const effectivity = {}
  if (f.effectiveFrom) effectivity.effectiveFrom = f.effectiveFrom
  if (f.fromSerial) effectivity.fromSerial = f.fromSerial.trim()
  if (f.fromBatch) effectivity.fromBatch = f.fromBatch.trim()
  if (f.stockPolicy) effectivity.stockPolicy = f.stockPolicy
  const recipients = f.userIds.map((id) => ({ recipientType: 'USER', recipientId: id }))
  f.externals.split(/[\n,，]/).map((x) => x.trim()).filter(Boolean)
    .forEach((name) => recipients.push({ recipientType: 'EXTERNAL', recipientName: name }))
  const attachments = f.attachments.split('\n').map((x) => x.trim()).filter(Boolean).map((line) => {
    const [docNo, revision] = line.split(/\s+/)
    return { docNo, revision: revision || null }
  })
  creating.value = true
  try {
    const n = await noticeApi.create(eco.value.id, {
      title: f.title.trim(),
      noticeType: f.noticeType,
      content: f.content || undefined,
      effectivityJson: effectivity,
      channelCode: f.channelCode,
      groupIds: f.groupIds,
      recipients,
      attachmentJson: attachments.length ? attachments : undefined
    })
    ;(n.warnings || []).forEach((w) => ElMessage.warning({ message: w, duration: 6000 }))
    ElMessage.success('已建草稿 ' + n.noticeNo + '（' + n.recipientCount + ' 位收件人），确认无误后发布')
    createDlg.value = false
    ecoNotices.value = (await noticeApi.ofChange(eco.value.id)) || []
    await openNotice(n.id)
  } catch (e) {
    toastError(e)
  } finally {
    creating.value = false
  }
}

function fromQuery() {
  const { id, changeId } = route.query
  if (changeId) {
    tab.value = 'eco'
    pickEco(String(changeId))
  }
  if (id) openNotice(String(id))
}

watch(() => route.query, fromQuery)

onMounted(async () => {
  ai.load()
  await loadMine()
  searchEco()
  fromQuery()
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">变更通知单</h2>
        <PlmPageDesc>变更生效后对外发布：从什么时候起、请谁照此执行</PlmPageDesc>
      </div>
    </div>
    <el-card shadow="never">

      <el-tabs v-model="tab">
        <el-tab-pane label="我收到的" name="mine">
          <el-table v-loading="loadingMine" :data="mine" border stripe size="small" @row-click="(r) => openNotice(r.id)">
            <el-table-column prop="noticeNo" label="通知单号" width="170" />
            <el-table-column prop="changeNo" label="所属 ECO" width="140" />
            <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
            <el-table-column label="状态" width="100">
              <template #default="{ row }"><el-tag size="small" :type="STATE_TYPE[row.state]">{{ STATE[row.state] || row.state }}</el-tag></template>
            </el-table-column>
            <el-table-column prop="issuedByName" label="签发人" width="110" />
            <el-table-column label="发布时间" width="170">
              <template #default="{ row }">{{ fmtTime(row.issuedAt) }}</template>
            </el-table-column>
            <template #empty><EmptyState compact title="目前没有发给你的变更通知" /></template>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="按 ECO 查看 / 签发" name="eco">
          <div class="toolbar">
            <el-select
              :model-value="eco?.id"
              filterable
              remote
              :remote-method="(k) => { ecoKeyword = k; searchEco() }"
              placeholder="选一张 ECO（编号 / 名称）"
              style="width: 360px"
              @change="pickEco"
            >
              <el-option v-for="o in ecoOptions" :key="o.id" :label="o.changeNo + ' · ' + o.name" :value="o.id" />
            </el-select>
            <el-button type="primary" :disabled="!eco" @click="openCreate">新建通知单</el-button>
            <span v-if="eco" class="muted">当前 ECO 状态：{{ eco.stateCode }}</span>
          </div>
          <el-table v-loading="loadingEco" :data="ecoNotices" border stripe size="small" @row-click="(r) => openNotice(r.id)">
            <el-table-column prop="noticeNo" label="通知单号" width="170" />
            <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
            <el-table-column label="状态" width="100">
              <template #default="{ row }"><el-tag size="small" :type="STATE_TYPE[row.state]">{{ STATE[row.state] || row.state }}</el-tag></template>
            </el-table-column>
            <el-table-column label="送达 / 签收 / 失败" width="160">
              <template #default="{ row }">
                {{ row.sentCount }} / {{ row.ackedCount }} / <span :class="{ bad: row.failedCount }">{{ row.failedCount }}</span>
                <span class="muted">（共 {{ row.recipientCount }}）</span>
              </template>
            </el-table-column>
            <el-table-column prop="channels" label="通道" width="90" />
            <el-table-column label="创建时间" width="170">
              <template #default="{ row }">{{ fmtTime(row.createdAt) }}</template>
            </el-table-column>
            <template #empty><EmptyState compact title="这张 ECO 还没有发过通知单" /></template>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <!-- 详情 -->
    <el-drawer v-model="drawer" :title="(notice?.noticeNo || '') + ' · ' + (notice?.title || '')" size="58%">
      <template v-if="notice">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="所属 ECO">{{ notice.changeNo }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag size="small" :type="STATE_TYPE[notice.state]">{{ STATE[notice.state] || notice.state }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="类型">{{ (TYPES.find((t) => t.v === notice.noticeType) || {}).l || notice.noticeType }}</el-descriptions-item>
          <el-descriptions-item label="通道">{{ notice.channels }}</el-descriptions-item>
          <el-descriptions-item label="签发">{{ notice.issuedByName || '-' }} · {{ fmtTime(notice.issuedAt) || '未发布' }}</el-descriptions-item>
          <el-descriptions-item label="回执">
            送达 {{ notice.sentCount }} · 签收 {{ notice.ackedCount }} / {{ notice.recipientCount }}
            <el-tag v-if="notice.failedCount" size="small" type="danger" class="gap">失败 {{ notice.failedCount }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="生效性" :span="2">
            <template v-if="effectivity">
              <span v-if="effectivity.effectiveFrom" class="eff">自 <b>{{ fmtDate(effectivity.effectiveFrom) || effectivity.effectiveFrom }}</b> 起</span>
              <span v-if="effectivity.fromSerial" class="eff">序列号 <b>{{ effectivity.fromSerial }}</b> 起</span>
              <span v-if="effectivity.fromBatch" class="eff">批次 <b>{{ effectivity.fromBatch }}</b> 起</span>
              <span v-if="effectivity.stockPolicy" class="eff">旧件处理：{{ STOCK_POLICIES[effectivity.stockPolicy] || effectivity.stockPolicy }}</span>
            </template>
            <span v-else class="muted">{{ notice.effectivityJson }}</span>
          </el-descriptions-item>
          <el-descriptions-item v-if="notice.content" label="正文" :span="2">
            <div class="content">{{ notice.content }}</div>
          </el-descriptions-item>
        </el-descriptions>

        <div class="btns">
          <el-button v-if="isDraft" type="primary" :loading="acting === 'issue'" @click="doIssue">发布通知单</el-button>
          <el-button data-test="notice-print-open" @click="printOpen = true">打印</el-button>
          <el-button v-if="!isDraft" @click="exportUnacked">导出未签收清单</el-button>
          <span v-if="isDraft" class="muted">草稿对收件人不可见；发布后逐个收件人各自成败，一个送不到不影响其他人</span>
        </div>

        <h4 class="sec">收件人与回执（{{ notice.recipients.length }}）</h4>
        <el-table :data="notice.recipients" border size="small">
          <el-table-column label="收件人" min-width="130">
            <template #default="{ row }">
              {{ row.recipientName || row.recipientId }}
              <el-tag v-if="row.recipientType !== 'USER'" size="small" type="info" class="gap">{{ row.recipientType }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="为什么通知他" min-width="130">
            <template #default="{ row }">
              <span v-if="row.groupName">通知组：{{ row.groupName }}</span>
              <span v-else class="muted">点名</span>
            </template>
          </el-table-column>
          <el-table-column prop="channelCode" label="通道" width="80" />
          <el-table-column label="回执" width="100">
            <template #default="{ row }"><el-tag size="small" :type="ACK_TYPE[row.ackState]">{{ ACK[row.ackState] || row.ackState }}</el-tag></template>
          </el-table-column>
          <el-table-column label="时间" width="170">
            <template #default="{ row }">{{ fmtTime(row.ackAt || row.readAt || row.sentAt) }}</template>
          </el-table-column>
          <el-table-column prop="failReason" label="失败原因" min-width="160" show-overflow-tooltip />
          <el-table-column label="操作" width="130">
            <template #default="{ row }">
              <template v-if="row._mine">
                <el-button v-if="row.ackState === 'SENT'" link :loading="acting === 'read-' + row.id"
                           data-test="notice-read" @click="doRead(row)">标记已读</el-button>
                <el-button
                  v-if="row.ackState === 'SENT' || row.ackState === 'READ'"
                  link
                  type="primary"
                  :loading="acting === 'ack-' + row.id"
                  @click="doAck(row)"
                >签收</el-button>
              </template>
            </template>
          </el-table-column>
        </el-table>

        <template v-if="(notice.recipients[0] || {}).attachmentJson">
          <h4 class="sec">附带的受控文件</h4>
          <div class="muted">{{ notice.recipients[0].attachmentJson }}</div>
        </template>
      </template>
    </el-drawer>

    <NoticePrintDialog v-model="printOpen" :notice="notice" />

    <!-- 新建 -->
    <el-dialog v-model="createDlg" :title="'新建变更通知单 · ' + (eco?.changeNo || '')" width="720">
      <el-form label-width="110px">
        <el-form-item label="标题" required>
          <el-input v-model="form.title" />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="form.noticeType" style="width: 100%">
            <el-option v-for="t in TYPES" :key="t.v" :label="t.l" :value="t.v" />
          </el-select>
          <div class="muted">「执行通知」只能在 ECO 执行之后发 —— 没执行就说"已执行"是一张假通知</div>
        </el-form-item>
        <el-form-item label="生效性" required>
          <div class="eff-grid">
            <el-date-picker v-model="form.effectiveFrom" type="date" value-format="YYYY-MM-DD" placeholder="生效日期" />
            <el-input v-model="form.fromSerial" placeholder="起始序列号（可选）" />
            <el-input v-model="form.fromBatch" placeholder="起始批次（可选）" />
            <el-select v-model="form.stockPolicy" placeholder="旧件处理（可选）" clearable>
              <el-option v-for="(l, k) in STOCK_POLICIES" :key="k" :label="l" :value="k" />
            </el-select>
          </div>
          <div class="muted">至少填一项。通知单的本质是「从什么时候起照新版本做」—— 争议争的正是这一句</div>
        </el-form-item>
        <el-form-item label="通知组">
          <el-select v-model="form.groupIds" multiple style="width: 100%">
            <el-option v-for="g in groups" :key="g.id" :label="g.name + '（' + (g.resolved || []).length + ' 人）'" :value="g.id">
              <span>{{ g.name }}（{{ (g.resolved || []).length }} 人）</span>
              <span v-if="g.suggested" class="muted" style="margin-left: 8px">建议：{{ g.suggestReason }}</span>
            </el-option>
          </el-select>
          <div v-if="previewMembers.length" class="preview">
            <el-tag v-for="m in previewMembers" :key="m.userId" size="small" class="gap">
              {{ m.userName || m.userId }}<span class="muted"> · {{ m.reason }}</span>
            </el-tag>
          </div>
          <div class="muted">组是规则不是名单：签发那一刻解析，回执上记着来自哪个组（回答"为什么通知了他"）</div>
        </el-form-item>
        <el-form-item label="点名">
          <el-select
            v-model="form.userIds"
            multiple
            filterable
            remote
            :remote-method="(k) => { userKeyword = k; searchUsers() }"
            placeholder="按用户名搜索（可选）"
            style="width: 100%"
          >
            <el-option v-for="u in userOptions" :key="u.id" :label="(u.displayName || u.username) + '（' + u.username + '）'" :value="u.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="外部单位">
          <el-input v-model="form.externals" placeholder="无系统账号的收件人，逗号或换行分隔（需用纸质通道）" />
        </el-form-item>
        <el-form-item label="通道">
          <el-select v-model="form.channelCode" style="width: 100%">
            <el-option v-for="c in CHANNELS" :key="c.v" :label="c.l" :value="c.v" />
          </el-select>
        </el-form-item>
        <el-form-item label="附带文件">
          <el-input v-model="form.attachments" type="textarea" :rows="2" placeholder="每行一个：文档号 版本（如 D-1001 B），可留空" />
        </el-form-item>
        <el-form-item label="正文">
          <el-input v-model="form.content" type="textarea" :rows="5" />
          <div class="btns" style="margin-top: 6px">
            <el-button v-if="ai.isOn('noticeCompose')" size="small" class="plm-ai-btn" :loading="composing" @click="composeByAi"><el-icon style="margin-right: 4px"><MagicStick /></el-icon>AI 起草正文</el-button>
            <el-tag v-if="composeSource" size="small" :type="composeSource === 'AI' ? 'warning' : 'info'">
              {{ composeSource === 'AI' ? 'AI 起草，请核对后再发布' : '模板正文（模型不可用）' }}
            </el-tag>
            <span class="muted">【生效日期】【起始批次】占位要替换成真实值</span>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createDlg = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">建草稿</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.card-head { display: flex; align-items: center; gap: 12px; font-weight: 600; }
.toolbar { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; align-items: center; }
.muted { color: var(--plm-text-3); font-size: 12px; font-weight: normal; }
.sec { margin: 18px 0 8px; font-size: 14px; }
.btns { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 12px; align-items: center; }
.gap { margin-left: 4px; margin-bottom: 4px; }
.eff { margin-right: 16px; }
.eff-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; width: 100%; }
.preview { margin-top: 6px; }
.content { white-space: pre-wrap; }
.bad { color: var(--plm-danger); font-weight: 600; }
</style>
