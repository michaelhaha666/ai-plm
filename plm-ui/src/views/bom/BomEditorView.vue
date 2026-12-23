<script setup>
/**
 * BOM 编辑器：一棵结构头（父件大版本 × 视图）的完整工作台。
 *
 * ★ 这个页面里有两件"看起来是 bug、其实是产品语义"的事，界面上必须写清楚：
 *
 * 1. **深层的行不归当前这棵树管。** 多级 BOM 之所以成立，是因为"子件自己
 *    也有一棵结构头"。所以第 2 层往下的行属于**子件自己的 BOM**，在当前
 *    结构里是只读的 —— 改它要去打开那颗子件的 BOM。这正是"设计 BOM 改行
 *    不影响制造 BOM"（验收 2）的同一件事的两个侧面。界面上给这类行淡底色
 *    + 只提供「打开子件 BOM」，而不是让用户点了才报错。
 *
 * 2. **已发布的结构不能改。** 后端硬约束（改已发布基线必须留痕），
 *    前端把编辑按钮整体禁掉并给出「撤销发布」的出口，而不是让点击全失败。
 *    批量导入、反查、差异对比都不受影响（它们不走写路径）。
 *
 * 另外这里刻意不做"拖拉排序"：el-table 没有内建行拖拽，自己实现一套
 * DnD 在这个规模下收益很低，而上移/下移 + 整序提交（reorder 是幂等的）
 * 已经覆盖了实际使用。真要拖拉等 P3 的树组件替换时一并做。
 */
import { ref, computed, onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import BomLineDialog from './components/BomLineDialog.vue'
import EffectivityDialog from './components/EffectivityDialog.vue'
import SubstituteDialog from './components/SubstituteDialog.vue'
import PageHeader from '@/components/PageHeader.vue'
import AiBomAnomalyPanel from '@/views/ai/AiBomAnomalyPanel.vue'
import { bomApi } from '@/api'
import { toastError } from '@/api/request'
import {
  bomStateLabel,
  bomStateTagType,
  fmtQty,
  fmtTime,
  EFFECTIVITY_TYPE
} from '@/utils/labels'
import { useAuthStore } from '@/stores/auth'
import { titleWith } from '@/brand'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

/**
 * ★ 结构 id 必须保持**字符串**，绝不能 Number()。
 *
 * 雪花 id 是 19 位整数（> 2^53），JS 的 Number 存不下：
 * `Number('2109818964205797378')` → `2109818964205797400`。后三位被抹平，
 * 于是页面看着正常、接口返回"BOM 结构不存在：…400"，而地址栏里明明是 …378。
 *
 * 后端 Java 侧已经把 Long 全局序列化成 JSON 字符串（JacksonConfig），
 * 前端唯一要做的就是**别把它变回数字**。查询参数、路径参数、下拉选中的 id
 * 全程当字符串传，Jackson 收到 JSON 字符串照样能反序列化成 Long。
 *
 * 同一个坑在物料、BOM 行、能力等所有 id 上一样成立。
 */
const structureId = computed(() => String(route.params.id))

const loading = ref(false)
const structure = ref(null)
const siblings = ref([])
const availableViews = ref([])
const directLines = ref([])
const treeRoot = ref(null)
const expandKeys = ref([])
const tableKey = ref(0)

/** 生效性过滤条件。任一非空即触发后端按生效性裁剪（三态语义） */
const effQuery = ref({ asOf: null, serial: '', lot: '', configItemId: null })

const lineDialog = ref({ visible: false, mode: 'add', line: null, afterLineId: null })
const effDialog = ref({ visible: false, line: null })
const subDialog = ref({ visible: false, line: null })

const snapshotInfo = ref(null)
const publishResult = ref(null)

const directIdSet = computed(() => new Set(directLines.value.map((l) => l.id)))

/** 已发布 = 冻结编辑。编码判定，不用中文标签反推 */
const released = computed(() => structure.value?.stateCode === 'RELEASED')
const canEdit = computed(() => !released.value && auth.has('UPDATE'))

const usingEffectivity = computed(
  () =>
    !!effQuery.value.asOf ||
    !!effQuery.value.serial ||
    !!effQuery.value.lot ||
    effQuery.value.configItemId !== null
)

// ---------------------------------------------------------------------
// 装配展示树
// ---------------------------------------------------------------------

/**
 * 给树节点补两个展示用字段：
 *   _key     el-table 的 row-key（根节点没有 lineId，必须自己造一个）
 *   _direct  这一行是否属于**当前结构**（否则是子件自己的 BOM，只读）
 * 顺带把 el-table 需要的 children 规范成数组 —— 后端给的是 []，
 * 但以防某天变成 null，这里直接兜住。
 */
function normalize(node, isRoot = false) {
  const kids = Array.isArray(node.children) ? node.children : []
  const out = {
    ...node,
    _key: isRoot || node.lineId == null ? `root-${structureId.value}` : `line-${node.lineId}`,
    _direct: !isRoot && directIdSet.value.has(node.lineId),
    children: kids.map((c) => normalize(c, false))
  }
  return out
}

const treeData = computed(() => (treeRoot.value ? [normalize(treeRoot.value, true)] : []))

/** 全部节点的扁平列表（统计、找父节点、算移动范围都用它） */
function flatten(nodes, acc = []) {
  for (const n of nodes) {
    acc.push(n)
    if (n.children?.length) flatten(n.children, acc)
  }
  return acc
}

const allNodes = computed(() => flatten(treeData.value))
const nodeCount = computed(() => Math.max(0, allNodes.value.length - (treeRoot.value ? 1 : 0)))
const hasCycle = computed(() => allNodes.value.some((n) => n.cycled))
const foreignCount = computed(() => allNodes.value.filter((n) => !n._direct && n.lineId != null).length)

function defaultExpandDepth() {
  // 3000 节点的树全展开会把浏览器拖死（每行都是 DOM）。分档：
  //   小树（≤300 节点）展开到第 3 层，基本等于全展开
  //   大树只展开第 1 层 —— 用户按需点开，比"打开就卡 30 秒"好
  if (nodeCount.value <= 300) return 3
  return 1
}

function recomputeExpandKeys(depth) {
  const d = depth == null ? defaultExpandDepth() : depth
  expandKeys.value = allNodes.value.filter((n) => (n.depth ?? 0) < d).map((n) => n._key)
}

function rowClassName({ row }) {
  if (row.cycled) return 'plm-row-cycled'
  if (!row._direct && row.lineId != null) return 'plm-row-foreign'
  return ''
}

// ---------------------------------------------------------------------
// 数据加载
// ---------------------------------------------------------------------

async function loadStructure() {
  structure.value = await bomApi.getStructure(structureId.value)
  document.title = titleWith(
    `${structure.value?.parentPartNumber || ''} ${structure.value?.viewName || ''} BOM`.trim()
  )
  // 兄弟结构（同一父件大版本下的其他视图）与可用视图列表都要拿：
  //   兄弟结构 = "这棵已经建了没有"（决定按钮上显示状态还是"未建"）
  //   可用视图 = "理论上还能建哪些"（决定切换器上应该有哪些按钮）
  // 只拿兄弟结构的话，切换器上只会出现已建的那几个视图 —— 用户就没法"切到制造视图"了，
  // 因为制造视图还没建、它不在兄弟列表里。
  const [sibs, views] = await Promise.all([
    bomApi.structuresOfRevision(structure.value.parentPartRevisionId),
    bomApi.availableViews()
  ])
  siblings.value = sibs || []
  availableViews.value = views || []
}

async function loadSnapshot() {
  try {
    snapshotInfo.value = await bomApi.snapshotInfo(structureId.value)
  } catch {
    snapshotInfo.value = null
  }
}

async function loadTree() {
  const params = { maxDepth: 40 }
  // 生效性参数只在真正给了值时才下发。传空串会让后端认为"这一维给了个空值"，
  // 而空值与"没给"在三态语义里是两回事
  if (effQuery.value.asOf) params.asOf = effQuery.value.asOf
  if (effQuery.value.serial) params.serial = effQuery.value.serial
  if (effQuery.value.lot) params.lot = effQuery.value.lot
  if (effQuery.value.configItemId !== null && effQuery.value.configItemId !== '') {
    params.configItemId = effQuery.value.configItemId
  }
  // ★ 编辑器没选口径时**显式**要全量：接口默认"按今天"裁剪（UC-EFF-02 AC-4），
  //   而编辑要看见每一行 —— 未生效 / 已失效的行被藏起来就改不了了
  if (!usingEffectivity.value) params.effectivity = 'ALL'
  treeRoot.value = await bomApi.tree(structureId.value, params)
}

async function loadAll() {
  loading.value = true
  try {
    await loadStructure()
    // 直接行（可编辑集合）与树是两个端点：树是"装配关系"，行是"这一行本身"。
    // 用树的 depth===1 也能判断，但那依赖后端对 depth 的定义；
    // 用行 id 集合判断是自证的，和后端未来怎么改 depth 无关。
    directLines.value = (await bomApi.lines(structureId.value)) || []
    await Promise.all([loadTree(), loadSnapshot()])
    recomputeExpandKeys()
    tableKey.value++
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

/** 行内只留最常用的四个；插行 / 反查 / 删除收进「⋯」，删除仍有二次确认 */
function onRowMore(cmd, row) {
  if (cmd === 'insert') return addLine(row.lineId)
  if (cmd === 'used') return gotoWhereUsed(row)
  if (cmd === 'delete') return deleteLine(row)
}

/** 操作条「更多」：不常用的维护动作收在这里，撤销发布是危险操作（已有二次确认） */
function onBomMore(cmd) {
  if (cmd === 'reload') return loadAll()
  if (cmd === 'counters') return refreshCounters()
  if (cmd === 'closure') return rebuildClosure()
  if (cmd === 'revoke') return revoke()
}

onMounted(loadAll)
// 离开本页时路由参数先变成 undefined，不能拿它再去请求一次
watch(structureId, (id) => { if (id) loadAll() })

// ---------------------------------------------------------------------
// 视图切换
// ---------------------------------------------------------------------

const viewOptions = computed(() => {
  const existing = new Map(siblings.value.map((s) => [s.viewCode, s]))
  return availableViews.value.map((v) => ({
    ...v,
    structure: existing.get(v.viewCode) || null,
    current: v.viewCode === structure.value?.viewCode
  }))
})

async function switchView(v) {
  if (v.current) return
  if (v.structure) {
    router.push({ name: 'bom-editor', params: { id: v.structure.id } })
    return
  }
  try {
    // 幂等：已有就返回已有的那棵。所以这里不需要先判断存在性
    const s = await bomApi.openStructure({
      parentPartRevisionId: structure.value.parentPartRevisionId,
      viewCode: v.viewCode,
      source: 'MANUAL'
    })
    router.push({ name: 'bom-editor', params: { id: s.id } })
  } catch (e) {
    toastError(e)
  }
}

// ---------------------------------------------------------------------
// 行操作
// ---------------------------------------------------------------------

function addLine(afterLineId = null) {
  lineDialog.value = { visible: true, mode: 'add', line: null, afterLineId }
}

function editLine(row) {
  lineDialog.value = { visible: true, mode: 'edit', line: row, afterLineId: null }
}

async function deleteLine(row) {
  try {
    await ElMessageBox.confirm(
      `删除第 ${row.lineNumber || ''} 行「${row.partNumber} ${row.partName}」？\n`
        + '只删这一行的装配关系，不会删掉这颗子件自己的 BOM。',
      '删除 BOM 行',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await bomApi.deleteLine(row.lineId)
    ElMessage.success('已删除')
    await loadAll()
  } catch (e) {
    toastError(e)
  }
}

/**
 * 上移 / 下移。
 *
 * reorder 的口径是"整棵结构的直接行按给的顺序重排"，所以这里必须把
 * **全部直接行**按新顺序发过去，而不是只发相邻的两行 —— 只发两行的话，
 * 后端会把这两行排到最前面，第三行起顺序全乱。
 */
async function move(row, delta) {
  const ordered = [...directLines.value]
  const idx = ordered.findIndex((l) => l.id === row.lineId)
  if (idx < 0) return
  const target = idx + delta
  if (target < 0 || target >= ordered.length) {
    return ElMessage.info(delta < 0 ? '已经是第一行' : '已经是最后一行')
  }
  const next = [...ordered]
  const [moved] = next.splice(idx, 1)
  next.splice(target, 0, moved)
  try {
    await bomApi.reorder(structureId.value, next.map((l) => l.id))
    await loadAll()
  } catch (e) {
    toastError(e)
  }
}

// ---------------------------------------------------------------------
// 下钻到子件自己的 BOM
// ---------------------------------------------------------------------

async function openChildBom(row) {
  const revId = row.resolvedRevisionId || row.childRevisionId
  if (!revId) {
    return ElMessage.warning('这一行没有解析出子件大版本，无法下钻')
  }
  try {
    const list = (await bomApi.structuresOfRevision(revId)) || []
    if (list.length) {
      // 优先打开与当前视图同名的那棵（在制造 BOM 里下钻，看的就是子件的制造 BOM）
      const same = list.find((s) => s.viewCode === structure.value.viewCode)
      const chosen = same || list.find((s) => s.viewCode === 'DESIGN') || list[0]
      router.push({ name: 'bom-editor', params: { id: chosen.id } })
      return
    }
    await ElMessageBox.confirm(
      `子件「${row.partNumber} ${row.partName}」${row.resolvedRevision || ''} 版还没有任何 BOM 结构。\n`
        + `要现在为它新建一棵 ${structure.value.viewCode} 视图的 BOM 吗？`,
      '子件没有 BOM',
      { confirmButtonText: '新建并打开', cancelButtonText: '取消', type: 'info' }
    )
    const s = await bomApi.openStructure({
      parentPartRevisionId: revId,
      viewCode: structure.value.viewCode,
      source: 'MANUAL'
    })
    router.push({ name: 'bom-editor', params: { id: s.id } })
  } catch (e) {
    if (e !== 'cancel') toastError(e)
  }
}

function gotoWhereUsed(row) {
  router.push({ name: 'bom-where-used', query: { partId: row.partId || row.childPartId } })
}

// ---------------------------------------------------------------------
// 发布 / 撤销 / 快照 / 导出
// ---------------------------------------------------------------------

async function publish() {
  let ok = true
  try {
    await ElMessageBox.confirm(
      `发布后本结构冻结：不能增删改行，读取改走快照，闭包会在发布时全量重建。\n`
        + `当前直接行 ${directLines.value.length} 条、展开节点 ${nodeCount.value} 个。\n`
        + (hasCycle.value ? '⚠️ 检测到环，发布会被拒绝。\n' : '')
        + '如果只是想刷新闭包，已发布状态下用「重建闭包」。',
      '发布 BOM',
      { confirmButtonText: '发布', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    ok = false
  }
  if (!ok) return
  loading.value = true
  try {
    const r = await bomApi.publish(structureId.value)
    publishResult.value = r
    await loadAll()
    ElMessage.success(`已发布：${r.nodeCount} 节点 / ${r.maxDepth} 层 / 闭包 ${r.closureRows} 行`)
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function revoke() {
  try {
    await ElMessageBox.confirm(
      '撤销发布：状态退回草稿，快照会被丢弃，读取回到实时递归展开。\n'
        + '反查（where-used）走的是发布时重建的闭包，撤销后闭包仍是旧的 —— '
        + '直到你再次发布才会重建。生产环境撤销前请确认没有下游在用这个基线。',
      '撤销发布',
      { confirmButtonText: '撤销发布', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await bomApi.revoke(structureId.value)
    ElMessage.success('已撤销发布，可以继续编辑')
    await loadAll()
  } catch (e) {
    toastError(e)
  }
}

async function rebuildClosure() {
  try {
    const n = await bomApi.rebuildClosure(structureId.value)
    ElMessage.success(`闭包已重建：${n} 行`)
    await loadSnapshot()
  } catch (e) {
    toastError(e)
  }
}

async function refreshCounters() {
  try {
    const n = await bomApi.refreshCounters(structureId.value)
    ElMessage.success(`节点数已刷新：${n}`)
    await loadAll()
  } catch (e) {
    toastError(e)
  }
}

async function exportXlsx() {
  try {
    const blob = await bomApi.exportStructure(structureId.value)
    // responseType:'blob' 时拦截器会把非标准响应体（没有 code 字段）直接透传，
    // 所以这里拿到的就是 Blob 本身
    const url = URL.createObjectURL(blob instanceof Blob ? blob : new Blob([blob]))
    const a = document.createElement('a')
    a.href = url
    a.download = `BOM-${structure.value?.parentPartNumber || structureId.value}`
      + `-${structure.value?.parentRevision || ''}-${structure.value?.viewCode || ''}.xlsx`
    document.body.appendChild(a)
    a.click()
    document.body.removeChild(a)
    URL.revokeObjectURL(url)
  } catch (e) {
    toastError(e)
  }
}

function clearEffectivityFilter() {
  effQuery.value = { asOf: null, serial: '', lot: '', configItemId: null }
  loadTree().then(() => recomputeExpandKeys())
}

function applyEffectivityFilter() {
  loadTree().then(() => recomputeExpandKeys())
}

function effChipLabel(list) {
  if (!list?.length) return ''
  return list
    .map((e) => {
      const t = EFFECTIVITY_TYPE[e.effectivityType]?.label || e.effectivityType
      return `${e.isExclusion ? '排除 ' : ''}${t}：${e.label || ''}`
    })
    .join('；')
}
</script>

<template>
  <div class="plm-page">
    <PageHeader back="BOM 列表" @back="router.push({ name: 'bom-list' })">
      <template #title>
        <template v-if="structure"><span class="plm-mono">{{ structure.parentPartNumber }}</span> {{ structure.parentPartName }}</template>
        <template v-else>BOM 编辑器</template>
      </template>
      <template v-if="structure" #status>
        <el-tag size="small" effect="plain">{{ structure.parentRevision }} 版</el-tag>
        <el-tag size="small" :type="bomStateTagType(structure.stateCode)" effect="light">{{ bomStateLabel(structure.stateCode) }}</el-tag>
      </template>
      <template v-if="structure" #subtitle>
        {{ structure.viewName }} · 直接行 {{ directLines.length }} · 展开节点 {{ nodeCount }} · 层深 {{ structure.maxDepth ?? 0 }}
        <template v-if="foreignCount"> · 其中 {{ foreignCount }} 行属于子件自己的 BOM，在这里只读</template>
      </template>
      <template #actions>
        <el-button @click="exportXlsx">导出 xlsx</el-button>
        <el-button @click="router.push({ name: 'bom-import' })">导入</el-button>
        <el-button type="primary" :disabled="!canEdit" title="签字位：发布后冻结，修改需走变更单" @click="publish">
          <el-icon style="margin-right: 4px"><Stamp /></el-icon>发布
        </el-button>
        <el-dropdown trigger="click" @command="onBomMore">
          <el-button aria-label="更多操作"><el-icon><MoreFilled /></el-icon></el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="reload">刷新</el-dropdown-item>
              <el-dropdown-item command="counters" :disabled="!canEdit">刷新节点数</el-dropdown-item>
              <el-dropdown-item command="closure" :disabled="!canEdit">重建闭包</el-dropdown-item>
              <el-dropdown-item command="revoke" :disabled="!released" divided>
                <span :class="{ 'plm-danger-text': released }">撤销发布</span>
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </template>
    </PageHeader>

    <!-- 控制台：视图、编辑、生效性口径都在一张卡里，树表紧跟其后 -->
    <div class="plm-card bom-ctl">
      <div class="plm-toolbar bom-row bom-views">
        <el-button
          v-for="v in viewOptions"
          :key="v.viewCode"
          text
          :class="{ on: v.current }"
          :aria-pressed="v.current"
          @click="switchView(v)"
        >
          {{ v.name }}<small :class="{ rel: v.structure?.stateCode === 'RELEASED' }">{{ v.structure ? bomStateLabel(v.structure.stateCode) : '未建' }}</small>
        </el-button>
        <router-link class="plm-link bom-more" :to="{ name: 'bom-views' }">管理视图</router-link>
      </div>
      <div class="bom-row">
        <div class="plm-toolbar">
          <el-button size="small" :disabled="!canEdit" @click="addLine(null)">
            <el-icon style="margin-right: 4px"><Plus /></el-icon>新增行
          </el-button>
          <el-button size="small" text @click="recomputeExpandKeys(40)">全部展开</el-button>
          <el-button size="small" text @click="recomputeExpandKeys(2)">收起</el-button>
          <div class="plm-toolbar-sep" />
          <!-- 生效性口径：这台机器 / 这个日期装哪些件 -->
          <span class="plm-dim">按生效性查看：</span>
          <el-date-picker
            v-model="effQuery.asOf"
            type="datetime"
            size="small"
            placeholder="截止日期（如 2026-06-01）"
            value-format="YYYY-MM-DDTHH:mm:ss"
            style="width: 210px"
          />
          <el-input v-model="effQuery.serial" size="small" placeholder="序列号 SN" clearable style="width: 130px" />
          <el-input v-model="effQuery.lot" size="small" placeholder="批次 LOT" clearable style="width: 120px" />
          <el-button size="small" @click="applyEffectivityFilter">解析</el-button>
          <el-button v-if="usingEffectivity" size="small" text @click="clearEffectivityFilter">清除</el-button>
          <span v-if="!usingEffectivity" class="plm-dim">不填 = 全部行（编辑视图）</span>
        </div>
        <div v-if="usingEffectivity" class="plm-notice plm-notice--info" style="margin: 8px 0 0">
          <el-icon aria-hidden="true"><Filter /></el-icon>
          <span>
            按生效性裁剪后 {{ nodeCount }} 个节点
            <span v-if="treeRoot?.effectivitySummary" data-test="eff-summary">
              （{{ treeRoot.effectivitySummary.note }}；隐藏 结构行 {{ treeRoot.effectivitySummary.hiddenByLine }} ·
              子件版本 {{ treeRoot.effectivitySummary.hiddenByRevision }} · 替代件 {{ treeRoot.effectivitySummary.hiddenSubstitutes }}）
            </span>。
            <el-tooltip placement="top" :show-after="200">
              <template #content>
                没填的维度视为"无从判断"，不会因此隐藏任何行 —— 只填日期、不填序列号时，按序列号生效的行仍然显示。
              </template>
              <span class="plm-help-link" tabindex="0">三态语义：是 / 否 / 无从判断</span>
            </el-tooltip>
          </span>
        </div>

        <!-- 状态提示：把"为什么按钮是灰的"直接说出来 -->
        <div v-if="released" class="plm-notice plm-notice--info" style="margin: 8px 0 0">
          <el-icon aria-hidden="true"><Lock /></el-icon>
          <span>已发布，结构已冻结，不能直接增删改行。要修改请走变更单，或先 <a class="plm-link" @click="revoke">撤销发布</a>。</span>
        </div>
        <div v-else-if="!auth.has('UPDATE')" class="plm-notice plm-notice--warning" style="margin: 8px 0 0">
          <el-icon aria-hidden="true"><Lock /></el-icon><span>当前账号没有修改权限，本页只读。</span>
        </div>
        <div v-if="hasCycle" class="plm-notice plm-notice--danger" style="margin: 8px 0 0">
          <el-icon aria-hidden="true"><WarningFilled /></el-icon>
          <span>检测到<b>环</b>：某一行间接装配回了自己的祖先，红色的行是有问题的那一枝。有环时不能发布。</span>
        </div>
      </div>
    </div>

    <!-- AI 异常检查（只提示不改 BOM；能力关掉整块不出现） -->
    <AiBomAnomalyPanel :structure-id="structureId" />

    <!-- 树表 -->
    <div class="plm-card">
      <el-table
        :key="tableKey"
        class="plm-tree-table"
        :data="treeData"
        v-loading="loading"
        row-key="_key"
        :tree-props="{ children: 'children' }"
        :expand-row-keys="expandKeys"
        :row-class-name="rowClassName"
        :default-expand-all="false"
        size="small"
        style="width: 100%"
      >
        <el-table-column label="行号" width="76">
          <template #default="{ row }">
            <span v-if="row.lineNumber" class="plm-mono">{{ row.lineNumber }}</span>
            <span v-else class="plm-dim">—</span>
          </template>
        </el-table-column>

        <el-table-column label="子件" min-width="200">
          <template #default="{ row }">
            <span class="plm-mono">{{ row.partNumber }}</span>
            <span style="margin-left: 8px">{{ row.partName }}</span>
            <el-tag
              v-if="row.lineId != null && !row._direct"
              size="small"
              type="info"
              effect="plain"
              style="margin-left: 6px"
              title="这一行属于子件自己的 BOM，要改请点「下层」"
            >
              只读
            </el-tag>
            <el-tag v-if="row.cycled" size="small" type="danger" style="margin-left: 6px">环</el-tag>
          </template>
        </el-table-column>

        <el-table-column label="引用版本" width="124">
          <template #default="{ row }">
            <!-- 根行就是"这棵树自己"，不存在"引用谁"。不给它显示锁定标签，
                 否则用户会以为本 BOM 被锁定到了某个版本 -->
            <span v-if="row.lineId == null" class="plm-dim">—</span>
            <template v-else-if="row.childRevision">
              <!-- childRevision 非空 = 锁定了某个大版本 -->
              <el-tag size="small" type="warning" effect="plain">锁定 {{ row.childRevision }}</el-tag>
            </template>
            <template v-else-if="row.resolvedRevision">
              <span class="plm-mono">{{ row.resolvedRevision }}</span>
              <span class="plm-dim" style="margin-left: 4px">跟随最新</span>
            </template>
            <span v-else class="plm-dim">—</span>
          </template>
        </el-table-column>

        <el-table-column label="用量" width="64" align="right">
          <template #default="{ row }">
            <span>{{ fmtQty(row.quantity) }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="unit" label="单位" width="58" />

        <el-table-column label="来源" width="68">
          <template #default="{ row }">
            <span class="plm-dim">{{ row.sourceType || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="属性" width="92">
          <template #default="{ row }">
            <el-tag v-if="row.optional" size="small" effect="plain" style="margin-right: 4px">可选</el-tag>
            <el-tag v-if="row.phantom" size="small" type="warning" effect="plain">虚拟</el-tag>
            <span v-if="!row.optional && !row.phantom && row.lineId == null" class="plm-dim">—</span>
          </template>
        </el-table-column>

        <el-table-column label="生效性" min-width="116">
          <template #default="{ row }">
            <el-tooltip
              v-if="row.effectivity?.length"
              :content="effChipLabel(row.effectivity)"
              placement="top"
            >
              <span
                class="plm-eff-chip"
                :class="{ 'plm-eff-chip--exclusion': row.effectivity.some((e) => e.isExclusion) }"
                @click="row._direct && (effDialog = { visible: true, line: row })"
              >
                <el-icon :size="11"><Clock /></el-icon>
                {{ row.effectivity[0].label || EFFECTIVITY_TYPE[row.effectivity[0].effectivityType]?.label }}
                <template v-if="row.effectivity.length > 1">+{{ row.effectivity.length - 1 }}</template>
              </span>
            </el-tooltip>
            <span
              v-else-if="row._direct && canEdit"
              class="plm-dim"
              style="cursor: pointer"
              @click="effDialog = { visible: true, line: row }"
            >
              + 挂生效性
            </span>
            <span v-else class="plm-dim">—</span>
          </template>
        </el-table-column>

        <el-table-column label="替代" width="74">
          <template #default="{ row }">
            <a
              v-if="row.substituteCount"
              class="plm-link"
              @click="subDialog = { visible: true, line: row }"
            >
              {{ row.substituteCount }}
            </a>
            <span
              v-else-if="row._direct"
              class="plm-dim"
              style="cursor: pointer"
              @click="subDialog = { visible: true, line: row }"
            >
              + 添加
            </span>
            <span v-else class="plm-dim">—</span>
          </template>
        </el-table-column>

        <el-table-column prop="findNumber" label="查找号" width="76" show-overflow-tooltip />

        <el-table-column label="操作" width="176" fixed="right" class-name="bom-ops">
          <template #default="{ row }">
            <template v-if="row.lineId == null">
              <el-button link size="small" @click="gotoWhereUsed(row)">反查</el-button>
            </template>
            <template v-else-if="row._direct">
              <!-- 上下移动用图标：文字版「上移/下移」两个字会把这一列撑到 250px 以上，
                   在 11 列的密集表里会把整表挤出横向滚动条 -->
              <el-tooltip content="上移一行" placement="top">
                <el-button link size="small" :disabled="!canEdit" aria-label="上移一行" @click="move(row, -1)">
                  <el-icon><Top /></el-icon>
                </el-button>
              </el-tooltip>
              <el-tooltip content="下移一行" placement="top">
                <el-button link size="small" :disabled="!canEdit" aria-label="下移一行" @click="move(row, 1)">
                  <el-icon><Bottom /></el-icon>
                </el-button>
              </el-tooltip>
              <el-button link size="small" :disabled="!canEdit" @click="editLine(row)">编辑</el-button>
              <el-button link size="small" @click="openChildBom(row)">下层</el-button>
              <el-dropdown trigger="click" @command="(c) => onRowMore(c, row)">
                <el-button link size="small" aria-label="这一行的更多操作"><el-icon><MoreFilled /></el-icon></el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="insert" :disabled="!canEdit">在下方插入一行</el-dropdown-item>
                    <el-dropdown-item command="used">反查被引用</el-dropdown-item>
                    <el-dropdown-item command="delete" :disabled="!canEdit" divided>
                      <span :class="{ 'plm-danger-text': canEdit }">删除这一行</span>
                    </el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </template>
            <template v-else>
              <!-- 深层行：只给下钻与反查。它的写入口在它自己的那棵树里 -->
              <el-button link size="small" @click="openChildBom(row)">下层</el-button>
              <el-button link size="small" @click="gotoWhereUsed(row)">反查</el-button>
            </template>
          </template>
        </el-table-column>

        <template #empty>
          <div class="plm-empty">
            这棵 BOM 还没有任何行。<br />
            <span class="plm-dim">
              点「新增行」逐条加，或去
              <a class="plm-link" @click="router.push({ name: 'bom-import' })">BOM 导入</a>
              从 Excel 灌一棵进来（先预览错误、全绿才提交）。
            </span>
          </div>
        </template>
      </el-table>
    </div>

    <!-- 快照信息 -->
    <div v-if="snapshotInfo" class="plm-card bom-snap">
      <div class="plm-card-body">
        <div class="plm-toolbar" style="font-size: 12.5px">
          <span class="plm-dim">快照：</span>
          <template v-if="snapshotInfo.contentHash">
            <el-tag v-if="snapshotInfo.stale" size="small" type="warning" effect="light">已过期</el-tag>
            <el-tag v-else size="small" type="success" effect="plain">新鲜</el-tag>
            <span class="plm-dim">节点 {{ snapshotInfo.nodeCount }} / 层深 {{ snapshotInfo.maxDepth }}</span>
            <span class="plm-dim">生成于 {{ fmtTime(snapshotInfo.createdAt) }}</span>
            <span class="plm-mono plm-dim" :title="snapshotInfo.contentHash">{{ snapshotInfo.contentHash.slice(0, 12) }}…</span>
          </template>
          <span v-else class="plm-dim">尚未发布过，打开时实时展开</span>
          <el-tooltip placement="top" :show-after="200">
            <template #content>
              快照是发布那一刻的全量展开结果。已发布且快照新鲜时，打开 BOM 直接读快照；否则实时展开。
              按生效性查看也走快照：先拿全量树，再按实时挂载的生效性裁剪。
            </template>
            <el-icon class="plm-dim" tabindex="0" aria-label="快照说明"><QuestionFilled /></el-icon>
          </el-tooltip>
        </div>
        <div v-if="snapshotInfo.hint" class="plm-dim" style="margin-top: 6px; color: var(--plm-chg)">
          {{ snapshotInfo.hint }}
        </div>
      </div>
    </div>

    <!-- 发布结果 -->
    <el-dialog
      :model-value="!!publishResult"
      title="发布结果"
      width="560px"
      append-to-body
      @update:model-value="publishResult = null"
    >
      <template v-if="publishResult">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="状态">{{ publishResult.stateCode }}</el-descriptions-item>
          <el-descriptions-item label="节点数">{{ publishResult.nodeCount }}</el-descriptions-item>
          <el-descriptions-item label="层深">{{ publishResult.maxDepth }}</el-descriptions-item>
          <el-descriptions-item label="闭包行数">{{ publishResult.closureRows }}</el-descriptions-item>
          <el-descriptions-item label="内容指纹" :span="2">
            <span class="plm-mono">{{ publishResult.contentHash }}…</span>
          </el-descriptions-item>
        </el-descriptions>
        <div class="plm-dim" style="margin-top: 10px; line-height: 1.7">
          内容指纹是展开后整棵树的 SHA-256 前 16 位。两次发布指纹相同 = 内容完全一致 ——
          判断"这次发布到底改了没有"不用逐行比。
        </div>
        <el-alert
          v-if="publishResult.warnings?.length"
          type="warning"
          :closable="false"
          show-icon
          style="margin-top: 10px"
        >
          <template #title>
            <div v-for="(w, i) in publishResult.warnings" :key="i">{{ w }}</div>
          </template>
        </el-alert>
      </template>
      <template #footer>
        <el-button type="primary" @click="publishResult = null">知道了</el-button>
      </template>
    </el-dialog>

    <!-- 子对话框 -->
    <BomLineDialog
      v-model="lineDialog.visible"
      :mode="lineDialog.mode"
      :structure-id="structureId"
      :line="lineDialog.line"
      :after-line-id="lineDialog.afterLineId"
      :parent-label="structure ? `${structure.parentPartNumber} ${structure.parentPartName} ${structure.parentRevision}版` : ''"
      @saved="loadAll"
    />

    <EffectivityDialog
      v-model="effDialog.visible"
      :line="effDialog.line"
      @changed="loadTree"
    />

    <SubstituteDialog
      v-model="subDialog.visible"
      :line="subDialog.line"
      :editable="canEdit"
      @changed="loadTree"
    />
  </div>
</template>

<style scoped>
.plm-page :deep(.bom-ops .cell) { display: flex; align-items: center; gap: 10px; white-space: nowrap; }
.plm-page :deep(.bom-ops .el-button) { margin: 0; padding: 0; }
.bom-ctl { margin-bottom: 12px; }
.bom-row { padding: 10px 16px; }
.bom-views { gap: 2px; padding: 0 8px; border-bottom: 1px solid var(--plm-border); }
.bom-views .el-button { height: 42px; margin: 0; padding: 0 12px; border-radius: 0; color: var(--plm-text-2); box-shadow: inset 0 -2px 0 transparent; }
.bom-views .el-button.on { color: var(--plm-text-1); font-weight: 600; box-shadow: inset 0 -2px 0 var(--plm-primary); }
.bom-views small { margin-left: 6px; font-size: 11px; font-weight: 400; color: var(--plm-text-3); }
.bom-views small.rel { color: var(--plm-success); }
.bom-more { margin-left: auto; padding-right: 8px; font-size: 12px; }
.bom-snap { margin-top: 12px; }
.bom-snap .plm-card-body { padding: 8px 16px; }
.plm-help-link {
  color: var(--plm-primary);
  cursor: help;
  border-bottom: 1px dotted currentColor;
}
.plm-danger-text {
  color: var(--plm-danger);
}
</style>
