<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { docApi } from '@/api'
import { toastError } from '@/api/request'
import PageHeader from '@/components/PageHeader.vue'
import FolderAclDialog from './FolderAclDialog.vue'
import RecycleBinDialog from './RecycleBinDialog.vue'

/**
 * 文档目录维护（P1.5+）。
 *
 * ★ 目录树是 `folder.parent_id` 的<b>邻接表</b>，不是路径枚举 ——
 *   所以"移到自己的子孙下面"这种环，在树形结构上看起来完全正常，
 *   只有递归展开时才会无限递归。防环的真正位置在服务端（写侧的实时递归），
 *   这个页面只负责把明显的手滑提前挡掉：**前端过滤是体验，不是防护**。
 *
 * ★ 系统目录（folderType=SYSTEM）不可改名 / 移动 / 删除：
 *   它是「规则识别」（扫描文件名后建议归到哪个目录）的落点。
 *   动它不会报错，只会让识别建议指向一个不存在的目录 —— 然后没人知道为什么识别不好用了。
 *
 * ★ 删除不级联删文档：有子目录或有文档时服务端直接拒。
 *   一个目录下有 40 份图纸，"删目录"如果连带删图纸，是一次没人能撤销的事故。
 */

const flat = ref([])
const loading = ref(false)
const selected = ref(null)
const treeRef = ref(null)
/** 新建 / 改名 / 移动都会落库，连点会重复执行 */
const submitting = ref(false)

/** 根目录在树里的哨兵 id（真实 id 都是雪花数字，不会撞） */
const ROOT = '__root__'

const aclOpen = ref(false)
const binOpen = ref(false)
const dlg = ref(false)
const dlgMode = ref('create') // create / rename / move
const form = reactive({ name: '', parentId: null, targetId: null })

const isSystem = computed(() => (selected.value?.folderType || '').toUpperCase() === 'SYSTEM')

/** 扁平表 → 树。parent 不存在的行（父目录被删）挂到根上并标记出来，而不是让它消失 */
const tree = computed(() => {
  const byId = new Map()
  for (const f of flat.value) byId.set(String(f.id), { ...f, children: [] })
  const roots = []
  const orphans = []
  for (const node of byId.values()) {
    const pid = node.parentId == null ? null : String(node.parentId)
    if (pid == null) {
      roots.push(node)
    } else if (byId.has(pid)) {
      byId.get(pid).children.push(node)
    } else {
      orphans.push(node)
    }
  }
  const sort = (arr) => {
    arr.sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0) || String(a.name).localeCompare(String(b.name)))
    arr.forEach((n) => sort(n.children))
  }
  sort(roots)
  if (orphans.length) {
    // 父目录不见了 = 数据有问题，必须显性化：悄悄挂到根上会让人以为它本来就该在根上
    roots.push({
      id: '__orphan__',
      name: '（父目录缺失，共 ' + orphans.length + ' 个）',
      children: orphans,
      folderType: 'SYSTEM',
      docCount: 0,
      _synthetic: true
    })
  }
  return roots
})

const total = computed(() => flat.value.length)
const totalDocs = computed(() => flat.value.reduce((s, f) => s + (f.docCount || 0), 0))
const childCount = computed(() => {
  if (!selected.value) return 0
  return flat.value.filter((f) => String(f.parentId) === String(selected.value.id)).length
})

async function load() {
  loading.value = true
  try {
    flat.value = (await docApi.folders()) || []
    if (selected.value) {
      const still = flat.value.find((f) => String(f.id) === String(selected.value.id))
      selected.value = still || null
    }
  } catch (e) {
    toastError(e)
  } finally {
    loading.value = false
  }
}

function onNodeClick(node) {
  if (node._synthetic) return
  selected.value = flat.value.find((f) => String(f.id) === String(node.id)) || null
}

function openCreate(parentId = null) {
  dlgMode.value = 'create'
  form.name = ''
  form.parentId = parentId ?? (selected.value ? String(selected.value.id) : null)
  form.targetId = null
  dlg.value = true
}

function openRename() {
  if (!selected.value) return
  dlgMode.value = 'rename'
  form.name = selected.value.name
  form.targetId = String(selected.value.id)
  dlg.value = true
}

function openMove() {
  if (!selected.value) return
  dlgMode.value = 'move'
  form.targetId = String(selected.value.id)
  // ★ 根目录用哨兵值而不是 null：el-tree-select 的 node-key 拿到 null 会失去唯一标识，
  //   表现为"根目录节点选不中 / 选中了不显示"。展示用哨兵，提交时再翻译成 null。
  form.parentId = selected.value.parentId == null ? ROOT : String(selected.value.parentId)
  dlg.value = true
}

/** 移动目标候选：排除自己与自己的整棵子树（后端仍会再判一次，这里是省一次报错往返） */
const moveOptions = computed(() => {
  if (!selected.value) return []
  const banned = new Set([String(selected.value.id)])
  let grew = true
  while (grew) {
    grew = false
    for (const f of flat.value) {
      const pid = f.parentId == null ? null : String(f.parentId)
      if (pid && banned.has(pid) && !banned.has(String(f.id))) {
        banned.add(String(f.id))
        grew = true
      }
    }
  }
  const out = [{ id: ROOT, name: '（根目录）', children: [] }]
  const byId = new Map()
  for (const f of flat.value) {
    if (banned.has(String(f.id))) continue
    byId.set(String(f.id), { id: String(f.id), name: f.name, children: [] })
  }
  for (const f of flat.value) {
    if (banned.has(String(f.id))) continue
    const node = byId.get(String(f.id))
    const pid = f.parentId == null ? null : String(f.parentId)
    if (pid && byId.has(pid)) byId.get(pid).children.push(node)
    else out[0].children.push(node)
  }
  return out
})

async function submit() {
  // ★ 防重复提交：目录名校验失败时的 return 也会走 finally，锁不会卡住
  if (submitting.value) return
  submitting.value = true
  try {
    if (dlgMode.value === 'create') {
      if (!form.name.trim()) {
        ElMessage.warning('目录名不能为空')
        return
      }
      await docApi.createFolder(form.name.trim(), form.parentId || null)
      ElMessage.success('已新建目录')
    } else if (dlgMode.value === 'rename') {
      if (!form.name.trim()) {
        ElMessage.warning('目录名不能为空')
        return
      }
      await docApi.renameFolder(form.targetId, form.name.trim())
      ElMessage.success('已改名')
    } else {
      await docApi.moveFolder(form.targetId, form.parentId === ROOT ? null : form.parentId)
      ElMessage.success('已移动（整棵子树跟着走）')
    }
    dlg.value = false
    await load()
  } catch (e) {
    toastError(e)
  } finally {
    submitting.value = false
  }
}

async function remove() {
  if (!selected.value) return
  const f = selected.value
  const blockers = []
  if (childCount.value) blockers.push(childCount.value + ' 个子目录')
  if (f.docCount) blockers.push(f.docCount + ' 份文档')
  if (blockers.length) {
    ElMessage.warning('「' + f.name + '」下还有 ' + blockers.join(' 和 ') + ' —— 先清空或移走再删，删除不会级联删文档')
    return
  }
  try {
    await ElMessageBox.confirm('删除空目录「' + f.name + '」？', '删除目录', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await docApi.deleteFolder(f.id)
    ElMessage.success('已删除')
    selected.value = null
    await load()
  } catch (e) {
    toastError(e)
  }
}

onMounted(load)
</script>

<template>
  <div class="plm-page">
    <PageHeader title="文件夹与归档" :subtitle="`共 ${total} 个目录，${totalDocs} 份文档已归档`">
      <template #actions><el-button data-test="open-bin" @click="binOpen = true">回收站</el-button></template>
    </PageHeader>
    <el-card shadow="never">

      <div class="split">
        <div class="left">
          <div class="toolbar">
            <el-button type="primary" size="small" @click="openCreate(null)">新建根目录</el-button>
            <el-button size="small" :disabled="!selected || isSystem" @click="openCreate(selected ? String(selected.id) : null)">
              新建子目录
            </el-button>
            <el-button size="small" @click="load">刷新</el-button>
          </div>
          <el-tree
            ref="treeRef"
            v-loading="loading"
            :data="tree"
            node-key="id"
            :props="{ label: 'name', children: 'children' }"
            default-expand-all
            highlight-current
            :expand-on-click-node="false"
            @node-click="onNodeClick"
          >
            <template #default="{ data }">
              <span class="node">
                <span class="nm">{{ data.name }}</span>
                <el-tag v-if="data.folderType === 'SYSTEM'" size="small" type="info" class="tag">系统</el-tag>
                <span v-if="data.docCount" class="cnt">{{ data.docCount }}</span>
              </span>
            </template>
          </el-tree>
        </div>

        <div class="right">
          <template v-if="selected">
            <el-descriptions :column="1" border size="small">
              <el-descriptions-item label="名称">{{ selected.name }}</el-descriptions-item>
              <el-descriptions-item label="类型">
                <el-tag size="small" :type="isSystem ? 'info' : 'success'">
                  {{ isSystem ? '系统目录（不可改名/移动/删除）' : '普通目录' }}
                </el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="直接文档数">{{ selected.docCount || 0 }}</el-descriptions-item>
              <el-descriptions-item label="子目录数">{{ childCount }}</el-descriptions-item>
            </el-descriptions>

            <div class="btns">
              <el-button size="small" :disabled="isSystem" @click="openRename">改名</el-button>
              <el-button size="small" :disabled="isSystem" @click="openMove">移动</el-button>
              <el-button size="small" data-test="open-acl" @click="aclOpen = true">权限</el-button>
              <el-button size="small" type="danger" :disabled="isSystem" @click="remove">删除</el-button>
            </div>

            <el-alert v-if="isSystem" type="info" :closable="false" show-icon class="hint"
              title="系统目录是「规则识别」的落点 —— 扫描文件名后建议归到哪个目录，靠的就是它。动它不会报错，只会让识别建议指向一个不存在的目录。" />
            <el-alert v-else type="warning" :closable="false" show-icon class="hint"
              title="移动会带着整棵子树走。目标不能是自己或自己的子孙 —— 那会形成 parent_id 环，之后所有递归展开都会栈溢出，而复现的人只看到一个 500。" />
          </template>
          <el-empty v-else description="在左侧选一个目录" />
        </div>
      </div>
    </el-card>

    <FolderAclDialog v-model="aclOpen" :folder="selected" />
    <RecycleBinDialog v-model="binOpen" @restored="load" />

    <el-dialog v-model="dlg" :title="dlgMode === 'create' ? '新建目录' : dlgMode === 'rename' ? '目录改名' : '移动目录'" width="520">
      <el-form label-width="90px">
        <template v-if="dlgMode !== 'move'">
          <el-form-item label="目录名" required>
            <el-input v-model="form.name" placeholder="同一层级下不能重名" @keyup.enter="submit" />
          </el-form-item>
        </template>
        <template v-else>
          <el-form-item label="移动到">
            <el-tree-select
              v-model="form.parentId"
              :data="moveOptions"
              node-key="id"
              :props="{ label: 'name', children: 'children' }"
              check-strictly
              default-expand-all
              placeholder="选目标父目录（不选 = 根目录）"
              style="width: 100%"
            />
            <div class="muted">
              选「根目录」= 移到最上层。候选里已排除自己与自己的子孙 —— 但真正的防环在服务端
            </div>
          </el-form-item>
        </template>

        <template v-if="dlgMode === 'create'">
          <el-form-item label="父目录">
            <span class="muted">
              {{ form.parentId ? (flat.find((f) => String(f.id) === String(form.parentId)) || {}).name : '（根目录）' }}
            </span>
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="dlg = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.muted { color: var(--plm-text-3); font-size: 12px; font-weight: normal; }
.toolbar { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 10px; flex-wrap: wrap; }
.split { display: grid; grid-template-columns: 380px 1fr; gap: 16px; align-items: start; }
.left { border-right: 1px solid var(--plm-border); padding-right: 12px; min-height: 320px; }
.right { min-height: 320px; }
.node { display: flex; align-items: center; gap: 6px; }
.nm { max-width: 220px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tag { transform: scale(0.85); }
.cnt {
  font-size: 11px;
  color: var(--plm-text-3);
  background: var(--plm-neutral-bg);
  border-radius: 8px;
  padding: 0 6px;
}
.btns { display: flex; gap: 8px; margin-top: 12px; }
.hint { margin-top: 12px; }
</style>
