<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { docApi, fileApi, partApi } from '@/api'
import { toastError } from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import { DOC_LINK_TYPE, fmtSize, fmtTime, stateLabel, stateTagType } from '@/utils/labels'
import { transitionAction, isDangerTransition } from '@/utils/status'
import PageHeader from '@/components/PageHeader.vue'
import StatusTag from '@/components/StatusTag.vue'

/**
 * 文档详情：版本历史（每个小版本的文件都可下载）、检出 / 检入（可换文件）、状态流转、关联物料。
 *
 * <p>按钮显隐只是体验；真正的规则在后端（冻结态、检出人、CHANGE_STATE），前端绕过也过不去。
 */
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const docId = computed(() => route.params.id)

const loading = ref(false)
const acting = ref(false)
const d = ref(null)
const header = computed(() => d.value?.header)
/** Checked out by the current user. */
const mine = computed(() => header.value?.checkedOut && header.value?.checkedOutBy === auth.user?.id)

/**
 * 电子签章（UC-DOC-07）。签署是签字位：只有人工按钮，没有 AI 路径。
 * 面板失败不影响文档详情；DOC_SIGN 未启用时整块不显示。
 */
const sig = ref(null)
const SIG_TAG = { VALID: 'success', INVALID: 'danger', REVOKED: 'info', UNVERIFIED: 'warning' }
const SIG_LABEL = { VALID: '有效', INVALID: '无效（文件已变）', REVOKED: '已撤销', UNVERIFIED: '未能校验' }
async function loadSig() {
  try { sig.value = await docApi.signatures(docId.value) } catch { sig.value = null }
}

/**
 * 签署位置录入。position_json 口径（与 PdfSignViewer 一致）：
 * {page: 从 1 起, x/y/w/h: 相对页面宽高的百分比 0~100, 原点左上}。
 * ★ 用百分比不用像素：预览宽度随窗口变，像素坐标贴不准；
 *   页码 + 四角够覆盖真实签署场景（标题栏 / 图签栏），不追求自由拖拽。
 */
const signDlg = ref(false)
const signTarget = ref(null)
const signForm = ref({ page: 1, corner: 'RB' })
const CORNERS = {
  RB: { label: '右下（图签栏）', x: 58, y: 89 },
  LB: { label: '左下', x: 6, y: 89 },
  RT: { label: '右上（标题栏）', x: 58, y: 6 },
  LT: { label: '左上', x: 6, y: 6 }
}
function signSlot(s) {
  signTarget.value = s
  signForm.value = { page: 1, corner: 'RB' }
  signDlg.value = true
}
/** Signs a slot. The position is stored in page coordinates. */
async function submitSign() {
  const c = CORNERS[signForm.value.corner] || CORNERS.RB
  const pos = JSON.stringify({ page: signForm.value.page, x: c.x, y: c.y, w: 34, h: 7 })
  acting.value = true
  try {
    await docApi.sign(docId.value, signTarget.value.slotCode, pos)
    ElMessage.success('已签「' + signTarget.value.slotName + '」')
    signDlg.value = false
    await loadSig()
  } catch (e) { toastError(e) } finally { acting.value = false }
}
async function verifySig() {
  acting.value = true
  try {
    await docApi.verifySignatures(docId.value)
    await loadSig()
    ElMessage.success('已重新校验')
  } catch (e) { toastError(e) } finally { acting.value = false }
}
async function revokeSig(s) {
  acting.value = true
  try {
    await docApi.revokeSignature(s.signature.id)
    await loadSig()
  } catch (e) { toastError(e) } finally { acting.value = false }
}

async function load() {
  loading.value = true
  loadSig()
  try {
    d.value = await docApi.detail(docId.value)
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

/**
 * Runs one action with a shared busy flag. The page is refreshed from the response, or reloaded when
 * the response has no document.
 */
async function act(fn, ok) {
  acting.value = true
  try {
    const r = await fn()
    if (r && r.header) d.value = r
    else await load()
    if (ok) ElMessage.success(ok)
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') toastError(e)
  } finally {
    acting.value = false
  }
}

/** Downloads through the API because a plain link would not carry the login token. */
async function openFile(fileId, fileName) {
  try {
    const blob = await fileApi.download(fileId)
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = fileName || 'file'
    a.click()
    setTimeout(() => URL.revokeObjectURL(url), 30000)
  } catch (e) {
    toastError(e)
  }
}

const checkout = () =>
  act(async () => {
    const { value } = await ElMessageBox.prompt('检出说明（可空）', '检出', { inputValue: '' })
    return docApi.checkOut(docId.value, value)
  }, '已检出：当前是工作副本，检入后成为新的小版本')

// ---------------- 检入（可换文件） ----------------
const ci = ref({ visible: false, file: null, uploading: false, progress: 0, uploaded: null, remark: '' })
function openCheckIn() {
  ci.value = { visible: true, file: null, uploading: false, progress: 0, uploaded: null, remark: '' }
}
async function onCheckInPick(f) {
  ci.value.uploading = true
  ci.value.progress = 0
  try {
    ci.value.uploaded = await docApi.upload(f.raw, (p) => (ci.value.progress = p))
  } catch (e) {
    toastError(e)
  } finally {
    ci.value.uploading = false
  }
}
async function doCheckIn() {
  await act(() => docApi.checkIn(docId.value, ci.value.uploaded?.id || null, ci.value.remark),
    ci.value.uploaded ? '已检入并替换文件' : '已检入')
  ci.value.visible = false
}

const undo = () =>
  act(async () => {
    await ElMessageBox.confirm('撤销检出会丢弃工作副本，回到上一版本。继续？', '撤销检出', { type: 'warning' })
    return docApi.undoCheckOut(docId.value)
  }, '已撤销检出')

const transit = (t) =>
  act(async () => {
    const { value } = await ElMessageBox.prompt(
      t.toState === 'RELEASED'
        ? `发布 ${header.value.docNumber} ${header.value.version}（签字位）。发布后冻结，修改只能走变更单。`
        : `${transitionAction(t)}：${header.value.stateName} → ${t.toStateName}`,
      transitionAction(t), {
        inputPlaceholder: '说明（可空）',
        confirmButtonText: transitionAction(t),
        type: isDangerTransition(t) ? 'warning' : undefined,
        confirmButtonClass: isDangerTransition(t) ? 'el-button--danger' : undefined
      })
    return docApi.changeState(docId.value, t.toState, value)
  }, '状态已更新')

const editInfo = () =>
  act(async () => {
    const { value } = await ElMessageBox.prompt('名称', '改名称', { inputValue: header.value.name, inputPattern: /\S/ })
    return docApi.update(docId.value, { name: value, description: d.value.description })
  }, '已保存')

const remove = () =>
  act(async () => {
    await ElMessageBox.confirm(`删除文档 ${header.value.docNumber}？只有从未提交审核的文档可删。`, '删除', { type: 'warning' })
    await docApi.remove(docId.value)
    ElMessage.success('已删除')
    router.push({ name: 'doc-library' })
  })

// ---------------- 关联物料 ----------------
const lk = ref({ visible: false, partId: null, linkType: 'DESCRIBES', options: [], loading: false })
async function searchParts(kw) {
  if (!kw) return
  lk.value.loading = true
  try {
    const r = await partApi.page({ current: 1, size: 20, keyword: kw })
    lk.value.options = r.records || []
  } catch (e) {
    toastError(e)
  } finally {
    lk.value.loading = false
  }
}
async function addLink() {
  await act(() => docApi.link(docId.value, lk.value.partId, lk.value.linkType), '已关联到物料当前大版本')
  lk.value.visible = false
}
const unlink = (l) =>
  act(async () => {
    await ElMessageBox.confirm(`解除与 ${l.partNumber} 的关联？`, '解除关联', { type: 'warning' })
    await docApi.unlink(l.id)
  }, '已解除')

const canChangeState = computed(() => auth.has('CHANGE_STATE'))
/**
 * 页头操作：同一时刻一个主操作（本人检出 → 检入；可检出 → 检出；否则可发布 → 发布），
 * 其余流转是次操作（文案写动作：提交审核 / 退回修改），危险操作（删除、撤销检出、归档）收进「更多」。
 */
const canTransitDoc = computed(() => canChangeState.value && !header.value?.checkedOut)
const docTransitions = computed(() => d.value?.transitions || [])
const docRelease = computed(() => docTransitions.value.find((t) => t.toState === 'RELEASED') || null)
const docOtherTransitions = computed(() =>
  docTransitions.value.filter((t) => t.toState !== 'RELEASED' && !isDangerTransition(t)))
const docDangerTransitions = computed(() => docTransitions.value.filter((t) => isDangerTransition(t)))
/** The one action highlighted in the current state. */
const docPrimary = computed(() => {
  const h = header.value
  if (!h) return null
  if (mine.value) return 'checkin'
  if (!h.frozen && !h.checkedOut) return 'checkout'
  if (docRelease.value && canTransitDoc.value) return 'release'
  return null
})
const docHasMore = computed(() => !!header.value && (!header.value.frozen || mine.value || canDelete.value
  || (canTransitDoc.value && docDangerTransitions.value.length > 0)))
function onDocMore(cmd) {
  if (cmd === 'rename') return editInfo()
  if (cmd === 'undo') return undo()
  if (cmd === 'remove') return remove()
  if (cmd.startsWith('t:')) {
    const t = docTransitions.value.find((x) => x.toState === cmd.slice(2))
    if (t) return transit(t)
  }
}
/** Only documents that never left the first draft can be deleted. */
const canDelete = computed(() => header.value?.stateCode === 'INWORK' && header.value?.revision === 'A'
  && !header.value?.checkedOut && auth.has('DELETE'))

watch(docId, load)
onMounted(load)
</script>

<template>
  <div class="plm-page" v-loading="loading">
    <PageHeader
      :title="header?.docNumber || '—'"
      :subtitle="header?.name || ''"
      mono
      back="返回图文档库"
      @back="router.push({ name: 'doc-library' })"
    >
      <template #status>
        <StatusTag v-if="header" domain="lifecycle" :code="header.stateCode">
          {{ header.stateName || stateLabel(header.stateCode) }}
        </StatusTag>
        <el-tag v-if="header?.checkedOut" size="small" type="warning" effect="light">
          {{ mine ? '我检出中' : '检出中 · ' + header.checkedOutByName }}
        </el-tag>
      </template>
      <template v-if="header" #meta>
        <span>版本 <b class="plm-mono">{{ header.version }}</b></span>
        <span>{{ header.typeName }}</span>
        <span>目录 {{ header.folderName || '—' }}</span>
        <span>{{ header.fileName }} · {{ fmtSize(header.fileSize) }}</span>
      </template>
      <template v-if="header" #actions>
        <el-button :disabled="!header.fileId" @click="openFile(header.fileId, header.fileName)">
          <el-icon style="margin-right: 4px"><Download /></el-icon>下载
        </el-button>
        <el-button v-if="header.fileId" data-test="doc-preview" @click="router.push({ path: '/doc/preview', query: { docId: header.id } })">预览</el-button>
        <template v-if="canTransitDoc">
          <el-button v-for="t in docOtherTransitions" :key="t.toState" :loading="acting" @click="transit(t)">
            {{ transitionAction(t) }}
          </el-button>
        </template>
        <el-button v-if="docPrimary === 'checkin'" type="primary" :loading="acting" @click="openCheckIn">检入</el-button>
        <el-button v-else-if="docPrimary === 'checkout'" type="primary" :loading="acting" @click="checkout">检出</el-button>
        <el-button v-else-if="docPrimary === 'release'" type="primary" :loading="acting"
                   title="签字位：发布后冻结，修改须走变更单" @click="transit(docRelease)">
          <el-icon style="margin-right: 4px"><Stamp /></el-icon>发布
        </el-button>
        <el-button v-if="docPrimary !== 'release' && docRelease && canTransitDoc" :loading="acting"
                   title="签字位：发布后冻结，修改须走变更单" @click="transit(docRelease)">
          <el-icon style="margin-right: 4px"><Stamp /></el-icon>发布
        </el-button>
        <el-dropdown v-if="docHasMore" trigger="click" @command="onDocMore">
          <el-button :loading="acting" aria-label="更多操作">更多<el-icon class="el-icon--right"><ArrowDown /></el-icon></el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item v-if="!header.frozen" command="rename">改名称</el-dropdown-item>
              <el-dropdown-item v-if="mine" command="undo"><span class="plm-danger-text">撤销检出</span></el-dropdown-item>
              <template v-if="canTransitDoc">
                <el-dropdown-item v-for="t in docDangerTransitions" :key="t.toState" :command="'t:' + t.toState">
                  <span class="plm-danger-text">{{ transitionAction(t) }}</span>
                </el-dropdown-item>
              </template>
              <el-dropdown-item v-if="canDelete" command="remove" divided><span class="plm-danger-text">删除</span></el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </template>
    </PageHeader>

    <div v-if="header?.checkedOut && !mine" class="plm-notice plm-notice--warning" role="status">
      <el-icon aria-hidden="true"><Lock /></el-icon>
      <span>已被 {{ header.checkedOutByName }} 检出，只能由检出人检入或撤销。</span>
    </div>
    <div v-else-if="header?.frozen" class="plm-notice plm-notice--info" role="status">
      <el-icon aria-hidden="true"><InfoFilled /></el-icon>
      <span>{{ header.stateCode === 'UNDER_REVIEW' ? '审核中，文档已冻结；退回修改后才能编辑。'
        : header.stateCode === 'RELEASED' ? '已发布，文档已冻结；要修改请走变更单。' : '已归档，终态，不能再修改。' }}</span>
    </div>

    <el-row v-if="d" :gutter="16">
      <el-col :xs="24" :lg="16">
        <div class="plm-card" style="margin-bottom: 14px">
          <div class="plm-card-head">
            <h3 class="plm-card-title">基本信息</h3>
            <el-button v-if="!header.frozen" link type="primary" size="small" @click="editInfo">改名称</el-button>
          </div>
          <div class="plm-card-body">
            <el-descriptions :column="2" size="small" border>
              <el-descriptions-item label="名称">{{ header.name }}</el-descriptions-item>
              <el-descriptions-item label="类型">{{ header.typeName }}</el-descriptions-item>
              <el-descriptions-item label="目录">{{ header.folderName || '—' }}</el-descriptions-item>
              <el-descriptions-item label="创建">{{ header.createdByName }} · {{ fmtTime(header.createdAt) }}</el-descriptions-item>
              <el-descriptions-item label="当前文件" :span="2">
                {{ header.fileName }} <span class="plm-dim">{{ fmtSize(header.fileSize) }}</span>
              </el-descriptions-item>
              <el-descriptions-item label="说明" :span="2">{{ d.description || '—' }}</el-descriptions-item>
            </el-descriptions>
          </div>
        </div>

        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">关联物料</h3>
            <el-button size="small" @click="lk = { visible: true, partId: null, linkType: 'DESCRIBES', options: [], loading: false }">
              关联物料
            </el-button>
          </div>
          <div class="plm-card-body">
            <el-table :data="d.links" size="small" border>
              <el-table-column label="物料" min-width="200">
                <template #default="{ row }">
                  <el-button link type="primary" class="plm-mono"
                             @click="router.push({ name: 'part-detail', params: { id: row.partId } })">{{ row.partNumber }}</el-button>
                  {{ row.partName }}
                </template>
              </el-table-column>
              <el-table-column label="绑定版本" width="150">
                <template #default="{ row }">
                  <span class="plm-mono">{{ row.linkedPartRevision }}</span>
                  <el-tooltip v-if="row.partRevised" :content="`物料已升到 ${row.partLatestRevision} 版；绑定不自动跟随，请确认图纸是否仍适用`">
                    <el-tag size="small" type="warning" effect="plain" style="margin-left: 6px">物料已升 {{ row.partLatestRevision }}</el-tag>
                  </el-tooltip>
                </template>
              </el-table-column>
              <el-table-column label="方式" width="110">
                <template #default="{ row }">{{ DOC_LINK_TYPE[row.linkType] || row.linkType }}</template>
              </el-table-column>
              <el-table-column label="" width="70">
                <template #default="{ row }">
                  <el-button link type="danger" size="small" @click="unlink(row)">解除</el-button>
                </template>
              </el-table-column>
              <template #empty><span class="plm-dim">尚未关联任何物料</span></template>
            </el-table>
          </div>
        </div>
      </el-col>

      <el-col :xs="24" :lg="8" class="plm-side-col">
        <div v-if="sig && sig.capabilityEnabled" class="plm-card" style="margin-bottom: 14px" data-test="doc-sign-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">电子签章</h3>
            <span class="plm-field-tag">{{ sig.providerCode || '无提供者' }}{{ sig.timestampOn ? ' · 时间戳' : '' }}</span>
            <el-button link size="small" :loading="acting" @click="verifySig">校验</el-button>
          </div>
          <div class="plm-card-body" style="padding: 8px 14px 14px; font-size: 13px">
            <div v-if="sig.providerProblem" style="color: var(--el-color-danger); margin-bottom: 6px">{{ sig.providerProblem }}</div>
            <div v-for="s in sig.slots" :key="s.slotCode" style="display: flex; align-items: center; gap: 6px; padding: 3px 0">
              <span style="width: 56px">{{ s.slotName }}</span>
              <el-tag v-if="s.requiredForRelease" size="small" effect="plain">必签</el-tag>
              <template v-if="s.signature">
                <el-tag size="small" :type="SIG_TAG[s.signature.verifyState]" effect="light">
                  {{ SIG_LABEL[s.signature.verifyState] || s.signature.verifyState }}
                </el-tag>
                <span class="plm-dim" style="font-size: 12px">{{ s.signature.signerName }} · {{ fmtTime(s.signature.signedAt) }}</span>
              </template>
              <span v-else class="plm-dim" style="font-size: 12px">未签</span>
              <!-- ★ 谁能签要写在按钮前：点下去才被拒（且只在响应里说）是最差的一种提示 -->
              <span v-if="!s.signature || ['INVALID', 'REVOKED'].includes(s.signature.verifyState)"
                    class="plm-dim" style="font-size: 12px">
                {{ s.signerRoles?.length ? `由 ${s.signerRoles.join('/')} 签` : '未配置签署角色，谁都不能签' }}
              </span>
              <span style="flex: 1" />
              <el-button v-if="!s.signature || ['INVALID', 'REVOKED'].includes(s.signature.verifyState)" link size="small"
                         type="primary" :disabled="!!sig.providerProblem || !s.canSign" :loading="acting" @click="signSlot(s)">签署</el-button>
              <el-button v-else-if="s.signature.signerId === auth.user?.id && s.signature.verifyState === 'VALID'" link
                         size="small" :loading="acting" @click="revokeSig(s)">撤销</el-button>
            </div>
            <div v-if="sig.missingForRelease?.length" class="plm-dim" style="font-size: 12px; margin-top: 6px">
              发布前还缺：{{ sig.missingForRelease.join('、') }}（签章绑定当前文件摘要，换文件即作废）
            </div>
          </div>
        </div>
        <div class="plm-card">
          <div class="plm-card-head"><h3 class="plm-card-title">版本历史</h3></div>
          <div class="plm-card-body" style="padding: 8px 14px 14px">
            <el-timeline>
              <el-timeline-item v-for="(it, idx) in d.iterations" :key="it.id" :timestamp="fmtTime(it.createdAt)"
                                placement="top" :type="it.checkedOut ? 'warning' : idx === 0 ? 'primary' : 'info'"
                                :hollow="idx !== 0">
                <div style="display: flex; align-items: center; gap: 6px">
                  <span class="plm-mono" style="font-weight: 600">{{ it.version }}</span>
                  <el-tag v-if="it.checkedOut" size="small" type="warning" effect="light">工作副本</el-tag>
                  <span class="plm-dim" style="margin-left: auto; font-size: 12px">{{ it.createdByName }}</span>
                </div>
                <div style="font-size: 12px; margin-top: 4px">
                  <el-button link size="small" @click="openFile(it.fileId, it.fileName)">{{ it.fileName }}</el-button>
                  <span class="plm-dim">{{ fmtSize(it.fileSize) }}</span>
                </div>
                <div v-if="it.remark" class="plm-dim" style="font-size: 12px">说明：{{ it.remark }}</div>
              </el-timeline-item>
            </el-timeline>
          </div>
        </div>
      </el-col>
    </el-row>

    <el-dialog v-model="ci.visible" title="检入" width="520px">
      <el-form label-width="80px">
        <el-form-item label="替换文件">
          <el-upload :auto-upload="false" :show-file-list="false" :on-change="onCheckInPick">
            <el-button :loading="ci.uploading">选择新文件</el-button>
          </el-upload>
          <span v-if="ci.uploading" style="margin-left: 10px; width: 160px"><el-progress :percentage="ci.progress" /></span>
          <span v-else-if="ci.uploaded" style="margin-left: 10px">{{ ci.uploaded.fileName }}</span>
          <span v-else class="plm-dim" style="margin-left: 10px">不选 = 文件不变，只记说明</span>
        </el-form-item>
        <el-form-item label="说明"><el-input v-model="ci.remark" type="textarea" :rows="2" placeholder="改了什么" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ci.visible = false">取消</el-button>
        <el-button type="primary" :loading="acting" :disabled="ci.uploading" @click="doCheckIn">检入</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="lk.visible" title="关联物料" width="480px">      <el-form label-width="80px">
        <el-form-item label="物料">
          <el-select v-model="lk.partId" filterable remote :remote-method="searchParts" :loading="lk.loading"
                     placeholder="输入编码或名称搜索" style="width: 100%">
            <el-option v-for="p in lk.options" :key="p.id" :value="p.id" :label="`${p.partNumber} ${p.name}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="方式">
          <el-radio-group v-model="lk.linkType">
            <el-radio value="DESCRIBES">描述</el-radio>
            <el-radio value="REFERENCE">参考</el-radio>
          </el-radio-group>
        </el-form-item>
        <div class="plm-dim" style="font-size: 12px; padding-left: 80px">绑定到物料的当前大版本；物料以后升版，绑定不会自动跟随。</div>
      </el-form>
      <template #footer>
        <el-button @click="lk.visible = false">取消</el-button>
        <el-button type="primary" :disabled="!lk.partId" :loading="acting" @click="addLink">关联</el-button>
      </template>
    </el-dialog>

    <!-- 签署位置录入：页码 + 四角。百分比坐标（口径见 script 注释），预览页按此叠加签章 -->
    <el-dialog v-model="signDlg" :title="`签署「${signTarget?.slotName || ''}」`" width="440px">
      <el-form label-width="90px">
        <el-form-item label="签署页">
          <el-input-number v-model="signForm.page" :min="1" :max="999" />
        </el-form-item>
        <el-form-item label="签章位置">
          <el-radio-group v-model="signForm.corner">
            <el-radio v-for="(v, k) in CORNERS" :key="k" :value="k">{{ v.label }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <div class="plm-dim" style="font-size: 12px; padding-left: 10px">
          位置只用于预览页叠加签章，不改动文件本体；签章值绑定的是文件 SHA-256 摘要。
        </div>
      </el-form>
      <template #footer>
        <el-button @click="signDlg = false">取消</el-button>
        <el-button type="primary" :loading="acting" @click="submitSign">签署</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
@media (max-width: 1199px) {
  .plm-side-col {
    margin-top: var(--plm-space-4);
  }
}
</style>
