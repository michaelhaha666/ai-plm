<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { versionRuleApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * 版本规则配置。
 *
 * ★ 这个页面最要紧的一条：**不要把版本序列画成下拉选 A/B/C**。
 *   sequenceJson 的形态由数据决定 —— 可能是数组 ["A","B","C"]，
 *   也可能是带宽度与跳过字符的对象 {"pattern":"SEQ","width":2,"skip":["I","O"]}，
 *   将来还可能有别的形态。下拉框会在客户配了一种新形态的那天就成了错的，
 *   而且是**静静地错**：新形态被当成"非法值"丢掉，版本号纹丝不动。
 *   所以这里给它一个文本框 + 合法性由后端判定，界面只负责把"写坏了"说清楚。
 */
const rules = ref([])
const loading = ref(false)

const dialog = ref(false)
const saving = ref(false)
const editingId = ref(null)
const form = ref(emptyForm())

function emptyForm() {
  return {
    ruleCode: '',
    name: '',
    sequenceJson: '["A","B","C","D","E","F","G","H","J","K"]',
    applicableType: '',
    enabled: true
  }
}

async function load() {
  loading.value = true
  try {
    rules.value = (await versionRuleApi.list()) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function openAdd() {
  editingId.value = null
  form.value = emptyForm()
  dialog.value = true
}

function openEdit(row) {
  editingId.value = row.id
  form.value = {
    ruleCode: row.ruleCode,
    name: row.name || '',
    sequenceJson: row.sequenceJson || '',
    applicableType: row.applicableType || '',
    enabled: row.enabled !== false
  }
  dialog.value = true
}

/** 前端只做"看起来像不像 JSON"的提示，真正的判定在后端（它要能解析才让入库） */
function jsonHint(v) {
  if (!v) return { ok: false, text: '空' }
  try {
    JSON.parse(v)
    return { ok: true, text: 'JSON 合法' }
  } catch (e) {
    return { ok: false, text: '不是合法 JSON：' + e.message }
  }
}

/** An empty sequence is refused here because it would make revising fail without a clear message. */
async function submit() {
  const f = form.value
  if (!f.ruleCode) return ElMessage.warning('规则编码必填')
  if (!f.sequenceJson) {
    return ElMessage.warning('版本序列必填 —— 空序列等于这条规则不存在，会导致升版静默失败')
  }
  saving.value = true
  try {
    const payload = {
      ruleCode: f.ruleCode.trim(),
      name: f.name.trim(),
      sequenceJson: f.sequenceJson,
      applicableType: f.applicableType || null,
      enabled: !!f.enabled
    }
    if (editingId.value) {
      await versionRuleApi.update(editingId.value, payload)
      ElMessage.success('已更新')
    } else {
      await versionRuleApi.create(payload)
      ElMessage.success('已创建')
    }
    dialog.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      `删除版本规则「${row.name || row.ruleCode}」。若正被软类型引用，后端会拒绝 —— 拒绝是对的：删掉之后该类型新建物料取不到版本规则，表现是"建不出物料"，而报错信息指向不到"是谁删的"。`,
      '删除版本规则',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { return }
  try {
    await versionRuleApi.remove(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) { toastError(e) }
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">版本规则</h2>
        <PlmPageDesc>
          定义大版本（revision）的取值序列。序列是<b>数据</b>不是枚举 ——
          数组、带宽度的数字模式、跳过易混字符（I/O/Q/S/Z）都由这一列表达。
          被软类型引用（md_type_policy.version_rule_id）的规则不能删除。
        </PlmPageDesc>
      </div>
      <el-button type="primary" @click="openAdd">
        <el-icon style="margin-right: 4px"><Plus /></el-icon>新建规则
      </el-button>
    </div>

    <div class="plm-card">
      <div class="plm-card-head">
        <h3 class="plm-card-title">规则</h3>
        <span class="plm-field-tag">{{ rules.length }} 条</span>
      </div>
      <div class="plm-card-body plm-card-body--flush">
        <el-table :data="rules" v-loading="loading" size="small" style="width: 100%">
          <el-table-column label="编码" width="170">
            <template #default="{ row }"><span class="plm-mono">{{ row.ruleCode }}</span></template>
          </el-table-column>
          <el-table-column label="名称" min-width="160">
            <template #default="{ row }">{{ row.name || '—' }}</template>
          </el-table-column>
          <el-table-column label="版本序列" min-width="280">
            <template #default="{ row }">
              <span class="plm-mono plm-seq">{{ row.sequenceJson }}</span>
            </template>
          </el-table-column>
          <el-table-column label="适用类型" width="110">
            <template #default="{ row }">
              <span v-if="row.applicableType" class="plm-mono plm-dim">{{ row.applicableType }}</span>
              <span v-else class="plm-dim">通用</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag v-if="row.enabled" size="small" type="success" effect="light">启用</el-tag>
              <el-tag v-else size="small" type="info" effect="light">停用</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="120" fixed="right">
            <template #default="{ row }">
              <el-button link size="small" @click="openEdit(row)">编辑</el-button>
              <el-button link size="small" type="danger" @click="remove(row)">删除</el-button>
            </template>
          </el-table-column>
          <template #empty><div class="plm-empty">还没有版本规则</div></template>
        </el-table>
      </div>
    </div>

    <el-dialog v-model="dialog" :title="editingId ? '编辑版本规则' : '新建版本规则'" width="560px" append-to-body>
      <el-form label-width="100px" @submit.prevent>
        <el-form-item label="规则编码" required>
          <el-input v-model="form.ruleCode" :disabled="!!editingId" placeholder="如 PART_REV" maxlength="50" />
          <div v-if="editingId" class="plm-dim" style="font-size: 11.5px; margin-top: 4px">
            编码创建后不可改（后端只接受名称 / 序列 / 适用类型 / 启停）
          </div>
        </el-form-item>
        <el-form-item label="名称">
          <el-input v-model="form.name" placeholder="如 物料大版本" maxlength="100" />
        </el-form-item>
        <el-form-item label="版本序列" required>
          <el-input v-model="form.sequenceJson" type="textarea" :rows="4" />
          <div class="plm-dim" style="font-size: 11.5px; margin-top: 4px">
            数组形态：<span class="plm-mono">["A","B","C"]</span>；
            数字模式：<span class="plm-mono">{"pattern":"SEQ","width":2,"skip":["I","O"]}</span>
          </div>
          <div :class="jsonHint(form.sequenceJson).ok ? 'plm-ok' : 'plm-bad'" style="font-size: 11.5px; margin-top: 2px">
            {{ jsonHint(form.sequenceJson).text }}
          </div>
        </el-form-item>
        <el-form-item label="适用类型">
          <el-input v-model="form.applicableType" placeholder="留空 = 通用；如 PART" maxlength="50" />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="form.enabled" />
        </el-form-item>
      </el-form>
      <el-alert
        type="warning" :closable="false" show-icon
        title="序列写坏的代价不是报错，是静默失败：读的一方解析不到序列时，升版动作会停在那里而界面不报错，等到有人注意到「怎么全是 A 版」已经是几周后。所以后端在入库前就拦，不让它有机会变成一条坏规则。"
      />
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.plm-dim { color: var(--plm-text-3); }
.plm-ok { color: var(--el-color-success); }
.plm-bad { color: var(--el-color-danger); }
.plm-seq { font-size: 12px; word-break: break-all; }
</style>
