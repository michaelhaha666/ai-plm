<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { alternateApi, partApi } from '@/api'
import { toastError } from '@/api/request'
import { ALTERNATE_SCOPE, ALTERNATE_TYPE, tagOf } from '@/utils/labels'

/**
 * 替代料管理（P2+，管理面）。
 *
 * <p>与 BOM 编辑器里那组"这一行还能用什么"的分工：
 *      那边是<b>使用面</b>（行级，一次一行），这里是<b>管理面</b>（按物料组织，带方向与当量）。
 *      两边写入口只有一个（同一个 Service），避免"从两个地方改同一张表"那种必然发散的实现。
 *
 * <p>★★ <b>list 与 candidates 是两个不同的东西，不要合并</b>：
 *      list = 全部关系（含已停用的），candidates = 现在<b>能用</b>的。
 *      停用一条替代是常态（"这批旧货用完前先别用新料"），
 *      停用的关系要<b>留在台账上</b>（当量值是有意义的、以后还要恢复），
 *      只是不该出现在"能不能领"的候选项里。
 *
 * <p>★★ <b>方向由服务端判</b>（sourcePartId）。
 *      存储上把一颗替代关系存成有序对 (low, high) 是为了去重，
 *      代价是丢掉了"谁是旧料"这个方向信息 ——
 *      于是单向替代（SUBSTITUTE / UPGRADE）反着查也会"能替代"，
 *      后果是把已停产的旧料领回产线，而台账上只显示"用了替代料"。
 *      前端<b>绝不</b>靠两个 id 的大小猜方向：那个猜测是随机的。
 *
 * <p>★ 当量 alternateQuantity = 1 个旧料 = 几个新料，缺省 1。
 */
const partId = ref('')
const rows = ref([])
const candidates = ref([])
const loading = ref(false)
const options = ref([])
const keyword = ref('')

const form = ref(blank())
function blank() {
  return { oldPartId: '', newPartId: '', alternateType: 'EQUIVALENT', alternateQuantity: 1, remark: '' }
}
const saving = ref(false)

const bidirectionalTypes = new Set(['EQUIVALENT'])

async function searchParts() {
  const page = await partApi.page({ current: 1, size: 20, keyword: keyword.value || '' })
  options.value = page?.records || page?.list || []
}

/** Loads all relations and those usable in the current direction; the difference is shown as disabled. */
async function load() {
  if (!partId.value) { rows.value = []; candidates.value = []; return }
  loading.value = true
  try {
    const [all, use] = await Promise.all([
      alternateApi.list(partId.value),
      alternateApi.candidates(partId.value)
    ])
    rows.value = all || []
    candidates.value = use || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function submit() {
  const f = form.value
  if (!f.oldPartId || !f.newPartId) {
    ElMessage.warning('必须指定原物料与替代物料')
    return
  }
  if (f.oldPartId === f.newPartId) {
    // 后端也会拒（40023）；这里提前拦，是为了给出"为什么"而不是一个错误码
    ElMessage.warning('一颗物料不能是自己替代自己')
    return
  }
  saving.value = true
  try {
    await alternateApi.save({
      newPartId: f.newPartId,
      oldPartId: f.oldPartId,
      alternateType: f.alternateType,
      alternateQuantity: f.alternateQuantity || 1,
      remark: f.remark || null
    })
    ElMessage.success('已保存')
    form.value = blank()
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

async function setEnabled(row, enabled) {
  try {
    await alternateApi.setEnabled(row.id, enabled)
    ElMessage.success(enabled ? '已启用' : '已停用（关系与当量仍保留在台账上）')
    await load()
  } catch (e) {
    toastError(e)
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      `删除与「${row.otherPartNumber} ${row.otherPartName || ''}」的替代关系？停用就够了的话别删 —— 删了当量就没了。`,
      '删除替代关系', { type: 'warning' }
    )
  } catch { return }
  try {
    await alternateApi.remove(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    toastError(e)
  }
}

/** Relations the server considers usable for this part. */
const usableIds = computed(() => new Set(candidates.value.map((c) => c.id)))

/** 单向替代时标出"这条在当下这个方向能不能用" —— 判断来自服务端，不是本地猜的 */
function directionTag(row) {
  if (bidirectionalTypes.has(row.alternateType)) return { label: '双向', type: 'success' }
  if (row.sourcePartId == null) return { label: '方向未知', type: 'warning' }
  return String(row.sourcePartId) === String(partId.value)
    ? { label: '从这颗可用（它是旧料）', type: 'success' }
    : { label: '反向不可用（这颗是新料）', type: 'danger' }
}

onMounted(searchParts)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">替代料管理</h2>
        <PlmPageDesc>
          按物料组织替代关系（全局 + 成组），带<b>方向与当量</b>。
          BOM 编辑器里那组是"这一行还能用什么"（行级、使用面），两者写入口只有一个。
        </PlmPageDesc>
      </div>
      <el-button :loading="loading" :disabled="!partId" @click="load">刷新</el-button>
    </div>

    <div class="toolbar">
      <el-input v-model="keyword" placeholder="物料编码 / 名称关键字" style="width: 260px"
                @keyup.enter="searchParts" />
      <el-button @click="searchParts">搜索物料</el-button>
      <el-select v-model="partId" filterable placeholder="选择物料" style="width: 300px" @change="load">
        <el-option v-for="p in options" :key="String(p.id)"
                   :label="`${p.partNumber} ${p.name}`" :value="String(p.id)" />
      </el-select>
    </div>

    <el-alert type="info" :closable="false" class="mb12">
      <template #title>
        <b>list</b> 是全部关系（含停用），<b>candidates</b> 是现在能用的 ——
        两者不能合并：停用是常态（"这批旧货用完前先别用新料"），
        但停用的关系要留在台账上（当量以后还要用）。
      </template>
    </el-alert>

    <el-card v-if="partId" shadow="never" class="mb12">
      <template #header><span>新增替代关系</span></template>
      <el-form inline size="small">
        <el-form-item label="原物料（旧）">
          <el-select v-model="form.oldPartId" filterable style="width: 240px">
            <el-option v-for="p in options" :key="String(p.id)"
                       :label="`${p.partNumber} ${p.name}`" :value="String(p.id)" />
          </el-select>
        </el-form-item>
        <el-form-item label="替代物料（新）">
          <el-select v-model="form.newPartId" filterable style="width: 240px">
            <el-option v-for="p in options" :key="String(p.id)"
                       :label="`${p.partNumber} ${p.name}`" :value="String(p.id)" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="form.alternateType" style="width: 180px">
            <el-option v-for="(v, k) in ALTERNATE_TYPE" :key="k" :label="v" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item label="当量">
          <el-input-number v-model="form.alternateQuantity" :min="0.001" :step="1" :precision="3" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" style="width: 200px" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
        </el-form-item>
      </el-form>
      <p class="muted">
        当量 = 1 个原物料换成几个替代物料（缺省 1）。
        「替代 / 升级替代」是<b>单向</b>的：只有"旧 → 新"成立，反着用会把已停产的旧料领回产线。
      </p>
    </el-card>

    <el-table v-if="partId" :data="rows" v-loading="loading" border size="small">
      <el-table-column prop="otherPartNumber" label="另一方物料" width="160" />
      <el-table-column prop="otherPartName" label="名称" min-width="180" />
      <el-table-column label="类型" width="160">
        <template #default="{ row }">
          <span>{{ ALTERNATE_TYPE[row.alternateType] || row.alternateType }}</span>
          <el-tag size="small" class="ml6" :type="row.bidirectional ? 'success' : 'warning'">
            {{ row.bidirectional ? '双向' : '单向' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="方向" width="190">
        <template #default="{ row }">
          <el-tag :type="directionTag(row).type" size="small">{{ directionTag(row).label }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="alternateQuantity" label="当量" width="80" align="center" />
      <el-table-column label="范围" width="90" align="center">
        <template #default="{ row }">
          {{ ALTERNATE_SCOPE[row.scope] || row.scope }}
          <span v-if="row.groupCode" class="muted"> · {{ row.groupCode }}</span>
        </template>
      </el-table-column>
      <el-table-column label="启用" width="90" align="center">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
            {{ row.enabled ? '在用' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="现在能用" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="usableIds.has(row.id) ? 'success' : 'info'" size="small">
            {{ usableIds.has(row.id) ? '能' : '不能' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="remark" label="备注" min-width="160" />
      <el-table-column label="操作" width="160" align="center">
        <template #default="{ row }">
          <el-button link size="small" @click="setEnabled(row, !row.enabled)">
            {{ row.enabled ? '停用' : '启用' }}
          </el-button>
          <el-button link type="danger" size="small" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-empty v-else description="先在上面选一颗物料" />
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.page__head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; }
.muted { color: var(--plm-text-3); font-size: 12px; }
.mb12 { margin-bottom: 12px; }
.ml6 { margin-left: 6px; }
.toolbar { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; margin-bottom: 12px; }
</style>
