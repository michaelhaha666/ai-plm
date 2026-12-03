<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bomApi, mbomApi, partApi, processApi } from '@/api'
import { toastError } from '@/api/request'
import EmptyState from '@/components/EmptyState.vue'
import PartPicker from './components/PartPicker.vue'
import { bomStateLabel, bomStateTagType, fmtQty, fmtTime, routeTypeLabel, siteLabel } from '@/utils/labels'

/**
 * 多站点 / 多产线 MBOM 变体（docs/32 · §2.4）。
 *
 * <p>★ 这一页要解决的真实问题是：**一个 EBOM，多个厂各自一份 MBOM**。
 *     上海厂自制箱体、南京厂外协箱体；2 线用替代件、3 线不用。
 *
 * <p>★ 实现上"变体"不是一张新表，而是 bom_structure 上的两个维度
 *     （site_code / line_code），与 view_code 一起进唯一键。
 *     这样做最大的好处是：BOM 编辑器、生效性、快照发布、闭包反查、
 *     差异对比、ERP 下发 —— 全部直接复用，不用把 BOM 域复制一遍。
 *
 * <p>★ 派生之后两边<b>各自独立演化</b>，不是活引用。
 *     制造 BOM 下发车间之后再被上游无声改动，是事故不是便利。
 *     要同步就"再派生一次并评审"。
 */
const router = useRouter()

const sites = ref([])
const rows = ref([])
const loading = ref(false)

const filter = ref({ partRevisionId: null, viewCode: 'MANUFACTURE' })

/** 上下文试算：给站点 + 产线，看系统会挑哪一棵 */
const probe = ref({ siteCode: '', lineCode: '' })
const probing = ref(false)
const probeResult = ref(null)

const siteOptions = computed(() => sites.value.filter((s) => s.kind === 'SITE'))
const lineOptions = computed(() => {
  const site = probe.value.siteCode || '*'
  return sites.value.filter((s) => s.kind === 'LINE' && (site === '*' || s.parentCode === site))
})

async function loadSites() {
  try {
    sites.value = (await mbomApi.sites(true)) || []
  } catch (e) {
    toastError(e)
  }
}

async function load() {
  loading.value = true
  try {
    const params = {}
    if (filter.value.partRevisionId) params.partRevisionId = filter.value.partRevisionId
    if (filter.value.viewCode) params.viewCode = filter.value.viewCode
    rows.value = (await mbomApi.list(params)) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function doProbe() {
  if (!filter.value.partRevisionId) {
    return ElMessage.warning('先选一个物料大版本，再试算')
  }
  probing.value = true
  probeResult.value = null
  try {
    probeResult.value = await mbomApi.resolve({
      partRevisionId: filter.value.partRevisionId,
      viewCode: filter.value.viewCode,
      siteCode: probe.value.siteCode || undefined,
      lineCode: probe.value.lineCode || undefined
    })
  } catch (e) {
    toastError(e)
  } finally {
    probing.value = false
  }
}

function openEditor(row) {
  router.push({ name: 'bom-editor', params: { id: row.structureId } })
}

// ---------------- 版本选择 ----------------
const revOptions = ref([])
const revKeyword = ref('')

async function searchRevisions() {
  try {
    revOptions.value = (await processApi.revisionOptions(revKeyword.value || '', 30)) || []
  } catch (e) {
    toastError(e)
  }
}

function onRevisionPicked() {
  probeResult.value = null
  load()
}

// ---------------- 派生 ----------------
const deriveDlg = ref(false)
const deriving = ref(false)
const deriveForm = ref({ sourceStructureId: null, siteCode: '', lineCode: '' })
const sourceOptions = ref([])

async function loadSources() {
  const rev = filter.value.partRevisionId
  if (!rev) {
    sourceOptions.value = []
    return
  }
  try {
    sourceOptions.value = (await bomApi.structuresOfRevision(rev)) || []
  } catch (e) {
    sourceOptions.value = []
  }
}

function openDerive() {
  if (!filter.value.partRevisionId) return ElMessage.warning('先选一个物料大版本')
  const design = sourceOptions.value.find((s) => s.viewCode === 'DESIGN')
  deriveForm.value = {
    sourceStructureId: design ? String(design.id) : (sourceOptions.value[0] ? String(sourceOptions.value[0].id) : null),
    siteCode: '',
    lineCode: ''
  }
  deriveDlg.value = true
}

const deriveLineOptions = computed(() => {
  const site = deriveForm.value.siteCode || '*'
  return sites.value.filter((s) => s.kind === 'LINE' && (site === '*' || s.parentCode === site))
})

async function submitDerive() {
  if (!deriveForm.value.sourceStructureId) return ElMessage.warning('选一个源结构')
  deriving.value = true
  try {
    const id = await mbomApi.derive({
      partRevisionId: filter.value.partRevisionId,
      sourceStructureId: Number(deriveForm.value.sourceStructureId),
      viewCode: filter.value.viewCode || 'MANUFACTURE',
      siteCode: deriveForm.value.siteCode || null,
      lineCode: deriveForm.value.lineCode || null
    })
    ElMessage.success(`已派生 MBOM 变体（结构 id=${id}）`)
    deriveDlg.value = false
    await load()
    await doProbe()
  } catch (e) {
    toastError(e)
  } finally {
    deriving.value = false
  }
}

// ---------------- 变体对比 ----------------
const cmpDlg = ref(false)
const cmpLoading = ref(false)
const cmpForm = ref({ fromId: null, toId: null })
const cmpResult = ref(null)

function openCompare() {
  cmpResult.value = null
  cmpForm.value = {
    fromId: rows.value[0] ? String(rows.value[0].structureId) : null,
    toId: rows.value[1] ? String(rows.value[1].structureId) : null
  }
  cmpDlg.value = true
}

async function doCompare() {
  if (!cmpForm.value.fromId || !cmpForm.value.toId) {
    return ElMessage.warning('选两棵要对比的变体')
  }
  if (String(cmpForm.value.fromId) === String(cmpForm.value.toId)) {
    return ElMessage.warning('请选择两棵不同的变体')
  }
  cmpLoading.value = true
  try {
    cmpResult.value = await mbomApi.compare(
      Number(cmpForm.value.fromId), Number(cmpForm.value.toId));
  } catch (e) {
    toastError(e)
  } finally {
    cmpLoading.value = false
  }
}

const MATCHED = {
  LINE: { label: '产线级', tag: 'success' },
  SITE: { label: '站点级', tag: 'warning' },
  GENERIC: { label: '通用', tag: 'info' },
  NONE: { label: '无可用', tag: 'danger' }
}

function kindTag(k) {
  return { MISSING: 'danger', EXTRA: 'success', QTY_CHANGED: 'warning' }[k] || 'info'
}

function kindLabel(k) {
  return { MISSING: '缺失', EXTRA: '多出', QTY_CHANGED: '量变' }[k] || k || '—'
}

watch(() => filter.value.partRevisionId, async () => {
  await loadSources()
  await load()
})

onMounted(async () => {
  await Promise.all([loadSites(), loadSources()])
  await load()
})
</script>

<template>
  <div class="plm-page" data-test="mbom-variant">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">MBOM 站点变体</h2>
        <p class="plm-page-desc">
          同一个 EBOM，按<b>站点 / 产线</b>派生出各自的制造 BOM。变体身份是
          <b>父件版本 × 视图 × 站点 × 产线</b>，落在结构头的唯一键上 ——
          「一个版本一条通用主线」由数据库保证，不靠界面自觉。
        </p>
      </div>
      <div>
        <el-button type="primary" @click="openDerive">派生变体</el-button>
        <el-button :disabled="rows.length < 2" @click="openCompare">变体对比</el-button>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="plm-card">
      <div class="plm-card-body">
        <div class="plm-toolbar">
          <span class="plm-dim">物料大版本</span>
          <el-select v-model="filter.partRevisionId" filterable remote reserve-keyword clearable
                     :remote-method="(kw) => { revKeyword = kw; searchRevisions() }"
                     placeholder="输入编码或名称搜索（仅已发布）" style="width: 320px"
                     @change="onRevisionPicked">
            <el-option v-for="r in revOptions" :key="String(r.revisionId)" :value="r.revisionId"
                       :label="`${r.partNumber} ${r.partName} · ${r.revision} 版`" />
          </el-select>
          <span class="plm-dim">视图</span>
          <el-select v-model="filter.viewCode" style="width: 150px" @change="load">
            <el-option label="制造视图" value="MANUFACTURE" />
            <el-option label="设计视图" value="DESIGN" />
            <el-option label="采购视图" value="PURCHASE" />
            <el-option label="服务视图" value="SERVICE" />
          </el-select>
          <span class="plm-dim">共 {{ rows.length }} 棵</span>
        </div>
      </div>
    </div>

    <!-- 上下文解析试算 -->
    <div class="plm-card">
      <div class="plm-card-head">
        <h3 class="plm-card-title">上下文解析试算</h3>
        <span class="plm-dim">给站点 + 产线，看系统会挑哪一棵</span>
      </div>
      <div class="plm-card-body">
        <div class="plm-toolbar">
          <el-select v-model="probe.siteCode" clearable placeholder="站点（留空 = 通用）" style="width: 200px">
            <el-option v-for="s in siteOptions" :key="s.siteCode" :value="s.siteCode"
                       :label="`${s.siteCode} · ${s.siteName}`" />
          </el-select>
          <el-select v-model="probe.lineCode" clearable placeholder="产线（留空 = 全产线）" style="width: 220px"
                     :disabled="!lineOptions.length">
            <el-option v-for="s in lineOptions" :key="s.siteCode" :value="s.siteCode"
                       :label="`${s.siteCode} · ${s.siteName}`" />
          </el-select>
          <el-button type="primary" :loading="probing" @click="doProbe">试算</el-button>
        </div>
        <div v-if="probeResult" style="margin-top: 12px">
          <el-descriptions :column="3" border size="small">
            <el-descriptions-item label="命中层级">
              <el-tag size="small" :type="(MATCHED[probeResult.matched] || MATCHED.NONE).tag">
                {{ (MATCHED[probeResult.matched] || MATCHED.NONE).label }}
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="结构 id">
              <span class="plm-mono">{{ probeResult.structureId || '—' }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="生效维度">
              <span class="plm-mono">{{ siteLabel(probeResult.siteCode) }} / {{ siteLabel(probeResult.lineCode) }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="说明" :span="3">{{ probeResult.reason }}</el-descriptions-item>
          </el-descriptions>
        </div>
      </div>
    </div>

    <!-- 变体清单 -->
    <div class="plm-card">
      <div class="plm-card-body plm-card-body--flush">
        <el-table :data="rows" v-loading="loading" border size="small" stripe>
          <el-table-column label="站点 / 产线" width="190">
            <template #default="{ row }">
              <b>{{ siteLabel(row.siteCode) }}</b>
              <span class="plm-dim"> / {{ siteLabel(row.lineCode) }}</span>
              <el-tag v-if="row.generic" size="small" type="info" class="plm-tag-gap">通用</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="partNumber" label="父件编码" width="150" />
          <el-table-column prop="partName" label="父件名称" min-width="180" show-overflow-tooltip />
          <el-table-column label="版本" width="70">
            <template #default="{ row }"><span class="plm-mono">{{ row.revision }}</span></template>
          </el-table-column>
          <el-table-column label="视图" width="120">
            <template #default="{ row }">{{ row.viewName || row.viewCode }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="bomStateTagType(row.stateCode)" size="small">
                {{ bomStateLabel(row.stateCode) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="lineCount" label="行数" width="80" align="right" />
          <el-table-column label="来源" width="150" show-overflow-tooltip>
            <template #default="{ row }">
              <span v-if="row.sourceRef" class="plm-dim">源结构 {{ row.sourceRef }}</span>
              <span v-else class="plm-dim">—</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="120" fixed="right">
              <template #default="{ row }">
              <el-button link size="small" type="primary" @click="openEditor(row)">编辑</el-button>
            </template>
          </el-table-column>
          <template #empty>
            <EmptyState
              title="还没有 MBOM 变体"
              hint="先选一个已发布的物料大版本，再点「派生变体」从设计 BOM 复制出一棵" />
          </template>
        </el-table>
      </div>
    </div>

    <!-- 派生 -->
    <el-dialog v-model="deriveDlg" title="派生 MBOM 变体" width="560px">
      <div class="plm-notice plm-notice--info" style="margin-bottom: 14px">
        <el-icon><InfoFilled /></el-icon>
        <span>
          会<b>复制源结构的所有行</b>到一个新的变体身份上，之后两者各自独立演化 ——
          不是建一个会跟着源动的活引用。要同步就再派生一次并评审。
        </span>
      </div>
      <el-form label-width="104px" size="small">
        <el-form-item label="源结构" required>
          <el-select v-model="deriveForm.sourceStructureId" style="width: 100%" placeholder="选一棵作为模板">
            <el-option v-for="s in sourceOptions" :key="String(s.id)" :value="String(s.id)"
                       :label="`${s.viewName || s.viewCode} · ${s.stateCode} · ${s.nodeCount ?? 0} 节点`" />
          </el-select>
        </el-form-item>
        <el-form-item label="目标视图">
          <el-input :model-value="filter.viewCode" disabled />
        </el-form-item>
        <el-form-item label="站点">
          <el-select v-model="deriveForm.siteCode" clearable filterable allow-create default-first-option
                     placeholder="留空 = 通用" style="width: 100%">
            <el-option v-for="s in siteOptions" :key="s.siteCode" :value="s.siteCode"
                       :label="`${s.siteCode} · ${s.siteName}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="产线">
          <el-select v-model="deriveForm.lineCode" clearable filterable allow-create default-first-option
                     placeholder="留空 = 该站点全产线通用" style="width: 100%">
            <el-option v-for="s in deriveLineOptions" :key="s.siteCode" :value="s.siteCode"
                       :label="`${s.siteCode} · ${s.siteName}`" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="deriveDlg = false">取消</el-button>
        <el-button type="primary" :loading="deriving" @click="submitDerive">派生</el-button>
      </template>
    </el-dialog>

    <!-- 对比 -->
    <el-dialog v-model="cmpDlg" title="MBOM 变体对比" width="900px">
      <div class="plm-toolbar" style="margin-bottom: 12px">
        <el-select v-model="cmpForm.fromId" placeholder="左侧变体" style="width: 260px">
          <el-option v-for="r in rows" :key="String(r.structureId)" :value="String(r.structureId)"
                     :label="`${siteLabel(r.siteCode)} / ${siteLabel(r.lineCode)}`" />
        </el-select>
        <span class="plm-dim">vs</span>
        <el-select v-model="cmpForm.toId" placeholder="右侧变体" style="width: 260px">
          <el-option v-for="r in rows" :key="String(r.structureId)" :value="String(r.structureId)"
                     :label="`${siteLabel(r.siteCode)} / ${siteLabel(r.lineCode)}`" />
        </el-select>
        <el-button type="primary" :loading="cmpLoading" @click="doCompare">对比</el-button>
      </div>

      <div v-loading="cmpLoading">
        <template v-if="cmpResult">
          <div class="plm-diff-summary">
            <div v-for="s in [
              { label: '左侧行数', n: cmpResult.fromLineCount, cls: '' },
              { label: '右侧行数', n: cmpResult.toLineCount, cls: '' },
              { label: '缺失', n: cmpResult.missingCount, cls: 'plm-old' },
              { label: '多出', n: cmpResult.extraCount, cls: 'plm-new' },
              { label: '量变', n: cmpResult.qtyChangedCount, cls: 'plm-chg' }
            ]" :key="s.label" class="plm-diff-summary-item">
              <div class="plm-diff-summary-num" :class="s.cls">{{ s.n ?? 0 }}</div>
              <div class="plm-diff-summary-label">{{ s.label }}</div>
            </div>
          </div>

          <el-table :data="cmpResult.rows" border size="small" max-height="360" style="margin-top: 14px">
            <el-table-column label="差异" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="kindTag(row.kind)">{{ kindLabel(row.kind) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="partNumber" label="物料编码" width="150" />
            <el-table-column prop="partName" label="名称" min-width="160" show-overflow-tooltip />
            <el-table-column label="左侧行号" width="120">
              <template #default="{ row }"><span class="plm-mono">{{ row.fromLineNumbers || '—' }}</span></template>
            </el-table-column>
            <el-table-column label="右侧行号" width="120">
              <template #default="{ row }"><span class="plm-mono">{{ row.toLineNumbers || '—' }}</span></template>
            </el-table-column>
            <el-table-column label="量（左 → 右）" width="150" align="right">
              <template #default="{ row }">
                <span class="plm-mono">{{ fmtQty(row.fromQty) }} → {{ fmtQty(row.toQty) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="note" label="说明" min-width="160" show-overflow-tooltip />
            <template #empty>
              <EmptyState title="两个变体完全一致" />
            </template>
          </el-table>
        </template>
        <p v-else class="plm-empty">选两棵变体后点「对比」</p>
      </div>

      <template #footer>
        <el-button @click="cmpDlg = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>
