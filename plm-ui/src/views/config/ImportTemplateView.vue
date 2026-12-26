<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi, importTemplateApi } from '@/api'
import { useAiStatus } from '@/modules/aiStatus'
import AiDraftPreview from '@/views/ai/AiDraftPreview.vue'
import { toastError } from '@/api/request'

/**
 * 导入模板与规则。
 *
 * ★★ 这个页面最重要的按钮是 **「试解析」**，不是「保存」。
 *   一份模板是**五块 JSON 的组合**（列映射 / 规则 / 判重键 / 字典绑定 / 落库默认值），
 *   而这五块之间有引用关系：规则里的 when.field 必须是列映射里出现过的字段。
 *   分着编辑时每一块单看都对、拼起来才错，而这种错**只有解析时才暴露**。
 *   后端入库前也会拦（同一个解析器），但那时人已经填完了整张表；
 *   先试解析能让他当场看到"引擎实际只认出 3 条规则，不是 5 条"。
 *
 * ★ 页面刻意**不给规则的可视化编辑器**（下拉选 when/assert 拼规则）。
 *   那会固化一份"界面认识的谓词集合"，客户要加一种条件就得等发版 ——
 *   正好违背"规则是数据"这件事。文本框 + 试解析才是不设上限的做法。
 */
const templates = ref([])
const ai = useAiStatus()
ai.load()
/** AI 从样例起草（L2）：字段全集与规则取自基础模板，AI 只判断样例的列对应哪个字段 */
const draftDlg = ref(false)
const draftBusy = ref(false)
const draftRes = ref(null)
const draftForm = ref({ base: '', file: null, headerRow: null, name: '' })
function openDraft() {
  draftForm.value = { base: activeTpl.value?.tplCode || templates.value[0]?.tplCode || '', file: null, headerRow: null, name: '' }
  draftRes.value = null
  draftDlg.value = true
}
async function runDraft() {
  if (!draftForm.value.base || !draftForm.value.file) {
    ElMessage.warning('选基础模板、选样例文件')
    return
  }
  draftBusy.value = true
  try {
    draftRes.value = await aiApi.importTemplateDraft(draftForm.value.base, draftForm.value.file,
      draftForm.value.headerRow || undefined, draftForm.value.name || undefined)
  } catch (e) {
    toastError(e)
  } finally {
    draftBusy.value = false
  }
}
const activeId = ref(null)
const loading = ref(false)
const form = ref(emptyForm())
const parseResult = ref(null)
const saving = ref(false)
const parsing = ref(false)
const isNew = ref(false)

const activeTpl = computed(() => templates.value.find((t) => t.id === activeId.value) || null)

const BIZ_TYPES = [
  { value: 'DESIGN_BOM', label: '设计 BOM' },
  { value: 'PROCESS_BOM', label: '工艺 BOM' },
  { value: 'PART_MASTER', label: '物料台账' },
  { value: 'DOC_LIST', label: '文档清单' },
  { value: 'PART_APPLICATION', label: '物料申请' }
]

function emptyForm() {
  return {
    tplCode: '', name: '', bizType: 'DESIGN_BOM', fileKind: 'EXCEL',
    headerRow: 1, dataStartRow: 2, sheetIndex: 0,
    columnsJson: '[]', rulesJson: '[]', keyFieldsJson: '[]',
    dictBindJson: '{}', defaultsJson: '{}',
    enabled: true, description: '', versionNo: null
  }
}

async function load() {
  loading.value = true
  try {
    templates.value = (await importTemplateApi.list()) || []
    if (!activeId.value && templates.value.length) pick(templates.value[0].id)
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

/** Loads a template into the form. */
function pick(id) {
  const t = templates.value.find((x) => x.id === id)
  if (!t) return
  activeId.value = id
  isNew.value = false
  form.value = {
    tplCode: t.tplCode, name: t.name || '', bizType: t.bizType || 'DESIGN_BOM',
    fileKind: t.fileKind || 'EXCEL',
    headerRow: t.headerRow ?? 1, dataStartRow: t.dataStartRow ?? 2, sheetIndex: t.sheetIndex ?? 0,
    columnsJson: t.columnsJson || '[]', rulesJson: t.rulesJson || '[]',
    keyFieldsJson: t.keyFieldsJson || '[]', dictBindJson: t.dictBindJson || '{}',
    defaultsJson: t.defaultsJson || '{}',
    enabled: t.enabled !== false, description: t.description || '', versionNo: t.versionNo
  }
  parseResult.value = null
}

function openNew() {
  activeId.value = null
  isNew.value = true
  form.value = emptyForm()
  parseResult.value = null
}

/** 五块里任意一块的样子不对，就在标签上标出来 —— 免得点保存才知道 */
function jsonBad(v) {
  if (!v) return false
  try { JSON.parse(v); return false } catch { return true }
}

/** Lets the server parse the unsaved form, so the check is the same one the import uses. */
async function tryParse() {
  parsing.value = true
  parseResult.value = null
  try {
    parseResult.value = await importTemplateApi.validate(payload())
  } catch (e) {
    toastError(e)
  } finally {
    parsing.value = false
  }
}

/** Request body shared by validate, create and update. */
function payload() {
  const f = form.value
  return {
    tplCode: f.tplCode, name: f.name, bizType: f.bizType, fileKind: f.fileKind,
    headerRow: f.headerRow, dataStartRow: f.dataStartRow, sheetIndex: f.sheetIndex,
    columnsJson: f.columnsJson, rulesJson: f.rulesJson, keyFieldsJson: f.keyFieldsJson,
    dictBindJson: f.dictBindJson, defaultsJson: f.defaultsJson,
    enabled: f.enabled, description: f.description
  }
}

async function save() {
  const f = form.value
  if (!f.tplCode) return ElMessage.warning('模板编码必填')
  if (!f.bizType) return ElMessage.warning('业务类型必填')
  saving.value = true
  try {
    if (isNew.value) {
      const created = await importTemplateApi.create(payload())
      ElMessage.success('已创建')
      await load()
      if (created?.id) pick(created.id)
    } else {
      await importTemplateApi.update(activeId.value, payload())
      ElMessage.success('已保存（版本号已递增）')
      await load()
      pick(activeId.value)
    }
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

async function duplicate() {
  if (!activeId.value) return
  try {
    const { value } = await ElMessageBox.prompt('新模板编码', '复制模板', {
      inputValue: (activeTpl.value?.tplCode || 'TPL') + '_COPY',
      inputValidator: (v) => (v && v.trim() ? true : '编码不能为空')
    })
    const created = await importTemplateApi.duplicate(activeId.value, value.trim())
    ElMessage.success('已复制（副本默认停用，验过再启用）')
    await load()
    if (created?.id) pick(created.id)
  } catch (e) {
    if (e !== 'cancel') toastError(e)
  }
}

async function remove() {
  if (!activeId.value) return
  try {
    await ElMessageBox.confirm(
      `删除模板「${form.value.tplCode}」。删除是软删 —— 历史导入任务还记着这个编码，物理删掉之后「那批物料是按哪套规则进来的」就永远查不到了。`,
      '删除模板', { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { return }
  try {
    await importTemplateApi.remove(activeId.value)
    ElMessage.success('已删除')
    activeId.value = null
    isNew.value = false
    await load()
  } catch (e) { toastError(e) }
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">导入模板与规则</h2>
        <PlmPageDesc>
          列映射、校验规则、判重键全是数据 —— 客户改规则 = 改数据，不用发版。
          <b>改完先点「试解析」</b>：五块 JSON 之间有引用关系，分着看都对、拼起来才错，
          而这种错只有解析时才暴露。
        </PlmPageDesc>
      </div>
      <div>
        <el-button v-if="ai.isOn('importTemplate')" @click="openDraft">
          <el-icon style="margin-right: 4px"><MagicStick /></el-icon>AI 从样例起草
        </el-button>
        <el-button @click="openNew"><el-icon style="margin-right: 4px"><Plus /></el-icon>新建</el-button>
        <el-button v-if="activeId" @click="duplicate">复制一份</el-button>
        <el-button v-if="activeId" type="danger" plain @click="remove">删除</el-button>
      </div>
    </div>

    <el-row :gutter="14">
      <el-col :span="5">
        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">模板</h3>
            <span class="plm-field-tag">{{ templates.length }} 份</span>
          </div>
          <div class="plm-card-body" style="padding: 8px" v-loading="loading">
            <div
              v-for="t in templates" :key="t.id" class="plm-tpl-item"
              :class="{ 'plm-tpl-item--active': t.id === activeId }" @click="pick(t.id)"
            >
              <div class="plm-tpl-name">
                {{ t.name || t.tplCode }}
                <el-tag v-if="!t.enabled" size="small" type="info" effect="plain">停用</el-tag>
              </div>
              <div class="plm-tpl-code plm-mono">{{ t.tplCode }} · v{{ t.versionNo }}</div>
            </div>
            <div v-if="!templates.length" class="plm-empty">暂无模板</div>
          </div>
        </div>
      </el-col>

      <el-col :span="19">
        <div class="plm-card">
          <div class="plm-card-head">
            <h3 class="plm-card-title">
              {{ isNew ? '新建模板' : (form.tplCode || '模板') }}
              <span v-if="form.versionNo" class="plm-field-tag">v{{ form.versionNo }}</span>
            </h3>
            <div>
              <el-button size="small" :loading="parsing" @click="tryParse">试解析</el-button>
              <el-button size="small" type="primary" :loading="saving" @click="save">保存</el-button>
            </div>
          </div>
          <div class="plm-card-body">
            <!-- ★ 试解析结果：放在最上面，它是这个页面最该被看见的东西 -->
            <el-alert
              v-if="parseResult" type="success" :closable="false" show-icon style="margin-bottom: 14px"
              :title="`引擎实际认出了 ${parseResult.columnCount} 列 / ${parseResult.ruleCount} 条规则；判重键 ${(parseResult.keyFields||[]).join(' + ') || '（无）'}；落到类型 ${parseResult.typeCode} / 视图 ${parseResult.viewCode}`"
            />
            <el-alert
              v-else type="info" :closable="false" show-icon style="margin-bottom: 14px"
              title="改完先点「试解析」。后端保存时也会用同一个解析器拦一次，但那时你已经填完了整张表 —— 先试解析能让你当场看到引擎实际认出了几条规则。"
            />

            <el-form label-width="110px" @submit.prevent>
              <el-row :gutter="12">
                <el-col :span="8">
                  <el-form-item label="模板编码" required>
                    <el-input v-model="form.tplCode" :disabled="!isNew" maxlength="64" />
                  </el-form-item>
                </el-col>
                <el-col :span="8">
                  <el-form-item label="名称">
                    <el-input v-model="form.name" maxlength="100" />
                  </el-form-item>
                </el-col>
                <el-col :span="8">
                  <el-form-item label="业务类型" required>
                    <el-select v-model="form.bizType" style="width: 100%">
                      <el-option v-for="b in BIZ_TYPES" :key="b.value" :label="b.label" :value="b.value" />
                    </el-select>
                  </el-form-item>
                </el-col>
              </el-row>
              <el-row :gutter="12">
                <el-col :span="6">
                  <el-form-item label="表头行">
                    <el-input-number v-model="form.headerRow" :min="1" :max="20" controls-position="right" style="width: 100%" />
                  </el-form-item>
                </el-col>
                <el-col :span="6">
                  <el-form-item label="数据起始行">
                    <el-input-number v-model="form.dataStartRow" :min="2" :max="99" controls-position="right" style="width: 100%" />
                  </el-form-item>
                </el-col>
                <el-col :span="6">
                  <el-form-item label="Sheet 序号">
                    <el-input-number v-model="form.sheetIndex" :min="0" :max="20" controls-position="right" style="width: 100%" />
                  </el-form-item>
                </el-col>
                <el-col :span="6">
                  <el-form-item label="启用">
                    <el-switch v-model="form.enabled" />
                  </el-form-item>
                </el-col>
              </el-row>
            </el-form>

            <el-tabs>
              <el-tab-pane>
                <template #label>
                  <span :class="{ 'plm-bad': jsonBad(form.columnsJson) }">列映射</span>
                </template>
                <el-input v-model="form.columnsJson" type="textarea" :rows="7" />
                <div class="plm-dim" style="font-size: 11.5px; margin-top: 6px">
                  <span class="plm-mono">[{"col":"A","field":"partNumber","label":"子件编码","required":1}]</span>
                  —— col 是 Excel 列字母，field 是引擎内部字段名（规则与判重键引用的就是这个 field）
                </div>
              </el-tab-pane>

              <el-tab-pane>
                <template #label>
                  <span :class="{ 'plm-bad': jsonBad(form.rulesJson) }">校验规则</span>
                </template>
                <el-input v-model="form.rulesJson" type="textarea" :rows="7" />
                <div class="plm-dim" style="font-size: 11.5px; margin-top: 6px">
                  <span class="plm-mono">[{"code":"R-01","when":{"field":"unit"},"assert":"NOT_BLANK","error":"第 {row} 行单位为空"}]</span>
                  —— when.field 必须是列映射里出现过的 field，否则这条规则<b>永远不会命中</b>（静默失效）
                </div>
              </el-tab-pane>

              <el-tab-pane>
                <template #label>
                  <span :class="{ 'plm-bad': jsonBad(form.keyFieldsJson) }">判重键</span>
                </template>
                <el-input v-model="form.keyFieldsJson" type="textarea" :rows="4" />
                <div class="plm-dim" style="font-size: 11.5px; margin-top: 6px">
                  <span class="plm-mono">["parentCode","partNumber"]</span>
                  —— 判重键映射不到列 ⇒ 每行都当新行 ⇒ 同一份表导两遍就造出两套重复件
                </div>
              </el-tab-pane>

              <el-tab-pane>
                <template #label>
                  <span :class="{ 'plm-bad': jsonBad(form.dictBindJson) }">字典绑定</span>
                </template>
                <el-input v-model="form.dictBindJson" type="textarea" :rows="4" />
                <div class="plm-dim" style="font-size: 11.5px; margin-top: 6px">
                  <span class="plm-mono">{"partCategory":"PART_CATEGORY"}</span>
                  —— 字段 → 字典类型；Excel 里写"零件"还是"PART"都能解析
                </div>
              </el-tab-pane>

              <el-tab-pane>
                <template #label>
                  <span :class="{ 'plm-bad': jsonBad(form.defaultsJson) }">落库默认值</span>
                </template>
                <el-input v-model="form.defaultsJson" type="textarea" :rows="6" />
                <div class="plm-dim" style="font-size: 11.5px; margin-top: 6px">
                  <span class="plm-mono">{"typeCode":"MECHANICAL_PART","viewCode":"DESIGN","ibaMap":{"materialText":"MATERIAL"}}</span>
                  —— 换一个目标软类型 = 改一行 JSON
                </div>
              </el-tab-pane>
            </el-tabs>
          </div>
        </div>
      </el-col>
    </el-row>
    <el-dialog v-model="draftDlg" title="AI 从样例起草导入模板" width="900px">
      <el-form label-width="96px" size="small">
        <el-form-item label="基础模板">
          <el-select v-model="draftForm.base" style="width: 320px">
            <el-option v-for="t in templates" :key="t.id" :value="t.tplCode" :label="`${t.tplCode}（${t.name}）`" />
          </el-select>
          <span class="plm-dim" style="margin-left: 8px">字段全集、校验规则、字典绑定都从它来</span>
        </el-form-item>
        <el-form-item label="样例文件">
          <input type="file" accept=".xlsx" @change="(e) => (draftForm.file = e.target.files[0] || null)" />
        </el-form-item>
        <el-form-item label="表头行">
          <el-input-number v-model="draftForm.headerRow" :min="1" :max="20" placeholder="自动识别" />
          <span class="plm-dim" style="margin-left: 8px">不填 = 自动识别</span>
        </el-form-item>
        <el-form-item label="新模板名"><el-input v-model="draftForm.name" placeholder="不填 = AI 起草：样例文件名" style="width: 320px" /></el-form-item>
        <el-form-item><el-button type="primary" :loading="draftBusy" @click="runDraft">起草</el-button></el-form-item>
      </el-form>
      <template v-if="draftRes">
        <el-alert v-if="draftRes.degradeReason" :type="draftRes.draft ? 'warning' : 'error'" :closable="false" :title="draftRes.degradeReason" style="margin-bottom: 8px" />
        <AiDraftPreview v-if="draftRes.draft" :draft="draftRes.draft" show-link />
        <el-table v-else :data="(draftRes.columns || []).filter((c) => c.header)" border size="small" max-height="320">
          <el-table-column prop="col" label="列" width="60" />
          <el-table-column prop="header" label="样例表头" width="160" />
          <el-table-column label="判断为"><template #default="{ row }">{{ row.used ? row.field : '（不用）' }}</template></el-table-column>
          <el-table-column prop="source" label="来源" width="80" />
        </el-table>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.plm-tpl-item { padding: 9px 12px; border-radius: var(--plm-radius-sm); cursor: pointer; transition: background 0.12s; }
.plm-tpl-item:hover { background: var(--plm-bg-subtle); }
.plm-tpl-item--active { background: var(--plm-primary-soft); }
.plm-tpl-name { font-size: 13px; color: var(--plm-text-1); display: flex; align-items: center; gap: 6px; }
.plm-tpl-code { margin-top: 2px; font-size: 11.5px; color: var(--plm-text-3); }
.plm-dim { color: var(--plm-text-3); }
.plm-bad { color: var(--el-color-danger); }
</style>
