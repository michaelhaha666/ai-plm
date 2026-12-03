<script setup>
/**
 * 视图与视图转换。
 *
 * ★ 这一页存在的意义，是把 P1.5 验收 3「视图集合是数据」这件事**变成可操作的界面**：
 * 视图不是后端代码里的枚举，而是 md_view 里的一行。插一行"备件视图"，
 * BOM 编辑器的视图切换器立刻多一个按钮，不用改代码、不用重启。
 *
 * ★ 转换规则同理：`设计 BOM → 制造 BOM 要剔除虚拟件` 这句话是
 * md_view_transition.copy_rules_json 里的一条**数据**，不是代码里的 if。
 * 所以界面上把规则的摘要（ruleSummary，后端给的人话）直接显示出来，
 * 而不是让用户去读 JSON；原始 JSON 收在折叠面板里给顾问核对。
 *
 * ★ 转换必须先 dryRun：一次转换会把目标视图的整棵树重写，500 行的
 * 制造 BOM 转坏了重建是小时级成本。所以「预览」是主按钮，「执行」是次按钮。
 */
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bomApi } from '@/api'
import { toastError } from '@/api/request'
import { VIEW_ROLE, TRANSFORM_POLICY, bomStateLabel, viewRoleLabel } from '@/utils/labels'

const views = ref([])
const transitions = ref([])
const loading = ref(false)

// --- 转换 ---
const structOptions = ref([])
const transformForm = ref({ fromStructureId: null, toViewCode: null, overwrite: false })
const transformResult = ref(null)
const transforming = ref(false)

const writableViews = computed(() =>
  views.value.filter((v) => v.enabled && v.viewRole !== 'REFERENCE')
)

async function load() {
  loading.value = true
  try {
    const [vs, ts] = await Promise.all([bomApi.listViews(), bomApi.viewTransitions()])
    views.value = vs || []
    transitions.value = ts || []
    if (!transformForm.value.toViewCode && writableViews.value.length) {
      // 默认选第一个"非当前视图"的目标，省一次点击
      transformForm.value.toViewCode = writableViews.value[0].viewCode
    }
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function searchStructures(keyword) {
  try {
    const res = await bomApi.pageStructures({ current: 1, size: 30, keyword: keyword || '' })
    structOptions.value = res?.records || []
  } catch (e) {
    toastError(e)
  }
}

function structLabel(s) {
  return `${s.parentPartNumber} ${s.parentRevision}版 · ${s.viewName} · ${bomStateLabel(s.stateCode)}`
}

async function toggleView(v) {
  try {
    await bomApi.setViewEnabled(v.id, !v.enabled)
    ElMessage.success(v.enabled ? `已停用视图 ${v.viewCode}` : `已启用视图 ${v.viewCode}`)
    await load()
  } catch (e) {
    toastError(e)
  }
}

async function runTransform(dryRun) {
  if (!transformForm.value.fromStructureId) return ElMessage.warning('请选择源结构')
  if (!transformForm.value.toViewCode) return ElMessage.warning('请选择目标视图')
  if (!dryRun) {
    try {
      await ElMessageBox.confirm(
        '执行转换会**写入目标视图的结构**：目标树会被整棵重建'
          + (transformForm.value.overwrite ? '（已勾选"覆盖已有"）' : '，若目标已存在且未勾选覆盖会被拒绝')
          + '。\n建议先用「预览」确认剔除行数。',
        '执行视图转换',
        { confirmButtonText: '执行', cancelButtonText: '取消', type: 'warning' }
      )
    } catch {
      return
    }
  }
  transforming.value = true
  if (dryRun) transformResult.value = null
  try {
    const r = await bomApi.transform({
      fromStructureId: transformForm.value.fromStructureId,
      toViewCode: transformForm.value.toViewCode,
      overwrite: transformForm.value.overwrite,
      dryRun
    })
    transformResult.value = r
    if (dryRun) {
      ElMessage.success(`预览：将复制 ${r.copiedLines} 行、剔除 ${r.excludedLines} 行`)
    } else {
      ElMessage.success(`转换完成：${r.copiedLines} 行 → 目标结构 ${r.toStructureId}`)
      await searchStructures('')
    }
  } catch (e) {
    toastError(e)
  } finally {
    transforming.value = false
  }
}

onMounted(async () => {
  await load()
  await searchStructures('')
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">视图与转换</h2>
        <PlmPageDesc>
          视图集合是<b>数据</b>（md_view），不是代码里的枚举 —— 加一个视图就是加一行数据，
          BOM 编辑器的切换器立刻多一个按钮，不用改代码、不用重启。转换规则同理，
          写在视图转换的规则 JSON 里，客户改规则 = 改数据。
        </PlmPageDesc>
      </div>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </div>

    <!-- 视图清单 -->
    <div class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-head">
        <h3 class="plm-card-title">视图清单（{{ views.length }}）</h3>
        <span class="plm-dim">
          「可用」= 表里的 enabled <b>且</b> 它绑定的能力开关是生效的（能力关闭 ⇒ 视图不可用，但配置不删）
        </span>
      </div>
      <el-table :data="views" v-loading="loading" size="small" border style="width: 100%">
        <el-table-column label="视图" min-width="180">
          <template #default="{ row }">
            <span class="plm-mono">{{ row.viewCode }}</span>
            <span style="margin-left: 8px">{{ row.name }}</span>
            <el-tag v-if="row.isPrimary" size="small" type="primary" effect="light" style="margin-left: 6px">
              发布基准
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="角色" width="110">
          <template #default="{ row }">
            <el-tooltip :content="VIEW_ROLE[row.viewRole]?.desc || ''" placement="top">
              <el-tag size="small" :type="VIEW_ROLE[row.viewRole]?.type || 'info'" effect="plain">
                {{ viewRoleLabel(row.viewRole) }}
              </el-tag>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column prop="codePrefix" label="编码前缀" width="94" />
        <el-table-column label="绑定能力" width="150">
          <template #default="{ row }">
            <span v-if="row.capabilityCode" class="plm-mono">{{ row.capabilityCode }}</span>
            <span v-else class="plm-dim">—</span>
          </template>
        </el-table-column>
        <el-table-column label="表里 enabled" width="104">
          <template #default="{ row }">
            <el-switch :model-value="row.enabled" size="small" @change="toggleView(row)" />
          </template>
        </el-table-column>
        <el-table-column label="最终可用" width="96">
          <template #default="{ row }">
            <el-tag v-if="row.available" size="small" type="success" effect="light">可用</el-tag>
            <el-tag v-else size="small" type="info" effect="plain">不可用</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="不可用原因" min-width="220">
          <template #default="{ row }">
            <span v-if="row.disabledReason" style="color: var(--plm-chg); font-size: 12.5px">
              {{ row.disabledReason }}
            </span>
            <span v-else class="plm-dim">—</span>
          </template>
        </el-table-column>
        <el-table-column prop="description" label="说明" min-width="180" show-overflow-tooltip />
        <template #empty>
          <div class="plm-empty">还没有任何视图定义。</div>
        </template>
      </el-table>
    </div>

    <!-- 转换规则 -->
    <div class="plm-card" style="margin-bottom: 14px">
      <div class="plm-card-head">
        <h3 class="plm-card-title">转换规则（{{ transitions.length }}）</h3>
        <span class="plm-dim">规则是数据 —— 摘要由后端从规则 JSON 生成，这里直接显示人话</span>
      </div>
      <el-table :data="transitions" size="small" border style="width: 100%">
        <el-table-column label="从 → 到" min-width="220">
          <template #default="{ row }">
            <span>{{ row.fromViewName }}</span>
            <span class="plm-dim plm-mono" style="margin-left: 4px">{{ row.fromViewCode }}</span>
            <el-icon style="margin: 0 6px"><Right /></el-icon>
            <span>{{ row.toViewName }}</span>
            <span class="plm-dim plm-mono" style="margin-left: 4px">{{ row.toViewCode }}</span>
          </template>
        </el-table-column>
        <el-table-column label="策略" width="130">
          <template #default="{ row }">
            {{ TRANSFORM_POLICY[row.transformPolicy] || row.transformPolicy }}
          </template>
        </el-table-column>
        <el-table-column label="前置条件" width="150">
          <template #default="{ row }">
            <span v-if="row.conditionStatus" class="plm-dim">
              源必须 {{ bomStateLabel(row.conditionStatus) }}
            </span>
            <span v-if="row.conditionViewLatest" class="plm-dim"> · 最新大版本</span>
            <span v-if="!row.conditionStatus && !row.conditionViewLatest" class="plm-dim">不限</span>
          </template>
        </el-table-column>
        <el-table-column label="目标不存在时" width="118">
          <template #default="{ row }">
            <span class="plm-dim">{{ row.autoCreate ? '自动创建' : '拒绝转换' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="ruleSummary" label="规则摘要" min-width="300" show-overflow-tooltip />
        <el-table-column label="规则 JSON" width="110">
          <template #default="{ row }">
            <el-popover placement="left" :width="520" trigger="click">
              <template #reference>
                <el-button link size="small">查看原始</el-button>
              </template>
              <pre style="margin: 0; font-size: 12px; max-height: 380px; overflow: auto">{{ row.copyRulesJson || '（空）' }}</pre>
            </el-popover>
          </template>
        </el-table-column>
        <el-table-column label="启用" width="76">
          <template #default="{ row }">
            <el-tag v-if="row.enabled" size="small" type="success" effect="plain">启用</el-tag>
            <el-tag v-else size="small" effect="plain">停用</el-tag>
          </template>
        </el-table-column>
        <template #empty>
          <div class="plm-empty">还没有配置任何视图转换规则。</div>
        </template>
      </el-table>
    </div>

    <!-- 执行转换 -->
    <div class="plm-card">
      <div class="plm-card-head">
        <h3 class="plm-card-title">执行视图转换</h3>
      </div>
      <div class="plm-card-body">
        <div class="plm-toolbar">
          <el-select
            v-model="transformForm.fromStructureId"
            filterable
            remote
            clearable
            reserve-keyword
            placeholder="源结构：输入父件编码搜索"
            :remote-method="searchStructures"
            style="width: 320px"
          >
            <el-option v-for="s in structOptions" :key="s.id" :label="structLabel(s)" :value="s.id" />
          </el-select>
          <el-icon><Right /></el-icon>
          <el-select v-model="transformForm.toViewCode" placeholder="目标视图" style="width: 180px">
            <el-option
              v-for="v in writableViews"
              :key="v.viewCode"
              :label="`${v.name}（${v.viewCode}）`"
              :value="v.viewCode"
            />
          </el-select>
          <el-checkbox v-model="transformForm.overwrite">覆盖已有目标</el-checkbox>
          <el-button :loading="transforming" @click="runTransform(true)">预览（不落库）</el-button>
          <el-button type="primary" :loading="transforming" @click="runTransform(false)">执行转换</el-button>
        </div>

        <el-alert type="info" :closable="false" show-icon style="margin-top: 12px">
          <template #title>
            转换会把源视图的树按规则复制到目标视图。默认<b>先预览</b>：预览只算"将复制多少行、
            按规则剔除多少行、都是哪些行"，不写数据库。
          </template>
        </el-alert>

        <!-- 预览/执行结果 -->
        <div v-if="transformResult" style="margin-top: 14px">
          <div class="plm-toolbar" style="margin-bottom: 10px">
            <el-tag :type="transformResult.dryRun ? 'warning' : 'success'" effect="light">
              {{ transformResult.dryRun ? '预览结果（未落库）' : '已执行' }}
            </el-tag>
            <el-tag effect="plain">{{ transformResult.fromViewCode }}</el-tag>
            <el-icon><Right /></el-icon>
            <el-tag effect="plain">{{ transformResult.toViewCode }}</el-tag>
            <el-tag effect="plain">
              {{ TRANSFORM_POLICY[transformResult.transformPolicy] || transformResult.transformPolicy }}
            </el-tag>
            <el-tag type="success" effect="plain">复制 {{ transformResult.copiedLines }} 行</el-tag>
            <el-tag v-if="transformResult.excludedLines" type="warning" effect="plain">
              剔除 {{ transformResult.excludedLines }} 行
            </el-tag>
            <el-tag v-if="transformResult.targetCreated" size="small" effect="plain">新建了目标结构</el-tag>
            <el-tag v-if="transformResult.overwritten" size="small" type="warning" effect="plain">
              覆盖了已有目标
            </el-tag>
            <el-button
              v-if="!transformResult.dryRun && transformResult.toStructureId"
              size="small"
              type="primary"
              @click="$router.push({ name: 'bom-editor', params: { id: transformResult.toStructureId } })"
            >
              打开目标 BOM
            </el-button>
          </div>

          <div v-if="transformResult.excluded?.length" style="margin-bottom: 10px">
            <div style="font-weight: 600; font-size: 13px; margin-bottom: 6px">被剔除的行</div>
            <div
              style="
                max-height: 260px;
                overflow-y: auto;
                border: 1px solid var(--plm-border);
                border-radius: var(--plm-radius);
              "
            >
              <div v-for="(e, i) in transformResult.excluded" :key="i" class="plm-err-row">
                <div class="plm-err-rownum">{{ i + 1 }}</div>
                <div class="plm-err-msg">{{ e }}</div>
              </div>
            </div>
          </div>

          <el-alert
            v-if="transformResult.warnings?.length"
            type="warning"
            :closable="false"
            show-icon
          >
            <template #title>
              <div v-for="(w, i) in transformResult.warnings" :key="i">{{ w }}</div>
            </template>
          </el-alert>
        </div>
      </div>
    </div>
  </div>
</template>
