<script setup>
import { ref, watch } from 'vue'
import { baselineApi, changeExtraApi } from '@/api'
import { toastError } from '@/api/request'

/** Baselines that a change refers to: the configuration before it, after it, or otherwise related. */
const props = defineProps({ changeId: { type: String, required: true } })
const ROLES = { BEFORE: '变更前', AFTER: '变更后', RELATED: '相关' }
const STATES = { DRAFT: '草稿', FROZEN: '已冻结', RELEASED: '已发布', OBSOLETE: '已作废' }
const list = ref([])
const options = ref([])
const form = ref({ baselineId: '', refRole: 'BEFORE' })
const busy = ref(false)

async function run(work) {
  busy.value = true
  try {
    list.value = (await work()) || []
    return true
  } catch (e) {
    toastError(e)
    return false
  } finally {
    busy.value = false
  }
}
async function search(keyword) {
  try {
    options.value = ((await baselineApi.list({ keyword: keyword || undefined })) || []).filter((b) => ['FROZEN', 'RELEASED'].includes(b.state)).slice(0, 50)
  } catch (e) {
    toastError(e)
  }
}
async function add() {
  if (await run(() => changeExtraApi.addBaseline(props.changeId, form.value))) form.value.baselineId = ''
}
async function remove(row) {
  await run(async () => {
    await changeExtraApi.removeBaseline(props.changeId, row.id)
    return changeExtraApi.baselines(props.changeId)
  })
}
watch(() => props.changeId, (id) => id && run(() => changeExtraApi.baselines(id)), { immediate: true })
</script>

<template>
  <div data-test="change-baselines">
    <h4>引用的基线（{{ list.length }}）</h4>
    <div class="bar">
      <el-select v-model="form.baselineId" filterable remote :remote-method="search" placeholder="搜索已冻结的基线" size="small" style="width: 280px" @visible-change="(v) => v && search('')"><el-option v-for="b in options" :key="b.id" :label="`${b.baselineCode} ${b.name}`" :value="b.id" /></el-select>
      <el-select v-model="form.refRole" size="small" style="width: 100px"><el-option v-for="(l, k) in ROLES" :key="k" :label="l" :value="k" /></el-select>
      <el-button size="small" :disabled="!form.baselineId" :loading="busy" @click="add">引用</el-button>
    </div>
    <el-table v-if="list.length" :data="list" size="small" border>
      <el-table-column label="关系" width="80"><template #default="{ row }">{{ ROLES[row.refRole] }}</template></el-table-column>
      <el-table-column label="基线" min-width="220"><template #default="{ row }"><router-link class="plm-link plm-mono" :to="{ path: '/bom/baseline', query: { id: row.baselineId } }">{{ row.baselineCode }}</router-link> {{ row.baselineName }}</template></el-table-column>
      <el-table-column label="状态" width="90"><template #default="{ row }">{{ STATES[row.baselineState] || row.baselineState }}</template></el-table-column>
      <el-table-column width="70"><template #default="{ row }"><el-button link type="danger" size="small" :loading="busy" @click="remove(row)">移除</el-button></template></el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.bar { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 8px; }
</style>
