<script setup>
/**
 * BOM 结构列表。
 *
 * 这里回答的是"厂里有哪些 BOM、各处在什么状态"，不是"某一棵 BOM 长什么样"。
 * 点进去才是编辑器。之所以要有这一页：结构 id 只存在于编辑器地址栏，
 * 而差异对比、反查这些页面都需要先"选中一棵树"。没有列表页，
 * 用户就得靠复制粘贴 URL 干活。
 */
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PartPicker from './components/PartPicker.vue'
import { bomApi, partApi } from '@/api'
import { toastError } from '@/api/request'
import { bomStateLabel, bomStateTagType, fmtTime, fmtDate } from '@/utils/labels'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const auth = useAuthStore()

const loading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref({ current: 1, size: 20 })
const views = ref([])

const query = ref({ keyword: '', viewCode: null, stateCode: null })

const createVisible = ref(false)
const creating = ref(false)
const createForm = ref({ parentPartRevisionId: null, partId: null, viewCode: 'DESIGN' })
const pickedPart = ref(null)

async function loadViews() {
  try {
    views.value = (await bomApi.listViews()) || []
  } catch (e) {
    toastError(e)
  }
}

async function load() {
  loading.value = true
  try {
    const params = { current: page.value.current, size: page.value.size }
    if (query.value.keyword) params.keyword = query.value.keyword
    if (query.value.viewCode) params.viewCode = query.value.viewCode
    if (query.value.stateCode) params.stateCode = query.value.stateCode
    const res = await bomApi.pageStructures(params)
    rows.value = res?.records || []
    total.value = res?.total || 0
  } catch (e) {
    rows.value = []
    total.value = 0
    toastError(e)
  } finally {
    loading.value = false
  }
}

function search() {
  page.value.current = 1
  load()
}

function reset() {
  query.value = { keyword: '', viewCode: null, stateCode: null }
  search()
}

function openEditor(row) {
  router.push({ name: 'bom-editor', params: { id: row.id } })
}

// --- 新建 --------------------------------------------------------------
function openCreate() {
  createForm.value = { parentPartRevisionId: null, partId: null, viewCode: 'DESIGN' }
  pickedPart.value = null
  createVisible.value = true
}

async function onPartChange(p) {
  pickedPart.value = p
  // 先清掉：换了物料还用上一个物料的大版本去建结构，
  // 会造出"结构挂在 A 物料上、而用户以为挂在 B 上"这种要打开才发现的问题
  createForm.value.parentPartRevisionId = null
  if (!p) return
  try {
    // 建结构要的是**大版本 id**，而列表接口只给了 currentVersion 字符串，
    // 所以这里必须再取一次详情
    const d = await partApi.detail(p.id)
    createForm.value.parentPartRevisionId = d?.currentRevision?.id || null
    if (!createForm.value.parentPartRevisionId) {
      ElMessage.warning('该物料没有当前大版本，无法建 BOM')
    }
  } catch (e) {
    toastError(e)
  }
}

async function submitCreate() {
  if (!createForm.value.partId) return ElMessage.warning('请选择父件物料')
  if (!createForm.value.parentPartRevisionId) {
    // 由 PartPicker 的回调填过；为空说明详情还没回来或被清空了
    return ElMessage.warning('正在读取该物料的大版本，请稍候再试')
  }
  creating.value = true
  try {
    // 后端是幂等的：已存在就返回已存在的那个，不会报"已存在"
    const s = await bomApi.openStructure({
      parentPartRevisionId: createForm.value.parentPartRevisionId,
      viewCode: createForm.value.viewCode,
      source: 'MANUAL'
    })
    ElMessage.success('已打开 BOM 结构')
    createVisible.value = false
    if (s?.id) router.push({ name: 'bom-editor', params: { id: s.id } })
    else load()
  } catch (e) {
    toastError(e)
  } finally {
    creating.value = false
  }
}

/** 从物料列表/详情页跳来时带 ?partId= 预填，省一次搜索。
 *  注意不能只填 id —— 建结构需要的是大版本 id，所以这里要把详情也拉一遍。 */
async function prefillFromQuery() {
  const pid = router.currentRoute.value.query.partId
  if (!pid) return
  // ★ 不要 Number()：雪花 id 19 位，超过 2^53 后 Number 会把它抹成 …400（差 22）。
  //   全程当字符串传，后端 Jackson 收到 JSON 字符串照样转 Long。
  const id = String(pid)
  createForm.value.partId = id
  createVisible.value = true
  // 用完就把 query 抹掉：留着的话下次刷新页面又弹一次，像是页面坏了
  router.replace({ query: {} })
  try {
    const d = await partApi.detail(id)
    pickedPart.value = d?.header || null
    createForm.value.parentPartRevisionId = d?.currentRevision?.id || null
  } catch (e) {
    toastError(e)
  }
}

onMounted(async () => {
  await loadViews()
  await load()
  prefillFromQuery()
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">BOM 结构</h2>
        <PlmPageDesc>
          一棵 BOM = 「父件大版本 × 视图」。同一颗父件的设计 BOM 与制造 BOM 是两棵独立的结构，
          改其中一棵不会动到另一棵。已发布的结构不能直接改，需先撤销发布
          （P3 起改为走变更单）。
        </PlmPageDesc>
      </div>
      <el-button v-if="auth.has('CREATE')" type="primary" @click="openCreate">
        <el-icon style="margin-right: 4px"><Plus /></el-icon>新建 / 打开 BOM
      </el-button>
    </div>

    <!-- 筛选 -->
    <div class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-body" style="padding: 14px 18px">
        <div class="plm-toolbar">
          <el-input
            v-model="query.keyword"
            placeholder="按父件编码或名称搜索"
            clearable
            style="width: 240px"
            @keyup.enter="search"
            @clear="search"
          >
            <template #prefix><el-icon><Search /></el-icon></template>
          </el-input>

          <el-select v-model="query.viewCode" clearable placeholder="全部视图" style="width: 160px" @change="search">
            <el-option v-for="v in views" :key="v.viewCode" :label="`${v.name}（${v.viewCode}）`" :value="v.viewCode" />
          </el-select>

          <el-select v-model="query.stateCode" clearable placeholder="全部状态" style="width: 140px" @change="search">
            <el-option label="草稿" value="INWORK" />
            <el-option label="已发布" value="RELEASED" />
          </el-select>

          <el-button type="primary" @click="search">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </div>
      </div>
    </div>

    <!-- 列表 -->
    <div class="plm-card">
      <el-table :data="rows" v-loading="loading" stripe style="width: 100%" @row-dblclick="openEditor">
        <el-table-column label="父件编码" width="150">
          <template #default="{ row }">
            <a class="plm-link plm-cell-code" @click="openEditor(row)">{{ row.parentPartNumber }}</a>
          </template>
        </el-table-column>
        <el-table-column prop="parentPartName" label="父件名称" min-width="180" show-overflow-tooltip />
        <el-table-column label="大版本" width="82">
          <template #default="{ row }">
            <span class="plm-mono">{{ row.parentRevision || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="视图" width="140">
          <template #default="{ row }">
            {{ row.viewName }}
            <span class="plm-dim plm-mono">{{ row.viewCode }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="94">
          <template #default="{ row }">
            <el-tag size="small" :type="bomStateTagType(row.stateCode)" effect="light">
              {{ bomStateLabel(row.stateCode) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="nodeCount" label="直接行数" width="92" align="right" />
        <el-table-column prop="maxDepth" label="层深" width="72" align="right" />
        <el-table-column label="快照" width="90">
          <template #default="{ row }">
            <el-tag v-if="row.hasSnapshot" size="small" type="success" effect="plain">已建</el-tag>
            <span v-else class="plm-dim">—</span>
          </template>
        </el-table-column>
        <el-table-column label="发布时间" width="150">
          <template #default="{ row }">
            <span class="plm-dim">{{ row.publishedAt ? fmtTime(row.publishedAt) : '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="来源" width="110">
          <template #default="{ row }">
            <span class="plm-dim">{{ row.source || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button link size="small" @click="openEditor(row)">打开</el-button>
          </template>
        </el-table-column>

        <template #empty>
          <div class="plm-empty">
            <template v-if="query.keyword">
              没有父件编码/名称包含「{{ query.keyword }}」的 BOM。<br />
              <span class="plm-dim">注意：这里搜的是<b>父件</b>，不是结构自身。</span>
            </template>
            <template v-else>
              还没有任何 BOM 结构。<br />
              <span class="plm-dim">
                点右上角「新建 / 打开 BOM」为某个父件建第一棵树，或去
                <a class="plm-link" @click="router.push({ name: 'bom-import' })">BOM 导入</a>
                从 Excel 灌一棵进来。
              </span>
            </template>
          </div>
        </template>
      </el-table>

      <div style="display: flex; justify-content: flex-end; padding: 12px 16px; border-top: 1px solid var(--plm-border)">
        <el-pagination
          background
          layout="total, sizes, prev, pager, next, jumper"
          :total="total"
          :current-page="page.current"
          :page-size="page.size"
          :page-sizes="[10, 20, 50, 100]"
          @current-change="(p) => { page.current = p; load() }"
          @size-change="(s) => { page.size = s; page.current = 1; load() }"
        />
      </div>
    </div>

    <!-- 新建 / 打开 -->
    <el-dialog v-model="createVisible" title="新建 / 打开 BOM" width="560px" append-to-body>
      <el-form label-width="92px" @submit.prevent>
        <el-form-item label="父件" required>
          <PartPicker v-model="createForm.partId" @change="onPartChange" />
        </el-form-item>
        <el-form-item label="视图" required>
          <el-select v-model="createForm.viewCode" style="width: 100%">
            <el-option
              v-for="v in views.filter((x) => x.enabled && x.viewRole !== 'REFERENCE')"
              :key="v.viewCode"
              :label="`${v.name}（${v.viewCode}）`"
              :value="v.viewCode"
            />
          </el-select>
          <div class="plm-dim" style="margin-top: 4px">
            只列出可独立建结构的视图 —— 只读参考视图（REFERENCE）的定义就是"看别人"。
          </div>
        </el-form-item>
        <el-alert type="info" :closable="false" show-icon style="margin-top: 4px">
          <template #title>
            这个操作是<b>幂等</b>的：如果该父件在该视图下已有 BOM，会直接打开那一棵，不会新建第二棵。
          </template>
        </el-alert>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">打开</el-button>
      </template>
    </el-dialog>
  </div>
</template>
