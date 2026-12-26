<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { processResourceApi } from '@/api'
import { toastError } from '@/api/request'
import SectionCard from '@/components/SectionCard.vue'

/** Resources needed by the operations of a route, with a check of whether they can be used today. */
const props = defineProps({
  routeId: { type: String, required: true },
  operations: { type: Array, default: () => [] },
  editable: { type: Boolean, default: false }
})
const list = ref([])
const form = ref({ operationId: '', resourceId: '', quantity: 1 })
const options = ref([])
const busy = ref(false)
const problems = computed(() => list.value.filter((r) => r.problem).length)

async function run(work) {
  busy.value = true
  try {
    list.value = await work()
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
    options.value = (await processResourceApi.page({ keyword: keyword || undefined, size: 30 })).records
  } catch {
    options.value = []
  }
}
async function add() {
  if (!form.value.operationId || !form.value.resourceId) {
    ElMessage.warning('请选择工序和资源')
    return
  }
  if (await run(() => processResourceApi.bind(form.value.operationId, { resourceId: form.value.resourceId, quantity: form.value.quantity }))) form.value.resourceId = ''
}
watch(() => props.routeId, (id) => id && run(() => processResourceApi.ofRoute(id)), { immediate: true })
</script>

<template>
  <SectionCard title="工艺资源与工装" :tag="list.length" data-test="op-resources">
    <el-alert v-if="problems" type="warning" show-icon :closable="false" style="margin-bottom: 8px" :title="`有 ${problems} 项资源现在不能用`" />
    <div v-if="editable" class="bar">
      <el-select v-model="form.operationId" placeholder="工序" style="width: 180px" data-test="opres-op"><el-option v-for="o in operations" :key="o.id" :label="`${o.opNo} ${o.opName}`" :value="String(o.id)" /></el-select>
      <el-select v-model="form.resourceId" filterable remote :remote-method="search" placeholder="搜索资源" style="width: 260px" @visible-change="(v) => v && search('')"><el-option v-for="r in options" :key="r.id" :label="`${r.resourceCode} ${r.name}`" :value="r.id" /></el-select>
      <el-input-number v-model="form.quantity" :min="1" :precision="0" style="width: 110px" />
      <el-button :loading="busy" @click="add">绑定</el-button>
    </div>
    <el-table :data="list" size="small" empty-text="还没有绑定资源">
      <el-table-column label="工序" min-width="130"><template #default="{ row }">{{ row.opNo }} {{ row.opName }}</template></el-table-column>
      <el-table-column label="资源" min-width="180"><template #default="{ row }"><span class="plm-mono">{{ row.resourceCode }}</span> {{ row.name }}</template></el-table-column>
      <el-table-column prop="spec" label="规格" min-width="110" />
      <el-table-column label="需要 / 现有" width="100"><template #default="{ row }">{{ row.quantity }} / {{ row.onHand }}</template></el-table-column>
      <el-table-column label="可用性" min-width="150"><template #default="{ row }"><el-tag size="small" :type="row.problem ? 'danger' : 'success'">{{ row.problem || '可用' }}</el-tag></template></el-table-column>
      <el-table-column v-if="editable" width="70"><template #default="{ row }"><el-button link type="danger" size="small" @click="run(() => processResourceApi.unbind(row.id))">解绑</el-button></template></el-table-column>
    </el-table>
  </SectionCard>
</template>

<style scoped>
.bar { display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 8px; }
</style>
