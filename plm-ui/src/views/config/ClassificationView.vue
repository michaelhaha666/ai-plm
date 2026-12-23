<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi, classificationApi, partApi } from '@/api'
import { useAiStatus } from '@/modules/aiStatus'
import AiDraftPreview from '@/views/ai/AiDraftPreview.vue'
import { toastError } from '@/api/request'

/**
 * 产品与物料分类（P2+）。
 *
 * <p>★ 这一页看着是个树控件，真正的复杂度在两处，都在后端：
 *
 * <p>1) <b>移动 = 改 parentId</b>：分类用 cls_path（形如 /1/12/35/）做路径枚举，
 *      所以查"这个分类下所有物料"是 `LIKE '/35/%'` 一次命中、不用递归。
 *      代价是移动一个节点必须<b>重写整棵子树的路径</b> —— 这件事前端做不了
 *      （它拿不到全表、也不该在浏览器里改别人的数据），所以这里只传 parentId。
 *
 * <p>2) <b>移动必须实时防环</b>：把 A 移到 A 的子孙下面，会造出一个环，
 *      之后所有按 parent_id 递归的地方（这棵树、路径重写、物料归属统计）
 *      都会无限递归到栈溢出。而它的表现形态极具欺骗性 —— 不是报错，
 *      是"数据还在、界面空白"。所以防环是写侧的硬校验，不是读侧的兜底。
 *
 * <p>★ 删除分两种拒绝（80037 有子节点 / 80038 有物料在用），
 *      这里把它们显示成不同的话 —— 都是"删不掉"，但处置方式完全不同：
 *      前者先挪走子节点，后者先改物料归属。
 */
const rows = ref([])
const loading = ref(false)
const currentId = ref('')
const treeRef = ref()
const parts = ref([])
const partsLoading = ref(false)

const form = ref(blank())
function blank() {
  return { id: '', clsCode: '', name: '', parentId: null, identifier: '', sortOrder: 100 }
}

const tree = computed(() => build(rows.value, null))

/** Builds the tree from flat rows. */
function build(list, parentId) {
  return list
    .filter((r) => (r.parentId || null) === (parentId || null))
    .sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0) || String(a.clsCode).localeCompare(String(b.clsCode)))
    .map((r) => ({ ...r, children: build(list, r.id) }))
}

const current = computed(() => rows.value.find((r) => r.id === currentId.value) || null)

/** Excludes the node itself and its descendants, which would create a cycle. */
const parentOptions = computed(() => {
  // ★ 可选父节点里排除自己和自己的子孙 —— 这只是体验（后端还会再拦一次），
  //   但少了这一层，用户每次都会先撞上一次"移动失败"，然后才知道不能拖。
  if (!form.value.id) return rows.value
  const banned = new Set([form.value.id, ...descendantIds(form.value.id)])
  return rows.value.filter((r) => !banned.has(r.id))
})

/** Ids of all nodes below the given one. */
function descendantIds(id) {
  const out = []
  const walk = (pid) => rows.value.filter((r) => (r.parentId || null) === pid)
    .forEach((r) => { out.push(r.id); walk(r.id) })
  walk(id)
  return out
}

const ai = useAiStatus()
ai.load()
/** AI 起草分类树（L2）：从未归类物料名提取核心词，AI 组织成两层树 → 草稿进审阅队列 */
const treeDlg = ref(false)
const treeBusy = ref(false)
const treeRes = ref(null)
async function draftTree() {
  treeDlg.value = true
  treeBusy.value = true
  treeRes.value = null
  try {
    treeRes.value = await aiApi.classificationTreeDraft()
  } catch (e) {
    treeDlg.value = false
    toastError(e)
  } finally {
    treeBusy.value = false
  }
}

async function load() {
  loading.value = true
  try {
    rows.value = (await classificationApi.tree()) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function onCreateRoot() {
  form.value = { ...blank(), parentId: null }
}

function onCreateChild(node) {
  form.value = { ...blank(), parentId: String(node.id) }
}

function onEdit(node) {
  form.value = {
    id: String(node.id),
    clsCode: node.clsCode,
    name: node.name,
    parentId: node.parentId ? String(node.parentId) : null,
    identifier: node.identifier || '',
    sortOrder: node.sortOrder ?? 100
  }
}

async function submit() {
  if (!form.value.clsCode?.trim() || !form.value.name?.trim()) {
    ElMessage.warning('分类编码与名称都不能为空')
    return
  }
  const payload = {
    clsCode: form.value.clsCode.trim(),
    name: form.value.name.trim(),
    parentId: form.value.parentId || null,
    identifier: form.value.identifier?.trim() || null,
    sortOrder: form.value.sortOrder ?? 100
  }
  loading.value = true
  try {
    if (form.value.id) await classificationApi.update(form.value.id, payload)
    else await classificationApi.save(payload)
    ElMessage.success('已保存')
    form.value = blank()
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function onDelete(node) {
  try {
    await ElMessageBox.confirm(
      `删除分类「${node.name}」。有子分类或有物料挂在下头时，后端会拒绝并说明是哪一种。`,
      '删除分类', { type: 'warning' }
    )
  } catch { return }
  try {
    await classificationApi.remove(node.id)
    ElMessage.success('已删除')
    if (currentId.value === node.id) { currentId.value = ''; parts.value = [] }
    await load()
  } catch (e) {
    toastError(e)
  }
}

async function onSelect(node) {
  currentId.value = node.id
  partsLoading.value = true
  try {
    parts.value = (await classificationApi.partsUnder(node.id)) || []
  } catch (e) {
    toastError(e)
  } finally {
    partsLoading.value = false
  }
}

// ---------------- 物料归属调整 ----------------
const assigning = ref(false)
const picker = ref({ visible: false, keyword: '', options: [], selected: [] })

async function searchParts() {
  const page = await partApi.page({ current: 1, size: 20, keyword: picker.value.keyword || '' })
  picker.value.options = page?.records || page?.list || []
}

/** Moves the selected parts into the current class. */
async function onAssign() {
  if (!picker.value.selected.length) {
    ElMessage.warning('至少选一个物料')
    return
  }
  assigning.value = true
  try {
    const n = await classificationApi.assign(currentId.value, picker.value.selected)
    ElMessage.success(`已把 ${n} 个物料归到「${current.value?.name}」`)
    picker.value.visible = false
    await Promise.all([load(), onSelect(current.value)])
  } catch (e) {
    toastError(e)
  } finally {
    assigning.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">产品与物料分类</h2>
        <PlmPageDesc>
          分类是「按分类决定属性集、编码规则、查重口径」的挂载点 ——
          分类树本身不承载业务，承载的是<b>别的规则按什么切片</b>。
        </PlmPageDesc>
      </div>
      <div>
        <el-button v-if="ai.isOn('classifySuggest')" @click="draftTree">
          <el-icon style="margin-right: 4px"><MagicStick /></el-icon>AI 起草分类树
        </el-button>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <el-dialog v-model="treeDlg" title="AI 起草分类树" width="860px">
      <div v-if="treeBusy" class="muted">正在从未归类物料名里提取核心词，并请 AI 组织成两层分类树…</div>
      <template v-if="treeRes">
        <p class="muted" style="margin-top: 0">看了最近 {{ treeRes.sampledParts }} 件未归类物料，提取出 {{ treeRes.termCount }} 个出现 ≥2 次的核心词。AI 只能用这些词，造出来的词会被拦下。</p>
        <el-alert v-if="treeRes.degraded" type="warning" :closable="false" :title="treeRes.degradeReason" />
        <AiDraftPreview v-if="treeRes.draft" :draft="treeRes.draft" show-link />
        <el-table v-else :data="treeRes.terms" border size="small" max-height="360" style="margin-top: 8px">
          <el-table-column prop="term" label="核心词" width="160" />
          <el-table-column prop="count" label="件数" width="80" />
          <el-table-column label="例子"><template #default="{ row }">{{ (row.examples || []).join('、') }}</template></el-table-column>
        </el-table>
        <div v-if="(treeRes.blockedTerms || []).length" style="color: var(--plm-danger); font-size: 12px; margin-top: 6px">已拦截 AI 编造的核心词：{{ treeRes.blockedTerms.join('、') }}</div>
      </template>
    </el-dialog>

    <el-alert type="info" :closable="false" class="mb12">
      <template #title>
        移动一个分类会重写它整棵子树的路径（cls_path），这是后端的事；
        <b>防环也是后端实时校验</b> —— 那个故障不是报错，是"数据还在、界面空白"。
      </template>
    </el-alert>

    <div class="cols">
      <el-card shadow="never" class="col-tree">
        <div class="toolbar">
          <el-button size="small" type="primary" @click="onCreateRoot">新建根分类</el-button>
          <span class="muted">共 {{ rows.length }} 个分类</span>
        </div>
        <el-tree ref="treeRef" :data="tree" node-key="id" default-expand-all :expand-on-click-node="false"
                 highlight-current @node-click="onSelect">
          <template #default="{ node, data }">
            <span class="node">
              <span>
                <b>{{ data.name }}</b>
                <span class="muted"> · {{ data.clsCode }}</span>
                <el-tag v-if="data.partCount" size="small" type="info" class="ml6">
                  本类 {{ data.partCount }}
                </el-tag>
                <el-tag v-if="data.partCountWithChildren !== data.partCount" size="small" class="ml6">
                  含子类 {{ data.partCountWithChildren }}
                </el-tag>
              </span>
              <span class="ops">
                <el-button link size="small" @click.stop="onCreateChild(data)">加子分类</el-button>
                <el-button link size="small" @click.stop="onEdit(data)">编辑</el-button>
                <el-button link size="small" type="danger" @click.stop="onDelete(data)">删除</el-button>
              </span>
            </span>
          </template>
        </el-tree>
      </el-card>

      <div class="col-right">
        <el-card shadow="never" class="mb12">
          <template #header>
            <span>{{ form.id ? `编辑「${form.name}」` : '新建分类' }}</span>
          </template>
          <el-form label-width="96px" size="small">
            <el-form-item label="分类编码">
              <el-input v-model="form.clsCode" placeholder="如 STD-FASTENER" />
            </el-form-item>
            <el-form-item label="分类名称">
              <el-input v-model="form.name" placeholder="如 标准紧固件" />
            </el-form-item>
            <el-form-item label="上级分类">
              <el-select v-model="form.parentId" clearable filterable placeholder="（根节点）" style="width: 100%">
                <el-option v-for="p in parentOptions" :key="p.id"
                           :label="`${'　'.repeat(p.depth || 0)}${p.name}`" :value="String(p.id)" />
              </el-select>
            </el-form-item>
            <el-form-item label="识别码">
              <el-input v-model="form.identifier" placeholder="给编码规则当分类码段用（可空）" />
            </el-form-item>
            <el-form-item label="排序">
              <el-input-number v-model="form.sortOrder" :min="0" :max="9999" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="loading" @click="submit">保存</el-button>
              <el-button v-if="form.id" @click="onCreateRoot">取消编辑</el-button>
            </el-form-item>
          </el-form>
        </el-card>

        <el-card shadow="never">
          <template #header>
            <div class="card-head">
              <span>该分类下的物料</span>
              <el-button v-if="currentId" size="small" @click="picker.visible = true">调整归属</el-button>
            </div>
          </template>
          <p v-if="!currentId" class="muted">在左侧选一个分类</p>
          <el-table v-else :data="parts" v-loading="partsLoading" border size="small" max-height="320">
            <el-table-column prop="partNumber" label="物料编码" width="160" />
            <el-table-column prop="name" label="名称" min-width="180" />
            <el-table-column prop="typeName" label="类型" width="120" />
            <el-table-column prop="currentVersion" label="版本" width="80" />
            <el-table-column prop="lifecycleState" label="状态" width="100" />
            <el-empty v-if="!parts.length" description="这个分类下还没有物料" />
          </el-table>
        </el-card>
      </div>
    </div>

    <el-dialog v-model="picker.visible" :title="`把物料归到「${current?.name}」`" width="560px">
      <el-alert type="warning" :closable="false" class="mb12">
        <template #title>
          这是<b>覆盖语义</b>：提交后这一批物料就归到该分类，原先挂在别处的会被移过来。
        </template>
      </el-alert>
      <div class="toolbar">
        <el-input v-model="picker.keyword" placeholder="物料编码 / 名称关键字" style="width: 260px"
                  @keyup.enter="searchParts" />
        <el-button @click="searchParts">搜索</el-button>
      </div>
      <el-select v-model="picker.selected" multiple filterable style="width: 100%" placeholder="选择物料">
        <el-option v-for="p in picker.options" :key="String(p.id)"
                   :label="`${p.partNumber} ${p.name}`" :value="String(p.id)" />
      </el-select>
      <template #footer>
        <el-button @click="picker.visible = false">取消</el-button>
        <el-button type="primary" :loading="assigning" @click="onAssign">提交</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.page__head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; }
.muted { color: var(--plm-text-3); font-size: 12px; }
.mb12 { margin-bottom: 12px; }
.ml6 { margin-left: 6px; }
.toolbar { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; margin-bottom: 10px; }
.cols { display: flex; gap: 12px; align-items: flex-start; }
.col-tree { flex: 1 1 46%; min-width: 380px; }
.col-right { flex: 1 1 54%; min-width: 380px; }
.node { display: flex; justify-content: space-between; align-items: center; width: 100%; padding-right: 8px; }
.ops { display: none; }
.node:hover .ops { display: inline-flex; }
.card-head { display: flex; justify-content: space-between; align-items: center; }
</style>
