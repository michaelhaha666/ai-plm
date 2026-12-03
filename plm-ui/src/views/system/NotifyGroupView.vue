<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { changeApi, metaApi, noticeApi, sysApi } from '@/api'
import { toastError } from '@/api/request'

/**
 * 通知组维护（P3）。
 *
 * ★ 这个页面存在的理由：通知组是「谁该收到变更结果」的唯一真相。
 *   它一旦配错，错的方式非常安静 —— 签发人以为通知了 CCB，实际一个人也没通知到。
 *   所以这里的三条校验都写死在服务端，页面只负责把它们说清楚：
 *     ① DYNAMIC 组的规则必须至少命中一条条件；
 *     ② 规则里写到的角色码 / 组织码必须真实存在（拼错一个字母不会报错，只会永远解析成空）；
 *     ③ STATIC 组至少一个成员。
 *
 * ★ STATIC 与 DYNAMIC 是两种完全不同的东西，不要用同一个表单硬凑：
 *   STATIC 是"一份名单"（人去改），DYNAMIC 是"一条规则"（系统算）。
 *   把规则存成名单，半年后就没人知道该改谁 —— 这正是 DYNAMIC 要解决的问题。
 *
 * ★ 编码（groupCode）创建后不可改：规则里的角色、默认组匹配（NG_CHANGE_DEFAULT）、
 *   运维脚本都按编码引用。改编码不会报错，只会让引用处静默不命中。要换就新建再停用旧的。
 */

const rows = ref([])
const loading = ref(false)
const previewChangeId = ref('')
const changeOptions = ref([])

const roles = ref([])
const orgs = ref([])
const userCache = reactive({})
const userKeyword = ref('')
const userOptions = ref([])

const dlg = ref(false)
const saving = ref(false)
const form = reactive(blank())

const previewDrawer = ref(false)
const previewTitle = ref('')
const previewRows = ref([])

function blank() {
  return {
    id: null,
    groupCode: '',
    name: '',
    groupType: 'STATIC',
    channelCode: '',
    description: '',
    enabled: true,
    userIds: [],
    roleIds: [],
    orgIds: [],
    orphanMembers: [],
    ruleRoles: [],
    ruleOrgs: [],
    includeAuthor: false,
    includeOwner: false,
    includeAffectedOwner: false,
    // 适用范围（V1_43，rule_json.scope）：签发通知单时是否帮签发人预选这个组。NONE = 不建议
    scopeMode: 'NONE',
    scopeCategories: [],
    scopePrefixes: ''
  }
}

/** 变更类别（适用范围用），取字典 CHANGE_CATEGORY —— 加一个类别不用改页面 */
const changeCategories = ref([])

const isEdit = computed(() => !!form.id)

const CHANNELS = [
  { v: '', l: '继承收件人默认' },
  { v: 'SYSTEM', l: '站内签收（无需插件）' },
  { v: 'EMAIL', l: '邮件（需 NOTIFY_CHANNEL 插件）' },
  { v: 'OA', l: 'OA（需 NOTIFY_CHANNEL 插件）' },
  { v: 'PRINT', l: '纸质发放（线下）' }
]

/** 规则 JSON 预览：让"存进去的到底是什么"可见。结构化表单最容易出的问题是"以为存了，实际没存" */
const ruleJson = computed(() => {
  const r = {}
  if (form.ruleRoles.length) r.roles = form.ruleRoles
  if (form.ruleOrgs.length) r.orgs = form.ruleOrgs
  if (form.includeAuthor) r.includeAuthor = true
  if (form.includeOwner) r.includeOwner = true
  if (form.includeAffectedOwner) r.includeAffectedOwner = true
  if (!Object.keys(r).length) return ''
  // ★ scope 必须由表单写回：本页按表单重建 rule_json，不写回 = 编辑一次就把适用范围静默丢掉
  if (form.scopeMode === 'ALWAYS') r.scope = { always: true }
  if (form.scopeMode === 'MATCH') {
    const sc = {}
    if (form.scopeCategories.length) sc.categories = form.scopeCategories
    const pre = form.scopePrefixes.split(/[,，\s]+/).map((x) => x.trim()).filter(Boolean)
    if (pre.length) sc.clsPrefixes = pre
    if (Object.keys(sc).length) r.scope = sc
  }
  return JSON.stringify(r)
})

const orphanCount = computed(() => form.orphanMembers.length)

async function load() {
  loading.value = true
  try {
    rows.value = (await noticeApi.adminGroups(previewChangeId.value || undefined)) || []
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

async function loadRefs() {
  try {
    roles.value = (await sysApi.roles()) || []
  } catch {
    roles.value = []
  }
  try {
    orgs.value = (await sysApi.orgs()) || []
  } catch {
    orgs.value = []
  }
}

async function searchChanges() {
  try {
    const r = await changeApi.page({ current: 1, size: 20 })
    changeOptions.value = r.records || []
  } catch {
    changeOptions.value = []
  }
}

async function searchUsers(kw) {
  userKeyword.value = kw || ''
  try {
    const r = await sysApi.users({ current: 1, size: 20, keyword: userKeyword.value || undefined })
    const list = r.records || r || []
    list.forEach((u) => {
      userCache[u.id] = u.displayName || u.username
    })
    userOptions.value = list
  } catch {
    userOptions.value = []
  }
}

/** 已选用户即使不在当前搜索结果里也要能显示名字 —— 否则回填时全是 id */
const userSelectOptions = computed(() => {
  const map = new Map()
  for (const [id, name] of Object.entries(userCache)) map.set(String(id), name)
  for (const u of userOptions.value) map.set(String(u.id), u.displayName || u.username)
  return [...map.entries()].map(([id, name]) => ({ id, name }))
})

function openCreate() {
  Object.assign(form, blank())
  dlg.value = true
  searchUsers('')
}

function openEdit(row) {
  const base = blank()
  base.id = row.id
  base.groupCode = row.groupCode
  base.name = row.name
  base.groupType = row.groupType || 'STATIC'
  base.channelCode = row.channelCode || ''
  base.description = row.description || ''
  base.enabled = row.enabled !== false

  for (const m of row.members || []) {
    const mid = String(m.memberId)
    if (m.memberType === 'USER') {
      base.userIds.push(mid)
      userCache[mid] = m.memberName
    } else if (m.memberType === 'ROLE') {
      base.roleIds.push(mid)
    } else if (m.memberType === 'ORG') {
      base.orgIds.push(mid)
    }
    // ★ 对象已删除的成员单独放：直接丢会在保存时"悄悄修好"，而名单里有个查无此人才是事实
    if ((m.memberName || '').startsWith('已删除#')) {
      base.orphanMembers.push({ memberType: m.memberType, memberId: mid, memberName: m.memberName })
    }
  }

  try {
    const rule = row.ruleJson ? JSON.parse(row.ruleJson) : {}
    base.ruleRoles = Array.isArray(rule.roles) ? rule.roles : []
    base.ruleOrgs = Array.isArray(rule.orgs) ? rule.orgs : []
    base.includeAuthor = !!rule.includeAuthor
    base.includeOwner = !!rule.includeOwner
    base.includeAffectedOwner = !!rule.includeAffectedOwner
    const sc = rule.scope || {}
    base.scopeMode = sc.always ? 'ALWAYS' : (sc.categories?.length || sc.clsPrefixes?.length) ? 'MATCH' : 'NONE'
    base.scopeCategories = Array.isArray(sc.categories) ? sc.categories : []
    base.scopePrefixes = Array.isArray(sc.clsPrefixes) ? sc.clsPrefixes.join(', ') : ''
  } catch {
    base.ruleRoles = []
    base.ruleOrgs = []
  }

  Object.assign(form, base)
  dlg.value = true
  searchUsers('')
}

function dropOrphan(m) {
  form.orphanMembers = form.orphanMembers.filter((x) => !(x.memberType === m.memberType && x.memberId === m.memberId))
  if (m.memberType === 'USER') form.userIds = form.userIds.filter((x) => String(x) !== String(m.memberId))
  if (m.memberType === 'ROLE') form.roleIds = form.roleIds.filter((x) => String(x) !== String(m.memberId))
  if (m.memberType === 'ORG') form.orgIds = form.orgIds.filter((x) => String(x) !== String(m.memberId))
}

async function submit() {
  if (!form.name.trim()) {
    ElMessage.warning('通知组名称不能为空')
    return
  }
  if (form.groupType === 'DYNAMIC' && !ruleJson.value) {
    ElMessage.warning('DYNAMIC 组至少要选一条条件（角色 / 组织 / 发起人 / 受理人 / 受影响对象负责人）—— 否则这个组永远解析成 0 个人')
    return
  }
  if (form.groupType === 'STATIC') {
    const n = form.userIds.length + form.roleIds.length + form.orgIds.length + orphanCount.value
    if (!n) {
      ElMessage.warning('STATIC 组至少要有一个成员 —— 空名单组等于没建')
      return
    }
  }
  if (orphanCount.value) {
    ElMessage.warning('名单里还有 ' + orphanCount.value + ' 个已删除的对象，先移除再保存（服务端会拒绝，因为它通知不到任何人）')
    return
  }
  const members = []
  form.userIds.forEach((id) => members.push({ memberType: 'USER', memberId: String(id) }))
  form.roleIds.forEach((id) => members.push({ memberType: 'ROLE', memberId: String(id) }))
  form.orgIds.forEach((id) => members.push({ memberType: 'ORG', memberId: String(id) }))

  saving.value = true
  try {
    await noticeApi.saveGroup({
      id: form.id,
      groupCode: form.groupCode.trim(),
      name: form.name.trim(),
      groupType: form.groupType,
      ruleJson: form.groupType === 'DYNAMIC' ? ruleJson.value : null,
      channelCode: form.channelCode || null,
      description: form.description || null,
      enabled: form.enabled,
      members
    })
    ElMessage.success(isEdit.value ? '已保存' : '已新建')
    dlg.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    saving.value = false
  }
}

async function toggle(row) {
  try {
    await noticeApi.setGroupEnabled(row.id, row.enabled)
    ElMessage.success(row.enabled ? '已启用' : '已停用（这个组不能再用于签发）')
  } catch (e) {
    row.enabled = !row.enabled
    toastError(e)
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      '删除「' + row.name + '」？已经发出去的通知单回执不受影响（回执记的是具体的人），' +
        '但这个组从今以后不能再被选来签发。',
      '删除通知组',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await noticeApi.deleteGroup(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    toastError(e)
  }
}

/** 试解析：不选变更单时，DYNAMIC 组只能看规则；选了才知道"会通知到谁、为什么" */
function openPreview(row) {
  previewTitle.value = row.name + '（' + row.groupCode + '）'
  previewRows.value = row.preview || []
  previewDrawer.value = true
  if (!row.preview) {
    ElMessage.info('DYNAMIC 组的成员依赖具体单据，先在上面选一张「试解析样本单」再点试解析')
  }
}

onMounted(async () => {
  metaApi.dicts('CHANGE_CATEGORY')
    .then((d) => { changeCategories.value = (d || []).map((x) => ({ v: x.dictCode, l: x.dictLabel })) })
    .catch(() => {
      // ★ 刻意静默：变更类别只是本页的一个筛选项，取不到就留空，
      //   不该在页面刚打开时弹错误打断用户。
    })
  await loadRefs()
  await searchChanges()
  await load()
})
</script>

<template>
  <div class="page">
    <el-card shadow="never">
      <template #header>
        <div class="card-head">
          <h2 class="plm-page-title">通知组</h2>
          <span class="muted">
            把「该通知谁」变成数据 —— 变更通知单与受控发放都取这里，不在单据上手填收件人
          </span>
        </div>
      </template>

      <div class="toolbar">
        <el-button type="primary" @click="openCreate">新建通知组</el-button>
        <span class="sep">试解析样本单：</span>
        <el-select
          v-model="previewChangeId"
          placeholder="选一张变更单（可选）"
          clearable
          filterable
          style="width: 300px"
          @change="load"
        >
          <el-option
            v-for="c in changeOptions"
            :key="c.id"
            :label="c.changeNo + ' · ' + (c.name || '')"
            :value="c.id"
          />
        </el-select>
        <span class="muted">
          选了样本单，每行都能点「试解析」看到「会通知谁、为什么是他」
        </span>
      </div>

      <el-table v-loading="loading" :data="rows" border stripe size="small">
        <el-table-column prop="groupCode" label="编码" width="190" />
        <el-table-column prop="name" label="名称" min-width="150" />
        <el-table-column label="类型" width="120">
          <template #default="{ row }">
            <el-tag size="small" :type="row.groupType === 'DYNAMIC' ? 'warning' : 'info'">
              {{ row.groupType === 'DYNAMIC' ? '规则解析' : '固定名单' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="成员 / 规则" min-width="240">
          <template #default="{ row }">
            <template v-if="row.groupType === 'DYNAMIC'">
              <span class="mono">{{ row.ruleJson || '（无规则 —— 这个组解析不出人）' }}</span>
            </template>
            <template v-else>
              <el-tag
                v-for="m in (row.members || []).slice(0, 6)"
                :key="m.id"
                size="small"
                class="gap"
                :type="(m.memberName || '').startsWith('已删除#') ? 'danger' : 'info'"
              >
                {{ m.memberType === 'USER' ? '' : m.memberType === 'ROLE' ? '角色·' : '组织·' }}{{ m.memberName }}
              </el-tag>
              <span v-if="(row.members || []).length > 6" class="muted">等 {{ row.members.length }} 个</span>
              <span v-if="!(row.members || []).length" class="muted">（空名单）</span>
            </template>
          </template>
        </el-table-column>
        <el-table-column label="解析人数" width="100">
          <template #default="{ row }">
            <span v-if="row.preview">{{ row.preview.length }} 人</span>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column prop="channelCode" label="默认通道" width="100" />
        <el-table-column label="启用" width="80">
          <template #default="{ row }">
            <el-switch v-model="row.enabled" size="small" @change="toggle(row)" />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="190" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link @click="openPreview(row)">试解析</el-button>
            <el-button link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!loading && !rows.length" description="还没有通知组。至少建一个覆盖 CCB 与发起人的组，否则签发通知单时无人可发" />
    </el-card>

    <!-- 新建 / 编辑 -->
    <el-dialog v-model="dlg" :title="isEdit ? '编辑通知组' : '新建通知组'" width="720">
      <el-form label-width="110px">
        <el-form-item label="编码" required>
          <el-input v-model="form.groupCode" :disabled="isEdit" placeholder="如 NG_CHANGE_DEFAULT" />
          <div class="muted">
            大写字母 / 数字 / 下划线。{{ isEdit ? '编码创建后不可改 —— 规则、默认组匹配与运维脚本都按编码引用' : '它会被规则与默认组匹配按编码引用，请起一个说得清的名字' }}
          </div>
        </el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model="form.name" placeholder="如 变更默认通知组" />
        </el-form-item>
        <el-form-item label="类型">
          <el-radio-group v-model="form.groupType">
            <el-radio value="STATIC">固定名单（人去维护）</el-radio>
            <el-radio value="DYNAMIC">规则解析（签发时实时算）</el-radio>
          </el-radio-group>
          <div class="muted">
            DYNAMIC 解决的是「半年后 CCB 换了人，没人记得改名单」—— 名单一定会过期，规则不会
          </div>
        </el-form-item>

        <!-- 固定名单 -->
        <template v-if="form.groupType === 'STATIC'">
          <el-form-item label="用户成员">
            <el-select
              v-model="form.userIds"
              multiple
              filterable
              remote
              :remote-method="searchUsers"
              placeholder="按用户名搜索"
              style="width: 100%"
              @visible-change="(v) => v && searchUsers('')"
            >
              <el-option v-for="u in userSelectOptions" :key="u.id" :label="u.name" :value="u.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="角色成员">
            <el-select v-model="form.roleIds" multiple filterable placeholder="整个角色的人都收" style="width: 100%">
              <el-option v-for="r in roles" :key="r.id" :label="r.name + '（' + r.roleCode + '）'" :value="String(r.id)" />
            </el-select>
          </el-form-item>
          <el-form-item label="组织成员">
            <el-select v-model="form.orgIds" multiple filterable placeholder="含下级组织" style="width: 100%">
              <el-option v-for="o in orgs" :key="o.id" :label="o.name + '（' + o.orgCode + '）'" :value="String(o.id)" />
            </el-select>
          </el-form-item>
          <el-form-item v-if="orphanCount" label="已删除成员">
            <el-tag v-for="m in form.orphanMembers" :key="m.memberType + m.memberId" type="danger" size="small" class="gap">
              {{ m.memberType }}·{{ m.memberName }}
              <el-button link size="small" @click="dropOrphan(m)">移除</el-button>
            </el-tag>
            <div class="muted">这些对象已不存在，保存会被拒 —— 一份通知不到的名单不是名单</div>
          </el-form-item>
        </template>

        <!-- 规则解析 -->
        <template v-else>
          <el-form-item label="按角色">
            <el-select v-model="form.ruleRoles" multiple filterable placeholder="如 CCB" style="width: 100%">
              <el-option v-for="r in roles" :key="r.id" :label="r.name + '（' + r.roleCode + '）'" :value="r.roleCode" />
            </el-select>
          </el-form-item>
          <el-form-item label="按组织">
            <el-select v-model="form.ruleOrgs" multiple filterable placeholder="组织编码，含下级" style="width: 100%">
              <el-option v-for="o in orgs" :key="o.id" :label="o.name + '（' + o.orgCode + '）'" :value="o.orgCode" />
            </el-select>
          </el-form-item>
          <el-form-item label="按单据关系">
            <el-checkbox v-model="form.includeAuthor">发起人（含来源 ECR）</el-checkbox>
            <el-checkbox v-model="form.includeOwner">受理人</el-checkbox>
            <el-checkbox v-model="form.includeAffectedOwner">受影响对象负责人</el-checkbox>
            <div class="muted">这三项依赖具体单据，只能在签发或「试解析」时算出结果</div>
          </el-form-item>
          <el-form-item label="适用范围">
            <el-radio-group v-model="form.scopeMode">
              <el-radio value="NONE">不自动建议</el-radio>
              <el-radio value="ALWAYS">任何变更</el-radio>
              <el-radio value="MATCH">按变更范围</el-radio>
            </el-radio-group>
            <template v-if="form.scopeMode === 'MATCH'">
              <el-select v-model="form.scopeCategories" multiple placeholder="变更类别（可空）" style="width: 100%; margin-top: 6px">
                <el-option v-for="c in changeCategories" :key="c.v" :label="c.l" :value="c.v" />
              </el-select>
              <el-input v-model="form.scopePrefixes" placeholder="物料分类码 / 编码前缀，逗号分隔（可空），如 K107, DEMO-11" style="margin-top: 6px" />
            </template>
            <div class="muted">签发变更通知单时，范围命中的组会被预先勾上并写明原因；人可以改。两项都填时须同时满足</div>
          </el-form-item>
          <el-form-item label="规则预览">
            <div class="mono boxed">{{ ruleJson || '（还没选任何条件）' }}</div>
            <div class="muted">这就是存进 rule_json 的内容。一条条件都不选 = 这个组永远解析成 0 个人，服务端会拒绝保存</div>
          </el-form-item>
        </template>

        <el-form-item label="默认通道">
          <el-select v-model="form.channelCode" style="width: 100%">
            <el-option v-for="c in CHANNELS" :key="c.v" :label="c.l" :value="c.v" />
          </el-select>
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="2" placeholder="这个组在什么场景下用、谁负责维护" />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="form.enabled" />
          <span class="muted">停用后不能再用于签发（服务端会拒）</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 试解析 -->
    <el-drawer v-model="previewDrawer" :title="'试解析 · ' + previewTitle" size="46%">
      <el-table :data="previewRows" border size="small">
        <el-table-column prop="userName" label="收件人" min-width="140" />
        <el-table-column prop="reason" label="为什么是他" min-width="180" />
        <el-table-column prop="userId" label="用户 id" width="200" />
      </el-table>
      <el-empty v-if="!previewRows.length" description="这张单上这个组解析出 0 个人 —— 若它本该通知到人，问题就在规则里" />
    </el-drawer>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.card-head { display: flex; align-items: center; gap: 12px; font-weight: 600; }
.toolbar { display: flex; gap: 8px; margin-bottom: 12px; align-items: center; flex-wrap: wrap; }
.muted { color: #909399; font-size: 12px; font-weight: normal; }
.sep { color: #606266; font-size: 13px; }
.gap { margin-right: 4px; margin-bottom: 4px; }
.mono { font-family: ui-monospace, Menlo, Consolas, monospace; font-size: 12px; }
.boxed { background: #f5f7fa; border-radius: 3px; padding: 6px 8px; word-break: break-all; }
</style>
