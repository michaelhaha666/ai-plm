<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { docSearchApi, metaApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import StatusTag from '@/components/StatusTag.vue'
import { fmtTime } from '@/utils/labels'

/** Search in the contents of documents. Hits only contain documents that the reader may open. */
const query = reactive({ q: '', category: '', state: '', contentOnly: false, current: 1, size: 20 })
const result = ref(null)
const status = ref(null)
const categories = ref([])
const loading = ref(false)

async function search(page = 1) {
  if (!query.q.trim()) {
    ElMessage.warning('请输入要找的内容')
    return
  }
  query.current = page
  loading.value = true
  try {
    result.value = await docSearchApi.search({ ...query, q: query.q.trim(), category: query.category || undefined, state: query.state || undefined })
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function loadStatus() {
  try {
    status.value = await docSearchApi.status()
  } catch {
    status.value = null // only a line of information; the search works without it
  }
}

async function rebuild() {
  try {
    await ElMessageBox.confirm('会重新读取所有文档的正文，后台分批进行，期间搜索结果可能不全。', '重建索引', { type: 'warning' })
  } catch {
    return
  }
  try {
    status.value = await docSearchApi.rebuild()
    ElMessage.success('已开始重建')
  } catch (e) {
    toastError(e)
  }
}

/** Splits a snippet at the search terms, so that they can be marked without using HTML from a document. */
const pattern = computed(() => {
  const terms = (result.value?.terms || []).filter(Boolean).map((t) => t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
  return terms.length ? new RegExp(`(${terms.join('|')})`, 'gi') : null
})
const pieces = (text) => (pattern.value ? String(text).split(pattern.value) : [text])
const isTerm = (i) => i % 2 === 1

onMounted(async () => {
  loadStatus()
  try {
    categories.value = (await metaApi.dicts('DOC_CATEGORY')) || []
  } catch {
    categories.value = []
  }
})
</script>

<template>
  <div class="plm-page" data-test="fulltext">
    <PageHeader title="全文检索" subtitle="按编号、名称和文件正文查找文档，只显示你有权打开的。">
      <template #actions><el-button @click="rebuild">重建索引</el-button></template>
    </PageHeader>
    <div class="bar">
      <el-input v-model="query.q" placeholder="多个词用空格隔开，要同时出现" clearable style="width: 360px" data-test="ft-q" @keyup.enter="search()" />
      <el-select v-model="query.category" clearable placeholder="文档类别" style="width: 150px">
        <el-option v-for="c in categories" :key="c.dictCode" :label="c.dictLabel" :value="c.dictCode" />
      </el-select>
      <el-select v-model="query.state" clearable placeholder="状态" style="width: 120px">
        <el-option label="工作中" value="INWORK" /><el-option label="审核中" value="UNDER_REVIEW" />
        <el-option label="已发布" value="RELEASED" /><el-option label="已归档" value="ARCHIVED" />
      </el-select>
      <el-checkbox v-model="query.contentOnly">只查正文</el-checkbox>
      <el-button type="primary" :loading="loading" data-test="ft-go" @click="search()">搜索</el-button>
    </div>
    <p v-if="status" class="plm-dim">
      共 {{ status.documents }} 份文档：{{ status.indexed }} 份正文可搜，{{ status.noText }} 份没有文字（如扫描件），{{ status.unsupported }} 份格式不支持，{{ status.failed }} 份读取失败，{{ status.pending }} 份排队中。
      支持 PDF、Word、Excel、PowerPoint（新格式）和文本文件。
    </p>
    <div v-loading="loading">
      <p v-if="result">找到 {{ result.total }} 份</p>
      <div v-for="h in result?.hits || []" :key="h.id" class="hit">
        <div>
          <router-link class="plm-link" :to="`/doc/${h.id}`"><span class="plm-mono">{{ h.docNumber }}</span> {{ h.name }}</router-link>
          <span class="plm-dim" style="margin: 0 8px">版本 {{ h.revision }}</span><StatusTag domain="lifecycle" :code="h.stateCode" />
          <span class="plm-dim" style="margin-left: 8px">{{ fmtTime(h.updatedAt) }} · 命中 {{ h.matchedIn.join('、') }}</span>
        </div>
        <p v-for="(s, i) in h.snippets" :key="i" class="snippet"><template v-for="(p, j) in pieces(s)" :key="j"><mark v-if="isTerm(j)">{{ p }}</mark><template v-else>{{ p }}</template></template></p>
      </div>
      <el-pagination v-if="result && result.total > query.size" :current-page="query.current" :page-size="query.size" :total="result.total"
                     layout="total, prev, pager, next" @current-change="search" />
    </div>
  </div>
</template>

<style scoped>
.bar { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin-bottom: 8px; }
.hit { padding: 10px 0; border-bottom: 1px solid var(--plm-border); }
.snippet { margin: 4px 0 0; color: var(--plm-text-2); line-height: 1.7; }
mark { background: var(--el-color-warning-light-7); color: inherit; padding: 0 1px; }
</style>
