/** Escapes text for HTML. Everything that people typed has to pass through here before it is printed. */
export function esc(v) {
  return String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c])
}

/** Escaped text with its line breaks kept. */
export function escLines(v) {
  return esc(v).replace(/\r?\n/g, '<br>')
}

const STYLE = `
  @page { margin: 12mm; }
  * { box-sizing: border-box; }
  body { font: 12px/1.6 "Microsoft YaHei", "PingFang SC", sans-serif; color: #000; margin: 0; }
  h1 { font-size: 20px; text-align: center; margin: 0 0 8px; }
  .head { display: flex; justify-content: space-between; margin-bottom: 6px; }
  table { width: 100%; border-collapse: collapse; margin-bottom: 8px; }
  th, td { border: 1px solid #000; padding: 4px 6px; text-align: left; vertical-align: top; word-break: break-word; }
  th { background: #f0f0f0; font-weight: 600; }
  tr { break-inside: avoid; }
  thead { display: table-header-group; }
  .sign td { height: 34px; width: 12.5%; }
  .foot { font-size: 11px; color: #444; }
  .draft { text-align: center; border: 2px solid #c00; color: #c00; padding: 2px; margin-bottom: 6px; }
`

/** A whole page for {@link printHtml} or a preview frame. */
export function pageHtml(title, body, paper = 'A4') {
  return `<!doctype html><html lang="zh"><head><meta charset="utf-8"><title>${esc(title)}</title>`
    + `<style>${STYLE}@page { size: ${/^A[345]( landscape)?$/.test(paper) ? paper : 'A4'}; }</style></head><body>${body}</body></html>`
}

/**
 * Prints a page through a hidden frame, so that no window is opened (popup blockers) and the styles of
 * the application do not leak into the print. The frame is sandboxed without scripts.
 */
export function printHtml(html) {
  const frame = document.createElement('iframe')
  frame.setAttribute('sandbox', 'allow-same-origin allow-modals')
  frame.style.cssText = 'position:fixed;right:0;bottom:0;width:0;height:0;border:0'
  frame.onload = () => {
    frame.contentWindow.onafterprint = () => frame.remove()
    frame.contentWindow.focus()
    frame.contentWindow.print()
  }
  frame.srcdoc = html
  document.body.appendChild(frame)
}
