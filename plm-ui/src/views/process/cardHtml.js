import { esc, escLines, pageHtml } from '@/utils/print'

const RESOURCE_TYPES = { EQUIPMENT: '设备', FIXTURE: '夹具', CUTTER: '刀具', GAUGE: '量具', MOLD: '模具' }

function params(json) {
  if (!json) return ''
  try {
    const o = JSON.parse(json)
    return Object.entries(o).map(([k, v]) => `${k}：${typeof v === 'object' ? JSON.stringify(v) : v}`).join('；')
  } catch {
    return json
  }
}

/** Columns a layout can choose. Those of a route card take an operation, those of an operation card a step. */
export const COLUMNS = {
  ROUTE: {
    opNo: ['工序号', (o) => esc(o.opNo)],
    opName: ['工序名称', (o) => esc(o.opName)],
    content: ['工序内容', (o) => (o.steps || []).map((s) => `${esc(s.stepNo)}. ${esc(s.stepText)}`).join('<br>') || escLines(o.remark)],
    workCenter: ['工作中心', (o) => esc(o.workCenterCode)],
    resources: ['设备与工装', (o) => (o.resources || []).map((r) => `${esc(RESOURCE_TYPES[r.type] || '')} ${esc(r.name)}${r.quantity > 1 ? ' ×' + r.quantity : ''}`).join('<br>')],
    materials: ['用料', (o) => (o.lines || []).map((l) => `${esc(l.childPartNumber)} ${esc(l.childPartName)} ×${esc(l.quantity)}`).join('<br>')],
    setup: ['准终（分）', (o) => esc(o.setupTimeMin)],
    run: ['单件（分）', (o) => esc(o.runTimeMin)],
    marks: ['标记', (o) => [o.isKeyOp && '关键', o.isInspectionOp && '检验'].filter(Boolean).join('、')],
    remark: ['备注', (o) => escLines(o.remark)]
  },
  OPERATION: {
    stepNo: ['工步', (s) => esc(s.stepNo)],
    stepText: ['工步内容', (s) => escLines(s.stepText)],
    params: ['工艺参数', (s) => esc(params(s.paramJson))],
    tool: ['刀具 / 工装', (s) => esc(s.toolCode)],
    gauge: ['量具', (s) => esc(s.gaugeCode)]
  }
}

function table(columns, rows) {
  return `<table><thead><tr>${columns.map((c) => `<th>${c[0]}</th>`).join('')}</tr></thead><tbody>`
    + rows.map((r) => `<tr>${columns.map((c) => `<td>${c[1](r)}</td>`).join('')}</tr>`).join('') + '</tbody></table>'
}

/** The card as a page. Everything comes from the frozen content of the card. */
export function cardHtml(detail) {
  const { header: h, template: t, content: c } = detail
  const layout = t.layout
  const columns = layout.columns.map((k) => COLUMNS[h.cardType][k]).filter(Boolean)
  const op = h.cardType === 'OPERATION' ? c.operations[0] || {} : null
  let body = h.stateCode === 'RELEASED' ? '' : `<div class="draft">${{ DRAFT: '草稿', REVIEWING: '审核中', OBSOLETE: '已作废' }[h.stateCode]}，不能用于生产</div>`
  body += `<h1>${esc(layout.title)}</h1><div class="head"><span>${esc(layout.company)}</span><span>${layout.formNo ? '表单号 ' + esc(layout.formNo) : ''}</span></div>`
  body += `<table><tr><th>产品</th><td>${esc(c.partNumber)} ${esc(c.partName)}</td><th>物料版本</th><td>${esc(c.partRevision)}</td><th>卡片编号</th><td>${esc(h.cardNo)}（第 ${h.revisionNo} 版）</td></tr>`
    + `<tr><th>工艺路线</th><td>${esc(c.routeCode)} ${esc(c.routeName)}</td><th>站点</th><td>${esc(c.siteCode)}</td><th>发布</th><td>${esc(h.approvedByName)} ${esc((h.approvedAt || '').slice(0, 10))}</td></tr></table>`
  if (op) {
    body += `<table><tr><th>工序</th><td>${esc(op.opNo)} ${esc(op.opName)}</td><th>工作中心</th><td>${esc(op.workCenterCode)}</td><th>准终 / 单件（分）</th><td>${esc(op.setupTimeMin)} / ${esc(op.runTimeMin)}</td></tr>`
      + `<tr><th>设备与工装</th><td colspan="5">${COLUMNS.ROUTE.resources[1](op) || '—'}</td></tr></table>`
    body += table(columns, op.steps?.length ? op.steps : [{ stepNo: '', stepText: op.remark || '（没有工步）' }])
  } else {
    body += table(columns, c.operations || [])
  }
  const people = { 编制: h.submittedByName || h.createdByName, 批准: h.approvedByName }
  body += `<table class="sign"><tr>${layout.signatures.map((s) => `<th>${esc(s)}</th><td>${esc(people[s])}</td>`).join('')}</tr></table>`
  return pageHtml(h.cardNo, body, op ? 'A4 landscape' : 'A4')
}
