<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { fileApi, printApi, docApi } from '@/api'
import { toastError } from '@/api/request'
import { PRINT_STATE, fmtTime, tagOf } from '@/utils/labels'

/**
 * 打印管控（P2+）。
 *
 * <p>★★ 这一页管的是 <b>打了多少份</b>，不是"能不能打印"。
 *      禁止打印是做不到的 —— 屏幕上能看见的东西，截屏、另存、手机拍照都能带走，
 *      而且留不下任何痕迹。真要管，就得让"打印"这件事<b>本身留下一条记录</b>：
 *      谁申请、要几份、批没批、实际打了几份。
 *      所以这里申请打印<b>不需要"改文档"权限</b> ——
 *      车间打印图纸是他的正常工作；把它并进写权限，结果只有两条：
 *      要么放开写权限（管控形同虚设），要么车间打不了图纸（工作做不下去）。
 *
 * <p>★ maxCopies / remainingCopies 全部由后端按<b>策略快照</b>给出：
 *      策略改了之后，前端自己算的那份就是错的，而错的方向是"多打了没人知道"。
 *
 * <p>★ 超份数必须<b>明确拒绝</b>，不能静默截断成上限：
 *      静默截断之后，申请人以为批了 50 份、实际只打了 20 份，
 *      而这个差额没有任何地方记录 —— 出事时要追的是"那 30 份去哪了"。
 */
const rows = ref([])
const loading = ref(false)
const docs = ref([])
const revisions = ref([])

const form = ref({ docId: '', docRevisionId: '', requestedCopies: 1, purpose: '' })
const applying = ref(false)

async function load() {
  loading.value = true
  try {
    rows.value = (await printApi.list({})) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function loadDocs() {
  const page = await docApi.page({ current: 1, size: 100 })
  docs.value = page?.records || page?.list || []
}

async function loadRevisions() {
  revisions.value = form.value.docId ? ((await docApi.revisions(form.value.docId)) || []) : []
  form.value.docRevisionId = ''
}

async function apply() {
  if (!form.value.docRevisionId) {
    ElMessage.warning('先选要打哪一版 —— 打印锁在版本上')
    return
  }
  applying.value = true
  try {
    const r = await printApi.apply({
      docRevisionId: form.value.docRevisionId,
      requestedCopies: form.value.requestedCopies,
      purpose: form.value.purpose || null
    })
    ElMessage.success(r.needApproval ? `已提交申请 ${r.reqNo}（需审批）` : `已批准 ${r.reqNo}，可打印 ${r.requestedCopies} 份`)
    form.value = { docId: '', docRevisionId: '', requestedCopies: 1, purpose: '' }
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    applying.value = false
  }
}

async function act(fn, ok) {
  loading.value = true
  try {
    await fn()
    if (ok) ElMessage.success(ok)
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

const approve = (r) => act(() => printApi.approve(r.id), '已批准')
const reject = (r) => act(() => printApi.reject(r.id), '已驳回')
const cancel = (r) => act(() => printApi.cancel(r.id), '已取消')

async function register(r) {
  let copies = 1
  try {
    const res = await ElMessageBox.prompt(
      `登记实际打印份数（还可打 ${r.remainingCopies ?? '不限'} 份）。这是累加，不是覆盖。`,
      `登记 · ${r.reqNo}`, { inputValue: '1', inputPattern: /^[1-9]\d*$/, inputErrorMessage: '请输入正整数' }
    )
    copies = Number(res.value)
  } catch { return }
  await act(() => printApi.register(r.id, copies), `已登记 ${copies} 份`)
}

/**
 * 生成打印件。
 *
 * <p>★ 生成之前把水印文案先给人看一眼：水印写的是"谁在什么时间打的那一份"，
 * 它是这份打印件唯一的追溯线索。生成完再发现写错了（比如名字不对），
 * 那份文件已经在库里了 —— 而打印件是不能删的审计凭据。
 */
async function render(r) {
  try {
    await ElMessageBox.confirm(
      '将按当前策略生成一份带水印的 PDF 打印件（水印含申请人与日期）。'
      + '这是一份审计凭据，生成后不可删除。',
      `生成打印件 · ${r.reqNo}`, { type: 'warning' })
  } catch { return }
  await act(async () => {
    const vo = await printApi.render(r.id)
    ElMessage.success({
      message: vo.watermarkApplied
        ? `打印件已生成：${vo.fileName}（${vo.fileSize} 字节，水印「${vo.watermarkText}」）`
        : `打印件已生成：${vo.fileName}（水印能力已关闭，本件无水印）`,
      duration: 6000
    })
  })
}

/** 下载已生成的打印件。走文件接口，密级校验在服务端做 */
async function download(r) {
  try {
    const vo = await printApi.fileOf(r.id)
    if (!vo || !vo.fileId) {
      ElMessage.warning('这份申请还没有生成打印件，先点「生成打印件」')
      return
    }
    // ★ 必须走带 Authorization 头的请求拿 blob，不能拼一个 <a href="/api/files/x">：
    //   下载接口要过密级校验，而直接跳转的请求不带 token，
    //   结果是"点下载 → 跳到一个 401 的 JSON"，用户看到的是一片空白而不是"密级不足"
    const blob = await fileApi.download(vo.fileId)
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = vo.fileName || 'print.pdf'
    a.click()
    URL.revokeObjectURL(url)
  } catch (e) {
    toastError(e)
  }
}

onMounted(() => {
  load()
  // 文档清单只服务申请表单；它拉不到不该挡住下面的列表
  loadDocs().catch(toastError)
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">打印管控</h2>
        <PlmPageDesc>
          管的是<b>打了多少份</b>，不是"能不能打印" ——
          屏幕上看得见的东西，截屏和拍照都拦不住，而且不留痕。
          所以让"打印"本身留下一条记录：谁申请、几份、批没批、实际打了多少。
        </PlmPageDesc>
      </div>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </div>

    <el-card shadow="never" class="mb12">
      <template #header><span>申请打印</span></template>
      <el-form inline size="small">
        <el-form-item label="文档">
          <el-select v-model="form.docId" filterable placeholder="选择文档" style="width: 260px"
                     @change="loadRevisions">
            <el-option v-for="d in docs" :key="String(d.id)"
                       :label="`${d.docNumber} ${d.name}`" :value="String(d.id)" />
          </el-select>
        </el-form-item>
        <el-form-item label="版本">
          <el-select v-model="form.docRevisionId" placeholder="先选文档" style="width: 180px">
            <el-option v-for="r in revisions" :key="String(r.id)"
                       :label="`${r.revision}${r.latest ? '（最新）' : ''}`" :value="String(r.id)" />
          </el-select>
        </el-form-item>
        <el-form-item label="份数">
          <el-input-number v-model="form.requestedCopies" :min="1" :max="999" />
        </el-form-item>
        <el-form-item label="用途">
          <el-input v-model="form.purpose" placeholder="如：车间现场用" style="width: 200px" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="applying" @click="apply">提交申请</el-button>
        </el-form-item>
      </el-form>
      <p class="muted">
        文档列表在进入页面时若为空，点一下「刷新」即可；份数上限由访问策略给出（不是写死在代码里）。
      </p>
    </el-card>

    <el-table :data="rows" v-loading="loading" border size="small">
      <el-table-column prop="reqNo" label="申请单号" width="180" />
      <el-table-column label="状态" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="tagOf(PRINT_STATE, row.state).type" size="small">
            {{ tagOf(PRINT_STATE, row.state).label }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="docNumber" label="文档" width="150" />
      <el-table-column prop="docTitle" label="名称" min-width="180" />
      <el-table-column prop="revisionLabel" label="版本" width="70" />
      <el-table-column label="申请 / 已打" width="120" align="center">
        <template #default="{ row }">
          {{ row.requestedCopies }} / <b>{{ row.printedCopies }}</b>
        </template>
      </el-table-column>
      <el-table-column label="上限（策略快照）" width="130" align="center">
        <template #default="{ row }">
          <span v-if="row.maxCopies != null">{{ row.maxCopies }} 份</span>
          <span v-else class="muted">不限</span>
          <div v-if="row.policyCode" class="muted">{{ row.policyCode }}</div>
        </template>
      </el-table-column>
      <el-table-column label="还可打" width="90" align="center">
        <template #default="{ row }">
          {{ row.remainingCopies != null ? row.remainingCopies : '不限' }}
        </template>
      </el-table-column>
      <el-table-column label="水印" width="80" align="center">
        <template #default="{ row }">
          <el-tag :type="row.watermarkApplied ? 'warning' : 'info'" size="small">
            {{ row.watermarkApplied ? '有' : '无' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="applyUserName" label="申请人" width="110" />
      <el-table-column prop="purpose" label="用途" min-width="160" />
      <el-table-column label="申请时间" width="160">
        <template #default="{ row }">{{ row.createdAt ? fmtTime(row.createdAt) : '—' }}</template>
      </el-table-column>
      <el-table-column label="操作" width="220" align="center">
        <template #default="{ row }">
          <el-button v-if="row.state === 'PENDING'" link type="success" size="small"
                     @click="approve(row)">批准</el-button>
          <el-button v-if="row.state === 'PENDING'" link type="danger" size="small"
                     @click="reject(row)">驳回</el-button>
          <!-- ★ 生成打印件（UC-DOC-06 AC-4）：审批过了才产得出带水印的 PDF。
               这一列此前根本没有 —— 打印流程走到"登记份数"就结束了 -->
          <el-button v-if="['APPROVED', 'PRINTING', 'DONE'].includes(row.state)" link type="primary" size="small"
                     @click="render(row)">
            {{ row.printFileId ? '重新生成打印件' : '生成打印件' }}
          </el-button>
          <el-button v-if="row.printFileId" link type="success" size="small" @click="download(row)">
            下载
          </el-button>
          <el-button v-if="row.state === 'APPROVED' || row.state === 'PRINTING'" link type="primary" size="small"
                     @click="register(row)">登记份数</el-button>
          <el-button v-if="row.state !== 'CANCELLED'" link size="small" @click="cancel(row)">取消</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-alert type="info" :closable="false" class="mt12">
      <template #title>
        超上限会<b>明确拒绝</b>（40019），不会静默截断成上限 ——
        静默截断之后"批了 50 份、只打了 20 份"这个差额没有任何地方记录。
        水印由后端叠在字节上（前端那层在另存、截屏、转发时全都绕得过去）。
      </template>
    </el-alert>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.page__head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; }
.muted { color: var(--plm-text-3); font-size: 12px; }
.mb12 { margin-bottom: 12px; }
.mt12 { margin-top: 12px; }
</style>
