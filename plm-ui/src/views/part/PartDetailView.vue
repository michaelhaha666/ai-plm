<script setup>
import { ref, computed, onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import DynamicField from '@/components/DynamicField.vue'
import AttrList from '@/components/AttrList.vue'
import AiAttrFillDialog from '@/views/ai/AiAttrFillDialog.vue'
import AiSuggestPanel from '@/views/ai/AiSuggestPanel.vue'
import { useAiStatus } from '@/modules/aiStatus'
import { aiApi, changeApi, docApi, partApi, integrationApi, refApi } from '@/api'
import { toastError } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import { sourceLabel, stageLabel, fmtTime } from '@/utils/labels'
import { transitionAction, isDangerTransition } from '@/utils/status'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'
import StatusTag from '@/components/StatusTag.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const ai = useAiStatus()
/** AI 属性填充：只在「本人检出 + 能力生效」时出现 —— 别人检出的件，草稿起草了也确认不了 */
const fillVisible = ref(false)

const partId = computed(() => route.params.id)

const loading = ref(false)
const saving = ref(false)
const acting = ref(false)
const detail = ref(null)
const editValues = ref({})
const editErrors = ref({})

/** 版本对比 */
const cmp = ref({ left: '', right: '', result: null, loading: false })

const header = computed(() => detail.value?.header || null)
const revision = computed(() => detail.value?.currentRevision || null)
const iterations = computed(() => detail.value?.iterations || [])
const fields = computed(() => detail.value?.fields || [])

/** 当前小版本。列表按 iteration 倒序，第一条就是当前版本 */
const currentIteration = computed(() => iterations.value[0] || null)

/** 检出人是不是我 —— 决定能不能编辑、能不能检入 */
const checkedOutByMe = computed(
  () => !!header.value?.checkedOut && currentIteration.value?.checkedOutBy === auth.user?.id
)

const isReleased = computed(() => revision.value?.stateCode === 'RELEASED')

/**
 * 能否编辑当前属性。
 *
 * 三个条件缺一不可：已检出 + 检出人是我 + 大版本未发布。
 * 界面上把按钮置灰只是**体验**，真正的闸门在 PartService.updateAttributes ——
 * 只做前端置灰等于没做（改个请求就绕过去了）。
 */
const canEdit = computed(() => checkedOutByMe.value && !isReleased.value)

const canCheckout = computed(() => auth.has('CHECKOUT') && !header.value?.checkedOut && !isReleased.value)

/** 相关文档（文档域）。单独加载、失败不影响物料详情本身 */
const docs = ref([])
async function loadDocs() {
  try {
    docs.value = await docApi.byPart(partId.value)
  } catch {
    docs.value = []
  }
}

/** 可走的状态流转（送审 / 发布 / 退回）。发布是签字位：只有人工按钮，AI 没有这条路径（docs/21 §3.6） */
const transitions = ref([])
/** ERP 视角（只读）：回读的成本库存 + 外部状态。失败不影响物料详情本身 */
const erpProj = ref([])
const extStates = ref([])
async function loadSide() {
  try { transitions.value = await partApi.transitions(partId.value) || [] } catch { transitions.value = [] }
  try { erpProj.value = await integrationApi.projectionsOfPart(partId.value) || [] } catch { erpProj.value = [] }
  try { extStates.value = await refApi.extStates('PART', partId.value) || [] } catch { extStates.value = [] }
  try { locks.value = await loadLocks() } catch { locks.value = [] }
}

/**
 * 正被哪张变更单锁着（UC-CHG-03 AC-4）。
 *
 * ★ 锁是<b>业务状态</b>不是权限：它对管理员同样生效，所以这里只做展示，
 *   不做"能不能点"的判断 —— 点了会被后端拒，而那句拒绝信息里带着单号与锁定人。
 *   前端提前置灰反而会让人以为"只是我没权限"，去找管理员要权限。
 */
const locks = ref([])
async function loadLocks() {
  const revId = detail.value?.currentRevision?.id
  if (!revId) return []
  const rows = await changeApi.locks('PART_REVISION', revId)
  return Array.isArray(rows) ? rows : []
}

/**
 * 页头操作按"下一步最可能做什么"排：同一时刻只有一个主操作（primary），
 * 其余流转是次操作，危险操作（废弃）收进"更多"并用红色二次确认。
 */
const releaseTransition = computed(() => transitions.value.find((t) => t.releases) || null)
const otherTransitions = computed(() => transitions.value.filter((t) => !t.releases && !isDangerTransition(t)))
const dangerTransitions = computed(() => transitions.value.filter((t) => !t.releases && isDangerTransition(t)))
const canTransition = computed(() => !header.value?.checkedOut && auth.has('CHANGE_STATE'))
/** 主操作：本人检出 → 检入；可检出 → 检出；否则可发布 → 发布 */
const primary = computed(() => {
  if (header.value?.checkedOut && checkedOutByMe.value) return 'checkin'
  if (canCheckout.value) return 'checkout'
  if (canTransition.value && releaseTransition.value) return 'release'
  return null
})
const hasMore = computed(() =>
  !!((header.value?.checkedOut && checkedOutByMe.value) || (canTransition.value && dangerTransitions.value.length)))

function onMore(cmd) {
  if (cmd === 'cancel-checkout') return doCancelCheckout()
  const t = transitions.value.find((x) => x.toState === cmd)
  if (t) doTransition(t)
}

async function doTransition(t) {
  let comment
  const danger = isDangerTransition(t)
  try {
    const r = await ElMessageBox.prompt(
      t.releases
        ? `发布 ${header.value?.partNumber} ${revision.value?.revision} 版（签字位）。发布后不可再检出修改，只能走变更单升版；同时下发到订阅了它的 ERP —— ERP 不可用不影响发布，失败会自动重试。`
        : danger
          ? `${transitionAction(t)} ${header.value?.partNumber} ${revision.value?.revision} 版。此操作不可撤回，已引用它的 BOM 需要另行处理。`
          : `${transitionAction(t)}：${header.value?.partNumber} ${revision.value?.revision} 版将变为「${t.toStateName}」。`,
      transitionAction(t),
      {
        confirmButtonText: transitionAction(t),
        cancelButtonText: '取消',
        inputPlaceholder: '说明（可空）',
        type: danger ? 'warning' : undefined,
        confirmButtonClass: danger ? 'el-button--danger' : undefined
      })
    comment = r.value
  } catch {
    return
  }
  acting.value = true
  try {
    await partApi.changeState(partId.value, t.toState, comment)
    ElMessage.success(t.releases ? '已发布，ERP 下发已入队' : '已流转到 ' + t.toStateName)
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = false
  }
}

async function load() {
  loading.value = true
  try {
    const d = await partApi.detail(partId.value)
    detail.value = d
    seedEditValues(d)
    initCompare(d)
    loadDocs()
    loadSide()
  } catch (e) {
    detail.value = null
    toastError(e)
  } finally {
    loading.value = false
  }
}

/** 用 fields 建全字段的初值表，再用 currentAttributes 覆盖。这样"没值的字段"也在表里 */
function seedEditValues(d) {
  const m = {}
  for (const f of d?.fields || []) m[f.ibaCode] = null
  for (const v of d?.currentAttributes || []) {
    m[v.ibaCode] = v.value === undefined ? null : v.value
  }
  editValues.value = m
  editErrors.value = {}
}

/**
 * 对比的默认选择：左侧=上一版，右侧=当前版。
 *
 * 这是最常看的一组对比（"我这次改了什么"），默认选好省一次操作；
 * 只有一个小版本时置空，由界面提示"需要至少两个版本"。
 */
function initCompare(d) {
  const its = d?.iterations || []
  cmp.value.result = null
  if (its.length >= 2) {
    cmp.value.right = its[0].displayVersion
    cmp.value.left = its[1].displayVersion
  } else {
    cmp.value.left = ''
    cmp.value.right = ''
  }
}

function hasValue(v) {
  return !(v === undefined || v === null || v === '' || (typeof v === 'number' && Number.isNaN(v)))
}

function validate() {
  const errs = {}
  for (const f of fields.value) {
    if (f.required && !hasValue(editValues.value[f.ibaCode])) {
      errs[f.ibaCode] = `${f.name} 是必填项，不能为空`
    }
  }
  editErrors.value = errs
  return Object.keys(errs).length === 0
}

async function saveAttributes() {
  if (!validate()) {
    ElMessage.warning('有必填属性未填写')
    return
  }
  saving.value = true
  try {
    const values = {}
    for (const [k, v] of Object.entries(editValues.value)) {
      if (hasValue(v)) values[k] = v
    }
    // 后端是**全量替换**语义：本次没传的键会被删除。所以这里要把清空
    // 也当作一次有意的修改下发，而不是"不传就跳过"。
    await partApi.saveAttributes(partId.value, values)
    ElMessage.success('属性已保存')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

async function doCheckout() {
  let comment = ''
  try {
    const r = await ElMessageBox.prompt(
      '检出后会创建一个工作副本（如 A.1 → A.2）作为当前版本，之后的编辑只落在它上面，上一版保持不动。',
      '检出物料',
      { confirmButtonText: '检出', cancelButtonText: '取消', inputPlaceholder: '检出说明（可留空）' }
    )
    comment = r.value || ''
  } catch {
    return
  }
  acting.value = true
  try {
    await partApi.checkOut(partId.value, comment)
    ElMessage.success('已检出')
    await load()
  } catch (e) {
    // 并发下这里会收到"已被 XXX 检出"——原样透出，用户才知道去催谁
    toastError(e)
  } finally {
    acting.value = false
  }
}

async function doCheckIn() {
  let remark = ''
  try {
    const r = await ElMessageBox.prompt('检入后工作副本成为正式版本（检出锁解除）。', '检入物料', {
      confirmButtonText: '检入',
      cancelButtonText: '取消',
      inputPlaceholder: '本次修改说明（建议填写）'
    })
    remark = r.value || ''
  } catch {
    return
  }
  acting.value = true
  try {
    await partApi.checkIn(partId.value, remark)
    ElMessage.success('已检入')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = false
  }
}

async function doCancelCheckout() {
  try {
    await ElMessageBox.confirm(
      '将丢弃这个工作副本，上一版恢复为当前版本。工作副本上已保存的修改会一并消失。',
      '撤销检出',
      { confirmButtonText: '撤销检出', cancelButtonText: '再想想', type: 'warning' }
    )
  } catch {
    return
  }
  acting.value = true
  try {
    await partApi.cancelCheckOut(partId.value)
    ElMessage.success('已撤销检出')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = false
  }
}

async function runCompare() {
  if (!cmp.value.left || !cmp.value.right) {
    ElMessage.warning('请选择两个版本')
    return
  }
  if (cmp.value.left === cmp.value.right) {
    ElMessage.warning('两个版本不能相同')
    return
  }
  cmp.value.loading = true
  try {
    cmp.value.result = await partApi.compare(partId.value, cmp.value.left, cmp.value.right)
  } catch (e) {
    cmp.value.result = null
    toastError(e)
  } finally {
    cmp.value.loading = false
  }
}

/** 历史版本里高亮"与当前版本不同"的属性，让用户一眼看到哪几项动过 */
const diffHighlight = computed(() => {
  const map = {}
  for (const d of cmp.value.result?.diffs || []) {
    if (d.changed) map[d.ibaCode] = 'changed'
  }
  return map
})

watch(partId, () => load())

onMounted(() => {
  load()
  ai.load()
})
</script>

<template>
  <div class="plm-page" v-loading="loading">
    <PageHeader
      :title="header?.partNumber || '—'"
      :subtitle="header?.name || ''"
      mono
      back="返回物料列表"
      @back="router.push({ name: 'parts' })"
    >
      <template #status>
        <StatusTag v-if="header" domain="lifecycle" :code="header.lifecycleState" />
        <el-tag v-if="header?.checkedOut" size="small" type="warning" effect="light">
          {{ checkedOutByMe ? '我检出中' : '检出中 · ' + (currentIteration?.checkedOutByName || '未知') }}
        </el-tag>
        <el-tag
          v-for="lk in locks"
          :key="lk.changeId"
          size="small"
          type="danger"
          effect="light"
          :title="lk.locked ? '业务锁：任何人都不能检出' : '已被纳入影响面，尚未上锁'"
        >
          变更中 · {{ lk.changeNo }}<span v-if="lk.lockedByName"> · {{ lk.lockedByName }}</span>
        </el-tag>
      </template>
      <template v-if="header" #meta>
        <span>{{ header.typeName || '—' }}</span>
        <span>大版本 <b class="plm-mono">{{ revision?.revision || '—' }}</b></span>
        <span>当前版本 <b class="plm-mono">{{ header.currentVersion || '—' }}</b></span>
        <span>单位 {{ header.unit || '—' }}</span>
        <span>{{ sourceLabel(header.sourceType) }}</span>
      </template>
      <template #actions>
        <el-button text circle :loading="loading" aria-label="刷新" title="刷新" @click="load">
          <el-icon><Refresh /></el-icon>
        </el-button>
        <!-- BOM 入口放在物料详情：用户的心智是"看这颗件，顺便看它的 BOM"。
             带 partId 过去，BOM 列表页会直接弹出"新建/打开"对话框并预填这颗物料。 -->
        <el-button @click="router.push({ name: 'bom-list', query: { partId: header?.id } })">
          <el-icon style="margin-right: 4px"><Share /></el-icon>BOM
        </el-button>
        <template v-if="canTransition">
          <el-button v-for="t in otherTransitions" :key="t.toState" :loading="acting"
                     data-test="part-transition" @click="doTransition(t)">{{ transitionAction(t) }}</el-button>
          <!-- 可检出时"发布"不是主操作，但仍要能点到 -->
          <el-button v-if="primary !== 'release' && releaseTransition" :loading="acting"
                     data-test="part-transition" title="签字位：发布后不可再检出修改"
                     @click="doTransition(releaseTransition)">
            <el-icon style="margin-right: 4px"><Stamp /></el-icon>发布
          </el-button>
        </template>
        <el-button v-if="primary === 'checkin'" type="primary" :loading="acting" @click="doCheckIn">检入</el-button>
        <el-button v-else-if="primary === 'checkout'" type="primary" :loading="acting" @click="doCheckout">检出</el-button>
        <el-button v-else-if="primary === 'release'" type="primary" :loading="acting" data-test="part-transition"
                   title="签字位：发布后不可再检出修改" @click="doTransition(releaseTransition)">
          <el-icon style="margin-right: 4px"><Stamp /></el-icon>发布
        </el-button>
        <el-dropdown v-if="hasMore" trigger="click" @command="onMore">
          <el-button :loading="acting" aria-label="更多操作">
            更多<el-icon class="el-icon--right"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item v-if="header?.checkedOut && checkedOutByMe" command="cancel-checkout">
                <span class="plm-danger-text">撤销检出</span>
              </el-dropdown-item>
              <template v-if="canTransition">
                <el-dropdown-item v-for="t in dangerTransitions" :key="t.toState" :command="t.toState"
                                  data-test="part-transition">
                  <span class="plm-danger-text">{{ transitionAction(t) }}</span>
                </el-dropdown-item>
              </template>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </template>
    </PageHeader>

    <div v-if="header?.checkedOut && !checkedOutByMe" class="plm-notice plm-notice--warning" role="status">
      <el-icon aria-hidden="true"><Lock /></el-icon>
      <span>已被 {{ currentIteration?.checkedOutByName || '他人' }} 于 {{ fmtTime(currentIteration?.checkedOutAt) }} 检出，只能由检出人修改或检入。</span>
    </div>
    <div v-else-if="isReleased" class="plm-notice plm-notice--info" role="status">
      <el-icon aria-hidden="true"><InfoFilled /></el-icon>
      <span>已发布，属性已冻结。要修改请发起变更单升版。</span>
    </div>

    <el-row :gutter="16">
      <!-- 左：主数据 + 属性 + 版本对比 -->
      <el-col :xs="24" :lg="16" class="plm-main-col">
        <SectionCard title="主数据" :tag="'当前版本 ' + (header?.currentVersion || '—')">
          <dl class="plm-kv-grid">
            <div class="plm-kv"><dt>名称</dt><dd>{{ header?.name || '—' }}</dd></div>
            <div class="plm-kv">
              <dt>类型</dt>
              <dd>{{ header?.typeName || '—' }}<span class="plm-kv-code">{{ header?.typeCode }}</span></dd>
            </div>
            <div class="plm-kv"><dt>单位</dt><dd>{{ header?.unit || '—' }}</dd></div>
            <div class="plm-kv"><dt>制造来源</dt><dd>{{ sourceLabel(header?.sourceType) }}</dd></div>
            <div class="plm-kv"><dt>研发阶段</dt><dd>{{ stageLabel(header?.stageCode) }}</dd></div>
            <div class="plm-kv"><dt>大版本</dt><dd class="plm-mono">{{ revision?.revision || '—' }}</dd></div>
            <div class="plm-kv"><dt>创建时间</dt><dd>{{ fmtTime(header?.createdAt) }}</dd></div>
          </dl>
          <!-- L1 物料分类建议：相似件投票 + AI 在现有小类里挑；人点采纳才归类（docs/21 §3.4 / §3.6） -->
          <AiSuggestPanel v-if="ai.isOn('classifySuggest') && header" :reset-key="header.id" title="分类建议"
                          hint="已归类的相似件投票 + AI 在现有分类里挑；采纳即把本件归进去"
                          :runner="() => aiApi.classifySuggest(header.id)" :label-of="(c) => c.path"
                          @adopted="load" />
        </SectionCard>

        <!-- 属性区：可编辑时是表单，不可编辑时是只读表 -->
        <SectionCard title="属性" :tag="currentIteration?.displayVersion || '—'">
          <template #extra>
            <template v-if="canEdit">
              <el-button v-if="ai.isOn('attrFill')" size="small" class="plm-ai-btn" data-test="ai-fill-btn"
                         @click="fillVisible = true">
                <el-icon style="margin-right: 4px"><MagicStick /></el-icon>AI 填充
              </el-button>
              <el-button size="small" @click="seedEditValues(detail)">还原</el-button>
              <el-button size="small" :loading="saving" type="primary" @click="saveAttributes">保存属性</el-button>
            </template>
            <span v-else-if="fields.length">只读 · {{ isReleased ? '已发布' : '检出后可编辑' }}</span>
          </template>
          <EmptyState v-if="!fields.length" title="该类型未配置属性字段" hint="在「类型与属性」里给这个类型加属性" />
          <!-- 可编辑：DynamicField 自带标签/说明/错误布局，不需要 el-form 包裹 -->
          <div v-else-if="canEdit">
            <div class="plm-field-grid">
              <DynamicField
                v-for="f in fields"
                :key="f.ibaId"
                :field="f"
                v-model="editValues[f.ibaCode]"
                :error="editErrors[f.ibaCode] || ''"
              />
            </div>
            <el-alert v-if="Object.keys(editErrors).length" type="error" :closable="false" show-icon>
              <template #title>
                <span v-for="(msg, code) in editErrors" :key="code" style="display: block">{{ msg }}</span>
              </template>
            </el-alert>
          </div>
          <AttrList v-else :values="detail?.currentAttributes || []" />
        </SectionCard>

        <SectionCard title="版本对比" :tag="cmp.result ? cmp.result.changedCount + ' 项变化' : ''">
          <EmptyState
            v-if="iterations.length < 2"
            :title="`只有一个版本（${iterations[0]?.displayVersion || '—'}）`"
            hint="检出修改再检入后，就能对比两个版本"
          />
          <template v-else>
            <div class="plm-cmp-bar">
              <el-select v-model="cmp.left" style="width: 140px" placeholder="旧版本" aria-label="旧版本">
                <el-option v-for="i in iterations" :key="i.id" :label="i.displayVersion" :value="i.displayVersion" />
              </el-select>
              <el-icon class="plm-dim" aria-hidden="true"><Right /></el-icon>
              <el-select v-model="cmp.right" style="width: 140px" placeholder="新版本" aria-label="新版本">
                <el-option v-for="i in iterations" :key="i.id" :label="i.displayVersion" :value="i.displayVersion" />
              </el-select>
              <el-button :loading="cmp.loading" @click="runCompare">对比</el-button>
            </div>

            <div v-if="cmp.result" class="plm-diff-head">
              <span>属性</span>
              <span>{{ cmp.result.leftVersion }}（旧）</span>
              <span>{{ cmp.result.rightVersion }}（新）</span>
            </div>
            <EmptyState v-if="cmp.result && !cmp.result.diffs.length" compact title="两个版本没有可对比的属性" />
            <div
              v-for="d in cmp.result?.diffs || []"
              :key="d.ibaCode"
              class="plm-diff-row"
              :class="{ 'plm-diff-row--changed': d.changed }"
            >
              <span class="plm-diff-name">
                {{ d.name }}<span class="plm-field-tag">{{ d.ibaCode }}</span>
              </span>
              <span class="plm-diff-val plm-diff-left">
                <span v-if="d.left">{{ d.left }}</span>
                <span v-else class="plm-diff-val--empty">未填</span>
              </span>
              <span class="plm-diff-val">
                <span v-if="d.right" :style="d.changed ? 'color: var(--plm-primary); font-weight: 500' : ''">{{ d.right }}</span>
                <span v-else class="plm-diff-val--empty">未填</span>
              </span>
            </div>
          </template>
        </SectionCard>
      </el-col>

      <!-- 右：相关文档 + ERP 视角 + 版本历史 -->
      <el-col :xs="24" :lg="8" class="plm-side-col">
        <SectionCard title="相关文档" :tag="docs.length" compact>
          <EmptyState v-if="!docs.length" compact title="没有关联文档" hint="在图文档库上传时可直接关联" />
          <ul v-else class="plm-list">
            <li v-for="l in docs" :key="l.id" class="plm-list-row">
              <el-button link type="primary" class="plm-mono"
                         @click="router.push({ name: 'doc-detail', params: { id: l.docId } })">{{ l.docNumber }}</el-button>
              <span class="plm-list-main" :title="l.docName">{{ l.docName }}</span>
              <span class="plm-mono plm-dim">{{ l.docVersion }}</span>
              <el-tag size="small" effect="plain" :title="`绑定在物料 ${l.linkedPartRevision} 版`">{{ l.linkedPartRevision }} 版</el-tag>
            </li>
          </ul>
        </SectionCard>

        <SectionCard v-if="erpProj.length || extStates.length" title="ERP 视角" compact data-test="part-erp-card">
          <template #extra>只读 · 由 ERP 维护</template>
          <ul class="plm-list">
            <li v-for="st in extStates" :key="st.id" class="plm-list-row plm-list-row--stack">
              <el-tag size="small" :type="st.isBlocking ? 'danger' : 'info'" effect="light">
                {{ st.domainCode }} {{ st.stateLabel || st.stateCode }}
              </el-tag>
              <span class="plm-dim">由 {{ st.domainCode }} 维护，与 PLM 生命周期状态互不覆盖</span>
            </li>
            <li v-for="pj in erpProj" :key="pj.id" class="plm-list-row plm-list-row--stack">
              <dl class="plm-kv-inline">
                <div><dt>来源</dt><dd class="plm-mono">{{ pj.sysCode }}</dd></div>
                <div><dt>标准成本</dt><dd>{{ pj.stdCost ?? '—' }} {{ pj.currency || '' }}</dd></div>
                <div><dt>现存量</dt><dd>{{ pj.stockQty ?? '—' }} {{ pj.stockUnit || '' }}</dd></div>
              </dl>
              <span class="plm-dim">{{ fmtTime(pj.syncedAt) }} 回读</span>
            </li>
          </ul>
        </SectionCard>

        <SectionCard title="版本历史" :tag="'大版本 ' + (revision?.revision || '—')" compact>
          <el-timeline class="plm-timeline">
            <el-timeline-item
              v-for="(it, idx) in iterations"
              :key="it.id"
              :timestamp="fmtTime(it.createdAt)"
              placement="top"
              :type="it.checkedOut ? 'warning' : idx === 0 ? 'primary' : 'info'"
              :hollow="idx !== 0"
            >
              <div class="plm-iter-head">
                <span class="plm-mono" style="font-weight: 600">{{ it.displayVersion }}</span>
                <StatusTag domain="checkout" :code="it.checkedOut ? 'OUT' : 'IN'" />
                <span class="plm-dim" style="margin-left: auto">{{ it.attributes?.length || 0 }} 个属性</span>
              </div>
              <div v-if="it.remark" class="plm-iter-remark">说明：{{ it.remark }}</div>
              <div v-if="it.checkedOut && it.checkedOutByName" class="plm-iter-remark">
                检出人：{{ it.checkedOutByName }}
              </div>
              <el-collapse>
                <el-collapse-item :name="it.id">
                  <template #title>
                    <span class="plm-dim">属性快照</span>
                  </template>
                  <AttrList :values="it.attributes || []" :highlight="diffHighlight" />
                </el-collapse-item>
              </el-collapse>
            </el-timeline-item>
          </el-timeline>
        </SectionCard>
      </el-col>
    </el-row>
    <AiAttrFillDialog v-model="fillVisible" :part-number="header?.partNumber || ''" :docs="docs" />
  </div>
</template>

<style scoped>
.plm-kv-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: var(--plm-space-4) var(--plm-space-5);
  margin: 0;
}
.plm-kv {
  display: flex;
  flex-direction: column;
  gap: var(--plm-space-1);
  min-width: 0;
}
.plm-kv dt {
  font-size: var(--plm-fs-aux);
  color: var(--plm-text-3);
}
.plm-kv dd {
  margin: 0;
  font-size: var(--plm-fs-body);
  color: var(--plm-text-1);
  overflow-wrap: anywhere;
}
.plm-kv-code {
  margin-left: var(--plm-space-2);
  font-size: var(--plm-fs-aux);
  color: var(--plm-text-3);
}
.plm-cmp-bar {
  display: flex;
  align-items: center;
  gap: var(--plm-space-2);
  flex-wrap: wrap;
  margin-bottom: var(--plm-space-3);
}
.plm-list {
  list-style: none;
  margin: 0;
  padding: 0;
}
.plm-list-row {
  display: flex;
  align-items: center;
  gap: var(--plm-space-2);
  padding: var(--plm-space-2) 0;
  font-size: var(--plm-fs-body);
}
.plm-list-row + .plm-list-row {
  border-top: 1px solid var(--plm-border);
}
.plm-list-row--stack {
  flex-direction: column;
  align-items: flex-start;
  gap: var(--plm-space-1);
}
.plm-list-row .plm-dim {
  font-size: var(--plm-fs-aux);
}
.plm-list-main {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.plm-kv-inline {
  display: flex;
  flex-wrap: wrap;
  gap: var(--plm-space-1) var(--plm-space-4);
  margin: 0;
}
.plm-kv-inline div {
  display: flex;
  gap: var(--plm-space-1);
}
.plm-kv-inline dt {
  color: var(--plm-text-3);
}
.plm-kv-inline dd {
  margin: 0;
}
.plm-timeline {
  padding: var(--plm-space-1) 0 0 var(--plm-space-1);
}
.plm-iter-head {
  display: flex;
  align-items: center;
  gap: var(--plm-space-2);
  margin-bottom: var(--plm-space-1);
}
.plm-iter-remark {
  font-size: var(--plm-fs-aux);
  color: var(--plm-text-3);
  margin-bottom: 2px;
}
.plm-diff-head {
  display: grid;
  grid-template-columns: 140px 1fr 1fr;
  gap: var(--plm-space-3);
  padding: var(--plm-space-2) var(--plm-space-3);
  background: var(--plm-neutral-bg);
  border-top: 1px solid var(--plm-border);
  border-bottom: 1px solid var(--plm-border);
  font-size: var(--plm-fs-aux);
  font-weight: 600;
  color: var(--plm-text-2);
}
.plm-dim {
  color: var(--plm-text-3);
}
.plm-danger-text {
  color: var(--plm-danger);
}
@media (max-width: 1199px) {
  .plm-side-col {
    margin-top: var(--plm-space-4);
  }
}
</style>
