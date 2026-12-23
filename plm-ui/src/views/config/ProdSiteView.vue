<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { prodSiteApi } from '@/api'
import { toastError } from '@/api/request'
import { siteLabel } from '@/utils/labels'

/**
 * 站点 / 产线主数据维护（多站点 MBOM 变体的两个维度）。
 *
 * <p>★ 这一页存在的理由：变体身份是 {@code 父件版本 × 视图 × 站点 × 产线}，
 * 而站点与产线是<b>客户现场才有的东西</b>——V1_63 里的 SH / NJ / SH-L1 / SH-L2
 * 只是占位种子。只给表不给界面，等于让客户拿 SQL 去维护一个每天都在变的概念。
 *
 * <p>★ <b>编码为什么不允许改</b>：引用方（{@code bom_structure}、
 * {@code process_route}）存的是编码<b>字符串</b>，不是 id，也没有外键
 * （刻意不建物理外键，见 `docs/12`）。改编码 = 给所有引用它的结构换身份，
 * 而没有任何一处会跟着改。要换编码就"停用旧的 + 新建一条"，
 * 界面上用 <b>编辑时禁用编码输入框</b> 把这条口径固化下来，而不是写在提示里。
 *
 * <p>★ <b>删除按钮为什么在 usageCount > 0 时就置灰</b>：
 * 让用户在<b>点之前</b>就知道这件事，而不是点完弹一个 30058 的错误码。
 * 错误码是兜底，不是交互。
 */
const rows = ref([])
const loading = ref(false)
const busy = ref('')
const onlyEnabled = ref(false)

const dlg = ref(false)
const editing = ref(null)          // null = 新建
const form = ref({ siteCode: '', siteName: '', kind: 'SITE', parentCode: '*', sortOrder: 100, remark: '', enabled: true })

const isEdit = computed(() => editing.value !== null)

/** 上级站点下拉：只能是 kind=SITE 的；产线没有"上级"可选的第三层 */
const siteOptions = computed(() => rows.value.filter((r) => r.kind === 'SITE'))

async function load() {
  loading.value = true
  try {
    rows.value = await prodSiteApi.tree(onlyEnabled.value)
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function openCreate(kind) {
  editing.value = null
  form.value = {
    siteCode: '', siteName: '', kind: kind || 'SITE',
    parentCode: kind === 'LINE' ? (siteOptions.value[0]?.siteCode || '*') : '*',
    sortOrder: 100, remark: '', enabled: true
  }
  dlg.value = true
}

function openEdit(row) {
  editing.value = row
  form.value = {
    siteCode: row.siteCode,
    siteName: row.siteName || '',
    kind: row.kind,
    parentCode: row.parentCode || '*',
    sortOrder: row.sortOrder ?? 100,
    remark: row.remark || '',
    enabled: row.enabled !== false
  }
  dlg.value = true
}

/** Creates or updates a site or a line; a line always belongs to a site. */
async function submit() {
  if (!form.value.siteCode?.trim()) {
    ElMessage.warning('请填写编码')
    return
  }
  if (form.value.kind === 'LINE' && !form.value.parentCode) {
    ElMessage.warning('产线必须选择所属站点')
    return
  }
  busy.value = 'submit'
  try {
    const payload = {
      siteCode: form.value.siteCode.trim(),
      siteName: form.value.siteName?.trim() || null,
      kind: form.value.kind,
      parentCode: form.value.kind === 'SITE' ? '*' : form.value.parentCode,
      sortOrder: form.value.sortOrder ?? 100,
      remark: form.value.remark?.trim() || null,
      enabled: form.value.enabled !== false
    }
    if (isEdit.value) {
      await prodSiteApi.update(editing.value.id, payload)
      ElMessage.success('已更新')
    } else {
      await prodSiteApi.create(payload)
      ElMessage.success('已新建')
    }
    dlg.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = ''
  }
}

async function doToggle(row) {
  const next = !(row.enabled !== false)
  busy.value = 'toggle-' + row.id
  try {
    await prodSiteApi.toggle(row.id, next)
    ElMessage.success(next ? '已启用' : '已停用')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = ''
  }
}

/** 删除：前端先按 usageCount 拦一道（后端还会再判一次，双保险） */
async function doRemove(row) {
  if ((row.usageCount || 0) > 0) {
    ElMessage.warning(`「${row.siteCode}」已被 ${row.usageCount} 条 MBOM 变体或工艺路线引用，不能删除。请改用「停用」`)
    return
  }
  if ((row.children || []).length > 0) {
    ElMessage.warning(`「${row.siteCode}」下仍有 ${row.children.length} 条产线，请先处理`)
    return
  }
  try {
    await ElMessageBox.confirm(`确定删除「${row.siteCode}」？删除后同名编码可以重新建立。`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return                                // 用户取消
  }
  busy.value = 'remove-' + row.id
  try {
    await prodSiteApi.remove(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    busy.value = ''
  }
}
</script>

<template>
  <div class="plm-page" data-test="prod-site-view">
    <div class="plm-page-head">
      <div>
        <h2 class="plm-page-title">站点与产线</h2>
        <PlmPageDesc>
          多站点 MBOM 变体的两个维度。变体身份 = 父件版本 × 视图 × 站点 × 产线，由数据库唯一键保证。
        </PlmPageDesc>
      </div>
      <div class="plm-flex">
        <el-checkbox v-model="onlyEnabled" @change="load">只看启用</el-checkbox>
        <el-button @click="openCreate('SITE')">新建站点</el-button>
        <el-button :disabled="!siteOptions.length" @click="openCreate('LINE')">新建产线</el-button>
      </div>
    </div>

    <el-alert type="info" :closable="false" show-icon style="margin-bottom: 12px">
      <template #title>
        编码创建后不可修改：引用方存的是编码字符串且无外键保护，改编码会让已发布的 MBOM 变体静默失联。
        需要换编码请「停用旧的 + 新建一条」。
      </template>
    </el-alert>

    <el-table
      v-loading="loading"
      :data="rows"
      row-key="siteCode"
      border
      size="small"
      default-expand-all
      :tree-props="{ children: 'children' }"
    >
      <template #empty>
        <div class="plm-empty">
          <p>还没有站点</p>
          <p class="plm-dim">先建一个站点（如 SH），再在其下建产线。</p>
        </div>
      </template>

      <el-table-column prop="siteCode" label="编码" min-width="140">
        <template #default="{ row }">
          <span class="plm-mono">{{ row.siteCode }}</span>
          <el-tag v-if="row.siteCode === '*'" size="small" type="info" style="margin-left: 6px">通用</el-tag>
        </template>
      </el-table-column>

      <el-table-column prop="siteName" label="名称" min-width="180">
        <template #default="{ row }">
          {{ row.siteName || '—' }}
        </template>
      </el-table-column>

      <el-table-column prop="kind" label="类型" width="90">
        <template #default="{ row }">
          <el-tag size="small" :type="row.kind === 'SITE' ? 'primary' : 'success'">
            {{ row.kind === 'SITE' ? '站点' : '产线' }}
          </el-tag>
        </template>
      </el-table-column>

      <el-table-column prop="parentCode" label="所属站点" width="110">
        <template #default="{ row }">
          {{ row.kind === 'LINE' ? siteLabel(row.parentCode) : '—' }}
        </template>
      </el-table-column>

      <el-table-column prop="sortOrder" label="排序" width="80" />

      <el-table-column label="被引用" width="100" align="right">
        <template #default="{ row }">
          <span :class="(row.usageCount || 0) > 0 ? 'plm-strong' : 'plm-dim'">{{ row.usageCount || 0 }}</span>
        </template>
      </el-table-column>

      <el-table-column prop="remark" label="备注" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">
          {{ row.remark || '—' }}
        </template>
      </el-table-column>

      <el-table-column label="操作" width="220" fixed="right">
        <template #default="{ row }">
          <el-button link size="small" @click="openEdit(row)">编辑</el-button>
          <el-button
            link
            size="small"
            :loading="busy === 'toggle-' + row.id"
            @click="doToggle(row)"
          >
            {{ row.enabled !== false ? '停用' : '启用' }}
          </el-button>
          <el-button
            link
            size="small"
            type="danger"
            :disabled="(row.usageCount || 0) > 0 || (row.children || []).length > 0"
            :loading="busy === 'remove-' + row.id"
            @click="doRemove(row)"
          >
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog
      v-model="dlg"
      :title="isEdit ? '编辑站点/产线' : '新建站点/产线'"
      width="520"
    >
      <el-form label-width="90px">
        <el-form-item label="编码" required>
          <el-input
            v-model="form.siteCode"
            :disabled="isEdit"
            placeholder="如 SH / NJ / L1"
          />
          <div v-if="isEdit" class="plm-dim" style="font-size: 12px; margin-top: 4px">
            编码不可修改；如需更换请停用本条并新建
          </div>
        </el-form-item>

        <el-form-item label="名称">
          <el-input v-model="form.siteName" placeholder="如 上海厂 / 1 号线" />
        </el-form-item>

        <el-form-item label="类型" required>
          <el-radio-group v-model="form.kind" :disabled="isEdit">
            <el-radio value="SITE">站点</el-radio>
          <el-radio value="LINE">产线</el-radio>
          </el-radio-group>
        </el-form-item>

        <el-form-item v-if="form.kind === 'LINE'" label="所属站点" required>
          <el-select v-model="form.parentCode" style="width: 100%">
            <el-option
              v-for="s in siteOptions"
              :key="s.siteCode"
              :value="s.siteCode"
              :label="`${s.siteCode} · ${s.siteName || ''}`"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="排序">
          <el-input-number v-model="form.sortOrder" :min="1" :max="9999" />
        </el-form-item>

        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
        </el-form-item>

        <el-form-item label="启用">
          <el-switch v-model="form.enabled" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dlg = false">取消</el-button>
        <el-button type="primary" :loading="busy === 'submit'" @click="submit">
          {{ isEdit ? '保存' : '新建' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.plm-empty {
  padding: 22px 0;
}
.plm-mono {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
}
.plm-strong {
  font-weight: 600;
}
</style>
