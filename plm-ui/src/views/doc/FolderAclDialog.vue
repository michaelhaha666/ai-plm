<script setup>
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { docFolderApi } from '@/api'
import { toastError } from '@/api/request'

/** Rights on a folder. They apply to all folders and documents below it and only ever add to those of the role. */
const props = defineProps({ modelValue: { type: Boolean, default: false }, folder: { type: Object, default: null } })
const emit = defineEmits(['update:modelValue'])
const BITS = [[1, '查看'], [2, '修改'], [4, '删除'], [8, '检出'], [16, '改状态'], [64, '升版'], [128, '新建'], [32, '管理权限']]
const TYPES = { USER: '用户', ROLE: '角色', ORG: '组织' }
const own = ref([])
const inherited = ref([])
const grantees = ref([])
const adding = ref('')
const busy = ref(false)

function show(rows) {
  own.value = rows.filter((r) => !r.inheritedFrom).map((r) => ({ ...r, bits: BITS.filter(([b]) => Number(r.permBits) & b).map(([b]) => b) }))
  inherited.value = rows.filter((r) => r.inheritedFrom)
}
watch(() => props.modelValue, async (open) => {
  if (!open) return
  own.value = []
  inherited.value = []
  try {
    const [rows, people] = await Promise.all([docFolderApi.acl(props.folder.id), docFolderApi.grantees(props.folder.id)])
    show(rows)
    grantees.value = people
  } catch (e) {
    toastError(e)
    emit('update:modelValue', false)
  }
})
function add(key) {
  const g = grantees.value.find((x) => `${x.type}:${x.id}` === key)
  adding.value = ''
  if (g && !own.value.some((r) => r.granteeType === g.type && r.granteeId === g.id)) own.value.push({ granteeType: g.type, granteeId: g.id, granteeName: g.name, bits: [1] })
}
async function save() {
  busy.value = true
  try {
    show(await docFolderApi.saveAcl(props.folder.id, own.value.map((r) => ({ granteeType: r.granteeType, granteeId: r.granteeId, permBits: r.bits.reduce((a, b) => a | b, 0) }))))
    ElMessage.success('已保存')
    emit('update:modelValue', false)
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = false
  }
}
const names = (bits) => BITS.filter(([b]) => Number(bits) & b).map(([, l]) => l).join('、')
</script>

<template>
  <el-dialog :model-value="modelValue" :title="`目录权限：${folder?.name || ''}`" width="820px" data-test="folder-acl" @update:model-value="(v) => emit('update:modelValue', v)">
    <p class="plm-dim">这里的权限对本目录、所有下级目录和其中的文档都有效。它只会在角色权限之上增加，不能用来收回角色已有的权限。文档密级照常检查。</p>
    <el-table :data="own" size="small" border empty-text="本目录没有单独授权">
      <el-table-column label="授权给" width="180"><template #default="{ row }">{{ TYPES[row.granteeType] }}：{{ row.granteeName }}</template></el-table-column>
      <el-table-column label="权限"><template #default="{ row }"><el-checkbox-group v-model="row.bits" size="small"><el-checkbox v-for="[b, l] in BITS" :key="b" :value="b">{{ l }}</el-checkbox></el-checkbox-group></template></el-table-column>
      <el-table-column width="70"><template #default="{ $index }"><el-button link type="danger" size="small" @click="own.splice($index, 1)">移除</el-button></template></el-table-column>
    </el-table>
    <el-select v-model="adding" filterable placeholder="添加用户、角色或组织" style="width: 280px; margin-top: 8px" @change="add"><el-option v-for="g in grantees" :key="g.type + g.id" :label="`${TYPES[g.type]}：${g.name}`" :value="`${g.type}:${g.id}`" /></el-select>
    <template v-if="inherited.length"><h4>从上级目录继承</h4><p v-for="(r, i) in inherited" :key="i">{{ TYPES[r.granteeType] }}：{{ r.granteeName }}　{{ names(r.permBits) }}　<span class="plm-dim">来自「{{ r.inheritedFrom }}」</span></p></template>
    <template #footer><el-button @click="emit('update:modelValue', false)">取消</el-button><el-button type="primary" :loading="busy" @click="save">保存</el-button></template>
  </el-dialog>
</template>
