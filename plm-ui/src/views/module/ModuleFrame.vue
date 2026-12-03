<script setup>
/**
 * 模块框架页 —— 所有「尚未开发」的模块共用这一个页面。
 *
 * 【为什么要共用而不是一个模块写一个页面】
 * 会有 ~45 个模块走这里。一个模块写一个 Vue 文件的话：
 *   ① 45 份高度重复的模板，改一处样式要改 45 遍；
 *   ② 更要命的是内容会**腐烂** —— 手写的"计划能力清单"没人回头维护，
 *      半年后它就是一份骗人的文档。而共用组件的内容全部来自
 *      modules/registry.js（一份数据）+ 真实接口（能力/表清单），
 *      改注册表即改页面，不存在"文档过期"这个状态。
 *
 * 【这一页要回答什么】
 * 使用者点进来最想知道的是"这个模块是不是一片空白"。所以页面的组织顺序是：
 *   定位 → 现在能不能用 → 数据模型到哪一步了（**带真实行数的硬证据**）→ 计划做什么 → 依赖谁
 * 其中「数据模型」一节的表清单是从库里读的：注册表声明了表名，
 * 一旦库里的表不存在，页面直接标红 —— **框架页因此能自证**，
 * 而不是让读者相信一句"框架已具备"的自我声明。
 */
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { MODULE_STATUS } from '@/modules/registry'
import { usePlatformData } from '@/modules/platformData'

const route = useRoute()
const { load, capMap, tablesByNames, error, loading } = usePlatformData()

/**
 * 页签：五张卡片平铺时，一屏里既有"能力开关"又有"计划做什么"，
 * 读者要自己在长页面里找"现在到底能不能用"。按问题分组后，
 * 默认页签就是答案（能力 + 库里的真实行数），其余各自一处。
 */
const tab = ref('now')

// 路由 meta 里挂的是注册表里的那条模块定义（见 router/index.js）
const mod = computed(() => route.meta?.module || {})
const st = computed(() => MODULE_STATUS[mod.value.status] || MODULE_STATUS.PLANNED)

/** 该模块声明的表 + 库里的真实规模；库里查不到的标红 */
const tableRows = computed(() =>
  tablesByNames(mod.value.tables).map((t) => ({
    ...t,
    exists: t.approxRows !== null && t.approxRows !== undefined
  }))
)

const missingTables = computed(() => tableRows.value.filter((t) => !t.exists).length)

/** 关联的能力开关（一个模块可能只挂一个 capCode；没有则不显示该卡片） */
const cap = computed(() => {
  const code = mod.value.capCode
  if (!code) return null
  return capMap.value.get(code) || { capCode: code, name: code, _notFound: true }
})

const CAP_MATURITY = {
  GA: { label: '已实现', tag: 'success' },
  BETA: { label: '可用待打磨', tag: 'warning' },
  RESERVED: { label: '结构在位·代码未启用', tag: 'info' }
}

function fmtRows(n) {
  if (n === null || n === undefined) return '—'
  if (n >= 1000000) return `${(n / 1000000).toFixed(1)}M+`
  if (n >= 10000) return `${Math.round(n / 1000)}K+`
  return String(n)
}

// 首屏拉一次平台数据（共享缓存，多个模块间切换不会重复请求）
load()
</script>

<template>
  <div class="plm-page">
    <div class="plm-page-head">
      <div>
        <div class="plm-mf-crumb">
          {{ mod.groupName }}
          <span class="plm-mf-sep">/</span>
          <span>{{ mod.title }}</span>
        </div>
        <h2 class="plm-page-title">
          {{ mod.title }}
          <el-tag :type="st.tag" size="small" effect="light" style="margin-left: 10px">
            {{ st.label }}
          </el-tag>
          <span v-if="mod.phase" class="plm-mf-phase">{{ mod.phase }}</span>
        </h2>
      </div>
    </div>

    <!-- 状态横幅：把"为什么打不开"直接说清，而不是让人猜 -->
    <el-alert
      class="plm-mf-banner"
      :type="mod.status === 'RESERVED' ? 'info' : 'warning'"
      :closable="false"
      show-icon
    >
      <template #title>
        <span v-if="mod.status === 'RESERVED'">
          此模块<strong>有意预留</strong>（不是排期中的待开发）
        </span>
        <span v-else-if="mod.status === 'PLANNED'">
          此模块已进入排期，界面与业务代码待开发
        </span>
        <span v-else-if="mod.status === 'PARTIAL'">
          此模块主路径已通，周边功能待补
        </span>
        <span v-else>功能可用</span>
      </template>
      <div class="plm-mf-banner-body">
        {{ st.hint }}
        <template v-if="mod.status === 'RESERVED'">
          —— 把「预留」说成「待开发」会制造进度假象，所以这两件事在 AI_PLM 里始终分开表述。
        </template>
      </div>
    </el-alert>

    <div v-if="error" class="plm-mf-apierr">
      平台数据接口未取到（{{ error }}）—— 下方"实际数据"一列为空，但模块定义（本地注册表）不受影响。
    </div>

    <el-tabs v-model="tab" class="plm-mf-tabs">
      <!-- ① 能力现状：默认页签。这一屏就要回答"现在能不能用、数据到哪一步了" -->
      <el-tab-pane name="now">
        <template #label>能力现状</template>
        <div class="plm-mf-grid" :class="{ 'plm-mf-grid--single': !cap }">
          <div v-if="cap" class="plm-card">
            <div class="plm-card-head">
              <div class="plm-card-title">能力开关</div>
              <span class="plm-mono plm-mf-capcode">{{ cap.capCode }}</span>
            </div>
            <div class="plm-card-body">
              <div v-if="cap._notFound" class="plm-mf-warn">
                sys_capability 里没有这个编码 —— 注册表与能力表的对照断了。
              </div>
              <template v-else>
                <div class="plm-mf-kv">
                  <span class="plm-mf-k">成熟度</span>
                  <span>
                    <el-tag
                      :type="(CAP_MATURITY[cap.maturity] || {}).tag || 'info'"
                      size="small"
                      effect="light"
                    >
                      {{ cap.maturity }} · {{ (CAP_MATURITY[cap.maturity] || {}).label || '—' }}
                    </el-tag>
                  </span>
                </div>
                <div class="plm-mf-kv">
                  <span class="plm-mf-k">已登记</span><span>是</span>
                </div>
                <div class="plm-mf-kv">
                  <span class="plm-mf-k">已启用</span>
                  <span :class="cap.enabled ? 'plm-mf-on' : 'plm-mf-off'">
                    {{ cap.enabled ? '开' : '关' }}
                  </span>
                </div>
                <div class="plm-mf-kv">
                  <span class="plm-mf-k">实际生效</span>
                  <span :class="cap.effectiveEnabled ? 'plm-mf-on' : 'plm-mf-off'">
                    {{ cap.effectiveEnabled ? '是' : '否' }}
                    <span class="plm-mf-note" v-if="cap.enabled && !cap.effectiveEnabled">
                      （开关是开的，但前置条件没满足）
                    </span>
                  </span>
                </div>
                <div v-if="cap.requiresPluginType" class="plm-mf-kv">
                  <span class="plm-mf-k">依赖插件</span>
                  <span>
                    {{ cap.requiresPluginType }}
                    <el-tag
                      :type="cap.pluginReady ? 'success' : 'danger'"
                      size="small"
                      effect="plain"
                      style="margin-left: 6px"
                    >
                      {{ cap.pluginReady ? '就绪' : '缺实现' }}
                    </el-tag>
                  </span>
                </div>
                <div v-if="cap.blockedReason" class="plm-mf-warn">
                  {{ cap.blockedReason }}
                </div>
              </template>
            </div>
          </div>

          <div class="plm-card">
            <div class="plm-card-head">
              <div class="plm-card-title">数据模型</div>
              <span class="plm-mf-note">行数为库内估算值</span>
            </div>
            <div class="plm-card-body">
              <div v-if="!mod.tables || !mod.tables.length" class="plm-mf-text plm-mf-dim">
                本模块无独立实体表（读侧能力，从既有域聚合）。
              </div>
              <template v-else>
                <div class="plm-mf-tables">
                  <div
                    v-for="t in tableRows"
                    :key="t.tableName"
                    class="plm-mf-trow"
                    :class="{ 'plm-mf-trow--missing': !t.exists }"
                  >
                    <span class="plm-mono">{{ t.tableName }}</span>
                    <span v-if="loading" class="plm-mf-note">读取中…</span>
                    <span v-else-if="!t.exists" class="plm-mf-bad">表不存在</span>
                    <span v-else class="plm-mf-rows">≈ {{ fmtRows(t.approxRows) }} 行</span>
                  </div>
                </div>
                <div v-if="missingTables" class="plm-mf-warn">
                  有 {{ missingTables }} 张声明的表在库里找不到 —— 注册表与库结构已不一致。
                </div>
                <div v-else class="plm-mf-ok">
                  全部声明的表均已建好 —— 该模块属"表在位、业务代码待补"。
                </div>
              </template>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <!-- ② 模块定位：这是什么、为什么这样做、依赖谁 -->
      <el-tab-pane name="about">
        <template #label>模块定位</template>
        <div class="plm-mf-stack">
          <div class="plm-card">
            <div class="plm-card-head"><div class="plm-card-title">模块定位</div></div>
            <div class="plm-card-body">
              <p class="plm-mf-text">{{ mod.summary || '（注册表未填写定位说明）' }}</p>
            </div>
          </div>

          <div class="plm-card">
            <div class="plm-card-head"><div class="plm-card-title">上下游依赖</div></div>
            <div class="plm-card-body">
              <div v-if="mod.depends && mod.depends.length" class="plm-mf-chips">
                <span v-for="d in mod.depends" :key="d" class="plm-mf-chip">{{ d }}</span>
              </div>
              <p v-else class="plm-mf-text plm-mf-dim">无前置依赖，可独立开发。</p>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <!-- ③ 计划能力：逐条列出"做到哪一条"，带条数便于给进度感 -->
      <el-tab-pane name="plan">
        <template #label>
          计划能力<span v-if="mod.features && mod.features.length" class="plm-mf-tabcount">{{ mod.features.length }}</span>
        </template>
        <div class="plm-mf-stack">
          <div class="plm-card">
            <div class="plm-card-head">
              <div class="plm-card-title">计划能力清单</div>
              <span class="plm-mf-note">「已可用」= 现在就能点开用</span>
            </div>
            <div class="plm-card-body">
              <ul v-if="mod.features && mod.features.length" class="plm-mf-list">
                <li v-for="f in mod.features" :key="f">{{ f }}</li>
              </ul>
              <p v-else class="plm-mf-text plm-mf-dim">（注册表未填写能力清单）</p>
            </div>
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped>
.plm-mf-crumb {
  font-size: 12px;
  color: var(--plm-text-3);
  margin-bottom: 4px;
}
.plm-mf-sep {
  margin: 0 4px;
}
.plm-mf-phase {
  margin-left: 8px;
  font-size: 12px;
  color: var(--plm-text-3);
  font-weight: 400;
}
.plm-mf-banner {
  margin-bottom: 14px;
}
.plm-mf-banner-body {
  margin-top: 2px;
  line-height: 1.6;
}
.plm-mf-apierr {
  margin-bottom: 14px;
  padding: 8px 12px;
  border-radius: var(--plm-radius-sm);
  background: var(--plm-del-bg);
  color: var(--plm-del);
  font-size: 13px;
}
.plm-mf-tabs :deep(.el-tabs__header) {
  margin-bottom: 14px;
}
.plm-mf-tabcount {
  display: inline-block;
  min-width: 18px;
  padding: 0 5px;
  margin-left: 6px;
  border-radius: 9px;
  background: var(--plm-primary-soft);
  color: var(--plm-primary);
  font-size: 11px;
  line-height: 18px;
  text-align: center;
}
.plm-mf-stack {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}
.plm-mf-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 14px;
  align-items: start;
}
/* 没有能力开关时只剩数据模型一张卡：让它占满，别挤在左半边 */
.plm-mf-grid--single {
  grid-template-columns: minmax(0, 1fr);
}
@media (max-width: 1100px) {
  .plm-mf-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
.plm-mf-text {
  margin: 0;
  line-height: 1.75;
  color: var(--plm-text-2);
  font-size: 13px;
}
.plm-mf-dim {
  color: var(--plm-text-3);
}
.plm-mf-note {
  color: var(--plm-text-3);
  font-size: 12px;
}
.plm-mf-capcode {
  font-size: 12px;
  color: var(--plm-text-3);
}
.plm-mf-kv {
  display: flex;
  gap: 10px;
  align-items: baseline;
  padding: 5px 0;
  font-size: 13px;
  border-bottom: 1px dashed var(--plm-border);
}
.plm-mf-kv:last-of-type {
  border-bottom: 0;
}
.plm-mf-k {
  width: 76px;
  flex: none;
  color: var(--plm-text-3);
}
.plm-mf-on {
  color: var(--plm-add);
}
.plm-mf-off {
  color: var(--plm-text-3);
}
.plm-mf-warn {
  margin-top: 10px;
  padding: 7px 10px;
  border-radius: var(--plm-radius-sm);
  background: var(--plm-chg-bg);
  color: var(--plm-chg);
  font-size: 12px;
  line-height: 1.6;
}
.plm-mf-ok {
  margin-top: 10px;
  padding: 7px 10px;
  border-radius: var(--plm-radius-sm);
  background: var(--plm-add-bg);
  color: var(--plm-add);
  font-size: 12px;
}
.plm-mf-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.plm-mf-chip {
  padding: 2px 9px;
  border-radius: 11px;
  background: var(--plm-primary-soft);
  color: var(--plm-primary);
  font-size: 12px;
}
.plm-mf-tables {
  display: flex;
  flex-direction: column;
}
.plm-mf-trow {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  padding: 6px 0;
  border-bottom: 1px dashed var(--plm-border);
  font-size: 13px;
}
.plm-mf-trow:last-child {
  border-bottom: 0;
}
.plm-mf-trow--missing .plm-mono {
  color: var(--plm-del);
  text-decoration: line-through;
}
.plm-mf-rows {
  color: var(--plm-text-2);
  font-variant-numeric: tabular-nums;
}
.plm-mf-bad {
  color: var(--plm-del);
}
.plm-mf-list {
  margin: 0;
  padding-left: 18px;
  line-height: 1.9;
  color: var(--plm-text-2);
  font-size: 13px;
}
</style>
