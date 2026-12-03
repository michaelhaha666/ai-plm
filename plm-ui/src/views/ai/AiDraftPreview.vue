<script setup>
import { useRouter } from 'vue-router'

/**
 * L2 草稿的通用预览：说明行（preview.lines）+ 明细表（preview.table: {columns, rows}）。
 * 分类树起草 / 导入模板起草 / 角色授权建议的结果框与审阅队列卡片共用 —— 新加一类草稿不必再写一套渲染。
 *
 * @prop draft      DraftVO（含 preview / status / id）
 * @prop showLink   在发起页显示「去审阅队列确认」（审阅队列页里不显示）
 */
const props = defineProps({
  draft: { type: Object, required: true },
  showLink: { type: Boolean, default: false }
})
const router = useRouter()
</script>

<template>
  <div class="dp" data-test="ai-draft-preview">
    <ul v-if="(props.draft.preview?.lines || []).length" class="lines">
      <li v-for="(l, i) in props.draft.preview.lines" :key="i">{{ l }}</li>
    </ul>
    <el-table v-if="props.draft.preview?.table" :data="props.draft.preview.table.rows" border size="small" max-height="360">
      <el-table-column v-for="c in props.draft.preview.table.columns" :key="c" :prop="c" :label="c" min-width="100" show-overflow-tooltip />
    </el-table>
    <div v-if="props.showLink" style="margin-top: 8px; display: flex; align-items: center; gap: 8px">
      <el-tag size="small" type="warning">草稿 · 待确认</el-tag>
      <span class="plm-dim" style="font-size: 12px">业务数据还没有任何变化，确认后才执行</span>
      <el-button size="small" type="primary" @click="router.push('/ai/review')">去审阅队列确认</el-button>
    </div>
  </div>
</template>

<style scoped>
.lines { margin: 0 0 8px; padding-left: 18px; font-size: 13px; line-height: 1.8; }
</style>
