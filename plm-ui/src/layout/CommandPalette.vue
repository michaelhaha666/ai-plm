<script setup>
/**
 * 命令面板（Ctrl / ⌘ + K）：一个输入框到达任何页面和任何对象。
 *
 * 设计取舍：
 * - 页面在本地即时匹配；物料 / BOM / 文档 / 变更单并行查后端，谁先回来谁先出，互不阻塞；
 * - 某一类没权限或接口失败时只是那一组不出现，不弹错误 —— 用户是来找东西的，不是来排障的；
 * - 最后一项永远是「问 AI」（能力开着时），把同一句话原样带过去，不用重打；
 * - 全键盘可用：↑↓ 选择、Enter 打开、Esc 关闭。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { bomApi, changeApi, docApi, partApi } from '@/api'
import { useNav } from '@/modules/nav'
import { stateLabel } from '@/utils/labels'
import { statusOf } from '@/utils/status'

const props = defineProps({ modelValue: { type: Boolean, default: false } })
const emit = defineEmits(['update:modelValue'])
const router = useRouter()
const { groups, ai, auth } = useNav()

const q = ref('')
const input = ref(null)
const listEl = ref(null)
const active = ref(0)
const remote = ref({})
const pending = ref(0)

const RECENT_KEY = 'plm.palette.recent'
const recent = ref([])
function loadRecent() {
  try {
    const v = JSON.parse(localStorage.getItem(RECENT_KEY) || '[]')
    recent.value = Array.isArray(v) ? v : []
  } catch {
    recent.value = []
  }
}
function remember(it) {
  if (it.kind !== 'page') return
  recent.value = [it.to, ...recent.value.filter((p) => p !== it.to)].slice(0, 6)
  try {
    localStorage.setItem(RECENT_KEY, JSON.stringify(recent.value))
  } catch {
    /* 记不住最近访问不影响使用 */
  }
}

const pages = computed(() =>
  groups.value.flatMap((g) => g.items.map((i) => ({
    kind: 'page', key: 'p:' + i.path, icon: i.icon, title: i.title, sub: g.name === i.title ? '' : g.name, to: i.path, usable: i.usable
  })))
)

const SOURCES = [
  { key: 'part', label: '物料', run: (k) => partApi.page({ keyword: k, current: 1, size: 5 }),
    map: (r) => ({ icon: 'Files', code: r.partNumber, title: r.name, sub: `${r.currentVersion || ''} · ${stateLabel(r.lifecycleState)}`, to: `/parts/${r.id}` }) },
  { key: 'bom', label: 'BOM', run: (k) => bomApi.pageStructures({ keyword: k, current: 1, size: 5 }),
    map: (r) => ({ icon: 'Share', code: r.parentPartNumber, title: r.parentPartName, sub: `${r.viewName} · ${statusOf('bom', r.stateCode).label}`, to: `/bom/editor/${r.id}` }) },
  { key: 'doc', label: '文档', run: (k) => docApi.page({ keyword: k, current: 1, size: 5 }),
    map: (r) => ({ icon: 'Document', code: r.docNumber, title: r.name || r.title, sub: stateLabel(r.stateCode || r.lifecycleState), to: `/doc/${r.id}` }) },
  { key: 'change', label: '变更单', run: (k) => changeApi.page({ keyword: k, current: 1, size: 5 }),
    map: (r) => ({ icon: 'Promotion', code: r.changeNo, title: r.name, sub: r.changeType, to: { path: '/change', query: { id: r.id } } }) }
]

let timer = null
let seq = 0
watch(q, (v) => {
  active.value = 0
  clearTimeout(timer)
  const k = v.trim()
  const mine = ++seq
  if (k.length < 2) {
    remote.value = {}
    pending.value = 0
    return
  }
  timer = setTimeout(() => {
    pending.value = SOURCES.length
    const fresh = {}
    SOURCES.forEach((s) => {
      s.run(k)
        .then((p) => {
          // 只认最后一次输入的结果：慢的旧请求回来不能盖掉新的
          if (mine === seq) fresh[s.key] = (p?.records || []).map((r) => ({ kind: s.key, key: s.key + r.id, ...s.map(r) }))
        })
        .catch(() => {
          // 没权限 / 接口失败：这一组不出现即可（见组件头注释）
          if (mine === seq) fresh[s.key] = []
        })
        .finally(() => {
          if (mine !== seq) return
          pending.value -= 1
          remote.value = { ...fresh }
        })
    })
  }, 180)
})

const sections = computed(() => {
  const k = q.value.trim().toLowerCase()
  const out = []
  if (!k) {
    const rec = recent.value.map((p) => pages.value.find((x) => x.to === p)).filter(Boolean)
    if (rec.length) out.push({ label: '最近访问', items: rec })
    const seen = new Set(rec.map((r) => r.to))
    const common = ['/parts', '/bom', '/doc', '/change', '/process/route', '/dashboard']
    const rest = pages.value.filter((p) => common.includes(p.to) && !seen.has(p.to))
    if (rest.length) out.push({ label: '常用页面', items: rest })
    return out
  }
  const hit = pages.value
    .filter((p) => p.title.toLowerCase().includes(k) || p.sub.toLowerCase().includes(k) || p.to.includes(k))
    .sort((a, b) => Number(b.title.toLowerCase().includes(k)) - Number(a.title.toLowerCase().includes(k)) || Number(b.usable) - Number(a.usable))
    .slice(0, 6)
  if (hit.length) out.push({ label: '页面', items: hit })
  for (const s of SOURCES) if (remote.value[s.key]?.length) out.push({ label: s.label, items: remote.value[s.key] })
  if (!auth.isPublicDemo && ai.isOn('search')) {
    out.push({ label: 'AI', items: [{ kind: 'ai', key: 'ai', icon: 'MagicStick', title: `问 AI：${q.value.trim()}`, sub: '', to: { path: '/ai/search', query: { q: q.value.trim() } } }] })
  }
  return out
})
const flat = computed(() => sections.value.flatMap((s) => s.items))
watch(flat, (f) => { if (active.value >= f.length) active.value = Math.max(0, f.length - 1) })

function close() {
  emit('update:modelValue', false)
}
function go(it) {
  if (!it) return
  remember(it)
  close()
  router.push(it.to)
}
function move(d) {
  const n = flat.value.length
  if (!n) return
  active.value = (active.value + d + n) % n
  nextTick(() => listEl.value?.querySelector('.is-active')?.scrollIntoView({ block: 'nearest' }))
}
function onKey(e) {
  // 输入法正在组词时，回车是"上屏"不是"打开"
  if (e.isComposing) return
  if (e.key === 'ArrowDown') { e.preventDefault(); move(1) }
  else if (e.key === 'ArrowUp') { e.preventDefault(); move(-1) }
  else if (e.key === 'Enter') { e.preventDefault(); go(flat.value[active.value]) }
  else if (e.key === 'Escape') { e.preventDefault(); close() }
  else if (e.key === 'Tab') e.preventDefault()
}
function onGlobal(e) {
  if ((e.ctrlKey || e.metaKey) && !e.shiftKey && !e.altKey && e.key.toLowerCase() === 'k') {
    e.preventDefault()
    emit('update:modelValue', !props.modelValue)
  }
}
let back = null
watch(() => props.modelValue, async (v) => {
  if (v) {
    back = document.activeElement
    q.value = ''
    active.value = 0
    loadRecent()
    await nextTick()
    input.value?.focus()
  } else {
    seq++
    back?.focus?.()
  }
})
onMounted(() => window.addEventListener('keydown', onGlobal))
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onGlobal)
  clearTimeout(timer)
})
</script>

<template>
  <Teleport to="body">
    <Transition name="cp">
      <div v-if="modelValue" class="cp-mask" @mousedown.self="close">
        <div class="cp" role="dialog" aria-modal="true" aria-label="全局搜索" @keydown="onKey">
          <div class="cp-in">
            <el-icon :size="18"><Search /></el-icon>
            <input ref="input" v-model="q" type="text" role="combobox" aria-expanded="true" aria-controls="cp-list"
                   :aria-activedescendant="flat.length ? 'cp-' + active : undefined"
                   placeholder="搜索页面、物料编码、BOM、文档、变更单" autocomplete="off" spellcheck="false" data-test="palette-input" />
            <el-icon v-if="pending > 0" class="is-loading" aria-label="搜索中"><Loading /></el-icon>
            <kbd class="plm-kbd">Esc</kbd>
          </div>
          <div id="cp-list" ref="listEl" class="cp-list" role="listbox">
            <template v-for="s in sections" :key="s.label">
              <div class="cp-label">{{ s.label }}</div>
              <div v-for="it in s.items" :id="'cp-' + flat.indexOf(it)" :key="it.key" class="cp-item" role="option"
                   :class="{ 'is-active': flat[active] === it, 'cp-item--ai': it.kind === 'ai' }"
                   :aria-selected="flat[active] === it"
                   @mousemove="active = flat.indexOf(it)" @click="go(it)">
                <el-icon :size="16"><component :is="it.icon" /></el-icon>
                <span v-if="it.code" class="plm-mono">{{ it.code }}</span>
                <span class="cp-title">{{ it.title }}</span>
                <span class="cp-sub">{{ it.sub }}</span>
              </div>
            </template>
            <div v-if="!flat.length && pending <= 0" class="cp-none">没有匹配的结果。换个编码片段或名称试试。</div>
          </div>
          <div class="cp-foot"><span><kbd class="plm-kbd">↑</kbd> <kbd class="plm-kbd">↓</kbd> 选择</span><span><kbd class="plm-kbd">Enter</kbd> 打开</span></div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.cp-mask { position: fixed; inset: 0; z-index: 3000; background: rgba(8, 20, 20, .36); display: flex; justify-content: center; align-items: flex-start; padding: 12vh 16px 16px; }
.cp { width: min(640px, 100%); max-height: 70vh; display: flex; flex-direction: column; background: var(--plm-bg-raised); border-radius: 14px; box-shadow: var(--plm-shadow-pop); overflow: hidden; }
.cp-in { display: flex; align-items: center; gap: 12px; padding: 0 16px; height: 56px; flex: none; border-bottom: 1px solid var(--plm-border); color: var(--plm-text-3); }
.cp-in input { flex: 1; min-width: 0; height: 100%; border: 0; outline: 0; background: none; font: inherit; font-size: 16px; color: var(--plm-text-1); }
.cp-in input::placeholder { color: var(--plm-text-4); }
.cp-list { overflow-y: auto; padding: 6px 8px 10px; }
.cp-label { padding: 10px 10px 4px; font-size: 12px; color: var(--plm-text-3); }
.cp-item { display: flex; align-items: center; gap: 10px; height: 38px; padding: 0 10px; border-radius: 8px; font-size: 14px; color: var(--plm-text-1); cursor: pointer; }
.cp-item .el-icon { color: var(--plm-text-3); flex: none; }
.cp-item.is-active { background: var(--plm-primary-soft); }
.cp-item.is-active .el-icon { color: var(--plm-primary); }
.cp-item--ai .el-icon, .cp-item--ai.is-active .el-icon { color: var(--plm-ai); }
.cp-item--ai.is-active { background: var(--plm-ai-bg); }
.cp-title { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cp-sub { margin-left: auto; flex: none; font-size: 12px; color: var(--plm-text-3); }
.cp-none { padding: 32px 16px; text-align: center; color: var(--plm-text-3); }
.cp-foot { display: flex; gap: 16px; padding: 8px 16px; border-top: 1px solid var(--plm-border); font-size: 12px; color: var(--plm-text-3); }
.cp-enter-active, .cp-leave-active { transition: opacity .12s; }
.cp-enter-from, .cp-leave-to { opacity: 0; }
</style>
