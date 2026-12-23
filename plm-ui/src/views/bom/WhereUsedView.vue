<script setup>
/**
 * 反查：这颗件被哪些父件用到（P2 验收 3）。
 *
 * ★ 这个页面的全部难点在**区分两种"没有"**：
 *   ① 真的没人用它      → usedBy 空、pendingStructures 空
 *   ② 有人用但还没发布  → 闭包里没有这些行，反查结果会偏少
 *
 * 后端为这件事专门回了 pendingStructures（用了它但结构尚未发布的那批结构）。
 * 如果界面只显示一个空列表，用户会得出"这颗件没被任何产品用到"的结论 ——
 * 而那是个会直接导致误删物料的错误结论。
 *
 * 所以下面的空态分三种写法，且都写清"你看到的是哪一种"。
 */
import { ref, computed, onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import PartPicker from './components/PartPicker.vue'
import { bomApi } from '@/api'
import { aiApi } from '@/api'
import AiExplainPanel from '@/views/ai/AiExplainPanel.vue'
import { useAiStatus } from '@/modules/aiStatus'
import { toastError } from '@/api/request'
import { bomStateLabel, bomStateTagType } from '@/utils/labels'

const route = useRoute()
const router = useRouter()

const partId = ref(null)
const ai = useAiStatus()
/** AI 反查解释：partId 原样以字符串传（坑 11） */
const explainWhereUsed = () => aiApi.whereUsedExplain({ partId: String(partId.value) })
const result = ref(null)
const loading = ref(false)

const isEmpty = computed(() => !result.value?.usedBy?.length)
const hasPending = computed(() => !!result.value?.pendingStructures?.length)

async function load() {
  if (!partId.value) {
    result.value = null
    return
  }
  loading.value = true
  try {
    result.value = await bomApi.whereUsed(partId.value, 500)
  } catch (e) {
    result.value = null
    toastError(e)
  } finally {
    loading.value = false
  }
}

function openStructure(row) {
  router.push({ name: 'bom-editor', params: { id: row.structureId } })
}

function rowClass({ row }) {
  // 隔代祖先用淡底色：直接父件和隔代祖先在业务上不是一回事
  // （改直接父件影响这一层，改隔代祖先影响整条链）
  return row.depth === 1 ? '' : 'plm-row-foreign'
}

watch(partId, (v) => {
  if (route.query.partId !== String(v)) {
    router.replace({ query: v ? { partId: v } : {} })
  }
  load()
})

/**
 * ★ 深链参数必须持续跟随，不能只在 onMounted 里读一次。
 * 从 /bom/where-used?partId=X 改成 ?partId=Y 是同一路由的 query 变化，
 * 组件不会重建 —— onMounted 不再执行，页面就停在上一颗件上，
 * 而地址栏已经变了，看起来像"点了没反应"。
 */
watch(
  () => route.query.partId,
  (v) => {
    // ★ 保持字符串：物料 id 是雪花 id（19 位，> 2^53），Number() 会把后几位抹平
    const next = v ? String(v) : null
    // 只改 partId，加载交给下面那个 watch —— 两个地方都调 load() 会白发一次请求
    if (next !== partId.value) partId.value = next
  }
)

onMounted(() => {
  ai.load()
  if (route.query.partId) partId.value = String(route.query.partId)
  if (partId.value) load()
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">反查被引用</h2>
        <PlmPageDesc>
          「这颗件被哪些父件用到」。走的是<b>闭包表</b>（bom_closure），而闭包只在
          BOM 发布时重建 —— 所以"有人用了它、但那棵树还没发布"这件事必须单独告诉你，
          否则你会以为这颗件没人用。
        </PlmPageDesc>
      </div>
      <el-button @click="router.push({ name: 'bom-list' })">BOM 结构列表</el-button>
    </div>

    <div class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-body">
        <div class="plm-toolbar">
          <span class="plm-dim" style="width: 64px">物料</span>
          <PartPicker
            v-model="partId"
            placeholder="输入编码或名称搜索要反查的物料"
            style="width: 380px"
          />
          <el-button type="primary" :loading="loading" @click="load">反查</el-button>
        </div>
      </div>
    </div>

    <template v-if="result">
      <AiExplainPanel v-if="ai.isOn('whereUsedExplain')" title="AI 解释：改它会波及哪些产品"
                      hint="由 AI 根据下方反查结果说明波及范围（区分「已发布引用」与「有引用但未发布」）；反查结果本身不受影响。"
                      :runner="explainWhereUsed" :reset-key="partId" />
      <!-- 概览 -->
      <div class="plm-card" style="margin-bottom: 14px">
        <div class="plm-card-body">
          <div class="plm-toolbar" style="margin-bottom: 10px">
            <span class="plm-mono" style="font-size: 15px">{{ result.partNumber }}</span>
            <strong style="font-size: 14px">{{ result.partName }}</strong>
            <el-tag size="small" effect="plain">{{ result.partCategory || '—' }}</el-tag>
          </div>
          <div class="plm-toolbar">
            <el-tag effect="plain">命中 {{ result.total ?? 0 }} 处</el-tag>
            <el-tag type="primary" effect="plain">直接父件 {{ result.directParentCount ?? 0 }}</el-tag>
            <el-tag v-if="result.truncated" type="warning" effect="light">结果被截断</el-tag>
            <el-tag :type="(result.closureRows ?? 0) > 0 ? 'success' : 'info'" effect="plain">
              闭包行数 {{ result.closureRows ?? 0 }}
            </el-tag>
            <span class="plm-dim">
              闭包行数 = 以该件为后代的所有祖先关系条数。为 0 而下面有清单 = 闭包还没建过。
            </span>
          </div>

          <el-alert
            v-if="hasPending"
            type="warning"
            :closable="false"
            show-icon
            style="margin-top: 12px"
          >
            <template #title>
              <div>
                有 <b>{{ result.pendingStructures.length }}</b> 棵 BOM 用到了这颗件，但
                <b>尚未发布</b>，因此它们的引用不会出现在下面的清单里：
              </div>
              <div style="margin-top: 4px">
                <span v-for="(s, i) in result.pendingStructures" :key="i" class="plm-mono" style="margin-right: 10px">
                  {{ s }}
                </span>
              </div>
              <div style="margin-top: 4px">
                要看到这些引用，先到对应结构里点「发布」（发布会全量重建闭包）。
              </div>
            </template>
          </el-alert>

          <el-alert
            v-if="result.notes?.length"
            type="info"
            :closable="false"
            show-icon
            style="margin-top: 12px"
          >
            <template #title>
              <div v-for="(n, i) in result.notes" :key="i">{{ n }}</div>
            </template>
          </el-alert>
        </div>
      </div>

      <!-- 清单 -->
      <div class="plm-card">
        <el-table v-loading="loading" :data="result.usedBy || []" size="small" border style="width: 100%" :row-class-name="rowClass">
          <el-table-column label="层级" width="88">
            <template #default="{ row }">
              <el-tag v-if="row.depth === 1" size="small" type="primary" effect="light">直接父件</el-tag>
              <el-tag v-else size="small" effect="plain">隔 {{ row.depth - 1 }} 代</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="祖先物料" min-width="230">
            <template #default="{ row }">
              <a class="plm-link plm-mono" @click="openStructure(row)">{{ row.ancestorPartNumber }}</a>
              <span style="margin-left: 8px">{{ row.ancestorPartName }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="ancestorPartCategory" label="种类" width="94" />
          <el-table-column label="大版本" width="80">
            <template #default="{ row }">
              <span class="plm-mono">{{ row.parentRevision || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="行号路径" width="130">
            <template #default="{ row }">
              <span class="plm-mono">{{ row.pathLine || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="视图" width="130">
            <template #default="{ row }">
              {{ row.viewCode }}
            </template>
          </el-table-column>
          <el-table-column label="结构状态" width="96">
            <template #default="{ row }">
              <el-tag size="small" :type="bomStateTagType(row.stateCode)" effect="light">
                {{ bomStateLabel(row.stateCode) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90" fixed="right">
            <template #default="{ row }">
              <el-button link size="small" @click="openStructure(row)">打开 BOM</el-button>
            </template>
          </el-table-column>

          <template #empty>
            <div class="plm-empty">
              <template v-if="hasPending">
                <!-- 第二种"没有"：有草稿在用，只是没发布 -->
                <b>已发布的 BOM 里没有这颗件，但有 {{ result.pendingStructures.length }} 棵草稿 BOM 用了它。</b>
                <br />
                <span class="plm-dim">
                  所以现在<b>不能</b>据此判断"没人用它"。先发布那些草稿，或者到编辑器里确认那些引用是不是真的。
                </span>
              </template>
              <template v-else>
                <!-- 第一种"没有"：真的没人用 -->
                <b>没有任何已发布或草稿的 BOM 使用这颗件。</b>
                <br />
                <span class="plm-dim">
                  在已发布的结构里，这是"它是个顶层件或被漏建了"的判据之一。
                  注意：闭包只统计<b>已发布</b>的引用链；跨租户、以及被软删的行不在其中。
                </span>
              </template>
            </div>
          </template>
        </el-table>
      </div>
    </template>

    <div v-else class="plm-card">
      <div class="plm-empty">
        选择一颗物料开始反查。<br />
        <span class="plm-dim">
          典型用途：判断一颗件能不能停用（有没有产品还在用）、估一次设计变更的影响面、
          或从"这颗件是谁的零件"倒推出它属于哪台设备。
        </span>
      </div>
    </div>
  </div>
</template>
