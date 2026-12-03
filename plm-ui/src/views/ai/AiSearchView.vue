<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { aiApi } from '@/api'
import { useAiStatus } from '@/modules/aiStatus'

/**
 * 一句话检索（docs/21 §3.5 PA 样板）。
 *
 * <p>页面只做三件事：问、显示带出处的回答、把"AI 这一轮做了什么"摊开给人看。
 * 回答里的 [[编码]] 已经过服务端校验（必须出自本轮工具结果），这里渲染成链接；
 * 被拦截的编码显示为醒目的"已拦截"，不渲染成链接 —— 链到一个不存在 / 未核实的对象只会误导。
 *
 * <p>入口显隐跟 AI_SEARCH 能力走（AI-D6）：能力不生效时，本页给出原因并指向结构化筛选（人工兜底）。
 */
const route = useRoute()
const router = useRouter()
const ai = useAiStatus()

const question = ref('')
const loading = ref(false)
const result = ref(null)
const error = ref('')

const enabled = computed(() => ai.isOn('search'))
const blockedReason = computed(() => {
  const s = ai.status.value
  if (!s) return '拿不到 AI 状态'
  if (!s.core?.effective) return s.core?.blockedReason || 'AI 总开关未启用'
  return s.search?.blockedReason || ''
})

const EXAMPLES = ['减速机总成由哪些零件组成？', '轴承 6206 被哪些产品用到？', '有哪些变更单还没关闭？', '一共有多少物料、多少棵 BOM 已发布？']

/** 回答拆成文本段与编码段：[[编码]] → 链接；其余原样（含"〔已拦截：…〕"） */
const segments = computed(() => {
  const text = result.value?.answer || ''
  const out = []
  // 编码与「已拦截」片段分开切：只把拦截那一段标红，不连累前后的正常文字
  const re = /\[\[([^\[\]\s]{1,64})]]|(〔已拦截：[^〕]*〕)/g
  let last = 0
  let m
  while ((m = re.exec(text))) {
    if (m.index > last) out.push({ t: text.slice(last, m.index) })
    out.push(m[1] ? { code: m[1] } : { blocked: m[2] })
    last = re.lastIndex
  }
  if (last < text.length) out.push({ t: text.slice(last) })
  return out
})

async function ask(q) {
  const text = (q ?? question.value).trim()
  if (!text) return
  question.value = text
  loading.value = true
  error.value = ''
  result.value = null
  if (route.query.q !== text) router.replace({ query: { q: text } })
  try {
    result.value = await aiApi.search(text)
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}

/** 编码 → 对象类别（服务端引用校验给的 kind；老版本后端没有 kind 时按物料处理） */
const kindOf = computed(() => Object.fromEntries((result.value?.citations || []).map((c) => [c.partNumber, c.kind || 'PART'])))
const KIND_TARGET = {
  PART: { path: '/parts', label: '物料列表' },
  DOC: { path: '/doc', label: '图文档库' },
  CHANGE: { path: '/change', label: '变更单' }
}
const target = (code) => KIND_TARGET[kindOf.value[code]] || KIND_TARGET.PART

function openCode(code) {
  router.push({ path: target(code).path, query: { keyword: code } })
}

// 顶栏"问 AI"带着问题跳过来：?q=...（★ 必须 watch，已在本页时再问只有 query 变，docs/20 坑 12）
watch(
  () => route.query.q,
  (q) => {
    if (q && String(q) !== question.value && enabled.value) ask(String(q))
  }
)

onMounted(async () => {
  await ai.load(true)
  if (route.query.q && enabled.value) ask(String(route.query.q))
})
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">一句话检索</h2>
        <PlmPageDesc>
          用自然语言问物料、BOM 与引用关系。AI 只能通过只读工具取数，回答里的编码都经过系统核实；
          需要精确条件时请用<a class="plm-link" @click="router.push('/parts')">物料列表</a>的结构化筛选。
        </PlmPageDesc>
      </div>
    </div>

    <el-alert v-if="ai.status.value && !enabled" type="info" :closable="false" show-icon
              title="一句话检索当前不可用" :description="blockedReason + '。可改用物料列表的结构化筛选。'" />

    <template v-else>
      <!--
        提问区做成一整块卡片：输入框、按钮、示例行、下面的告警与回答卡片共用同一条左右边界。
        ★ 原来输入框写死 max-width: 640px，而告警条是全宽的 —— 一窄一宽看上去像没对齐，
        用户第一眼会以为页面布局坏了。宽度由容器决定，别由单个控件决定。
      -->
      <div class="plm-card ai-ask">
        <div class="plm-card-body">
          <div class="ai-ask-row">
            <el-input v-model="question" class="ai-ask-input" placeholder="例如：减速机总成由哪些零件组成？"
                      clearable maxlength="500" @keyup.enter="ask()" />
            <el-button type="primary" class="ai-ask-btn" :loading="loading" @click="ask()">问</el-button>
          </div>
          <div class="ai-ask-ex">
            <span class="plm-dim">试试：</span>
            <a v-for="e in EXAMPLES" :key="e" class="plm-link" @click="ask(e)">{{ e }}</a>
          </div>
        </div>
      </div>

      <el-alert v-if="ai.modelHint()" type="warning" :closable="false" show-icon style="margin-bottom: 12px"
                title="站内模型暂不可用，提问会得到降级提示" :description="ai.modelHint()" />

      <el-alert v-if="error" type="error" :title="error" :closable="false" show-icon />

      <div v-if="loading" class="plm-card"><div class="plm-card-body plm-dim">AI 正在查询…（可能会调用几次工具）</div></div>

      <template v-if="result">
        <el-alert v-if="result.degraded" type="warning" :closable="false" show-icon title="AI 暂不可用"
                  :description="result.degradeReason" />

        <div v-else class="plm-card" data-test="ai-answer">
          <div class="plm-card-head">
            <span class="plm-card-title">回答</span>
            <span class="plm-dim plm-mono" style="font-size: 12px">{{ result.modelRef }} · {{ result.promptVersion }} · {{ result.durationMs }}ms</span>
          </div>
          <div class="plm-card-body" style="white-space: pre-wrap; line-height: 1.8">
            <template v-for="(s, i) in segments" :key="i">
              <a v-if="s.code" class="plm-link plm-mono" :title="'在' + target(s.code).label + '中查看 ' + s.code" @click="openCode(s.code)">{{ s.code }}</a>
              <span v-else-if="s.blocked" class="ai-blocked">{{ s.blocked }}</span>
              <span v-else>{{ s.t }}</span>
            </template>
          </div>
          <div v-if="result.blockedCodes?.length" class="plm-card-body" style="padding-top: 0">
            <el-alert type="error" :closable="false" show-icon
                      :title="`有 ${result.blockedCodes.length} 个编码未经查询核实，已拦截：${result.blockedCodes.join('、')}`"
                      description="这些编码不在本轮工具查到的结果里（可能是 AI 编造的），请勿据此操作。" />
          </div>
        </div>

        <div v-if="result.steps?.length" class="plm-card" style="margin-top: 12px">
          <div class="plm-card-head"><span class="plm-card-title">AI 做了什么（{{ result.steps.length }} 次工具调用）</span></div>
          <el-table v-loading="loading" :data="result.steps" size="small">
            <el-table-column label="工具" width="180">
              <template #default="{ row }"><span class="plm-mono">{{ row.tool }}</span></template>
            </el-table-column>
            <el-table-column label="参数" min-width="220">
              <template #default="{ row }"><span class="plm-mono plm-dim">{{ JSON.stringify(row.args) }}</span></template>
            </el-table-column>
            <el-table-column label="结果" min-width="260">
              <template #default="{ row }">
                <el-tag v-if="row.isError" type="warning" size="small" style="margin-right: 6px">未取到</el-tag>{{ row.summary }}
              </template>
            </el-table-column>
            <el-table-column label="耗时" width="80">
              <template #default="{ row }">{{ row.durationMs }}ms</template>
            </el-table-column>
          </el-table>
        </div>
      </template>
    </template>
  </div>
</template>

<style scoped>
.ai-ask {
  margin-bottom: 12px;
}
.ai-ask-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
/* 输入框吃掉剩余宽度：宽度由容器定，不写死像素 */
.ai-ask-input {
  flex: 1 1 auto;
  min-width: 0;
}
.ai-ask-btn {
  flex: none;
}
.ai-ask-ex {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 14px;
  margin-top: 10px;
}
.ai-blocked {
  color: var(--el-color-danger);
  font-weight: 600;
}
</style>
