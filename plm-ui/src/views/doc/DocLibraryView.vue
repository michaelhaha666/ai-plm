<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { docApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtSize, fmtTime, stateLabel, stateTagType } from '@/utils/labels'
import DocUploadDialog from './DocUploadDialog.vue'

/**
 * 图文档库：左目录树、右文档表。上传走 DocUploadDialog（上传 → 识别 → 预填 → 人确认）。
 */
const router = useRouter()
const folders = ref([])
const selectedFolder = ref(null)
const q = ref({ keyword: '', stateCode: '' })
const page = ref({ current: 1, size: 20 })
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const uploadVisible = ref(false)

/** Builds the folder tree from flat rows. */
const folderTree = computed(() => {
  const byId = new Map(folders.value.map((f) => [f.id, { ...f, children: [] }]))
  const roots = []
  byId.forEach((f) => (f.parentId && byId.has(f.parentId) ? byId.get(f.parentId).children.push(f) : roots.push(f)))
  return roots
})

async function loadFolders() {
  try {
    folders.value = await docApi.folders()
  } catch (e) {
    toastError(e)
  }
}

/** Loads one page with the current filters. */
async function load() {
  loading.value = true
  try {
    const r = await docApi.page({
      current: page.value.current,
      size: page.value.size,
      keyword: q.value.keyword || undefined,
      stateCode: q.value.stateCode || undefined,
      folderId: selectedFolder.value || undefined
    })
    rows.value = r.records || []
    total.value = r.total || 0
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function onFolderClick(node) {
  selectedFolder.value = selectedFolder.value === node.id ? null : node.id
  page.value.current = 1
  load()
}

async function createFolder() {
  const parent = folders.value.find((f) => f.id === selectedFolder.value)
  try {
    const { value } = await ElMessageBox.prompt(
      `${parent ? '在「' + parent.name + '」下' : '在顶层'}新建目录`, '新建目录', { inputPattern: /\S/, inputErrorMessage: '名称不能为空' })
    await docApi.createFolder(value.trim(), parent?.id || null)
    ElMessage.success('已创建')
    await loadFolders()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') toastError(e)
  }
}

function onCreated(d) {
  loadFolders()
  router.push({ name: 'doc-detail', params: { id: d.header.id } })
}

// 深链：?keyword=D000001（AI 检索回答里的文档编号链接走这里）。★ 必须 watch（docs/20 坑 12）
const route = useRoute()
watch(() => route.query.keyword, (v) => {
  if (!v) return
  q.value.keyword = String(v)
  page.value.current = 1
  load()
})

onMounted(async () => {
  if (route.query.keyword) q.value.keyword = String(route.query.keyword)
  await loadFolders()
  await load()
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">图文档库</h2>
        <PlmPageDesc>
          文件按内容去重存储；检出 = 建工作副本，旧版本的文件一个字节都不动。
          提交审核后冻结，发布后只能走变更单。上传时自动识别编码、类型与关联物料。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="uploadVisible = true">
        <el-icon style="margin-right: 4px"><Upload /></el-icon>上传文档
      </el-button>
    </div>

    <el-row :gutter="14">
      <el-col :span="5">
        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">目录</h3>
            <el-button size="small" @click="createFolder">新建</el-button>
          </div>
          <div class="plm-card-body">
            <el-tree :data="folderTree" node-key="id" default-expand-all :expand-on-click-node="false"
                     :props="{ label: 'name', children: 'children' }" @node-click="onFolderClick">
              <template #default="{ data }">
                <span :style="{ fontWeight: data.id === selectedFolder ? 600 : 400 }">{{ data.name }}</span>
                <span class="plm-dim" style="margin-left: 6px; font-size: 12px">{{ data.docCount }}</span>
              </template>
            </el-tree>
            <div v-if="selectedFolder" class="plm-dim" style="margin-top: 8px; font-size: 12px">再点一次取消筛选</div>
          </div>
        </div>
      </el-col>

      <el-col :span="19">
        <div class="plm-toolbar">
          <el-input v-model="q.keyword" placeholder="编号 / 名称" clearable style="width: 220px" @keyup.enter="load" />
          <el-select v-model="q.stateCode" placeholder="状态" clearable style="width: 120px" @change="load">
            <el-option v-for="s in ['INWORK', 'UNDER_REVIEW', 'RELEASED', 'ARCHIVED']" :key="s" :value="s"
                       :label="stateLabel(s)" />
          </el-select>
          <el-button @click="load">查询</el-button>
        </div>
        <el-table :data="rows" v-loading="loading" size="small" border stripe
                  @row-dblclick="(r) => router.push({ name: 'doc-detail', params: { id: r.id } })">
          <el-table-column label="编号" width="110">
            <template #default="{ row }">
              <el-button link type="primary" class="plm-mono"
                         @click="router.push({ name: 'doc-detail', params: { id: row.id } })">{{ row.docNumber }}</el-button>
            </template>
          </el-table-column>
          <el-table-column label="名称" prop="name" min-width="180" show-overflow-tooltip />
          <el-table-column label="类型" prop="typeName" width="90" />
          <el-table-column label="版本" width="70">
            <template #default="{ row }"><span class="plm-mono">{{ row.version }}</span></template>
          </el-table-column>
          <el-table-column label="状态" width="120">
            <template #default="{ row }">
              <el-tag size="small" :type="stateTagType(row.stateCode)">{{ row.stateName || stateLabel(row.stateCode) }}</el-tag>
              <el-tag v-if="row.checkedOut" size="small" type="warning" effect="plain" style="margin-left: 4px">检出</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="文件" min-width="180" show-overflow-tooltip>
            <template #default="{ row }">
              {{ row.fileName }} <span class="plm-dim">{{ fmtSize(row.fileSize) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="目录" prop="folderName" width="100" />
          <el-table-column label="更新" width="150">
            <template #default="{ row }">{{ fmtTime(row.updatedAt) }}</template>
          </el-table-column>
        </el-table>
        <el-pagination style="margin-top: 10px" layout="total, prev, pager, next" :total="total"
                       :current-page="page.current" :page-size="page.size"
                       @current-change="(p) => { page.current = p; load() }" />
      </el-col>
    </el-row>

    <DocUploadDialog v-model="uploadVisible" :folders="folders" :default-folder-id="selectedFolder"
                     @created="onCreated" />
  </div>
</template>
