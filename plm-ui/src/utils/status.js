/**
 * 全站状态 → 文案 + 色调的唯一映射。
 *
 * 为什么要收成一处：同一个"已发布 / 失败 / 待回收"在不同页面用了不同颜色和叫法，
 * 用户会以为它们是不同的状态。页面里不要再手写 `type="success"` 去配状态，一律走 {@link statusOf}。
 *
 * 色调（tone）只有五种，对应 styles/index.css 的语义色：
 *   success = 已完成 / 有效      warning = 进行中 / 待处理 / 需留意
 *   danger  = 失败 / 失效 / 阻断  info    = 信息性的进行态
 *   neutral = 草稿 / 无状态 / 终态归档
 *
 * 业务判定一律用编码，这里只管展示（与 labels.js 同一原则）。
 */

/** tone → Element Plus el-tag 的 type */
export const TONE_TO_TAG = {
  success: 'success',
  warning: 'warning',
  danger: 'danger',
  info: 'primary',
  neutral: 'info'
}

export const STATUS = {
  /** 物料 / 文档大版本生命周期（md_lifecycle_state） */
  lifecycle: {
    INWORK: { label: '工作中', tone: 'neutral' },
    UNDER_REVIEW: { label: '审核中', tone: 'warning' },
    RELEASED: { label: '已发布', tone: 'success' },
    OBSOLETE: { label: '已废弃', tone: 'danger' },
    ARCHIVED: { label: '已归档', tone: 'neutral' }
  },
  /** BOM 结构 */
  bom: {
    INWORK: { label: '编辑中', tone: 'neutral' },
    RELEASED: { label: '已发布', tone: 'success' },
    OBSOLETE: { label: '已废弃', tone: 'danger' }
  },
  /** 检出状态（物料 / 文档） */
  checkout: {
    OUT: { label: '检出中', tone: 'warning' },
    IN: { label: '已检入', tone: 'neutral' }
  },
  /** 集成日志（sys_integration_log.result） */
  integration: {
    PENDING: { label: '待派发', tone: 'info' },
    SENDING: { label: '派发中', tone: 'info' },
    SUCCESS: { label: '成功', tone: 'success' },
    FAILED: { label: '失败', tone: 'danger' },
    SKIPPED: { label: '已跳过', tone: 'neutral' }
  },
  /** 电子签章校验（doc_signature.verify_state） */
  signature: {
    VALID: { label: '有效', tone: 'success' },
    INVALID: { label: '无效（文件已变）', tone: 'danger' },
    REVOKED: { label: '已撤销', tone: 'neutral' },
    UNVERIFIED: { label: '未能校验', tone: 'warning' }
  },
  /** 转换任务（sys_conversion_job.state） */
  conversion: {
    PENDING: { label: '排队中', tone: 'info' },
    RUNNING: { label: '转换中', tone: 'info' },
    DONE: { label: '已完成', tone: 'success' },
    FAILED: { label: '失败', tone: 'danger' },
    UNSUPPORTED: { label: '暂无预览', tone: 'neutral' }
  },
  /** 临时任务（work_task.state_code） */
  task: {
    OPEN: { label: '待开始', tone: 'info' },
    IN_PROGRESS: { label: '进行中', tone: 'warning' },
    DONE: { label: '已完成', tone: 'success' },
    CANCELLED: { label: '已取消', tone: 'neutral' }
  },
  /** Part application */
  application: {
    DRAFT: { label: '草稿', tone: 'neutral' },
    SUBMITTED: { label: '待审批', tone: 'warning' },
    APPROVED: { label: '已通过', tone: 'success' },
    REJECTED: { label: '已驳回', tone: 'danger' },
    CANCELLED: { label: '已取消', tone: 'neutral' }
  },
  /** Process card */
  card: {
    DRAFT: { label: '草稿', tone: 'neutral' },
    REVIEWING: { label: '审核中', tone: 'warning' },
    RELEASED: { label: '已发布', tone: 'success' },
    OBSOLETE: { label: '已作废', tone: 'neutral' }
  },
  /** Card handed to a station */
  cardIssue: {
    ISSUED: { label: '待签收', tone: 'warning' },
    ACKED: { label: '已签收', tone: 'success' },
    RECALLED: { label: '已收回', tone: 'neutral' }
  },
  /** Quality issue */
  quality: {
    OPEN: { label: '待处理', tone: 'info' },
    ANALYZING: { label: '分析中', tone: 'warning' },
    ACTION: { label: '整改中', tone: 'warning' },
    VERIFYING: { label: '待验证', tone: 'warning' },
    CLOSED: { label: '已关闭', tone: 'success' },
    CANCELLED: { label: '已取消', tone: 'neutral' }
  },
  severity: {
    LOW: { label: '低', tone: 'neutral' },
    MEDIUM: { label: '中', tone: 'info' },
    HIGH: { label: '高', tone: 'warning' },
    CRITICAL: { label: '严重', tone: 'danger' }
  },
  inspection: {
    PASS: { label: '合格', tone: 'success' },
    FAIL: { label: '不合格', tone: 'danger' },
    CONCESSION: { label: '让步接收', tone: 'warning' }
  },
  project: {
    DRAFT: { label: '草稿', tone: 'neutral' },
    ACTIVE: { label: '进行中', tone: 'info' },
    ON_HOLD: { label: '已暂停', tone: 'warning' },
    CLOSED: { label: '已结项', tone: 'success' },
    CANCELLED: { label: '已取消', tone: 'neutral' }
  },
  projectTask: {
    TODO: { label: '未开始', tone: 'neutral' },
    DOING: { label: '进行中', tone: 'info' },
    DONE: { label: '已完成', tone: 'success' },
    CANCELLED: { label: '已取消', tone: 'neutral' }
  },
  deliverable: {
    PENDING: { label: '待提交', tone: 'neutral' },
    SUBMITTED: { label: '待评审', tone: 'warning' },
    APPROVED: { label: '已通过', tone: 'success' },
    REJECTED: { label: '已退回', tone: 'danger' }
  },
  timesheet: {
    DRAFT: { label: '未提交', tone: 'neutral' },
    SUBMITTED: { label: '待审批', tone: 'warning' },
    APPROVED: { label: '已通过', tone: 'success' },
    REJECTED: { label: '已退回', tone: 'danger' }
  },
  /** 外部状态是否阻断本地业务（sys_object_ext_state.is_blocking） */
  extState: {
    BLOCKING: { label: '阻断', tone: 'danger' },
    INFO: { label: '提示', tone: 'neutral' }
  }
}

/**
 * 取一个状态的展示信息。未登记的编码原样显示、中性色 —— 宁可不好看，也不要猜一个颜色。
 *
 * @returns {{label: string, tone: string, tag: string}}
 */
export function statusOf(domain, code) {
  const s = STATUS[domain]?.[code]
  const tone = s?.tone || 'neutral'
  return { label: s?.label || code || '—', tone, tag: TONE_TO_TAG[tone] }
}

/**
 * 生命周期流转的**动作**文案（按钮上写"要做什么"，不写"会变成什么"）。
 * 以前按钮直接显示目标状态名（"审核中" / "已废弃"），看起来像状态标签而不像按钮。
 */
export function transitionAction(t) {
  if (!t) return ''
  if (t.releases || t.toState === 'RELEASED') return '发布'
  if (t.transitionType === 'DEMOTE') return '退回修改'
  const byTarget = { UNDER_REVIEW: '提交审核', OBSOLETE: '废弃', ARCHIVED: '归档', INWORK: '退回修改' }
  return byTarget[t.toState] || ('流转到' + (t.toStateName || t.toState))
}

/** 这个流转是不是危险操作（要用 danger 样式 + 二次确认） */
export function isDangerTransition(t) {
  return t?.toState === 'OBSOLETE' || t?.toState === 'ARCHIVED'
}
