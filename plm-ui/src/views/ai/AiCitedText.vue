<script setup>
import { computed } from 'vue'
import { useRouter } from 'vue-router'

/**
 * 带引用的 AI 文字：[[编码]] 渲染成可点链接（按服务端给的 kind 跳到物料 / 文档 / 变更列表），
 * 「〔已拦截：…〕」片段标红。编码是否可信由服务端 CitationGuard 判，这里只负责显示。
 *
 * @prop text       AI 或代码给的文字
 * @prop citations  服务端校验过的引用 [{partNumber, kind}]；不在里面的编码按物料处理
 */
const props = defineProps({
  text: { type: String, default: '' },
  citations: { type: Array, default: () => [] }
})
const router = useRouter()

const KIND_TARGET = { PART: '/parts', DOC: '/doc', CHANGE: '/change', TASK: '/project/tasks' }
const kindOf = computed(() => Object.fromEntries(props.citations.map((c) => [c.partNumber, c.kind || 'PART'])))

const segments = computed(() => {
  const text = props.text || ''
  const out = []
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

function go(code) {
  router.push({ path: KIND_TARGET[kindOf.value[code]] || '/parts', query: { keyword: code } })
}
</script>

<template>
  <span class="ai-cited"><template v-for="(s, i) in segments" :key="i"><a v-if="s.code" class="plm-link" @click="go(s.code)">{{ s.code }}</a><span v-else-if="s.blocked" class="ai-blocked">{{ s.blocked }}</span><template v-else>{{ s.t }}</template></template></span>
</template>

<style scoped>
.ai-cited { white-space: pre-wrap; }
.ai-blocked { color: var(--plm-danger); }
</style>
