import { fmtDate, fmtTime } from '@/utils/labels'
import { esc, escLines, pageHtml } from '@/utils/print'

export const SECTIONS = { effectivity: '生效信息', content: '正文', attachments: '附带文件', recipients: '收件与签收', signatures: '签字栏' }
export const STOCK_POLICIES = { USE_UP: '用完为止', SCRAP: '立即停用', REWORK: '返工后使用' }
const ACK = { PENDING: '待发送', SENT: '已送达', READ: '已读', ACKED: '已签收', FAILED: '发送失败' }

function parse(json) {
  try {
    return typeof json === 'string' ? JSON.parse(json) : json
  } catch {
    return null
  }
}

/** A change notice as a printable page, with the sections and signature columns of the template. */
export function noticeHtml(notice, template) {
  const l = template.layout
  const parts = {
    effectivity() {
      const e = parse(notice.effectivityJson)
      if (!e) return ''
      const rows = [['生效日期', e.effectiveFrom && (fmtDate(e.effectiveFrom) || e.effectiveFrom)], ['起始序列号', e.fromSerial], ['起始批次', e.fromBatch], ['旧件处理', STOCK_POLICIES[e.stockPolicy] || e.stockPolicy]].filter((r) => r[1])
      return rows.length ? `<table>${rows.map(([k, v]) => `<tr><th style="width:25%">${k}</th><td>${esc(v)}</td></tr>`).join('')}</table>` : ''
    },
    content: () => (notice.content ? `<table><tr><th>正文</th></tr><tr><td>${escLines(notice.content)}</td></tr></table>` : ''),
    attachments() {
      const a = parse(notice.recipients[0]?.attachmentJson)
      const list = Array.isArray(a) ? a : a ? [a] : []
      const text = (x) => (typeof x === 'object' ? [x.docNumber, x.name || x.docName || x.fileName, x.revision].filter(Boolean).join(' ') || JSON.stringify(x) : x)
      return list.length ? `<table><tr><th>附带的受控文件</th></tr>${list.map((x) => `<tr><td>${esc(text(x))}</td></tr>`).join('')}</table>` : ''
    },
    recipients: () => `<table><thead><tr><th>收件人</th><th>通知组</th><th>回执</th><th>时间</th></tr></thead><tbody>${notice.recipients.map((r) => `<tr><td>${esc(r.recipientName || r.recipientId)}</td><td>${esc(r.groupName)}</td><td>${esc(ACK[r.ackState] || r.ackState)}</td><td>${esc(fmtTime(r.ackAt || r.readAt || r.sentAt))}</td></tr>`).join('')}</tbody></table>`,
    signatures: () => `<table class="sign"><tr>${l.signatures.map((s) => `<th>${esc(s)}</th><td></td>`).join('')}</tr></table>`
  }
  const body = (notice.state === 'DRAFT' ? '<div class="draft">草稿，尚未发布</div>' : '')
    + `<h1>${esc(l.title)}</h1><div class="head"><span>${esc(l.company)}</span><span>${l.formNo ? '表单号 ' + esc(l.formNo) : ''}</span></div>`
    + `<table><tr><th>通知单号</th><td>${esc(notice.noticeNo)}</td><th>变更单</th><td>${esc(notice.changeNo)}</td></tr><tr><th>标题</th><td colspan="3">${esc(notice.title)}</td></tr><tr><th>签发人</th><td>${esc(notice.issuedByName)}</td><th>签发时间</th><td>${esc(fmtTime(notice.issuedAt))}</td></tr></table>`
    + l.sections.map((s) => (parts[s] ? parts[s]() : '')).join('') + `<p class="foot">${esc(l.footer)}</p>`
  return pageHtml(notice.noticeNo, body, l.paper)
}
