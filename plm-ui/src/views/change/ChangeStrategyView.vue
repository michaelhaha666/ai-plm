<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { changeApi, dictAdminApi, adminApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'

/**
 * 变更策略配置页。
 *
 * ★★ **这一页真正的价值是"把两份清单并排"**：字典里写了哪些策略、代码里谁实现了它。
 *   这两份清单本来就会不一致，而且<b>不一致时系统不报错</b> ——
 *   要等执行到那一项才抛"未注册的策略"，在那之前下拉框照常显示、评估照常提交。
 *   所以缺口必须在配置页上直接列出来，而不是等执行时才发现。
 *
 * ★ **加一种策略 = 字典加一行 + 注册一个执行器**，不改表、不改流程代码（UC-CHG-07 AC-6）。
 *   所以"字典里加一行"这个动作要在页面上给出警告：只加字典不加执行器，等于埋一颗执行时才炸的雷。
 */
const rows = ref([])
const capability = ref(null)
const loading = ref(false)
const saving = ref('')
const creating = ref(false)
const form = ref({ dictCode: '', dictLabel: '' })

async function load() {
  loading.value = true
  try {
    rows.value = (await changeApi.strategies()) || []
    const caps = (await adminApi.capabilities()) || []
    capability.value = caps.find((c) => c.capCode === 'CHG_STRATEGY_EXPIRE') || null
    gaps.value = rows.value.filter((r) => !r.implemented)
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

/** Strategies are dictionary entries, so switching one means updating its entry. */
async function toggleDict(row, enabled) {
  if (!row.dictId) return
  saving.value = row.code
  try {
    await dictAdminApi.update(row.dictId, { dictLabel: row.label, enabled })
    ElMessage.success(`${row.code} 已${enabled ? '启用' : '停用'}`)
    await load()
  } catch (e) {
    toastError(e)
    await load()
  } finally {
    saving.value = ''
  }
}

async function rename(row) {
  if (!row.dictId) return
  const { value } = await ElMessageBox.prompt('策略名称', '改名', { inputValue: row.label })
    .catch(() => ({ value: null }))
  if (!value) return
  try {
    await dictAdminApi.update(row.dictId, { dictLabel: value, enabled: row.enabled })
    ElMessage.success('已改名')
    await load()
  } catch (e) {
    toastError(e)
  }
}

/** Adds a dictionary entry. A strategy without code behind it is listed as "not implemented". */
async function create() {
  if (!form.value.dictCode.trim()) return ElMessage.warning('先填策略码')
  creating.value = true
  try {
    await dictAdminApi.create({
      dictType: 'CHANGE_IMPACT_STRATEGY',
      dictCode: form.value.dictCode.trim().toUpperCase(),
      dictLabel: form.value.dictLabel.trim() || form.value.dictCode.trim().toUpperCase(),
      enabled: false
    })
    // ★ 新建即停用：还没有执行器的时候启用它，等执行到那一项才炸
    ElMessage.warning('已新增，但默认停用 —— 必须先注册对应的执行器（ImpactStrategy 实现类）再启用')
    form.value = { dictCode: '', dictLabel: '' }
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    creating.value = false
  }
}

async function toggleCapability() {
  if (!capability.value) return
  try {
    await adminApi.toggleCapability(capability.value.capCode, !capability.value.enabled)
    ElMessage.success('能力开关已更新')
    await load()
  } catch (e) {
    toastError(e)
  }
}

const gaps = ref([])
function refreshGaps() {
  gaps.value = rows.value.filter((r) => !r.implemented)
}
onMounted(async () => { await load(); refreshGaps() })
</script>

<template>
  <div class="plm-page" v-loading="loading">
    <PageHeader title="变更策略" subtitle="影响项处置策略：升版 / 失效 / 变号 / 不处理。策略是数据，不是代码里的 if-else。">
      <template #help>
        加一种策略 = 字典加一行 + 注册一个 ImpactStrategy 实现类，不改表、不改流程代码。
        这里把「字典里写了哪些」与「代码里谁实现了它」并排放 —— 两份清单不一致时系统不报错，
        要等执行到那一项才抛"未注册的策略"，所以缺口必须在页面上直接看见。
      </template>
    </PageHeader>

    <el-alert v-if="gaps.length" type="error" :closable="false" show-icon class="mb12"
              :title="`有 ${gaps.length} 条策略没有对应的执行器`"
              :description="`${gaps.map((g) => g.code).join('、')} —— 字典里有、代码里没有。执行到这些项时会直接抛错，而不是静默跳过（静默跳过会让人以为执行了）。`" />

    <el-row :gutter="16">
      <el-col :xs="24" :lg="16">
        <SectionCard title="策略清单" data-test="chgstrat-list">
          <el-table :data="rows" size="small" border>
            <el-table-column prop="code" label="策略码" min-width="120" />
            <el-table-column prop="label" label="名称" min-width="140" show-overflow-tooltip />
            <el-table-column label="启用" width="80" align="center">
              <template #default="{ row }">
                <el-switch v-if="row.dictId" :model-value="row.enabled" :loading="saving === row.code"
                           @change="(v) => toggleDict(row, v)" />
                <span v-else class="dim">—</span>
              </template>
            </el-table-column>
            <el-table-column label="执行器" width="120">
              <template #default="{ row }">
                <el-tag size="small" :type="row.implemented ? 'success' : 'danger'" effect="plain">
                  {{ row.implemented ? '已实现' : '缺执行器' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="支持对象" min-width="150">
              <template #default="{ row }">
                <el-tag v-for="s in row.supports" :key="s" size="small" effect="plain" class="mr6">{{ s }}</el-tag>
                <span v-if="!row.supports?.length" class="dim">—</span>
              </template>
            </el-table-column>
            <el-table-column prop="implName" label="实现类" min-width="150" show-overflow-tooltip />
            <el-table-column label="操作" width="90" align="center">
              <template #default="{ row }">
                <el-button link :disabled="!row.dictId" @click="rename(row)">改名</el-button>
              </template>
            </el-table-column>
            <template #empty><EmptyState title="还没有定义任何处置策略" /></template>
          </el-table>
        </SectionCard>
      </el-col>

      <el-col :xs="24" :lg="8" class="side">
        <SectionCard title="新增策略" data-test="chgstrat-create">
          <el-form label-position="top" @submit.prevent>
            <el-form-item label="策略码">
              <el-input v-model="form.dictCode" placeholder="如 RENUMBER" class="mono" />
            </el-form-item>
            <el-form-item label="名称">
              <el-input v-model="form.dictLabel" placeholder="如 变号" />
            </el-form-item>
            <el-button type="primary" :loading="creating" @click="create">新增（默认停用）</el-button>
          </el-form>
          <el-alert type="warning" :closable="false" class="hint-block"
                    title="只加字典不加执行器 = 埋雷"
                    description="执行到这一项时会抛「未注册的策略」。先写 ImpactStrategy 实现类，再回来启用。" />
        </SectionCard>

        <SectionCard title="相关能力开关" data-test="chgstrat-cap">
          <EmptyState v-if="!capability" title="没有找到 CHG_STRATEGY_EXPIRE 能力" />
          <template v-else>
            <div class="row">
              <span>{{ capability.name }}</span>
              <el-switch :model-value="capability.enabled" @change="toggleCapability" />
            </div>
            <div class="dim">「失效」这一种处置的开关。关掉后影响项只能升版，不能标失效。</div>
          </template>
        </SectionCard>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.mb12 { margin-bottom: 12px; }
.mr6 { margin-right: 6px; }
.dim { color: var(--plm-text-3); font-size: 12px; }
.mono { font-family: var(--plm-font-mono, ui-monospace, Consolas, monospace); }
.row { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.hint-block { margin-top: 8px; }
@media (max-width: 1199px) { .side { margin-top: var(--plm-space-4); } }
</style>
