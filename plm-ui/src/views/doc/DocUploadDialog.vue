<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { docApi, metaApi, partApi } from '@/api'
import { toastError } from '@/api/request'
import { fmtSize } from '@/utils/labels'

/**
 * 上传文档：选文件 → 上传（带进度）→ 识别 → 预填表单 → 人确认 → 建文档。
 *
 * <p>AI 原生的落点（docs/21 §3 文档行）：编码 / 名称 / 类型 / 目录 / 关联物料由识别给出，
 * 人只做"看一眼、改不对的、点确定"。识别依据逐条列出 —— 建议必须说得出为什么，
 * 否则人没法判断该不该信。
 */
const props = defineProps({
  modelValue: Boolean,
  folders: { type: Array, default: () => [] },
  defaultFolderId: { type: String, default: null }
})
const emit = defineEmits(['update:modelValue', 'created'])

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

const docTypes = ref([])
const step = ref('pick') // pick → uploading → form
const progress = ref(0)
const file = ref(null) // 上传结果（vault_file）
const rec = ref(null) // 识别结果
const saving = ref(false)
const form = ref({})
const partOptions = ref([])
const partLoading = ref(false)

const folderTree = computed(() => {
  const byId = new Map(props.folders.map((f) => [f.id, { ...f, children: [] }]))
  const roots = []
  byId.forEach((f) => (f.parentId && byId.has(f.parentId) ? byId.get(f.parentId).children.push(f) : roots.push(f)))
  return roots
})

watch(visible, async (v) => {
  if (!v) return
  step.value = 'pick'
  progress.value = 0
  file.value = null
  rec.value = null
  form.value = {}
  if (!docTypes.value.length) {
    try {
      const all = await metaApi.listTypes()
      const root = all.find((t) => t.typeCode === 'DOCUMENT')
      docTypes.value = all.filter((t) => root && t.parentId === root.id && t.enabled)
    } catch (e) {
      toastError(e)
    }
  }
})

async function onPick(uploadFile) {
  step.value = 'uploading'
  progress.value = 0
  try {
    file.value = await docApi.upload(uploadFile.raw, (p) => (progress.value = p))
    rec.value = await docApi.recognize(file.value.id)
    const r = rec.value
    partOptions.value = (r.parts || []).map((p) => ({ id: p.partId, partNumber: p.partNumber, name: p.name }))
    form.value = {
      name: r.suggestedName || '',
      typeId: r.suggestedTypeId || docTypes.value[0]?.id || null,
      folderId: r.suggestedFolderId || props.defaultFolderId || null,
      partId: r.parts?.length === 1 ? r.parts[0].partId : null,
      linkType: 'DESCRIBES',
      description: ''
    }
    step.value = 'form'
  } catch (e) {
    toastError(e)
    step.value = 'pick'
  }
}

async function searchParts(kw) {
  if (!kw) return
  partLoading.value = true
  try {
    const r = await partApi.page({ current: 1, size: 20, keyword: kw })
    partOptions.value = (r.records || []).map((p) => ({ id: p.id, partNumber: p.partNumber, name: p.name }))
  } catch (e) {
    toastError(e)
  } finally {
    partLoading.value = false
  }
}

async function save() {
  if (!form.value.name || !form.value.typeId) {
    ElMessage.warning('名称和类型必填')
    return
  }
  saving.value = true
  try {
    const d = await docApi.create({ ...form.value, fileId: file.value.id })
    ElMessage.success(`已建文档 ${d.header.docNumber}`)
    visible.value = false
    emit('created', d)
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <el-dialog v-model="visible" title="上传文档" width="620px" :close-on-click-modal="false">
    <el-upload v-if="step === 'pick'" drag :auto-upload="false" :show-file-list="false" :on-change="onPick">
      <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
      <div class="el-upload__text">把图纸 / 文件拖到这里，或<em>点击选择</em></div>
      <template #tip>
        <div class="plm-dim" style="font-size: 12px">
          上传后会自动识别文件名里的物料编码 / 图号，并建议类型、名称与目录；同一份内容重复上传只存一份。
        </div>
      </template>
    </el-upload>

    <div v-else-if="step === 'uploading'" style="padding: 24px 8px">
      <div style="margin-bottom: 8px">正在上传…（上传期间可以继续用其他页面）</div>
      <el-progress :percentage="progress" />
    </div>

    <template v-else>
      <div class="plm-dim" style="margin-bottom: 10px; font-size: 13px">
        文件：<b>{{ file?.fileName }}</b>（{{ fmtSize(file?.fileSize) }}）
      </div>
      <div class="plm-rec-box">
        <div>
          <el-tag size="small" type="warning" effect="dark" style="margin-right: 6px">AI 建议</el-tag>
          以下字段已按识别结果预填，请核对后保存
        </div>
        <ul style="margin: 6px 0 0; padding-left: 18px; font-size: 12px">
          <li v-for="(n, i) in rec?.notes || []" :key="i">{{ n }}</li>
        </ul>
      </div>
      <el-form label-width="80px">
        <el-form-item label="名称" required><el-input v-model="form.name" /></el-form-item>
        <el-form-item label="类型" required>
          <el-select v-model="form.typeId" style="width: 100%">
            <el-option v-for="t in docTypes" :key="t.id" :value="t.id" :label="t.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="目录">
          <el-tree-select v-model="form.folderId" :data="folderTree" node-key="id" check-strictly clearable
                          :props="{ label: 'name', children: 'children' }" :render-after-expand="false"
                          style="width: 100%" />
        </el-form-item>
        <el-form-item label="关联物料">
          <el-select v-model="form.partId" filterable remote clearable :remote-method="searchParts"
                     :loading="partLoading" placeholder="输入编码或名称搜索" style="width: 100%">
            <el-option v-for="p in partOptions" :key="p.id" :value="p.id" :label="`${p.partNumber} ${p.name}`" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="form.partId" label="关联方式">
          <el-radio-group v-model="form.linkType">
            <el-radio value="DESCRIBES">描述（这是它的图纸）</el-radio>
            <el-radio value="REFERENCE">参考</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="说明"><el-input v-model="form.description" type="textarea" :rows="2" /></el-form-item>
      </el-form>
    </template>

    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button v-if="step === 'form'" type="primary" :loading="saving" @click="save">保存</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.plm-rec-box {
  background: var(--el-color-info-light-9);
  border-radius: 4px;
  padding: 10px 12px;
  margin-bottom: 12px;
  font-size: 13px;
  color: var(--el-text-color-regular);
}
</style>
