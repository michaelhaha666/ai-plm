<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { baselineApi, bomApi, changeExtraApi } from '@/api'
import { toastError } from '@/api/request'
import { saveBlob } from '@/utils/download'
import { fmtTime } from '@/utils/labels'

/**
 * BOM 基线（P3）—— 把"某时点的正式配置"命名并冻结。
 *
 * ★ 基线 ≠ 快照：快照是每次发布的展开结果（重发布会被覆盖），基线是"我决定把这一版定下来"。
 *   冻结时后端把快照内容抄进基线自己，所以详情里会单独说明"当前 BOM 是否已偏离基线"——
 *   偏离不是错误，但不说出来，看基线的人会以为"基线 = 现在这棵树"。
 * ★ id 一律按字符串处理（docs/20 坑 11）。
 */
const STATES = [
  { v: 'DRAFT', l: '草稿', t: 'info' },
  { v: 'FROZEN', l: '已冻结', t: 'warning' },
  { v: 'RELEASED', l: '已发布', t: 'success' },
  { v: 'OBSOLETE', l: '已作废', t: 'danger' }
]
const q = ref({ keyword: '', state: '' })
const rows = ref([])
const loading = ref(false)
const selected = ref([])

const route = useRoute()
const drawer = ref(false)
/** Changes that refer to the open baseline */
const changes = ref([])
const cur = ref(null)
const acting = ref('')

const createDlg = ref(false)
const creating = ref(false)
const form = ref(blank())
const structKeyword = ref('')
const structOptions = ref([])

const diffDlg = ref(false)
const diff = ref(null)
/** 对比要跑两棵树的 diff，慢的时候没有 loading 用户会一直点 */
const comparing = ref(false)
const compared = ref([])

function blank() {
  return { baselineCode: '', name: '', structureId: '', baselineDate: '', description: '' }
}
function stateOf(code) {
  return STATES.find((s) => s.v === code) || { l: code, t: 'info' }
}
const pickedStructure = computed(() => structOptions.value.find((s) => s.id === form.value.structureId))
/** Only frozen baselines have fixed content, so only they can be compared. */
const canCompare = computed(() => selected.value.length === 2 && selected.value.every((r) => r.frozenHash))

async function load() {
  loading.value = true
  try {
    rows.value = (await baselineApi.list({ keyword: q.value.keyword || undefined, state: q.value.state || undefined })) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function openDetail(row) {
  try {
    cur.value = await baselineApi.get(row.id)
    changes.value = []
    drawer.value = true
    changes.value = (await changeExtraApi.changesOfBaseline(row.id)) || []
  } catch (e) {
    toastError(e)
  }
}

async function searchStructures(k) {
  structKeyword.value = k
  try {
    const r = await bomApi.pageStructures({ current: 1, size: 20, keyword: k || undefined, viewCode: 'DESIGN' })
    structOptions.value = r.records || []
  } catch (e) {
    toastError(e)
  }
}

function openCreate() {
  form.value = blank()
  structOptions.value = []
  createDlg.value = true
}

async function submitCreate() {
  const f = form.value
  if (!f.baselineCode.trim() || !f.name.trim()) {
    ElMessage.warning('基线编码与名称必填')
    return
  }
  const s = pickedStructure.value
  if (!s) {
    ElMessage.warning('先选一个设计 BOM：基线必须锁定顶层物料的具体版本')
    return
  }
  creating.value = true
  try {
    const b = await baselineApi.create({
      baselineCode: f.baselineCode.trim(),
      name: f.name.trim(),
      partRevisionId: s.parentPartRevisionId,
      structureId: s.id,
      baselineDate: f.baselineDate || undefined,
      description: f.description || undefined
    })
    ElMessage.success('已建草稿 ' + b.baselineCode + '，确认无误后冻结')
    createDlg.value = false
    await load()
    await openDetail(b)
  } catch (e) {
    toastError(e)
  } finally {
    creating.value = false
  }
}

/** Runs a state change (freeze, release, void or delete) after confirmation. */
async function act(kind) {
  const b = cur.value
  try {
    if (kind === 'freeze') {
      await ElMessageBox.confirm('冻结后内容定格、不能再改（要变只能作废另建）。确认冻结？', '冻结基线', { type: 'warning' })
    } else if (kind === 'release') {
      await ElMessageBox.confirm('发布后这条基线可被变更单、通知单引用。确认发布？', '发布基线', { type: 'warning' })
    } else if (kind === 'delete') {
      await ElMessageBox.confirm('删除这条草稿？（冻结过的基线只能作废，不能删）', '删除草稿', { type: 'warning' })
    }
  } catch {
    return
  }
  let reason
  if (kind === 'obsolete') {
    try {
      reason = (await ElMessageBox.prompt('写清为什么不再用这条基线（三个月后还会被查）', '作废基线', {
        inputType: 'textarea',
        inputValidator: (v) => (!!v && v.trim().length >= 2) || '作废原因必填'
      })).value
    } catch {
      return
    }
  }
  acting.value = kind
  try {
    if (kind === 'freeze') cur.value = await baselineApi.freeze(b.id)
    if (kind === 'release') cur.value = await baselineApi.release(b.id)
    if (kind === 'obsolete') cur.value = await baselineApi.obsolete(b.id, reason)
    if (kind === 'delete') {
      await baselineApi.remove(b.id)
      drawer.value = false
    }
    ElMessage.success('已完成')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    acting.value = ''
  }
}

/** Compares in order of freezing time, so that "added" and "removed" read from old to new. */
async function doCompare() {
  const [a, b] = [...selected.value].sort((x, y) => String(x.frozenAt || '').localeCompare(String(y.frozenAt || '')))
  if (!a?.id || !b?.id) {
    ElMessage.warning('先选两条基线再对比')
    return
  }
  if (comparing.value) return
  comparing.value = true
  try {
    diff.value = await baselineApi.compare(a.id, b.id)
    compared.value = [a.id, b.id]
    diffDlg.value = true
  } catch (e) {
    toastError(e)
  } finally {
    comparing.value = false
  }
}

async function exportDiff() {
  try {
    saveBlob(await changeExtraApi.exportDiff(...compared.value), `基线对比 ${diff.value.fromLabel} - ${diff.value.toLabel}.xlsx`)
  } catch (e) {
    toastError(e)
  }
}

const diffRows = computed(() => {
  if (!diff.value) return []
  return [...(diff.value.added || []), ...(diff.value.removed || []), ...(diff.value.changed || [])]
})
const KIND = { ADDED: '新增', REMOVED: '删除', CHANGED: '变更' }

watch(() => route.query.id, (id) => id && openDetail({ id: String(id) }), { immediate: true })
onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">基线管理</h2>
        <PlmPageDesc>
          基线 = 给某一版正式配置起名并冻结。它与每次发布自动生成的快照不是一回事：
          冻结时内容被抄进基线自己，之后 BOM 怎么改、快照怎么覆盖，基线都还能回答"当时定的是哪一份"。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="openCreate">新建基线</el-button>
    </div>

    <el-card shadow="never">
      <div class="toolbar">
        <el-input v-model="q.keyword" placeholder="基线编码 / 名称" clearable style="width: 220px" @keyup.enter="load" />
        <el-select v-model="q.state" placeholder="状态" clearable style="width: 130px" @change="load">
          <el-option v-for="s in STATES" :key="s.v" :label="s.l" :value="s.v" />
        </el-select>
        <el-button @click="load">查询</el-button>
        <el-button :disabled="!canCompare" :loading="comparing" @click="doCompare">对比选中的两条</el-button>
        <span class="muted">勾选两条已冻结的基线即可对比</span>
      </div>
      <el-table
        v-loading="loading"
        :data="rows"
        border
        stripe
        size="small"
        @selection-change="(s) => (selected = s)"
        @row-dblclick="openDetail"
      >
        <el-table-column type="selection" width="44" />
        <el-table-column label="基线编码" width="170">
          <template #default="{ row }">
            <a class="plm-link" @click="openDetail(row)">{{ row.baselineCode }}</a>
          </template>
        </el-table-column>
        <el-table-column prop="name" label="名称" min-width="180" show-overflow-tooltip />
        <el-table-column label="顶层物料" width="190">
          <template #default="{ row }">{{ row.partNumber }} <b>{{ row.revisionLabel }}</b></template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }"><el-tag size="small" :type="stateOf(row.state).t">{{ stateOf(row.state).l }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="nodeCount" label="节点数" width="80" />
        <el-table-column label="冻结" width="170">
          <template #default="{ row }">{{ row.frozenAt ? fmtTime(row.frozenAt) : '—' }}</template>
        </el-table-column>
        <el-table-column prop="baselineDate" label="基线日期" width="110" />
        <template #empty><EmptyState compact title="还没有基线 —— 从一个已发布的设计 BOM 开始" /></template>
      </el-table>
    </el-card>

    <el-drawer v-model="drawer" :title="(cur?.baselineCode || '') + ' · ' + (cur?.name || '')" size="52%">
      <template v-if="cur">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="状态"><el-tag size="small" :type="stateOf(cur.state).t">{{ stateOf(cur.state).l }}</el-tag></el-descriptions-item>
          <el-descriptions-item label="顶层物料">{{ cur.partNumber }} <b>{{ cur.revisionLabel }}</b></el-descriptions-item>
          <el-descriptions-item label="基线日期">{{ cur.baselineDate || '—' }}</el-descriptions-item>
          <el-descriptions-item label="节点数">{{ cur.nodeCount ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="冻结">{{ cur.frozenByName || '—' }} · {{ fmtTime(cur.frozenAt) || '未冻结' }}</el-descriptions-item>
          <el-descriptions-item label="内容指纹"><span class="plm-mono">{{ cur.frozenHash || '—' }}</span></el-descriptions-item>
          <el-descriptions-item label="发布">{{ fmtTime(cur.releasedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item label="关联变更单">{{ cur.changeNo || '—' }}</el-descriptions-item>
          <el-descriptions-item label="说明" :span="2"><div class="pre">{{ cur.description || '—' }}</div></el-descriptions-item>
        </el-descriptions>
        <el-alert v-for="(n, i) in cur.notes" :key="i" class="note" :title="n" type="info" :closable="false" show-icon />
        <template v-if="changes.length">
          <h4>引用这条基线的变更单</h4>
          <p v-for="c in changes" :key="c.id"><router-link class="plm-link plm-mono" :to="{ path: '/change', query: { id: c.changeId } }">{{ c.changeNo }}</router-link> {{ c.changeName }} <span class="muted">{{ { BEFORE: '变更前', AFTER: '变更后', RELATED: '相关' }[c.refRole] }}</span></p>
        </template>
        <div class="btns">
          <el-button v-if="cur.state === 'DRAFT'" type="primary" :loading="acting === 'freeze'" @click="act('freeze')">冻结</el-button>
          <el-button v-if="cur.state === 'FROZEN'" type="success" :loading="acting === 'release'" @click="act('release')">发布</el-button>
          <el-button v-if="cur.state === 'FROZEN' || cur.state === 'RELEASED'" type="danger" plain :loading="acting === 'obsolete'" @click="act('obsolete')">作废</el-button>
          <el-button v-if="cur.state === 'DRAFT'" type="danger" plain :loading="acting === 'delete'" @click="act('delete')">删除草稿</el-button>
        </div>
      </template>
    </el-drawer>

    <el-dialog v-model="createDlg" title="新建基线" width="620">
      <el-form label-width="100px">
        <el-form-item label="基线编码" required><el-input v-model="form.baselineCode" placeholder="如 BASE-2026-DVT1" /></el-form-item>
        <el-form-item label="名称" required><el-input v-model="form.name" /></el-form-item>
        <el-form-item label="设计 BOM" required>
          <el-select
            v-model="form.structureId"
            filterable
            remote
            :remote-method="searchStructures"
            placeholder="按父件编码 / 名称搜索设计 BOM"
            style="width: 100%"
          >
            <el-option
              v-for="s in structOptions"
              :key="s.id"
              :value="s.id"
              :label="s.parentPartNumber + ' ' + (s.parentRevision || '') + ' · ' + (s.parentPartName || '') + '（' + (s.stateCode || '') + '）'"
            />
          </el-select>
          <div class="muted">基线锁的是<b>具体版本</b>的那棵树；冻结前这棵 BOM 必须已发布</div>
        </el-form-item>
        <el-form-item label="基线日期"><el-date-picker v-model="form.baselineDate" type="date" value-format="YYYY-MM-DD" /></el-form-item>
        <el-form-item label="说明"><el-input v-model="form.description" type="textarea" :rows="2" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createDlg = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">建草稿</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="diffDlg" title="基线对比（冻结副本）" width="860">
      <template v-if="diff">
        <div class="muted">{{ diff.fromLabel }} → {{ diff.toLabel }}</div>
        <div class="sum">新增 <b>{{ diff.addedCount }}</b> · 删除 <b>{{ diff.removedCount }}</b> · 变更 <b>{{ diff.changedCount }}</b> <el-button size="small" style="margin-left: 12px" data-test="diff-export" @click="exportDiff">导出 Excel</el-button></div>
        <el-alert v-for="(n, i) in diff.notes" :key="i" :title="n" type="info" :closable="false" class="note" />
        <el-table :data="diffRows" border size="small" max-height="420">
          <el-table-column label="类型" width="70"><template #default="{ row }">{{ KIND[row.changeKind] }}</template></el-table-column>
          <el-table-column prop="matchKey" label="位置" min-width="200" show-overflow-tooltip />
          <el-table-column prop="partNumber" label="子件" width="150" />
          <el-table-column prop="partName" label="名称" min-width="140" show-overflow-tooltip />
          <el-table-column label="变化" min-width="160">
            <template #default="{ row }">
              <span v-if="row.field">{{ row.field }}：{{ row.oldValue ?? '—' }} → {{ row.newValue ?? '—' }}</span>
              <span v-else-if="row.changeKind === 'ADDED'">用量 {{ row.newQuantity }}</span>
              <span v-else>用量 {{ row.oldQuantity }}</span>
            </template>
          </el-table-column>
        </el-table>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; align-items: center; }
.muted { color: var(--plm-text-3); font-size: 12px; }
.btns { display: flex; gap: 8px; margin-top: 14px; }
.note { margin-top: 10px; }
.pre { white-space: pre-wrap; }
.sum { margin: 8px 0; }
</style>
