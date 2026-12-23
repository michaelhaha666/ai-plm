<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi, changeApi, noticeApi, partApi } from '@/api'
import { useAiStatus } from '@/modules/aiStatus'
import { toastError } from '@/api/request'
import { CHANGE_ACTION, CHANGE_STATE, fmtTime } from '@/utils/labels'
import { usePlatformData } from '@/modules/platformData'
import AiCitedText from '@/views/ai/AiCitedText.vue'
import ChangeBaselinePanel from './ChangeBaselinePanel.vue'
import AiAskBox from '@/views/ai/AiAskBox.vue'

/**
 * 变更单（ECR / ECO）—— UC-CHG-02 的评估面。
 *
 * ★★ 两条"不写死"在这里落到前端：
 *  1. <b>动作按钮由后端给</b>：可点什么来自 `/changes/actions`（审批链字典驱动）。
 *     前端若写死"批准"按钮，管理员在字典里加一级会签后页面不会跟着变 ——
 *     流程改了但页面没变，比没有流程更危险。
 *  2. <b>影响项候选只给不写</b>：反查（BOM 闭包 + 文档引用）列出的候选要人勾一遍。
 *     机器算得宽（标准件能被几百个父件引用），全量入库等于把一张没人看的清单
 *     当成"评估过了"。
 */
const q = ref({ changeType: 'ECR', keyword: '', stateCode: '' })
const page = ref({ current: 1, size: 20 })
const rows = ref([])
const total = ref(0)
const loading = ref(false)

const detail = ref(null)
const drawer = ref(false)
const actions = ref([])
const comment = ref('')

// ---- 变更域 AI（入口显隐只看 /api/ai/status，docs/21 前端约定）----
const ai = useAiStatus()
const aiDlg = ref(false)
const aiText = ref('')
const aiIssueIds = ref([])
const aiBusy = ref(false)
const aiResult = ref(null)
const summary = ref(null)
const summarizing = ref(false)
/** 影响分析逐项解释：详情页用 impact，候选对话框用 suggestExplain（按 targetType:targetId 对上表格行） */
const impact = ref(null)
const impacting = ref(false)
const suggestExplain = ref({})
const suggestExplaining = ref(false)
const candTable = ref(null)
const acting = ref(null)

const createDlg = ref(false)
const creating = ref(false)
const form = ref(blankEcr())
const issueOptions = ref([])
const seedParts = ref([])

const suggestDlg = ref(false)
const seedKeyword = ref('')
const seedCandidates = ref([])
const suggestResult = ref([])
const suggestSelected = ref([])
const suggesting = ref(false)
/** 批量纳入是落库动作，连点会重复写入 —— 单独一个开关，别和"反查中"混用 */
const applying = ref(false)

const router = useRouter()
const { load: loadCaps, capMap } = usePlatformData()
/** 只看"先斩后奏还没补票"的 ECO（UC-CHG-05 AC-5） */
const pendingMode = ref(false)
const notices = ref([])

const STATES = Object.entries(CHANGE_STATE).map(([v, l]) => ({ v, l }))
const CATEGORIES = [
  { v: 'DESIGN', l: '设计变更' },
  { v: 'PROCESS', l: '工艺变更' },
  { v: 'MATERIAL', l: '物料替代' },
  { v: 'SUPPLIER', l: '供应商变更' }
]
const PRIORITIES = [
  { v: 'LOW', l: '低' },
  { v: 'MEDIUM', l: '中' },
  { v: 'HIGH', l: '高' },
  { v: 'URGENT', l: '紧急' }
]
/**
 * ★ 处置策略的取值来自字典 md_dict(CHANGE_IMPACT_STRATEGY)，不写死。
 *   这里只做显示标签：新增一种策略时若前端没标签，就原样显示策略码 ——
 *   宁可显示成 "DEMOTE" 也不能拦住用户（拦住 = 配置对了但页面上做不了）。
 */
const STRATEGY_LABEL = {
  REVISE: '升版',
  REDLINE: '红线标注',
  OBSOLETE: '失效',
  RENUMBER: '变号',
  NO_CHANGE: '确认不影响'
}
const EXEC_LABEL = {
  PENDING: '待处置',
  DONE: '已执行',
  SKIPPED: '已跳过'
}
const ACTION_LABEL = CHANGE_ACTION
const DANGER_ACTIONS = ['REJECT', 'CANCEL', 'REWORK']
/**
 * 这三个动作不走 /transition：它们要在同一个事务里改 N 个对象，
 * 失败整体回滚，所以各有独立端点。按钮的**来源**仍是 /actions。
 */
const ROUTED_ACTIONS = { IMPLEMENT: 'execute', CLOSE: 'verifyPass', REWORK: 'verifyFail' }
const EVALUATING = ['DRAFT', 'SUBMITTED', 'UNDER_REVIEW']
const CS_LABEL = { NONE: '无需补签', PENDING: '待补签', DONE: '已补签', REJECTED: '补签否决' }
const CS_TYPE = { PENDING: 'danger', DONE: 'success', REJECTED: 'warning' }
const NOTICE_STATE = { DRAFT: '草稿', ISSUED: '已发布', PARTIAL: '部分签收', CLOSED: '全部签收' }

function blankEcr() {
  return { name: '', description: '', category: 'DESIGN', priority: 'MEDIUM', issueIds: [], seedPartIds: [] }
}

function labelOf(list, code) {
  const hit = list.find((x) => x.v === code)
  return hit ? hit.l : code || '-'
}

const header = computed(() => detail.value?.header || {})
/**
 * 执行类动作（IMPLEMENT / CLOSE / REWORK）只对 ECO 显示。
 * ECR 批准时会自动生成 ECO，此时 ECR 自己停在 APPROVED ——
 * 若把"执行变更"也显示出来，点下去必然被拒（ECR 不是执行载体）。
 */
const visibleActions = computed(() => actions.value.filter((a) => isEco.value || !ROUTED_ACTIONS[a]))
const affected = computed(() => detail.value?.affected || [])
const timeline = computed(() => detail.value?.timeline || [])
const warnings = computed(() => detail.value?.warnings || [])
const emergency = computed(() => detail.value?.emergency || null)
/**
 * 快车道开关状态：true / false / null（能力清单拿不到 —— 比如没有管理端读权限）。
 * ★ null 时照样显示按钮、由后端裁决：前端猜"没开"把按钮藏掉，开了也用不了。
 */
const emergencyEnabled = computed(() => {
  const c = capMap.value.get('CHANGE_EMERGENCY')
  return c ? !!c.effectiveEnabled : null
})
const canEmergency = computed(() => header.value.changeType === 'ECR' && EVALUATING.includes(header.value.stateCode))
/** 流程动作里只有一个主操作：第一个非危险动作（批准 / 提交 / 执行 …）；驳回、取消这类危险动作红色描边 */
const primaryAction = computed(() => visibleActions.value.find((a) => !DANGER_ACTIONS.includes(a)) || null)

async function load() {
  loading.value = true
  try {
    if (pendingMode.value) {
      // 待补签清单不分页：它本该很短，长了本身就是问题
      const list = await changeApi.pendingCountersign()
      rows.value = list || []
      total.value = rows.value.length
      return
    }
    const r = await changeApi.page({
      current: page.value.current,
      size: page.value.size,
      changeType: q.value.changeType || undefined,
      keyword: q.value.keyword || undefined,
      stateCode: q.value.stateCode || undefined
    })
    rows.value = r.records || []
    total.value = r.total || 0
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function search() {
  page.value.current = 1
  load()
}

function togglePending() {
  pendingMode.value = !pendingMode.value
  search()
}

async function loadNotices() {
  notices.value = []
  if (header.value.changeType !== 'ECO') return
  try {
    notices.value = (await noticeApi.ofChange(header.value.id)) || []
  } catch {
    // 通知单能力关闭时不影响变更单本身：这一块只是附带信息
    notices.value = []
  }
}

function goNotice(n) {
  router.push({ path: '/change/notices', query: n ? { id: n.id } : { changeId: header.value.id } })
}

async function loadIssues() {
  try {
    const r = await changeApi.issues({ current: 1, size: 100 })
    issueOptions.value = r.records || []
  } catch (e) {
    toastError(e)
  }
}

async function openCreate() {
  form.value = blankEcr()
  seedParts.value = []
  await loadIssues()
  createDlg.value = true
}

async function submitCreate() {
  if (!form.value.name || !form.value.name.trim()) {
    ElMessage.warning('请填写变更申请名称')
    return
  }
  creating.value = true
  try {
    await changeApi.createEcr({
      ...form.value,
      name: form.value.name.trim(),
      issueIds: form.value.issueIds,
      seedPartIds: seedParts.value.map((p) => p.id)
    })
    ElMessage.success('已创建，请在详情里做影响评估')
    createDlg.value = false
    load()
  } catch (e) {
    toastError(e)
  } finally {
    creating.value = false
  }
}

async function searchParts() {
  if (!seedKeyword.value) return
  try {
    const r = await partApi.page({ current: 1, size: 10, keyword: seedKeyword.value })
    seedCandidates.value = r.records || []
  } catch (e) {
    toastError(e)
  }
}

function pickSeed(p) {
  if (!seedParts.value.some((x) => x.id === p.id)) seedParts.value.push(p)
}

/** AI 起草 ECR：产物是审阅队列里的草稿，不直接建单（L2） */
async function openAiDraft() {
  aiText.value = ''
  aiIssueIds.value = []
  aiResult.value = null
  await loadIssues()
  aiDlg.value = true
}

async function runAiDraft() {
  if (!aiText.value.trim()) {
    ElMessage.warning('用一两句话描述问题')
    return
  }
  aiBusy.value = true
  try {
    aiResult.value = await aiApi.draftEcr(aiText.value.trim(), aiIssueIds.value)
    if (aiResult.value.degraded) ElMessage.warning(aiResult.value.degradeReason)
  } catch (e) {
    toastError(e)
  } finally {
    aiBusy.value = false
  }
}

/** 审批摘要：事实由代码算（computed），AI 只写摘要；被拦截的编码标红 */
async function runSummary() {
  summarizing.value = true
  summary.value = null
  try {
    summary.value = await aiApi.changeSummary(header.value.id)
  } catch (e) {
    toastError(e)
  } finally {
    summarizing.value = false
  }
}

/** 影响分析逐项解释（详情页）：反查种子 = 本单已有物料类影响项；路径与风险标记由代码算，AI 只逐项写说明 */
async function runImpact() {
  impacting.value = true
  impact.value = null
  try {
    impact.value = await aiApi.impactExplain(header.value.id, [])
  } catch (e) {
    toastError(e)
  } finally {
    impacting.value = false
  }
}

/** 候选对话框里的逐项解释：以对话框里选的种子件为起点 */
async function explainSuggest() {
  suggestExplaining.value = true
  try {
    const r = await aiApi.impactExplain(header.value.id, seedParts.value.map((p) => p.id))
    const map = {}
    for (const it of r.items || []) map[`${it.targetType}:${String(it.targetId)}`] = { ...it, citations: r.citations || [] }
    suggestExplain.value = map
    if (r.degraded) ElMessage.warning(r.degradeReason)
  } catch (e) {
    toastError(e)
  } finally {
    suggestExplaining.value = false
  }
}

const RISK_LABEL = {
  NOT_EVALUATED: '未评估', UNRELEASED: '未发布', RELEASED_PARENT: '上级已发布', RELEASED_DOC: '文档已发布',
  INDIRECT: '隔代', LOCKED: '已锁', OBSOLETE: '失效'
}

async function openDetail(row) {
  summary.value = null
  impact.value = null
  try {
    detail.value = await changeApi.detail(row.id)
    comment.value = ''
    const list = await changeApi.actions(header.value.stateCode)
    actions.value = list || []
    drawer.value = true
    loadNotices()
  } catch (e) {
    toastError(e)
  }
}

async function openEco() {
  const ecoId = detail.value?.generatedEcoId
  if (!ecoId) return
  try {
    const d = await changeApi.detail(ecoId)
    detail.value = d
    comment.value = ''
    actions.value = (await changeApi.actions(d.header.stateCode)) || []
    loadNotices()
  } catch (e) {
    toastError(e)
  }
}

async function refreshDetail() {
  const d = await changeApi.detail(header.value.id)
  detail.value = d
  actions.value = (await changeApi.actions(d.header.stateCode)) || []
  loadNotices()
}

/**
 * 紧急快车道：跳过评审直接生成 ECO。
 * ★ 理由必填且要说清"为什么等不了评审" —— 三个月后审计要问的就是这一句。
 */
async function doEmergency() {
  let reason
  try {
    const r = await ElMessageBox.prompt(
      '将<b>跳过 CCB 评审</b>直接生成可执行的 ECO，并记一笔补签欠账：' +
        '补签由<b>另一位</b> CCB 完成之前，该 ECO 不能关闭。<br/>请写清为什么等不了评审：',
      '走紧急快车道',
      {
        type: 'warning',
        dangerouslyUseHTMLString: true,
        inputType: 'textarea',
        inputValidator: (v) => (!!v && v.trim().length >= 4) || '理由必填 —— 「紧急」不能是一个无需解释的状态',
        confirmButtonText: '确认走快车道'
      }
    )
    reason = r.value.trim()
  } catch {
    return
  }
  acting.value = 'EMERGENCY'
  try {
    detail.value = await changeApi.emergency(header.value.id, reason)
    actions.value = (await changeApi.actions(header.value.stateCode)) || []
    ElMessage.success('已走快车道并生成 ' + (detail.value.generatedEcoNo || 'ECO') + '，补签欠账已登记')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = null
  }
}

/** 事后补签：不改状态；否决（pass=false）也不撤销执行，只记下"复核认为不该这么走" */
async function doCountersign(pass) {
  if (!(comment.value || '').trim()) {
    ElMessage.warning('补签必须填写意见 —— 没理由的补签在台账上无法解释')
    return
  }
  acting.value = pass ? 'CS_PASS' : 'CS_REJECT'
  try {
    detail.value = await changeApi.countersign(header.value.id, pass, comment.value.trim())
    actions.value = (await changeApi.actions(header.value.stateCode)) || []
    ElMessage.success(pass ? '已补签，该 ECO 现在可以关闭' : '已记录补签否决（执行已发生，无法撤销）')
    comment.value = ''
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = null
  }
}

async function doAction(action) {
  const route = ROUTED_ACTIONS[action]
  if (route === 'execute') return doExecute()
  if (route === 'verifyPass') return doVerify(true)
  if (route === 'verifyFail') return doVerify(false)

  if (DANGER_ACTIONS.includes(action) && !(comment.value || '').trim()) {
    ElMessage.warning('驳回 / 取消必须填写理由 —— 没有理由的驳回在审计上等于没发生过')
    return
  }
  acting.value = action
  try {
    const d = await changeApi.transition(header.value.id, action, comment.value || undefined)
    detail.value = d
    ElMessage.success('已执行：' + (ACTION_LABEL[action] || action))
    comment.value = ''
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = null
  }
}

const isEco = computed(() => header.value.changeType === 'ECO')
const lockedCount = computed(() => affected.value.filter((x) => x.locked).length)
const pendingCount = computed(() => affected.value.filter((x) => x.execState === 'PENDING').length)
/** 需要"真的动到对象"的项数（REVISE / RENUMBER 才是升版或建新件，OBSOLETE / NO_CHANGE 不算） */
const workCount = computed(() => affected.value.filter((x) => x.impactType === 'REVISE' || x.impactType === 'RENUMBER').length)

async function doExecute() {
  if (pendingCount.value > 0) {
    ElMessage.warning('还有 ' + pendingCount.value + ' 项没有标记完成 —— 执行会把它们连带升版，先逐项确认内容已改完')
    return
  }
  try {
    await ElMessageBox.confirm(
      '将把 ' + workCount.value + ' 个对象按各自的处置策略一次性处置（升版 / 失效 / 变号），' +
      '并连带把用到它们的父件升版、把 BOM 带到新版本。' +
      '中途任何一项失败，前面已升的版本会<b>全部退回</b>。',
      '执行变更',
      { type: 'warning', dangerouslyUseHTMLString: true }
    )
  } catch {
    return
  }
  acting.value = 'IMPLEMENT'
  try {
    const res = await changeApi.execute(header.value.id)
    // ★ 连带父件单独报：它是系统反查算出来的，与清单里用户自己评估的项不是一回事
    const parts = []
    if ((res.revised || []).length) parts.push('升版 ' + res.revised.length)
    if ((res.parentRevised || []).length) parts.push('连带父件 ' + res.parentRevised.length)
    if ((res.obsolete || []).length) parts.push('失效 ' + res.obsolete.length)
    if ((res.renumbered || []).length) parts.push('变号 ' + res.renumbered.length)
    if ((res.skipped || []).length) parts.push('跳过 ' + res.skipped.length)
    ElMessage.success('已执行：' + (parts.join(' / ') || '无处置项'))
    await refreshDetail()
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = null
  }
}

async function doVerify(pass) {
  if (!pass && !(comment.value || '').trim()) {
    ElMessage.warning('验证不通过必须写明哪里不合格 —— 没有理由的退回等于没发生过')
    return
  }
  acting.value = pass ? 'CLOSE' : 'REWORK'
  try {
    const d = await changeApi.verify(header.value.id, pass, comment.value || undefined)
    detail.value = d
    ElMessage.success(pass ? '验证通过，变更单已关闭并解锁全部对象' : '已退回执行中（对象仍然锁着，独占不撕）')
    comment.value = ''
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = null
  }
}

async function doLock() {
  acting.value = 'LOCK'
  try {
    const n = await changeApi.lock(header.value.id)
    ElMessage.success('已锁定 ' + n + ' 个对象（含管理员在内任何人都检不出）')
    await refreshDetail()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = null
  }
}

async function doUnlock() {
  try {
    await ElMessageBox.confirm(
      '解锁后别人就能检出这些对象了。只在变更单已经作废、但没走完流程（因此锁没被自动解开）时才需要手工解锁。',
      '手工解锁',
      { type: 'warning' }
    )
  } catch {
    return
  }
  acting.value = 'UNLOCK'
  try {
    const n = await changeApi.unlock(header.value.id)
    ElMessage.success('已解锁 ' + n + ' 个对象')
    await refreshDetail()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = null
  }
}

async function markDone(item) {
  try {
    await changeApi.markDone(header.value.id, item.id)
    ElMessage.success('已标记：' + item.targetCode + ' 内容已改完')
    await refreshDetail()
  } catch (e) {
    toastError(e)
  }
}

async function openSuggest() {
  suggestDlg.value = true
  suggestResult.value = []
  suggestSelected.value = []
  suggestExplain.value = {}
  seedKeyword.value = ''
  seedCandidates.value = []
}

async function runSuggest() {
  if (!seedParts.value.length) {
    ElMessage.warning('先选一个"我要改的物料"作为反查起点')
    return
  }
  suggesting.value = true
  try {
    const list = await changeApi.suggest(header.value.id, seedParts.value.map((p) => p.id))
    suggestExplain.value = {}
    suggestResult.value = list || []
    suggestSelected.value = (list || []).map((_, i) => i)
    // 默认全选：勾选框也要真的勾上 —— 否则底部写着「纳入选中项（N）」而表格里一个都没勾，点下去纳入的是人以为没选的项
    await nextTick()
    // 逐行设 true 而不是 toggleAllSelection：再跑一次反查时表格已全选，toggle 会反过来全不选
    suggestResult.value.forEach((r) => candTable.value?.toggleRowSelection(r, true))
  } catch (e) {
    toastError(e)
  } finally {
    suggesting.value = false
  }
}

async function applySuggest() {
  const items = suggestSelected.value.map((i) => ({
    targetType: suggestResult.value[i].targetType,
    targetId: suggestResult.value[i].targetId,
    impactType: 'REVISE',
    impactReason: suggestResult.value[i].reason,
    source: 'AUTO'
  }))
  if (!items.length) return
  // ★ 批量落库：不挡住重复点击，同一批影响对象会被 addAffected 写两遍
  if (applying.value) return
  applying.value = true
  try {
    await changeApi.addAffected(header.value.id, items)
    ElMessage.success('已纳入 ' + items.length + ' 项')
    suggestDlg.value = false
    await refreshDetail()
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    applying.value = false
  }
}

async function removeAffected(itemId) {
  try {
    await ElMessageBox.confirm('移除这条影响项？评估期（未提交执行）才可以移除。', '移除影响项', {
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await changeApi.removeAffected(header.value.id, itemId)
    ElMessage.success('已移除')
    await refreshDetail()
  } catch (e) {
    toastError(e)
  }
}

// 深链：?keyword=ECO000116（AI 检索回答里的单号链接走这里）。单号前缀决定类型页签。
// ★ 必须 watch：已在本页时再点另一个单号，只有 query 变、组件不重建（docs/20 坑 12）
const route = useRoute()
function applyQuery() {
  const kw = route.query.keyword
  if (!kw) return false
  q.value.keyword = String(kw)
  q.value.changeType = String(kw).toUpperCase().startsWith('ECO') ? 'ECO' : 'ECR'
  return true
}
watch(() => route.query.keyword, (v) => {
  if (v && applyQuery()) load()
})
watch(() => route.query.id, (v) => {
  if (v) openDetail({ id: String(v) })
})

onMounted(() => {
  applyQuery()
  load()
  // ?id= 深链（报表 / 看板下钻进来）：直接打开那张单；id 字符串原样传
  if (route.query.id) openDetail({ id: String(route.query.id) })
  loadCaps()
  ai.load()
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">变更单（ECR / ECO）</h2>
        <PlmPageDesc>从问题到变更申请（ECR）再到变更单（ECO）：评估影响、批准、执行、验证、关闭都在这里。</PlmPageDesc>
      </div>
      <div class="plm-page-actions">
        <el-button v-if="ai.isOn('ecrDraft')" class="plm-ai-btn" @click="openAiDraft"><el-icon style="margin-right: 4px"><MagicStick /></el-icon>AI 起草变更申请</el-button>
            <el-button type="primary" @click="openCreate">新建变更申请</el-button>
      </div>
    </div>
    <el-card shadow="never">

      <div class="toolbar">
        <el-select v-model="q.changeType" style="width: 160px" @change="search">
          <el-option label="变更申请 ECR" value="ECR" />
          <el-option label="变更单 ECO" value="ECO" />
        </el-select>
        <el-input v-model="q.keyword" placeholder="名称 / 编号" clearable style="width: 220px" @keyup.enter="search" />
        <el-select v-model="q.stateCode" placeholder="状态" clearable style="width: 150px">
          <el-option v-for="s in STATES" :key="s.v" :label="s.l" :value="s.v" />
        </el-select>
        <el-button @click="search">查询</el-button>
        <el-button :type="pendingMode ? 'danger' : ''" plain @click="togglePending">
          {{ pendingMode ? '← 返回全部' : '待补签的紧急变更' }}
        </el-button>
      </div>
      <el-alert
        v-if="pendingMode"
        type="error"
        :closable="false"
        show-icon
        class="warn"
        title="这些 ECO 走了紧急快车道、还没人补签 —— 每一行都是一笔「先斩后奏」的欠账，补签前不能关闭"
      />

      <el-table v-loading="loading" :data="rows" border stripe size="small" @row-click="openDetail">
        <el-table-column label="编号" width="150">
          <template #default="{ row }">
            {{ row.changeNo }}
            <!-- UC-AI-03 AC-3：AI 起草、人确认后建成的单子带标记，便于人工复核 -->
            <el-tag v-if="row.aiDrafted" size="small" type="warning" class="gap">AI</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="name" label="名称" min-width="220" show-overflow-tooltip />
        <el-table-column label="类别" width="110">
          <template #default="{ row }">{{ labelOf(CATEGORIES, row.category) }}</template>
        </el-table-column>
        <el-table-column label="优先级" width="90">
          <template #default="{ row }">{{ labelOf(PRIORITIES, row.priority) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="row.stateCode === 'REJECTED' || row.stateCode === 'CANCELLED' ? 'danger' : ''">
              {{ labelOf(STATES, row.stateCode) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="影响项" width="130">
          <template #default="{ row }">
            <span>{{ row.affectedCount }}</span>
            <el-tag v-if="row.pendingCount > 0" size="small" type="warning" class="gap">{{ row.pendingCount }} 待处置</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="authorName" label="发起人" width="110" />
        <el-table-column label="创建时间" width="170">
          <template #default="{ row }">{{ fmtTime(row.createdAt) }}</template>
        </el-table-column>
      </el-table>

      <el-pagination
        class="pager"
        layout="total, prev, pager, next"
        :total="total"
        :current-page="page.current"
        :page-size="page.size"
        @current-change="(c) => { page.current = c; load() }"
      />
    </el-card>

    <!-- 详情抽屉 -->
    <el-drawer v-model="drawer" :title="header.changeNo + ' · ' + header.name" size="62%">
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="类型">{{ header.changeType }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ labelOf(STATES, header.stateCode) }}</el-descriptions-item>
        <el-descriptions-item label="类别">{{ labelOf(CATEGORIES, header.category) }}</el-descriptions-item>
        <el-descriptions-item label="优先级">{{ labelOf(PRIORITIES, header.priority) }}</el-descriptions-item>
        <el-descriptions-item label="发起人">{{ header.authorName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="里程碑">{{ header.milestoneCode || '-' }}</el-descriptions-item>
        <el-descriptions-item label="说明" :span="2">{{ header.description || '-' }}</el-descriptions-item>
        <el-descriptions-item v-if="detail?.generatedEcoNo" label="已生成执行单" :span="2">
          <!-- 直接跳过去，而不是只给编号：拿到编号还得回列表里人肉找，
               而"找不到刚生成的单子"会被当成批准失败 -->
          <el-button link type="success" @click="openEco">
            {{ detail.generatedEcoNo }} → 去执行
          </el-button>
        </el-descriptions-item>
        <el-descriptions-item v-if="(detail?.sourceEcrNos || []).length" label="来源申请" :span="2">
          <el-tag v-for="n in detail.sourceEcrNos" :key="n" size="small" class="gap">{{ n }}</el-tag>
        </el-descriptions-item>
      </el-descriptions>

      <el-alert
        v-for="(w, i) in warnings"
        :key="i"
        class="warn"
        type="warning"
        :closable="false"
        :title="w"
        show-icon
      />

      <!-- 紧急快车道（UC-CHG-05 AC-5）：三组事实分开显示 —— 谁批的 / 是否先斩 / 补签做了没 -->
      <div v-if="emergency" class="emg">
        <div class="emg-head">
          <el-tag type="danger" effect="dark" size="small">紧急变更</el-tag>
          <!-- 补签欠账记在 ECO 上；ECR 上显示"无需补签"会被读成"这次快车道不用补签" -->
          <el-tag v-if="isEco" :type="CS_TYPE[emergency.countersignState] || 'info'" size="small">
            {{ CS_LABEL[emergency.countersignState] || emergency.countersignState }}
          </el-tag>
          <span v-else class="muted">补签欠账记在执行单（ECO）上，请到执行单查看</span>
          <el-tag v-if="emergency.executedBeforeSign" type="warning" size="small">补签前已执行</el-tag>
        </div>
        <div class="emg-row"><span class="muted">理由</span>{{ emergency.reason }}</div>
        <div class="emg-row">
          <span class="muted">批准走快车道</span>{{ emergency.approvedByName || emergency.approvedBy }} · {{ fmtTime(emergency.approvedAt) }}
        </div>
        <div v-if="emergency.countersignedAt" class="emg-row">
          <span class="muted">补签</span>{{ emergency.countersignedByName || emergency.countersignedBy }}
          · {{ fmtTime(emergency.countersignedAt) }} · {{ emergency.countersignComment }}
        </div>
        <div v-if="isEco && emergency.countersignState === 'PENDING'" class="btns">
          <span class="muted">补签人不能是批准快车道的人；意见写在下方输入框</span>
          <el-button size="small" type="success" plain :loading="acting === 'CS_PASS'" @click="doCountersign(true)">
            补签通过
          </el-button>
          <el-button size="small" type="danger" plain :loading="acting === 'CS_REJECT'" @click="doCountersign(false)">
            补签否决
          </el-button>
        </div>
      </div>

      <div v-if="ai.isOn('changeSummary')" class="ai-box">
        <div class="ai-head">
          <b>AI 审批摘要</b>
          <span class="muted">事实由系统计算；AI 只写摘要、不给批准建议 —— 决定是人的</span>
          <el-button size="small" class="plm-ai-btn" :loading="summarizing" @click="runSummary"><el-icon style="margin-right: 4px"><MagicStick /></el-icon>{{ summary ? '重新生成' : '生成摘要' }}</el-button>
        </div>
        <template v-if="summary">
          <el-alert v-if="summary.degraded" type="info" :closable="false" :title="summary.degradeReason" />
          <div v-else class="ai-text">{{ summary.text }}</div>
          <div v-if="(summary.blockedCodes || []).length" class="bad">已拦截不在计算结果里的编码：{{ summary.blockedCodes.join('、') }}</div>
        </template>
      </div>

      <!-- 执行日志问答（docs/21 §3.4「变更通知单 / 执行日志」）：带上本单单号去问，背后是 query_change_log -->
      <AiAskBox v-if="header" :key="header.id" title="问这张单" :context="`关于变更单 ${header.changeNo}：`"
                placeholder="例：这张单执行时改了哪些件、谁批准的、现在卡在哪一步？" />

      <h4 class="sec">
        关联问题
        <el-tag v-if="!(detail?.issues || []).length" size="small" type="info">无（不是从问题发起的变更）</el-tag>
      </h4>
      <ul v-if="(detail?.issues || []).length" class="issues">
        <li v-for="i in detail.issues" :key="i.id">
          <b>{{ i.issueNo }}</b> {{ i.title }}
          <span class="muted">（{{ i.sourceType || '未标来源' }} · {{ i.stateCode }}）</span>
        </li>
      </ul>

      <h4 class="sec">
        影响项（{{ affected.length }}）
        <el-button size="small" @click="openSuggest">反查影响项候选</el-button>
        <el-button size="small" @click="router.push({ path: '/change/impact', query: { id: String(header.id) } })">影响分析页</el-button>
        <el-tag v-if="lockedCount" type="warning" size="small">已锁 {{ lockedCount }}</el-tag>
        <el-tag v-if="pendingCount" type="info" size="small">待处置 {{ pendingCount }}</el-tag>
      </h4>
      <el-table :data="affected" border size="small">
        <el-table-column prop="targetCode" label="对象" width="150" />
        <el-table-column prop="targetName" label="名称" min-width="150" show-overflow-tooltip />
        <el-table-column prop="targetRevision" label="版本快照" width="90" />
        <el-table-column label="类型" width="120">
          <template #default="{ row }">{{ row.targetType === 'DOC_REVISION' ? '文档' : '物料版本' }}</template>
        </el-table-column>
        <el-table-column label="策略" width="110">
          <template #default="{ row }">
            {{ STRATEGY_LABEL[row.impactType] || row.impactType }}
            <el-tag v-if="row.locked" size="small" type="warning" class="gap">锁定</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="执行结果" width="150">
          <template #default="{ row }">
            <span v-if="row.execState === 'DONE'">
              <b v-if="row.oldLabel && row.newLabel">{{ row.oldLabel }} → {{ row.newLabel }}</b>
              <b v-else-if="row.newNumber" class="newcode">→ {{ row.newNumber }}</b>
              <span v-else-if="row.impactType === 'OBSOLETE'" class="muted">已判废</span>
              <span v-else class="muted">已执行</span>
            </span>
            <span v-else-if="row.execState === 'SKIPPED'" class="muted">已跳过（确认不影响）</span>
            <el-tag v-else size="small" type="info">{{ EXEC_LABEL[row.execState] || row.execState }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="来源" width="80">
          <template #default="{ row }">
            <el-tag size="small" :type="row.source === 'AUTO' ? 'warning' : ''">{{ row.source }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="impactReason" label="为什么受影响" min-width="180" show-overflow-tooltip />
        <el-table-column label="操作" width="150">
          <template #default="{ row }">
            <el-button
              v-if="row.execState === 'PENDING'"
              link
              type="primary"
              @click="markDone(row)"
            >标记已改完</el-button>
            <el-button link type="danger" @click="removeAffected(row.id)">移除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div v-if="ai.isOn('impactExplain')" class="ai-box" data-test="ai-impact">
        <div class="ai-head">
          <b>AI 影响分析逐项解释</b>
          <span class="muted">影响项、候选与风险标记由系统反查计算；AI 只逐项说明，不替你决定纳入或排除</span>
          <el-button size="small" :loading="impacting" @click="runImpact">{{ impact ? '重新生成' : '逐项解释' }}</el-button>
        </div>
        <template v-if="impact">
          <el-alert v-if="impact.degraded" type="info" :closable="false" :title="impact.degradeReason" style="margin-bottom: 6px" />
          <div class="ai-text"><AiCitedText :text="impact.summary" :citations="impact.citations || []" /></div>
          <div class="muted" style="margin: 4px 0">
            已评估 {{ impact.evaluatedCount }} · 未评估候选 {{ impact.candidateCount }} · AI 说明 {{ impact.aiCount }} 项 · 系统说明 {{ impact.codeCount }} 项
            <span v-if="impact.notSentToAi">（超出上限的 {{ impact.notSentToAi }} 项只给系统说明）</span>
          </div>
          <el-table :data="impact.items" border size="small" max-height="420">
            <el-table-column label="对象" width="170">
              <template #default="{ row }">
                <el-tag size="small" :type="row.group === 'CANDIDATE' ? 'danger' : 'success'">{{ row.group === 'CANDIDATE' ? '未评估' : '已评估' }}</el-tag>
                <div class="plm-mono">{{ row.targetCode }}</div>
                <div class="muted">{{ row.targetName }}<template v-if="row.depth"> · 第 {{ row.depth }} 层</template></div>
              </template>
            </el-table-column>
            <el-table-column label="风险" width="120">
              <template #default="{ row }">
                <el-tag v-for="k in row.risks" :key="k.kind" size="small" type="warning" effect="plain" class="gap" :title="k.message">
                  {{ RISK_LABEL[k.kind] || k.kind }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="说明" min-width="260">
              <template #default="{ row }">
                <el-tag size="small" :type="row.source === 'AI' ? 'primary' : 'info'" class="gap">{{ row.source === 'AI' ? 'AI' : '系统' }}</el-tag>
                <AiCitedText :text="row.explain" :citations="impact.citations || []" />
              </template>
            </el-table-column>
          </el-table>
          <div v-if="(impact.blockedCodes || []).length" class="bad">已拦截不在计算结果里的编码：{{ impact.blockedCodes.join('、') }}</div>
        </template>
      </div>

      <ChangeBaselinePanel :change-id="String(header.id)" />

      <template v-if="isEco">
        <h4 class="sec">
          变更通知单（{{ notices.length }}）
          <el-button size="small" @click="goNotice(null)">新建通知单</el-button>
        </h4>
        <el-table v-if="notices.length" :data="notices" border size="small">
          <el-table-column label="通知单号" width="170">
            <template #default="{ row }">
              <el-button link type="primary" @click="goNotice(row)">{{ row.noticeNo }}</el-button>
            </template>
          </el-table-column>
          <el-table-column prop="title" label="标题" min-width="180" show-overflow-tooltip />
          <el-table-column label="状态" width="100">
            <template #default="{ row }">{{ NOTICE_STATE[row.state] || row.state }}</template>
          </el-table-column>
          <el-table-column label="签收" width="140">
            <template #default="{ row }">
              {{ row.ackedCount }} / {{ row.recipientCount }}
              <el-tag v-if="row.failedCount" size="small" type="danger" class="gap">失败 {{ row.failedCount }}</el-tag>
            </template>
          </el-table-column>
        </el-table>
        <div v-else class="muted">还没有发过通知单 —— 变更执行后通常要告诉车间 / 采购 / 质量「从什么时候起照新版本做」</div>
      </template>

      <h4 class="sec">
        审批链时间轴
        <el-button link type="primary" size="small"
          @click="router.push({ path: '/change/logs', query: { changeId: header.id } })">查看完整日志</el-button>
      </h4>
      <el-timeline>
        <el-timeline-item
          v-for="t in timeline"
          :key="t.id"
          :timestamp="fmtTime(t.operatedAt)"
          placement="top"
        >
          <b>{{ ACTION_LABEL[t.action] || t.action }}</b>
          <span class="muted"> · {{ t.operatorName || t.operatorId }}</span>
          <span v-if="t.fromState || t.toState" class="muted"> · {{ t.fromState || '-' }} → {{ t.toState || '-' }}</span>
          <div v-if="t.detail && t.detail !== '{}'" class="muted detail">{{ t.detail }}</div>
        </el-timeline-item>
      </el-timeline>

      <!-- 执行区：只在 ECO 上出现。ECR 是"评估"，ECO 才是"动手" -->
      <div v-if="isEco" class="exec-bar">
        <div class="muted">
          执行会在<b>一个事务</b>里处置全部影响项：中途任何一项失败，前面已升的版本全部退回。
          点「执行变更」之前先逐项标记「已改完」，否则会被挡住。
        </div>
        <div class="btns">
          <el-button size="small" :loading="acting === 'LOCK'" :disabled="lockedCount === affected.length || !affected.length" @click="doLock">
            锁定影响对象
          </el-button>
          <el-button size="small" :loading="acting === 'UNLOCK'" :disabled="!lockedCount" @click="doUnlock">
            手工解锁
          </el-button>
        </div>
      </div>

      <div class="action-bar">
        <el-input v-model="comment" type="textarea" :rows="2" placeholder="意见 / 驳回理由（驳回、取消、验证不通过必填）" />
        <div class="btns">
          <el-button
            v-for="a in visibleActions"
            :key="a"
            :type="DANGER_ACTIONS.includes(a) ? 'danger' : a === primaryAction ? 'primary' : ''"
            :plain="DANGER_ACTIONS.includes(a)"
            :loading="acting === a"
            @click="doAction(a)"
          >
            {{ ACTION_LABEL[a] || a }}
          </el-button>
          <template v-if="canEmergency">
            <el-button
              v-if="emergencyEnabled !== false"
              type="danger"
              :loading="acting === 'EMERGENCY'"
              @click="doEmergency"
            >紧急快车道（先执行后补签）</el-button>
            <span v-else class="muted">紧急快车道未启用（能力开关 CHANGE_EMERGENCY 默认关闭）</span>
          </template>
          <el-tag v-if="!visibleActions.length" type="info" size="small">
            当前状态（{{ labelOf(STATES, header.stateCode) }}）下你没有可执行的动作
          </el-tag>
        </div>
      </div>
    </el-drawer>

    <!-- AI 起草 ECR -->
    <el-dialog v-model="aiDlg" title="AI 起草变更申请" width="680">
      <el-input v-model="aiText" type="textarea" :rows="5" placeholder="描述问题，例如：P001470 轴承座在客户现场频繁开裂，怀疑壁厚不足，建议加厚到 8mm" />
      <el-select v-model="aiIssueIds" multiple filterable style="width: 100%; margin-top: 8px" placeholder="关联问题单（可选）">
        <el-option v-for="i in issueOptions" :key="i.id" :label="i.issueNo + ' · ' + i.title" :value="String(i.id)" />
      </el-select>
      <div class="muted" style="margin-top: 6px">AI 只起草草稿，不建单；草稿进<b>审阅队列</b>，你确认后才生成 ECR（并带 AI 标记）</div>
      <template v-if="aiResult">
        <div v-if="aiResult.answer" class="ai-text" style="margin-top: 10px">{{ aiResult.answer }}</div>
        <div v-if="(aiResult.drafts || []).length" style="margin-top: 8px">
          已起草 {{ aiResult.drafts.length }} 份：<b>{{ aiResult.drafts[0].summary }}</b>
          <el-button link type="primary" @click="router.push('/ai/review')">去审阅队列确认 →</el-button>
        </div>
        <div v-else-if="!aiResult.degraded" class="bad" style="margin-top: 8px">模型没有真正起草草稿（以服务端记录为准）</div>
      </template>
      <template #footer>
        <el-button @click="aiDlg = false">关闭</el-button>
        <el-button class="plm-ai-btn" :loading="aiBusy" @click="runAiDraft"><el-icon style="margin-right: 4px"><MagicStick /></el-icon>让 AI 起草</el-button>
      </template>
    </el-dialog>

    <!-- 新建申请 -->
    <el-dialog v-model="createDlg" title="新建变更申请（ECR）" width="640">
      <el-form label-width="110px">
        <el-form-item label="名称" required>
          <el-input v-model="form.name" placeholder="一句话说清要改什么" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="3" />
        </el-form-item>
        <el-form-item label="类别">
          <el-select v-model="form.category">
            <el-option v-for="c in CATEGORIES" :key="c.v" :label="c.l" :value="c.v" />
          </el-select>
        </el-form-item>
        <el-form-item label="优先级">
          <el-select v-model="form.priority">
            <el-option v-for="p in PRIORITIES" :key="p.v" :label="p.l" :value="p.v" />
          </el-select>
        </el-form-item>
        <el-form-item label="关联问题">
          <el-select v-model="form.issueIds" multiple filterable style="width: 100%" placeholder="可多选（可留空：内部主动优化）">
            <el-option v-for="i in issueOptions" :key="i.id" :label="i.issueNo + ' · ' + i.title" :value="i.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="反查起点">
          <div class="seed">
            <el-input v-model="seedKeyword" placeholder="按编码 / 名称搜物料" style="width: 220px" @keyup.enter="searchParts" />
            <el-button @click="searchParts">搜索</el-button>
          </div>
          <div class="seed-list">
            <el-tag
              v-for="c in seedCandidates"
              :key="c.id"
              class="gap"
              style="cursor: pointer"
              @click="pickSeed(c)"
            >+ {{ c.partNumber }} {{ c.name }}</el-tag>
          </div>
          <div class="seed-list">
            <el-tag v-for="p in seedParts" :key="p.id" type="success" closable class="gap"
                    @close="seedParts = seedParts.filter((x) => x.id !== p.id)">
              {{ p.partNumber }}
            </el-tag>
          </div>
          <div class="muted">只用于生成影响项<b>候选</b>，创建后仍需在详情里勾选确认（机器算得宽，全量入库等于没评估）</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createDlg = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <!-- 影响项候选 -->
    <el-dialog v-model="suggestDlg" title="反查影响项候选（BOM 闭包 + 文档引用）" :width="Object.keys(suggestExplain).length ? '92%' : '760px'">
      <div class="seed">
        <el-input v-model="seedKeyword" placeholder="按编码 / 名称搜物料，加为反查起点" style="width: 240px" @keyup.enter="searchParts" />
        <el-button @click="searchParts">搜索</el-button>
        <el-button type="primary" :loading="suggesting" @click="runSuggest">开始反查</el-button>
        <el-button v-if="ai.isOn('impactExplain') && suggestResult.length" :loading="suggestExplaining" @click="explainSuggest">
          AI 逐项解释
        </el-button>
      </div>
      <div class="seed-list">
        <el-tag v-for="c in seedCandidates" :key="c.id" class="gap" style="cursor: pointer" @click="pickSeed(c)">
          + {{ c.partNumber }} {{ c.name }}
        </el-tag>
      </div>
      <div class="seed-list">
        <el-tag v-for="p in seedParts" :key="p.id" type="success" closable class="gap"
                @close="seedParts = seedParts.filter((x) => x.id !== p.id)">{{ p.partNumber }}</el-tag>
      </div>

      <el-table
        v-if="suggestResult.length"
        ref="candTable"
        :data="suggestResult"
        border
        size="small"
        class="cand"
        @selection-change="(s) => suggestSelected = suggestResult.map((r, i) => s.includes(r) ? i : -1).filter((i) => i >= 0)"
      >
        <el-table-column type="selection" width="46" />
        <el-table-column prop="targetCode" label="对象" width="150" />
        <el-table-column prop="targetName" label="名称" min-width="160" show-overflow-tooltip />
        <el-table-column prop="targetRevision" label="版本" width="80" />
        <el-table-column label="层级" width="80">
          <template #default="{ row }">{{ row.depth === 0 ? '本体' : row.depth }}</template>
        </el-table-column>
        <el-table-column prop="reason" label="反查路径" min-width="240" show-overflow-tooltip />
        <el-table-column v-if="Object.keys(suggestExplain).length" label="解释" min-width="260">
          <template #default="{ row }">
            <template v-if="suggestExplain[`${row.targetType}:${String(row.targetId)}`]">
              <el-tag size="small" class="gap" :type="suggestExplain[`${row.targetType}:${String(row.targetId)}`].source === 'AI' ? 'primary' : 'info'">
                {{ suggestExplain[`${row.targetType}:${String(row.targetId)}`].source === 'AI' ? 'AI' : '系统' }}
              </el-tag>
              <AiCitedText :text="suggestExplain[`${row.targetType}:${String(row.targetId)}`].explain"
                           :citations="suggestExplain[`${row.targetType}:${String(row.targetId)}`].citations" />
            </template>
          </template>
        </el-table-column>
        <el-table-column label="已发布" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.released ? 'success' : 'warning'">{{ row.released ? '是' : '否' }}</el-tag>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-else description="选好起点后点「开始反查」" />

      <template #footer>
        <el-button @click="suggestDlg = false">取消</el-button>
        <el-button type="primary" :disabled="!suggestSelected.length" :loading="applying"
                   @click="applySuggest">
          纳入选中项（{{ suggestSelected.length }}）
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.card-head { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }
.toolbar { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
.pager { margin-top: 12px; }
.sec { margin: 18px 0 8px; display: flex; align-items: center; gap: 8px; font-size: 14px; }
.warn { margin-top: 12px; }
.issues { margin: 0; padding-left: 18px; font-size: 13px; }
.issues li { margin-bottom: 3px; }
.muted { color: var(--plm-text-3); font-size: 12px; }
.detail { margin-top: 2px; word-break: break-all; }
.gap { margin-right: 4px; margin-bottom: 4px; }
.action-bar { margin-top: 18px; border-top: 1px solid var(--plm-border); padding-top: 12px; }
.btns { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 8px; align-items: center; }
.seed { display: flex; gap: 8px; }
.seed-list { margin: 6px 0; }
.cand { margin-top: 10px; }
.exec-bar { margin-top: 14px; border: 1px dashed var(--plm-border-strong); border-radius: 4px; padding: 10px 12px; }
.exec-bar .btns { margin-top: 8px; }
.newcode { color: var(--plm-warning); }
.ai-box { margin-top: 12px; border: 1px solid color-mix(in srgb, var(--plm-ai) 24%, transparent); background: var(--plm-ai-bg); border-radius: 4px; padding: 10px 12px; }
.ai-head { display: flex; gap: 8px; align-items: center; margin-bottom: 6px; }
.ai-text { white-space: pre-wrap; font-size: 13px; line-height: 1.7; }
.bad { color: var(--plm-danger); font-size: 12px; }
.emg { margin-top: 12px; border: 1px solid color-mix(in srgb, var(--plm-danger) 35%, transparent); background: var(--plm-danger-bg); border-radius: 4px; padding: 10px 12px; }
.emg-head { display: flex; gap: 6px; margin-bottom: 6px; }
.emg-row { font-size: 13px; margin: 3px 0; }
.emg-row .muted { display: inline-block; width: 96px; }
</style>
