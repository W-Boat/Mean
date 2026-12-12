// A small shared document tree. Never parse the source with innerHTML, DOMParser or a WebView.
export function clean(value) {
  return String(value ?? '').replace(/\r\n?/g, '\n').replace(/[\x00-\x08\x0b\x0c\x0e-\x1f\ud800-\udfff\ufffe\uffff]/gu, '�')
}

const entities = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }
export function escape(value) {
  return clean(value).replace(/[&<>"']/g, ch => entities[ch])
}

function webAddress(raw) {
  if (!/^https?:\/\//i.test(raw) || /[\s\p{C}<>"'\\]/u.test(raw)) return ''
  try {
    const url = new URL(raw)
    return url.username || url.password ? '' : url.href
  } catch { return '' }
}

// Only the exact set of structured nodes below is emitted. Unrecognised markup remains text.
export function inline(text, depth = 0) {
  if (depth > 3) return [{ type: 'text', text }]
  const spans = []
  const tokens = /\\([\\`*_~[\]()|<>!])|`([^`\n]+)`|(!?)\[([^\]\n]{0,1024})\]\(([^)\n]{1,4096})\)|(\*\*|__|~~|\*|_)([^\n]{1,2048}?)\6|\n/g
  let offset = 0
  for (const match of text.matchAll(tokens)) {
    const [raw, literal, code, image, label, destination, delimiter, contents] = match
    if (match.index > offset) spans.push({ type: 'text', text: text.slice(offset, match.index) })
    if (literal) spans.push({ type: 'text', text: literal })
    else if (code) spans.push({ type: 'code', text: code })
    else if (destination) {
      const href = webAddress(destination)
      if (image) spans.push({ type: 'image', text: `〔图片 · ${label || '未命名'}〕` })
      else if (href) spans.push({ type: 'link', text: label || href, href })
      else spans.push({ type: 'text', text: label })
    } else if (delimiter) {
      const type = delimiter === '~~' ? 'strike' : delimiter.length === 1 ? 'em' : 'strong'
      if (delimiter.includes('_') && /[a-z0-9]/i.test(text[match.index - 1] || '') && /[a-z0-9]/i.test(text[match.index + raw.length] || '')) {
        spans.push({ type: 'text', text: raw })
      } else spans.push({ type, children: inline(contents, depth + 1) })
    } else spans.push({ type: 'break', text: '\n' })
    offset = match.index + raw.length
  }
  if (offset < text.length) spans.push({ type: 'text', text: text.slice(offset) })
  return spans
}

export function plain(spans) {
  return spans.map(span => span.children ? plain(span.children) : span.text).join('')
}

const fence = /^ {0,3}(`{3,}|~{3,})(.*)$/
const heading = /^ {0,3}(#{1,6})[ \t]+(.*)$/
const list = /^ {0,3}([-+*]|\d{1,8}[.)])[ \t]+(.*)$/
const quote = /^ {0,3}> ?/
const rule = /^ {0,3}(?:(?:-\s*){3,}|(?:_\s*){3,}|(?:\*\s*){3,})$/
const cells = line => line.trim().replace(/^\||(?<!\\)\|$/g, '').split(/(?<!\\)\|/).map(cell => cell.trim())

function isTable(lines, i) {
  if (!lines[i].includes('|') || !lines[i + 1]?.includes('|')) return false
  const divider = cells(lines[i + 1])
  return divider.length <= 32 && divider.every(c => /^:?-{3,}:?$/.test(c)) && cells(lines[i]).length === divider.length
}

export function blocks(text) {
  const lines = clean(text).split('\n')
  const result = []
  for (let i = 0; i < lines.length;) {
    const line = lines[i]
    if (!line.trim()) { i++; continue }
    const begin = line.match(fence)
    if (begin) {
      const first = ++i
      while (i < lines.length) {
        const end = lines[i].match(fence)
        if (end && end[1][0] === begin[1][0] && end[1].length >= begin[1].length && !end[2].trim()) break
        i++
      }
      result.push({ type: 'code', text: lines.slice(first, i).join('\n'), language: begin[2].trim().slice(0, 30) })
      i++
    } else if (heading.test(line)) {
      const [, prefix, title] = line.match(heading)
      result.push({ type: 'heading', level: prefix.length, spans: inline(title.trimEnd().replace(/\s#+$/, '').trimEnd()) })
      i++
    } else if (rule.test(line)) {
      result.push({ type: 'rule' })
      i++
    } else if (quote.test(line)) {
      const value = []
      while (i < lines.length && quote.test(lines[i])) value.push(lines[i++].replace(quote, ''))
      result.push({ type: 'quote', spans: inline(value.join('\n')) })
    } else if (list.test(line)) {
      const items = []
      const start = parseInt(line.match(list)[1], 10)
      const ordered = !Number.isNaN(start)
      while (i < lines.length) {
        const match = lines[i].match(list)
        if (!match || /^\d/.test(match[1]) !== ordered) break
        const task = match[2].match(/^\[([ xX])\]\s+(.*)$/)
        items.push({ check: task ? task[1] !== ' ' : null, spans: inline(task ? task[2] : match[2]) })
        i++
      }
      result.push({ type: 'list', start: ordered ? start : null, items })
    } else if (isTable(lines, i)) {
      const rows = [cells(line).map(c => inline(c))]
      const count = rows[0].length
      i += 2
      while (i < lines.length && lines[i].includes('|')) {
        const row = cells(lines[i])
        if (row.length > count) break
        rows.push(Array.from({ length: count }, (_, n) => inline(row[n] || '')))
        i++
      }
      result.push({ type: 'table', rows })
    } else {
      const first = i++
      while (i < lines.length && lines[i].trim() && ![fence, heading, rule, quote, list].some(re => re.test(lines[i])) && !isTable(lines, i)) i++
      result.push({ type: 'paragraph', spans: inline(lines.slice(first, i).join('\n')) })
    }
  }
  return result
}

export function bullet(block, item, i) {
  if (item.check !== null) return item.check ? '☑' : '☐'
  return block.start == null ? '•' : `${block.start + i}.`
}

function renderSpans(spans) {
  return spans.map(span => {
    const text = escape(span.text)
    switch (span.type) {
      case 'break': return '<br />'
      case 'code': return `<code>${text}</code>`
      case 'link': return `<a href="${escape(span.href)}" rel="noreferrer noopener" target="_blank">${text}</a>`
      case 'image': return `<span class="image-alt">${text}</span>`
      case 'em': return `<em>${renderSpans(span.children)}</em>`
      case 'strong': return `<strong>${renderSpans(span.children)}</strong>`
      case 'strike': return `<s>${renderSpans(span.children)}</s>`
      default: return text
    }
  }).join('')
}

export function renderBlocks(nodes, shift = 0) {
  return nodes.map(block => {
    switch (block.type) {
      case 'heading': {
        const level = Math.min(6, block.level + shift)
        return `<h${level}>${renderSpans(block.spans)}</h${level}>`
      }
      case 'quote': return `<blockquote><p>${renderSpans(block.spans)}</p></blockquote>`
      case 'code': return `<pre><code>${escape(block.text)}</code></pre>`
      case 'rule': return '<hr />'
      case 'list': {
        const tag = block.start == null ? 'ul' : 'ol'
        const attr = tag === 'ol' && block.start !== 1 ? ` start="${block.start}"` : ''
        const items = block.items.map((item, i) => `<li${item.check === null ? '' : ' class="task"'}>${item.check === null ? '' : bullet(block, item, i) + ' '}${renderSpans(item.spans)}</li>`)
        return `<${tag}${attr}>${items.join('')}</${tag}>`
      }
      case 'table': {
        const row = (cells, tag) => `<tr>${cells.map(c => `<${tag}>${renderSpans(c)}</${tag}>`).join('')}</tr>`
        return `<div class="table-wrap"><table><thead>${row(block.rows[0], 'th')}</thead><tbody>${block.rows.slice(1).map(r => row(r, 'td')).join('')}</tbody></table></div>`
      }
      case 'reply': return `<aside class="reply"><h3>${escape(block.question)}</h3>${renderBlocks(block.body, 2)}</aside>`
      default: return `<p>${renderSpans(block.spans)}</p>`
    }
  }).join('\n')
}

export function renderMarkdown(text) { return renderBlocks(blocks(text)) }
