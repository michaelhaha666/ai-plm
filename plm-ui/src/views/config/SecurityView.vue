<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi, securityApi, docApi } from '@/api'
import { useAiStatus } from '@/modules/aiStatus'
import AiSuggestPanel from '@/views/ai/AiSuggestPanel.vue'
import { toastError } from '@/api/request'

/**
 * 密级与水印（P1.5）。
 *
 * ★★ 这一页最要紧的字段是**来源（source）**。
 *   密级有四个来源：版本覆盖 / 文档主数据 / 策略推导 / 兜底。
 *   用户会在界面上看到"我没设过这个密级啊"，没有来源字段，
 *   他只能怀疑系统有 bug；有来源字段，一眼看得出是策略推出来的。
 *
 * ★★ 降密必须填理由，而且理由不是装饰：
 *   不强制，等于给了一条"悄悄把机密文档降成公开"的、留不下任何线索的通道。
 *   所以这里在提交前就拦，而不是等后端 40010。
 *
 * ★ 「可访问」这一列比较的是 rank 而不是密级编码的字符串顺序：
 *   今天 PUBLIC < INTERNAL < SECRET 恰好按字母序成立，
 *   客户插一个新密级到中间那天，靠字符串比较的实现会静默失效 ——
 *   而它的失效形态是"该拦的没拦住"。所以一律用后端给的 rank。
 *
 * ★ 水印文案由策略模板渲染（含浏览人、日期），这一页只展示**渲染后的结果**，
 *   不给"改文案"的入口 —— 改文案是改策略数据，不是改这个页面。
 */
const levels = ref([])
const docs = ref([])
const loading = ref(false)
const mine = ref(null)
const docId = ref('')
const current = ref(null)
const ai = useAiStatus()
ai.load()
const targetLevel = ref('')
const reason = ref('')
const saving = ref(false)

const rankOf = code => (levels.value.find(l => l.levelCode === code) || {}).rank ?? 0

/** Lowering the level needs a reason; raising it does not. */
const isDowngrade = computed(() => {
  if (!current.value || !targetLevel.value) return false
  return rankOf(targetLevel.value) < rankOf(current.value.levelCode)
})

async function loadLevels() {
  levels.value = (await securityApi.levels()) || []
  mine.value = await securityApi.mine()
}

async function loadDocs() {
  const page = await docApi.page({ current: 1, size: 50 })
  docs.value = page?.records || page?.list || []
}

async function loadDocSecurity() {
  if (!docId.value) {
    current.value = null
    return
  }
  try {
    current.value = await securityApi.ofDoc(docId.value)
    targetLevel.value = current.value?.levelCode || ''
    reason.value = ''
  } catch (e) {
    current.value = null
    toastError(e)
  }
}

async function save() {
  if (isDowngrade.value && !reason.value.trim()) {
    ElMessage.warning('降密必须填理由 —— 密级不能无痕地降下来')
    return
  }
  saving.value = true
  try {
    const saved = await securityApi.setLevel(docId.value, targetLevel.value, reason.value.trim() || null)
    current.value = saved
    ElMessage.success('密级已更新')
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

const SOURCE_TEXT = {
  REVISION: '版本级覆盖',
  DOC: '文档主数据',
  // POLICY_AUTO = 策略推导的结论**已经落库**（新建时算的，之后改策略不会追溯改它）；
  // POLICY = 更早期的存量文档，只有读时推导、库里没有值
  POLICY_AUTO: '策略推导（已落库）',
  POLICY: '策略推导（未落库）',
  DEFAULT: '兜底默认值'
}

async function onLoad() {
  loading.value = true
  try {
    await Promise.all([loadLevels(), loadDocs()])
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

onMounted(onLoad)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">密级与水印</h2>
        <PlmPageDesc>
          密级由字典定义（rank 定高低），默认值由<b>访问策略</b>按文档分类推导；
          水印文案来自策略模板，在预览/打印时由后端叠在字节上。
        </PlmPageDesc>
      </div>
      <el-button :loading="loading" @click="onLoad">刷新</el-button>
    </div>

    <el-descriptions :column="3" border size="small" class="mb12">
      <el-descriptions-item label="我的密级上限">
        {{ mine ? `${mine.name}（rank ${mine.rank}）` : '—' }}
      </el-descriptions-item>
      <el-descriptions-item label="密级档数">{{ levels.length }}</el-descriptions-item>
      <el-descriptions-item label="会不会被拦">
        <span class="muted">密级 rank 高于我的上限时，预览 / 下载都会被拒</span>
      </el-descriptions-item>
    </el-descriptions>

    <div class="toolbar">
      <el-select v-model="docId" filterable clearable placeholder="选择文档" style="width: 360px"
                 @change="loadDocSecurity">
        <el-option v-for="d in docs" :key="d.id" :label="`${d.docNumber} ${d.name}`" :value="String(d.id)" />
      </el-select>
    </div>

    <el-card v-if="current" shadow="never" class="mb12">
      <el-descriptions :column="3" border size="small">
        <el-descriptions-item label="当前密级">
          {{ current.levelName }}（rank {{ current.rank }}）
        </el-descriptions-item>
        <el-descriptions-item label="来源">
          {{ SOURCE_TEXT[current.source] || current.source }}
        </el-descriptions-item>
        <el-descriptions-item label="我能读">
          <el-tag :type="current.permitted ? 'success' : 'danger'" size="small">
            {{ current.permitted ? '可以' : '密级不足' }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="要水印">
          <el-tag v-if="current.watermarkRequired" type="warning" size="small">是</el-tag>
          <span v-else class="muted">否</span>
        </el-descriptions-item>
        <el-descriptions-item label="打印要审批">
          <el-tag v-if="current.printApprovalRequired" type="warning" size="small">是</el-tag>
          <span v-else class="muted">否</span>
        </el-descriptions-item>
        <el-descriptions-item label="我的 rank">{{ current.callerRank }}</el-descriptions-item>
      </el-descriptions>

      <!-- L1 密级建议：AI 读标题与正文 + 同件文档 / 同文件夹的密级证据；采纳即按选中的密级设置（降密理由自动写明依据） -->
      <AiSuggestPanel v-if="ai.isOn('docSecuritySuggest')" :reset-key="docId" title="密级建议"
                      hint="AI 读标题、关联件与正文开头，参考同件文档与同文件夹的密级；采纳由你执行、记入审计"
                      :runner="() => aiApi.securitySuggest(docId)" :label-of="(c) => `${c.levelName}（${c.levelCode}）`"
                      @adopted="loadDocSecurity" />

      <div class="set-row">
        <el-select v-model="targetLevel" style="width: 220px">
          <el-option v-for="l in levels" :key="l.levelCode"
                     :label="`${l.name}（rank ${l.rank}）`" :value="l.levelCode" />
        </el-select>
        <el-input v-model="reason" :placeholder="isDowngrade ? '降密必须填理由' : '理由（升密可选）'"
                  style="width: 320px" />
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </div>
      <el-alert v-if="isDowngrade" type="warning" :closable="false" class="mt8">
        <template #title>
          这是一次<b>降密</b>。理由会记进日志 —— 没有理由，机密文档就能被悄无声息地降成公开。
        </template>
      </el-alert>
    </el-card>

    <el-table v-loading="loading" :data="levels" border size="small" row-key="levelCode">
      <el-table-column prop="levelCode" label="编码" width="140" />
      <el-table-column prop="name" label="名称" width="120" />
      <el-table-column prop="rank" label="rank" width="90" align="center" />
      <el-table-column label="要水印" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="row.watermark ? 'warning' : 'info'" size="small">
            {{ row.watermark ? '是' : '否' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="校验访问者密级" width="140" align="center">
        <template #default="{ row }">
          <el-tag :type="row.needClearance ? 'danger' : 'success'" size="small">
            {{ row.needClearance ? '校验（不够就拦）' : '不校验' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="打印需审批" width="120" align="center">
        <template #default="{ row }">
          <span>{{ row.printApproval ? '是' : '否' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="启用" width="90" align="center">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
            {{ row.enabled ? '在用' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
    </el-table>

    <el-alert type="info" :closable="false" class="mt12">
      <template #title>
        密级清单在「字典维护」里改（SECURITY_LEVEL，ext_json 里的
        rank / watermark / needClearance / printApproval 决定上面每一列）。
        水印文案模板在「访问策略」里改（policy_type=WATERMARK）—— 改的是数据，不是代码。
      </template>
    </el-alert>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.page__head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; }
.muted { color: var(--plm-text-3); font-size: 12px; }
.toolbar { display: flex; flex-wrap: wrap; gap: 12px; align-items: center; margin: 12px 0; }
.set-row { display: flex; gap: 10px; align-items: center; margin-top: 12px; flex-wrap: wrap; }
.mb12 { margin-bottom: 12px; }
.mt8 { margin-top: 8px; }
.mt12 { margin-top: 12px; }
</style>
