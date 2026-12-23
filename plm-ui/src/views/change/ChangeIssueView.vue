<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { changeApi, fileApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtTime } from '@/utils/labels'

/**
 * 变更问题（UC-CHG-01）—— 变更闭环的入口：有人发现"这里不对"。
 *
 * ★ 列表的可见性由后端决定（CCB / 管理员看全部，其他人只看自己提交的），
 *   前端<b>不做</b>二次过滤 —— 那会让"共 200 条"与"只列出 39 行"对不上。
 */
const q = ref({ keyword: '', stateCode: '' })
const page = ref({ current: 1, size: 20 })
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const dlg = ref(false)
const submitting = ref(false)
const form = ref(blank())

/**
 * 证据附件（UC-CHG-01 AC-2）—— 轻量实现：只做"传上去、看得见、下载得走、摘得掉"。
 *
 * ★ 不做版本、不做审批、不做水印：证据是"某次问题发生时的现场照片/报告"，
 *   它不是受控文件，不需要走文档那套生命周期。真要受控，正确做法是把它登记成
 *   一份文档再关联到问题上 —— 而不是给附件表再长出一套版本体系。
 */
const evidence = ref([])        // [{ fileId, fileName, size }]
const uploading = ref(false)
const att = ref({ open: false, row: null, rows: [], loading: false })

const SOURCES = [
  { v: 'CUSTOMER', l: '客户' },
  { v: 'INTERNAL', l: '内部' },
  { v: 'SUPPLIER', l: '供应商' },
  { v: 'QUALITY', l: '质量' },
  { v: 'PRODUCTION', l: '生产' }
]
const SEVERITIES = [
  { v: 'LOW', l: '低' },
  { v: 'MEDIUM', l: '中' },
  { v: 'HIGH', l: '高' },
  { v: 'URGENT', l: '紧急' }
]
const STATES = [
  { v: 'OPEN', l: '待处理' },
  { v: 'ANALYZING', l: '分析中' },
  { v: 'PLANNED', l: '已列入变更' },
  { v: 'RESOLVED', l: '已解决' },
  { v: 'CLOSED', l: '已关闭' }
]

function blank() {
  return { title: '', description: '', sourceType: 'INTERNAL', sourceRef: '', initiator: '', severity: 'MEDIUM' }
}

function labelOf(list, code) {
  const hit = list.find((x) => x.v === code)
  return hit ? hit.l : code || '-'
}

async function load() {
  loading.value = true
  try {
    const r = await changeApi.issues({
      current: page.value.current,
      size: page.value.size,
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

async function submit() {
  if (!form.value.title || !form.value.title.trim()) {
    ElMessage.warning('请写清"到底哪里不对"——说不清的问题不进系统')
    return
  }
  if (uploading.value) {
    ElMessage.warning('还有证据文件在上传，等它传完再提交')
    return
  }
  submitting.value = true
  try {
    await changeApi.createIssue({
      ...form.value,
      title: form.value.title.trim(),
      // 证据与问题**同一个事务**落库（后端负责）：先建问题再挂附件会出现
      // "问题建成了、附件挂了 3 个第 4 个失败"这种半成品，而用户看到的是"提交成功"
      fileIds: evidence.value.map((e) => e.fileId),
      evidencePurpose: 'EVIDENCE',
      issueIds: undefined
    })
    ElMessage.success('已提交')
    dlg.value = false
    form.value = blank()
    evidence.value = []
    load()
  } catch (e) {
    toastError(e)
  } finally {
    submitting.value = false
  }
}

/** 选文件即上传：先拿到 fileId，提交问题时才把它挂上去 */
async function onPick(uploadFile) {
  const raw = uploadFile?.raw
  if (!raw) return
  uploading.value = true
  try {
    const f = await fileApi.upload(raw)
    evidence.value.push({ fileId: f.id, fileName: f.fileName || raw.name, size: f.fileSize || raw.size })
  } catch (e) {
    toastError(e)
  } finally {
    uploading.value = false
  }
}

function dropEvidence(i) {
  evidence.value.splice(i, 1)
}

async function openEvidence(row) {
  att.value = { open: true, row, rows: [], loading: true }
  try {
    const list = await changeApi.issueAttachments(row.id)
    att.value.rows = Array.isArray(list) ? list : []
  } catch (e) {
    toastError(e)
  } finally {
    att.value.loading = false
  }
}

async function downloadAtt(row) {
  try {
    const blob = await fileApi.download(row.fileId)
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = row.fileName || 'attachment'
    a.click()
    // 立刻 revoke 会让部分浏览器拿不到内容（下载是异步开始的），延后释放
    setTimeout(() => URL.revokeObjectURL(url), 10000)
  } catch (e) {
    toastError(e)
  }
}

async function removeAtt(row) {
  try {
    await ElMessageBox.confirm(
      `摘掉附件「${row.fileName || row.fileId}」？文件本身不会被删除（可能还有别处引用），只是不再挂在这个问题下。`,
      '确认摘除', { type: 'warning' })
  } catch {
    return
  }
  try {
    await changeApi.removeIssueAttachment(att.value.row.id, row.id)
    ElMessage.success('已摘除')
    openEvidence(att.value.row)
  } catch (e) {
    toastError(e)
  }
}

function fmtSize(n) {
  if (!n) return '-'
  if (n < 1024) return n + ' B'
  if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB'
  return (n / 1024 / 1024).toFixed(1) + ' MB'
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">变更问题</h2>
        <PlmPageDesc>发现问题先登记，评估后转成变更申请（ECR）。</PlmPageDesc>
      </div>
      <div class="plm-page-actions">
        <el-button type="primary" @click="dlg = true">提交问题</el-button>
      </div>
    </div>
    <el-card shadow="never">

      <div class="toolbar">
        <el-input v-model="q.keyword" placeholder="标题 / 编号" clearable style="width: 220px" @keyup.enter="search" />
        <el-select v-model="q.stateCode" placeholder="状态" clearable style="width: 150px">
          <el-option v-for="s in STATES" :key="s.v" :label="s.l" :value="s.v" />
        </el-select>
        <el-button @click="search">查询</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" border stripe size="small">
        <el-table-column prop="issueNo" label="编号" width="120" />
        <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
        <el-table-column label="来源" width="110">
          <template #default="{ row }">{{ labelOf(SOURCES, row.sourceType) }}</template>
        </el-table-column>
        <el-table-column prop="sourceRef" label="来源单号" width="140" />
        <el-table-column prop="initiator" label="提出人" width="130" />
        <el-table-column label="严重度" width="90">
          <template #default="{ row }">{{ labelOf(SEVERITIES, row.severity) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag size="small">{{ labelOf(STATES, row.stateCode) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="已纳入" min-width="150">
          <template #default="{ row }">
            <span v-if="!(row.ecrNos || []).length" class="muted">尚未纳入任何申请</span>
            <el-tag v-for="n in row.ecrNos || []" :key="n" size="small" type="success" class="gap">{{ n }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdByName" label="提交人" width="110" />
        <el-table-column label="提交时间" width="170">
          <template #default="{ row }">{{ fmtTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openEvidence(row)">证据</el-button>
          </template>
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

    <el-dialog v-model="dlg" title="提交变更问题" width="620">
      <el-form label-width="96px">
        <el-form-item label="标题" required>
          <el-input v-model="form.title" placeholder="一句话说清哪里不对" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="3" />
        </el-form-item>
        <el-form-item label="来源">
          <el-select v-model="form.sourceType">
            <el-option v-for="s in SOURCES" :key="s.v" :label="s.l" :value="s.v" />
          </el-select>
        </el-form-item>
        <el-form-item label="来源单号">
          <el-input v-model="form.sourceRef" placeholder="客诉单 / 8D / 质量问题单" />
        </el-form-item>
        <el-form-item label="提出人">
          <el-input v-model="form.initiator" placeholder="外部提出人（客户名 / 供应商名），非系统用户" />
        </el-form-item>
        <el-form-item label="严重度">
          <el-select v-model="form.severity">
            <el-option v-for="s in SEVERITIES" :key="s.v" :label="s.l" :value="s.v" />
          </el-select>
        </el-form-item>
        <el-form-item label="证据附件">
          <div style="width: 100%">
            <el-upload :auto-upload="false" :show-file-list="false" multiple :on-change="onPick">
              <el-button size="small" :loading="uploading">选择文件</el-button>
            </el-upload>
            <div class="evidence">
              <el-tag v-for="(f, i) in evidence" :key="f.fileId" closable size="small"
                      @close="dropEvidence(i)">
                {{ f.fileName }}（{{ fmtSize(f.size) }}）
              </el-tag>
              <span v-if="!evidence.length" class="muted">现场照片 / 检测报告 / 客诉单，都可以挂</span>
            </div>
            <div class="muted" style="font-size: 12px; margin-top: 4px">
              证据继承本问题的可见性；它不是受控文件，不进版本与发放流程。
            </div>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">提交</el-button>
      </template>
    </el-dialog>

    <!-- 证据附件（轻量）：看得见、下载得走、摘得掉 -->
    <el-drawer v-model="att.open" size="520px" :title="`证据附件 · ${att.row?.issueNo || ''}`">
      <el-table v-loading="att.loading" :data="att.rows" size="small" border>
        <el-table-column prop="fileName" label="文件" min-width="180" show-overflow-tooltip />
        <el-table-column label="大小" width="90">
          <template #default="{ row }">{{ fmtSize(row.fileSize) }}</template>
        </el-table-column>
        <el-table-column prop="createdByName" label="上传人" width="100" />
        <el-table-column label="操作" width="120">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="downloadAtt(row)">下载</el-button>
            <el-button link type="danger" size="small" @click="removeAtt(row)">摘除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!att.loading && !att.rows.length" description="这条问题没有证据附件" />
      <div class="muted" style="margin-top: 12px; font-size: 12px">
        能打开这条问题的人才看得到附件；摘除只解除挂接，不删物理文件。
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.card-head { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }
.toolbar { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
.pager { margin-top: 12px; }
.muted { color: var(--plm-text-3); }
.gap { margin-right: 4px; }
.evidence { margin-top: 6px; display: flex; flex-wrap: wrap; gap: 6px; }
</style>
