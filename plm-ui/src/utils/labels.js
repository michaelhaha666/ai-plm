/**
 * 展示用标签映射。
 *
 * 集中放一处的理由：这些中文名在列表页、详情页、对比页都会用到，
 * 分散在各组件里迟早会出现同一个状态在两处叫法不同（"工作中" / "编辑中"），
 * 用户会以为它们是两个状态。
 *
 * 注意这些是**展示层**的映射，不影响业务判定 —— 业务判定一律用编码
 * （见后端 LifecycleState，只硬编码 RELEASED 这类需要闸门的取值）。
 */

/** 生命周期状态：{@code part_revision.state_code} */
import { statusOf } from './status'

export const LIFECYCLE_STATE = {
  INWORK: { label: '工作中', type: 'info' },
  UNDER_REVIEW: { label: '审核中', type: 'warning' },
  RELEASED: { label: '已发布', type: 'success' },
  OBSOLETE: { label: '已废弃', type: 'danger' },
  /** 文档终态（文档生命周期模板 3002） */
  ARCHIVED: { label: '已归档', type: 'info' }
}

/** 制造来源：{@code part.source_type} */
export const SOURCE_TYPE = {
  MAKE: '自制',
  BUY: '外购',
  PHANTOM: '虚拟件'
}

/** 产品阶段：{@code part.stage_code} */
export const STAGE_CODE = {
  CONCEPT: '概念',
  DESIGN: '设计',
  PROTOTYPE: '样机',
  PILOT: '小批',
  MP: '量产'
}

/** 属性数据类型的中文名，配置界面用 */
export const DATA_TYPE = {
  STRING: '文本',
  INTEGER: '整数',
  DECIMAL: '小数',
  BOOLEAN: '布尔',
  DATE: '日期',
  DATETIME: '日期时间',
  ENUM: '枚举',
  URL: '链接',
  REFERENCE: '引用'
}

// 生命周期状态的文案与色调以 utils/status.js 为准（全站唯一来源）；LIFECYCLE_STATE 保留给旧调用方读字典
export function stateLabel(code) {
  return statusOf('lifecycle', code).label
}

export function stateTagType(code) {
  return statusOf('lifecycle', code).tag
}

export function sourceLabel(code) {
  return SOURCE_TYPE[code] || code || '—'
}

export function stageLabel(code) {
  return STAGE_CODE[code] || code || '—'
}

export function dataTypeLabel(code) {
  return DATA_TYPE[code] || code || '—'
}

/**
 * 时间戳展示：后端返回的是 ISO 串（LocalDateTime），直接截到分钟就够看。
 * 不做时区换算 —— 前后端在同一台机器/同一网段部署，换算出时区反而是给
 * 运维日志和界面时间制造不一致。
 */
export function fmtTime(v) {
  if (!v) return '—'
  return String(v).replace('T', ' ').slice(0, 19)
}

export function fmtDate(v) {
  if (!v) return '—'
  return String(v).replace('T', ' ').slice(0, 10)
}

/* ===========================================================================
   BOM 相关（P2）
   ===========================================================================
   下面这些映射同样只在展示层生效。特别是 **BOM 的编辑权限判定一律用
   stateCode === 'RELEASED' 这个编码**，不要用中文标签反推 ——
   标签随时可能改（"已发布" / "已冻结"），编码不会。
   =========================================================================== */

/** BOM 结构头状态：{@code bom_structure.state_code} */
export const BOM_STRUCT_STATE = {
  INWORK: { label: '草稿', type: 'info' },
  RELEASED: { label: '已发布', type: 'success' }
}

/** 视图角色：{@code md_view.view_role} */
export const VIEW_ROLE = {
  NATIVE: { label: '原生', type: 'primary', desc: '可独立建结构，是这一路的源头' },
  TRANSFORM: { label: '转换派生', type: 'warning', desc: '由其他视图按规则转换得到' },
  REFERENCE: { label: '只读参考', type: 'info', desc: '仅供查看，不参与转换' }
}

/** 生效性类型：{@code bom_effectivity.effectivity_type}，四粒度 */
export const EFFECTIVITY_TYPE = {
  DATE: { label: '日期', suffix: '起' },
  SERIAL: { label: '序列号', suffix: '之后' },
  LOT: { label: '批次', suffix: '之后' },
  UNIT: { label: '单台/机号', suffix: '之后' }
}

/** 视图转换策略 */
export const TRANSFORM_POLICY = {
  COPY_BOM: '整树复制',
  DERIVE_BOM: '派生（按规则剔除）',
  MANUAL: '人工维护'
}

/** 导入任务状态 */
export const IMPORT_STATE = {
  VALIDATING: { label: '校验中', type: 'warning' },
  READY: { label: '校验通过', type: 'success' },
  FAILED: { label: '校验未通过', type: 'danger' },
  COMMITTING: { label: '提交中', type: 'warning' },
  DONE: { label: '已提交', type: 'success' },
  COMMIT_FAILED: { label: '提交失败', type: 'danger' }
}

/** 差异类型：{@code DiffEntry.changeKind} */
export const DIFF_KIND = {
  ADDED: { label: '新增', type: 'success', color: 'var(--plm-add)' },
  REMOVED: { label: '删除', type: 'danger', color: 'var(--plm-del)' },
  CHANGED: { label: '变更', type: 'warning', color: 'var(--plm-chg)' },
  // 第四类：行本身没动、挂在行上的替代件变了（PRD UC-BOM-06 AC-1）
  SUBSTITUTE: { label: '替代变更', type: 'primary', color: 'var(--plm-brand, #409eff)' }
}

/** 差异匹配基准。设计院按图看行号、采购按件看编码，两套都要给 */
export const DIFF_MATCH_KEY = {
  LINE_NO: '按行号',
  PART: '按件编码'
}

/** 替代料类型：{@code bom_substitute.substitute_kind} */
export const SUBSTITUTE_KIND = {
  LINE: '行级替代',
  GLOBAL: '全局替代',
  GROUP: '成组替代'
}

/** 替代方式：能否直接互换 */
export const SUBSTITUTE_TYPE = {
  EQUIVALENT: '完全等价',
  PARTIAL: '部分可用',
  COMPLETE: '整套替换',
  SUBSTITUTE: '一般替代'
}

/** 转换任务状态。UNSUPPORTED ≠ FAILED —— 前者是"没有转换器"，后者是"转换器干砸了" */
export const CONVERSION_STATE = {
  PENDING: { label: '排队中', type: 'info' },
  RUNNING: { label: '转换中', type: 'warning' },
  DONE: { label: '已完成', type: 'success' },
  FAILED: { label: '转换失败', type: 'danger' },
  UNSUPPORTED: { label: '无可用转换器', type: 'warning' }
}

export function bomStateLabel(code) {
  return BOM_STRUCT_STATE[code]?.label || code || '—'
}

export function bomStateTagType(code) {
  return BOM_STRUCT_STATE[code]?.type || 'info'
}

export function viewRoleLabel(code) {
  return VIEW_ROLE[code]?.label || code || '—'
}

export function effectivityTypeLabel(code) {
  return EFFECTIVITY_TYPE[code]?.label || code || '—'
}

/** 用量展示：去掉 BigDecimal 带出来的 .0000，但保留真正的小数 */
export function fmtQty(v) {
  if (v === null || v === undefined || v === '') return '—'
  const n = Number(v)
  if (Number.isNaN(n)) return String(v)
  return String(Number(n.toFixed(4)))
}

/**
 * 权限位（与后端 PermBits 一一对应，位序不可重排）。
 * 角色页用它画勾选框；顺序按"从读到管"排，管理员一眼能看出授权是否越级。
 */
export const PERM_BITS = [
  { bit: 1, code: 'READ', label: '查看' },
  { bit: 128, code: 'CREATE', label: '新建' },
  { bit: 2, code: 'UPDATE', label: '修改' },
  { bit: 8, code: 'CHECKOUT', label: '检出 / 检入' },
  { bit: 64, code: 'CREATE_REVISION', label: '升版' },
  { bit: 16, code: 'CHANGE_STATE', label: '改状态（发布 / 作废）' },
  { bit: 4, code: 'DELETE', label: '删除' },
  { bit: 32, code: 'MANAGE_PERM', label: '管理权限（系统管理）' }
]

/** 审计：谁动的手 */
export const ACTOR_TYPE = { HUMAN: '人', AI: 'AI', SYSTEM: '系统' }

/** 文档-物料关联类型 */
export const DOC_LINK_TYPE = { DESCRIBES: '描述（图纸）', REFERENCE: '参考' }

/** 文件大小：后端 Long 按字符串下发，这里只用于展示，可以 Number() */
export function fmtSize(v) {
  const n = Number(v)
  if (!n && n !== 0) return '—'
  if (n < 1024) return n + ' B'
  if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB'
  return (n / 1024 / 1024).toFixed(1) + ' MB'
}

/* ==========================================================================
   P2+：受控发放 / 打印管控 / 替代料 / 使用统计
   --------------------------------------------------------------------------
   ★ 这些都是**字典驱动**的枚举展示。放在这里而不是写死在页面里，
     是为了让"新增一种发放渠道/打印状态"时只有一个地方要改。
     真正的值域在 md_dict（DIST_CHANNEL / ALTERNATE_TYPE），
     这里只是给已知编码一个中文名 —— 未知编码回退成原码，不显示成 undefined。
   ========================================================================== */

export const DIST_STATE = {
  DRAFT: { label: '草稿', type: 'info' },
  ISSUED: { label: '已发放', type: 'warning' },
  // ★ PARTIAL 的判据是「还有人没签收」（UC-DOC-05 AC-5），不是「回收了一部分」。
  //   刚发出去的单子就是 PARTIAL —— 一份都还没签收；全部签收完才回到 ISSUED。
  PARTIAL: { label: '部分签收', type: 'warning' },
  CLOSED: { label: '已结案', type: 'success' },
  CANCELLED: { label: '已作废', type: 'danger' }
}

/** 副本签收状态。RECALLED 与 ACKED 可以并存 —— 回收的是已签收的副本 */
export const ACK_STATE = {
  PENDING: { label: '待签收', type: 'warning' },
  ACKED: { label: '已签收', type: 'success' },
  RECALLED: { label: '已回收', type: 'danger' }
}

export const DIST_CHANNEL = {
  SYSTEM: '站内签收',
  EMAIL: '邮件',
  PRINT: '纸质（线下）',
  OA: 'OA 待办'
}

export const DIST_GRANTEE_TYPE = {
  USER: '人员',
  ROLE: '角色',
  ORG: '组织',
  EXTERNAL: '外部单位'
}

export const PRINT_STATE = {
  DRAFT: { label: '草稿', type: 'info' },
  PENDING: { label: '待审批', type: 'warning' },
  APPROVED: { label: '已批准', type: 'success' },
  REJECTED: { label: '已驳回', type: 'danger' },
  // ★ 这两个是后端真实存在的状态（doc_print_request.state）：
  //   PRINTING = 打印件已生成/正在打，DONE = 份数登记满了。
  //   此前这里写的是后端根本没有的 PRINTED，于是"打印中"的行在列表里
  //   显示的是原始英文状态码 —— 而它恰恰是最需要被看见的一类（件已取走、份数未回）
  PRINTING: { label: '打印中', type: 'warning' },
  DONE: { label: '已完成', type: 'success' },
  CANCELLED: { label: '已取消', type: 'info' }
}

/** 替代类型。UPGRADE 与 SUBSTITUTE 是**单向**的 —— 反向用会把旧料领回产线 */
export const ALTERNATE_TYPE = {
  EQUIVALENT: '等同替代（双向）',
  SUBSTITUTE: '替代（单向）',
  UPGRADE: '升级替代（单向）'
}

export const ALTERNATE_SCOPE = { GLOBAL: '全局', GROUP: '成组' }

export function tagOf(map, code) {
  return map[code] || { label: code || '—', type: 'info' }
}

/**
 * 变更单状态（ECR / ECO 共用一套状态码）。
 * 变更单页与执行日志页共用 —— 两处各写一份，迟早有一处漏掉新加的状态，显示成英文码。
 */
export const CHANGE_STATE = {
  DRAFT: '草稿',
  SUBMITTED: '已提交',
  UNDER_REVIEW: '评审中',
  APPROVED: '已批准',
  REJECTED: '已驳回',
  IMPLEMENTING: '执行中',
  VERIFYING: '待验证',
  CLOSED: '已关闭',
  CANCELLED: '已取消'
}

/** 变更动作（change_action_log.action）。后半截不来自 /actions：它们记的是事实，不是"可点的按钮" */
export const CHANGE_ACTION = {
  SUBMIT: '提交',
  START_REVIEW: '开始评审',
  APPROVE: '批准',
  REJECT: '驳回',
  IMPLEMENT: '执行变更',
  VERIFY: '提交验证',
  REWORK: '验证不通过',
  CLOSE: '验证通过并关闭',
  SNAPSHOT_REFRESH: '自动刷新 BOM 快照',
  CANCEL: '取消',
  EMERGENCY: '走紧急快车道',
  COUNTERSIGN: '事后补签',
  CONTENT_DONE: '标记内容已改完',
  EXECUTE: '批量执行',
  REVISE: '升版',
  CREATE: '创建',
  ADD_AFFECTED: '添加影响项',
  LOCK: '加业务锁',
  UNLOCK: '解除业务锁'
}

/* ==========================================================================
   工艺域（docs/31）
   --------------------------------------------------------------------------
   ★ 这些同样只是**展示层**映射。特别是 ROUTE_STATE：工艺路线的状态编码与
     物料**同形不同源**（都是 INWORK/UNDER_REVIEW/RELEASED/OBSOLETE/ARCHIVED，
     但走的是模板 3003，不是物料那套模板）—— 编码一样不代表实例一样，
     改工艺状态不会推动物料状态，反之亦然。前端不要用一套标签去暗示两者联动。
   ========================================================================== */

/** 工艺路线状态：process_route.state_code（模板 3003，实例独立） */
export const ROUTE_STATE = {
  INWORK: '编制中',
  UNDER_REVIEW: '审批中',
  RELEASED: '已发布',
  OBSOLETE: '已废弃',
  ARCHIVED: '已归档'
}

/** 工艺路线类型：process_route.route_type */
export const ROUTE_TYPE = {
  MAIN: '主线',
  REWORK: '返修线',
  PROTO: '试制线',
  ALT: '替代线'
}

/** 工序类型：process_operation.op_type */
export const OP_TYPE = {
  MACHINING: '机加工',
  ASSEMBLY: '装配',
  INSPECT: '检验',
  OUTSOURCE: '外协',
  TRANSFER: '转运',
  STORE: '入库'
}

/** PBOM 行角色：process_bom_line.item_role */
export const ITEM_ROLE = {
  NORMAL: '普通物料',
  CONSUMABLE: '辅料',
  TOOLING: '工装',
  PACK: '包材',
  PROCESS_PART: '工艺件',
  OUTSOURCE: '外协件',
  SHORTAGE: '缺号件'
}

export function routeStateLabel(code) {
  return ROUTE_STATE[code] || code || '—'
}
export function routeTypeLabel(code) {
  return ROUTE_TYPE[code] || code || '主线'
}
export function opTypeLabel(code) {
  return OP_TYPE[code] || code || '—'
}
export function itemRoleLabel(code) {
  return ITEM_ROLE[code] || code || '普通物料'
}

/**
 * 站点/产线编码显示。
 *
 * ★★ '*' 是「未分站点」的保留值，不是真的站点名叫星号 ——
 *   直接把 '*' 印在界面上会让人以为编码错了。所以这里统一翻成「通用」。
 */
export function siteLabel(code) {
  return !code || code === '*' ? '通用' : code
}

/** 工时（分钟）展示：Tc = Tp + Te/n 由后端算，这里只管精度 */
export function fmtMin(v) {
  if (v === null || v === undefined || v === '') return '—'
  const n = Number(v)
  if (Number.isNaN(n)) return String(v)
  return String(Number(n.toFixed(2)))
}

/** 损耗率：0.0300 → 3.00% */
export function fmtRate(v) {
  if (v === null || v === undefined || v === '') return '—'
  const n = Number(v)
  if (Number.isNaN(n)) return String(v)
  return `${(n * 100).toFixed(2)}%`
}

/** 临时任务流转动作（work_task_log.action） */
export const TASK_ACTION = {
  CREATE: '创建',
  START: '开始',
  TRANSFER: '转派',
  DONE: '完成',
  CANCEL: '取消',
  REOPEN: '重开'
}
