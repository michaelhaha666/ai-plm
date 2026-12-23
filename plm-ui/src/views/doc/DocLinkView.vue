<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { docApi, partApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'

/**
 * 文档-物料关联（批量）+ 文档间引用。
 *
 * ★★ **批量关联必须把"跳过数"显示出来**：一次勾 40 个物料、其中 3 个已经关联过，
 *   如果只回一句"已保存"，用户会以为 40 条都生效了 ——
 *   而"看起来成功、其实没做"是这类操作最坏的失败方式。
 *
 * ★ **文档间引用和文档-物料关联是两种东西**：那条是"文档描述哪个物料"，
 *   这条是"这份图纸用到了哪份图纸"（装配图引零件图、借用件引原图）。
 *   两个方向都要能给：只看"我引用了谁"回答不了"改这份图会影响谁"。
 */
const docKeyword = ref('')
const docHits = ref([])
const docId = ref('')
const links = ref([])
const linksLoading = ref(false)

const partKeyword = ref('')
const partHits = ref([])
const selected = ref([])
const linkType = ref('DESCRIBES')
const linking = ref(false)
const lastResult = ref(null)

const refs = ref(null)
const refTargetKeyword = ref('')
const refTargetHits = ref([])
const refTargetId = ref('')
const refPinned = ref(false)
const addingRef = ref(false)

async function searchDocs() {
  if (!docKeyword.value.trim()) return
  try {
    docHits.value = (await docApi.page({ keyword: docKeyword.value.trim(), current: 1, size: 20 }))?.records || []
  } catch (e) {
    toastError(e)
  }
}

async function pickDoc(row) {
  docId.value = row.id
  await Promise.all([loadLinks(), loadRefs()])
}

async function loadLinks() {
  if (!docId.value) return
  linksLoading.value = true
  try {
    const d = await docApi.detail(docId.value)
    links.value = d?.links || []
  } catch (e) {
    toastError(e)
  } finally {
    linksLoading.value = false
  }
}

async function searchParts() {
  try {
    const r = await partApi.page({ keyword: partKeyword.value.trim() || undefined, current: 1, size: 20 })
    partHits.value = r?.records || []
  } catch (e) {
    toastError(e)
  }
}

/** Links the selected parts in one request. Existing links are skipped and reported. */
async function linkSelected() {
  if (!docId.value) return ElMessage.warning('先选一份文档')
  if (!selected.value.length) return ElMessage.warning('先勾选要关联的物料')
  linking.value = true
  try {
    const r = await docApi.linkBatch(docId.value, selected.value.map((p) => p.id), linkType.value)
    lastResult.value = r
    if (r?.skipped) {
      ElMessage.warning(`关联 ${r.linked} 条，跳过 ${r.skipped} 条（已经关联过）`)
    } else {
      ElMessage.success(`已关联 ${r?.linked ?? 0} 个物料`)
    }
    selected.value = []
    await loadLinks()
  } catch (e) {
    toastError(e)
  } finally {
    linking.value = false
  }
}

async function unlinkSelected() {
  if (!selectedLinks.value.length) return
  try {
    await ElMessageBox.confirm(`解除 ${selectedLinks.value.length} 条关联？`, '批量解除', { type: 'warning' })
  } catch {
    return
  }
  try {
    const n = await docApi.unlinkBatch(selectedLinks.value)
    ElMessage.success(`已解除 ${n} 条`)
    await loadLinks()
  } catch (e) {
    toastError(e)
  }
}

const selectedLinks = ref([])

async function loadRefs() {
  if (!docId.value) return
  try {
    refs.value = await docApi.refs(docId.value)
  } catch (e) {
    toastError(e)
  }
}

async function searchRefTargets() {
  try {
    const r = await docApi.page({ keyword: refTargetKeyword.value.trim() || undefined, current: 1, size: 20 })
    refTargetHits.value = (r?.records || []).filter((d) => d.id !== docId.value)
  } catch (e) {
    toastError(e)
  }
}

async function addRef() {
  if (!refTargetId.value) return ElMessage.warning('先选被引用的一份文档')
  addingRef.value = true
  try {
    await docApi.addRef(docId.value, {
      referencesDocId: refTargetId.value,
      referencesRevisionId: null,
      referenceType: 'DEPENDENCY'
    })
    ElMessage.success('引用已建立')
    refTargetId.value = ''
    await loadRefs()
  } catch (e) {
    toastError(e)
  } finally {
    addingRef.value = false
  }
}

async function removeRef(row) {
  // ★ 解除引用是写操作（改另一份图纸的引用关系），必须二次确认 ——
  //   走查规则 C1 就是专门盯"会落库且没有确认框"的按钮。
  try {
    await ElMessageBox.confirm(`解除对 ${row.referencesDocNumber} 的引用？`, '解除引用', { type: 'warning' })
  } catch {
    return
  }
  try {
    await docApi.removeRef(row.id)
    ElMessage.success('引用已解除')
    await loadRefs()
  } catch (e) {
    toastError(e)
  }
}

onMounted(searchParts)
</script>

<template>
  <div class="plm-page">
    <PageHeader title="文档-物料关联" subtitle="一份文档批量关联多个物料，以及文档之间（图纸引用图纸）的引用关系。">
      <template #help>
        单向关联挂在物料大版本上：物料升版不自动跟随，会标出来等你确认 ——
        这是刻意的，自动跟随会让"当年的图纸对应哪一版物料"变成答不上来的问题。
        文档间引用挂在文档版本上，可钉死在被引用文档的某一版（借用件就该钉死）。
      </template>
    </PageHeader>

    <el-row :gutter="16">
      <el-col :xs="24" :lg="10">
        <SectionCard title="选一份文档" data-test="doclink-pick">
          <div class="row">
            <el-input v-model="docKeyword" placeholder="文档号 / 名称关键字" @keyup.enter="searchDocs" />
            <el-button @click="searchDocs">查</el-button>
          </div>
          <el-table :data="docHits" size="small" border max-height="220" highlight-current-row
                    @current-change="pickDoc">
            <el-table-column prop="docNumber" label="文档号" min-width="110" />
            <el-table-column prop="name" label="名称" min-width="140" show-overflow-tooltip />
            <template #empty><EmptyState title="输入关键字查询" hint="也可以先查一个物料看它的相关文档" /></template>
          </el-table>
        </SectionCard>

        <SectionCard v-if="docId" title="文档间引用" data-test="doclink-refs">
          <div class="row">
            <el-input v-model="refTargetKeyword" placeholder="被引用文档关键字" @keyup.enter="searchRefTargets" />
            <el-button @click="searchRefTargets">查</el-button>
          </div>
          <el-select v-model="refTargetId" placeholder="选择被引用的文档" filterable style="width: 100%; margin-bottom: 8px">
            <el-option v-for="d in refTargetHits" :key="d.id" :label="`${d.docNumber} ${d.name || ''}`" :value="d.id" />
          </el-select>
          <el-button type="primary" :loading="addingRef" @click="addRef">建立引用</el-button>

          <div class="sub">本图引用了谁（{{ refs?.outgoing?.length || 0 }}）</div>
          <el-table :data="refs?.outgoing || []" size="small" border>
            <el-table-column prop="referencesDocNumber" label="文档号" min-width="110" />
            <el-table-column label="钉死版本" width="90">
              <template #default="{ row }">{{ row.pinned ? row.referencesRevisionLabel : '跟随最新' }}</template>
            </el-table-column>
            <el-table-column label="操作" width="70" align="center">
              <template #default="{ row }"><el-button link type="danger" @click="removeRef(row)">解除</el-button></template>
            </el-table-column>
            <template #empty><EmptyState title="还没有引用别的文档" /></template>
          </el-table>

          <div class="sub">谁引用了本图（{{ refs?.incoming?.length || 0 }}）—— 改这份图会影响谁</div>
          <el-table :data="refs?.incoming || []" size="small" border>
            <el-table-column prop="referencesDocNumber" label="文档号" min-width="110" />
            <el-table-column prop="referenceType" label="类型" width="110" />
            <template #empty><EmptyState title="还没有别的文档引用它" /></template>
          </el-table>
        </SectionCard>
      </el-col>

      <el-col :xs="24" :lg="14" class="side">
        <SectionCard title="批量关联物料" data-test="doclink-batch">
          <template #extra>
            <el-select v-model="linkType" size="small" style="width: 130px">
              <el-option label="描述 DESCRIBES" value="DESCRIBES" />
              <el-option label="参考 REFERENCE" value="REFERENCE" />
            </el-select>
          </template>
          <div class="row">
            <el-input v-model="partKeyword" placeholder="物料编码 / 名称关键字" @keyup.enter="searchParts" />
            <el-button @click="searchParts">查</el-button>
            <el-button type="primary" :loading="linking" :disabled="!docId" @click="linkSelected">
              关联勾选的 {{ selected.length }} 个
            </el-button>
          </div>
          <el-alert v-if="!docId" type="info" :closable="false" title="先在左边选一份文档" />
          <el-alert v-if="lastResult && lastResult.skipped" type="warning" :closable="false" class="mb8"
                    :title="`跳过 ${lastResult.skipped} 条（已经关联过，不重复建）`" />
          <el-table :data="partHits" size="small" border max-height="300" row-key="id"
                    @selection-change="(v) => (selected = v)">
            <el-table-column type="selection" width="42" />
            <el-table-column prop="partNumber" label="编码" min-width="120" />
            <el-table-column prop="name" label="名称" min-width="140" show-overflow-tooltip />
            <template #empty><EmptyState title="输入关键字查物料" hint="支持编码与名称模糊匹配" /></template>
          </el-table>
        </SectionCard>

        <SectionCard v-if="docId" title="当前已关联" data-test="doclink-current">
          <template #extra>
            <el-button size="small" type="danger" plain :disabled="!selectedLinks.length" @click="unlinkSelected">
              解除勾选
            </el-button>
          </template>
          <el-table :data="links" size="small" border v-loading="linksLoading" row-key="id"
                    @selection-change="(v) => (selectedLinks = v)">
            <el-table-column type="selection" width="42" />
            <el-table-column prop="partNumber" label="物料编码" min-width="120" />
            <el-table-column prop="partName" label="名称" min-width="130" show-overflow-tooltip />
            <el-table-column prop="linkedPartRevision" label="版本" width="70" />
            <el-table-column prop="linkType" label="类型" width="100" />
            <template #empty><EmptyState title="这份文档还没有关联物料" /></template>
          </el-table>
        </SectionCard>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.row { display: flex; gap: 8px; align-items: center; margin-bottom: 8px; flex-wrap: wrap; }
.sub { margin: 10px 0 6px; font-size: 12px; color: var(--plm-text-3); }
.mb8 { margin-bottom: 8px; }
@media (max-width: 1199px) { .side { margin-top: var(--plm-space-4); } }
</style>
