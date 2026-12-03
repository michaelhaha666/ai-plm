<script setup>
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { aiApi, docApi } from '@/api'

/**
 * AI 属性填充（L2）：原文 → AI 起草属性草稿 → 去审阅队列确认。
 *
 * <p>原文三种来源：粘贴文字；该物料<b>已关联的图纸</b>；临时上传一个文件。后两种由后端读 PDF 文字层 /
 * 纯文本（CAD 导出的 PDF 图纸，标题栏就是文字），收窄到标题栏附近后走同一个起草流程 ——
 * 每个值仍要能在原文里找到出处。扫描件没有文字层，后端会如实拒绝并说明（图像识别尚未启用）。
 *
 * <p>这里<b>不会改任何数据</b>：结果是一份待确认的草稿。草稿列表以服务端返回为准。
 */
const props = defineProps({
  modelValue: { type: Boolean, default: false },
  partNumber: { type: String, default: '' },
  /** 物料详情页的「相关文档」（docApi.byPart 的结果） */
  docs: { type: Array, default: () => [] }
})
const emit = defineEmits(['update:modelValue'])
const router = useRouter()

const mode = ref('text') // text | doc | file
const text = ref('')
const docId = ref(null)
const uploaded = ref(null)
const uploading = ref(false)
const progress = ref(0)
const loading = ref(false)
const result = ref(null)
const error = ref('')

watch(
  () => props.modelValue,
  (v) => {
    if (v) {
      result.value = null
      error.value = ''
      uploaded.value = null
      docId.value = props.docs.length === 1 ? props.docs[0].docId : null
      mode.value = props.docs.length ? 'doc' : 'text'
    }
  }
)

const canRun = computed(() =>
  mode.value === 'text' ? !!text.value.trim() : mode.value === 'doc' ? !!docId.value : !!uploaded.value)

async function onPick(f) {
  uploading.value = true
  progress.value = 0
  error.value = ''
  try {
    uploaded.value = await docApi.upload(f.raw, (p) => (progress.value = p))
  } catch (e) {
    error.value = e.message
  } finally {
    uploading.value = false
  }
}

async function run() {
  if (!canRun.value) return
  loading.value = true
  error.value = ''
  result.value = null
  try {
    if (mode.value === 'text') {
      result.value = await aiApi.fillAttributes(props.partNumber, text.value)
    } else {
      let fileId = uploaded.value?.id
      if (mode.value === 'doc') {
        // 关联记录里没有文件 id：取文档当前版本的主文件
        fileId = (await docApi.detail(docId.value)).header.fileId
      }
      result.value = await aiApi.fillAttributesFromFile(props.partNumber, fileId)
    }
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}

function goReview() {
  emit('update:modelValue', false)
  router.push('/ai/review')
}
</script>

<template>
  <el-dialog :model-value="modelValue" title="AI 填充属性" width="640px"
             @update:model-value="(v) => emit('update:modelValue', v)">
    <p class="plm-dim" style="margin-top: 0">
      给 <span class="plm-mono">{{ partNumber }}</span> 提供原文（图纸、规格书、邮件……），AI 只会<strong>起草</strong>一份属性草稿，
      <strong>不会直接修改数据</strong>；在审阅队列确认后才生效。
    </p>

    <el-radio-group v-model="mode" style="margin-bottom: 10px" data-test="fill-mode">
      <el-radio-button value="doc" :disabled="!docs.length">从关联图纸读取{{ docs.length ? '' : '（无）' }}</el-radio-button>
      <el-radio-button value="file">上传文件</el-radio-button>
      <el-radio-button value="text">粘贴文字</el-radio-button>
    </el-radio-group>

    <el-select v-if="mode === 'doc'" v-model="docId" placeholder="选择一份关联文档" style="width: 100%">
      <el-option v-for="d in docs" :key="d.id" :value="d.docId" :label="`${d.docNumber} ${d.docName}（${d.docVersion}）`" />
    </el-select>

    <div v-else-if="mode === 'file'">
      <el-upload :auto-upload="false" :show-file-list="false" :on-change="onPick" accept=".pdf,.txt,.md,.csv">
        <el-button :loading="uploading">选择文件（PDF / txt / md / csv）</el-button>
      </el-upload>
      <el-progress v-if="uploading" :percentage="progress" style="margin-top: 8px" />
      <div v-else-if="uploaded" style="margin-top: 8px">已上传：{{ uploaded.fileName }}</div>
    </div>

    <el-input v-else v-model="text" type="textarea" :rows="7" maxlength="4000" show-word-limit
              placeholder="例：材质 Q355B，表面处理 Fe/Zn12，单件重量 12.5 kg……" data-test="fill-text" />

    <p v-if="mode !== 'text'" class="plm-dim" style="font-size: 12px; margin: 8px 0 0">
      读取的是 PDF 的文字层（CAD 导出的图纸标题栏就是文字）；扫描件 / 照片没有文字层，会提示无法读取。
    </p>

    <el-alert v-if="error" type="error" :title="error" :closable="false" show-icon style="margin-top: 12px" />

    <template v-if="result">
      <el-alert v-if="result.degraded" type="warning" :closable="false" show-icon style="margin-top: 12px"
                title="AI 暂不可用" :description="result.degradeReason" />
      <template v-else>
        <div v-if="result.answer" style="margin-top: 12px; white-space: pre-wrap">{{ result.answer }}</div>
        <el-alert v-if="result.drafts?.length" type="success" :closable="false" show-icon style="margin-top: 12px"
                  :title="`已起草 ${result.drafts.length} 份草稿，数据尚未改变`"
                  :description="result.drafts.map((d) => d.summary).join('；')" data-test="fill-drafts" />
        <el-alert v-else type="info" :closable="false" show-icon style="margin-top: 12px"
                  title="没有产出草稿" description="原文里可能没有能确定的属性值，或物料状态不允许填充（见上方说明）。" />
      </template>
    </template>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">关闭</el-button>
      <el-button v-if="result?.drafts?.length" type="success" @click="goReview">去审阅队列确认</el-button>
      <el-button class="plm-ai-btn" :loading="loading" :disabled="!canRun || uploading" @click="run"><el-icon style="margin-right: 4px"><MagicStick /></el-icon>让 AI 起草</el-button>
    </template>
  </el-dialog>
</template>
