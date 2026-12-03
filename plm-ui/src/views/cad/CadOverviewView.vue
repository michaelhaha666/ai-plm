<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import SectionCard from '@/components/SectionCard.vue'
import EmptyState from '@/components/EmptyState.vue'

/**
 * CAD 集成总览。
 *
 * ★★ **这页的全部数据都来自 sys_plugin，不写死任何格式清单**：
 *   "这台机器能读什么格式"必须是一句**可查询的事实**，而不是文档里的一段话。
 *   文档里写"支持 STEP"、而实际上没登记转换器，是最难发现的一类不一致 ——
 *   两边都不会报错，只有用户上传了文件才发现预览一直不出现。
 *
 * ★ **不做 CAD 内嵌插件**（COM / Addin）：要维护 N 个 CAD 版本，一次大版本升级就能让
 *   整条链路失效。改走"导出文件导入 + 属性映射"，路更长但不会突然断。
 */
const plugins = ref([])
const loading = ref(false)
const toggling = ref('')

/** 只看与 CAD 文件有关的扩展点：转换器与主数据提供者 */
const CAD_TYPES = ['CONVERTER', 'MD_PROVIDER']

const cadPlugins = computed(() =>
  (plugins.value || []).filter((p) => CAD_TYPES.includes((p.pluginType || '').toUpperCase())))

/** 源格式 → 目标格式 的矩阵。supportedKeys 是"能读什么"，supportedTargets 是"能写出什么" */
const matrix = computed(() => {
  const rows = []
  for (const p of cadPlugins.value) {
    const src = (p.supportedKeys || '').split(',').map((s) => s.trim().toLowerCase()).filter(Boolean)
    const tgt = (p.supportedTargets || '').split(',').map((s) => s.trim().toLowerCase()).filter(Boolean)
    for (const s of src) {
      rows.push({ source: s, target: tgt.length ? tgt.join(' / ') : '（未声明目标）', pluginCode: p.pluginCode, resolvable: p.resolvable })
    }
  }
  return rows.sort((a, b) => a.source.localeCompare(b.source))
})

async function load() {
  loading.value = true
  try {
    plugins.value = (await adminApi.plugins()) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function toggle(p) {
  toggling.value = p.pluginCode
  try {
    await adminApi.togglePlugin(p.id, !p.enabled)
    ElMessage.success(`${p.pluginCode} 已${p.enabled ? '停用' : '启用'}`)
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    toggling.value = ''
  }
}

onMounted(load)
</script>

<template>
  <div class="plm-page" v-loading="loading">
    <PageHeader title="CAD 集成总览" subtitle="适配器的注册与状态，以及这台机器实际能读 / 能写出哪些格式。">
      <template #help>
        不做 CAD 内嵌插件（要维护 N 个 CAD 版本的 COM/Addin），只做"导出文件导入 PLM"这一条路。
        下面的格式矩阵<b>全部来自 sys_plugin 的登记</b>，不是文档里写的一句话 ——
        文档与实现不一致时两边都不报错，只有用户上传了文件才发现预览不出现。
      </template>
    </PageHeader>

    <el-row :gutter="16">
      <el-col :xs="24" :lg="12">
        <SectionCard title="适配器" data-test="cad-adapters">
          <el-table :data="cadPlugins" size="small" border>
            <el-table-column prop="pluginCode" label="编码" min-width="130" />
            <el-table-column prop="pluginType" label="类型" width="110" />
            <el-table-column label="可解析" width="90" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.resolvable ? 'success' : 'danger'" effect="plain">
                  {{ row.resolvable ? 'OK' : '实现缺失' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="启用" width="80" align="center">
              <template #default="{ row }">
                <el-switch :model-value="row.enabled" :loading="toggling === row.pluginCode"
                           :disabled="row.builtin" @change="toggle(row)" />
              </template>
            </el-table-column>
            <template #empty><EmptyState title="还没有登记任何 CAD 适配器" hint="在插件管理里新增，或在 sql 里插一行 sys_plugin" /></template>
          </el-table>
        </SectionCard>
      </el-col>

      <el-col :xs="24" :lg="12" class="side">
        <SectionCard title="能读什么 → 能写出什么" data-test="cad-matrix">
          <el-table :data="matrix" size="small" border max-height="420">
            <el-table-column prop="source" label="源格式" min-width="100" />
            <el-table-column prop="target" label="目标格式" min-width="140" />
            <el-table-column prop="pluginCode" label="适配器" min-width="130" />
            <template #empty>
              <EmptyState title="没有登记任何转换能力"
                          hint="没有这一行，上传 STEP 会返回 UNSUPPORTED（不是报错，是还没装转换器）" />
            </template>
          </el-table>
        </SectionCard>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
@media (max-width: 1199px) { .side { margin-top: var(--plm-space-4); } }
</style>
