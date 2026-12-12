import { bullet, plain } from './markdown.js'
import { checkpoint, yieldToUI } from './zip.js'

// All dimensions are physical pixels. Render individual sheets directly instead of cropping a giant bitmap.
const WIDTH = 1440, MARGIN = 112, BODY = WIDTH - 2 * MARGIN
const TOP = 170, BOTTOM = 154
const accent = '#171719', ink = '#252527', secondary = '#656567', hairline = '#D6D6D8'
const serif = '"Songti SC", "Noto Serif CJK SC", "Source Han Serif SC", "SimSun", serif'
const sans = '"PingFang SC", "Microsoft YaHei", "Noto Sans CJK SC", sans-serif'
const mono = 'Consolas, "SFMono-Regular", "Microsoft YaHei", monospace'
const font = (size, weight = 400, family = serif) => `${weight} ${size}px ${family}`
const type = {
  title: [font(76, 600), 115, ink], heading: [font(56, 600, sans), 88, ink],
  subhead: [font(48, 600, sans), 79, ink], body: [font(46), 84, ink],
  quote: [font(44), 80, accent], code: [font(36, 400, mono), 62, ink],
  tag: [font(32, 500, sans), 57, accent], caption: [font(30, 400, sans), 52, secondary],
  th: [font(36, 600, sans), 62, ink], td: [font(36), 62, ink],
}
const segmenter = typeof Intl.Segmenter === 'function' ? new Intl.Segmenter('zh', { granularity: 'grapheme' }) : null
const leading = /[，。、？！：；）〕〉》」』】〗”’…％,.:;!?%)\]}]/u
const trailing = /[（〔〈《「『【〖“‘(\[{]/u
const latin = /^[\w'-]$/

function* clusters(text) {
  if (segmenter) {
    for (const value of segmenter.segment(text)) yield value.segment
  } else {
    let cluster = ''
    for (const c of text) {
      if (cluster && !/[\p{M}\u200d\uFE0F\p{Emoji_Modifier}]/u.test(c) && !cluster.endsWith('\u200d')) {
        yield cluster
        cluster = ''
      }
      cluster += c
    }
    if (cluster) yield cluster
  }
}

/** Preserve all graphemes. Borrow a character at CJK punctuation and short Latin word boundaries. */
export function wrapText(text, width, measure) {
  const lines = []
  let group = [], used = 0
  function flush(n) {
    const line = group.splice(0, n)
    lines.push(line.map(item => item.text).join(''))
    used = group.reduce((sum, item) => sum + item.width, 0)
  }
  for (const unit of clusters(text)) {
    if (unit === '\n') { flush(group.length); continue }
    const w = measure(unit)
    if (group.length && used + w > width) {
      let n = group.length
      if (latin.test(unit)) {
        let before = n
        while (before && latin.test(group[before - 1].text)) before--
        if (before > n / 3) n = before
      }
      if (n > 1 && leading.test(unit)) n--
      while (n > 1 && (trailing.test(group[n - 1].text) || (n < group.length && leading.test(group[n].text)))) n--
      flush(n)
      if (group.length && used + w > width) flush(group.length)
    }
    group.push({ text: unit, width: w })
    used += w
  }
  flush(group.length)
  return lines
}

function measureFactory(context) {
  const cache = new Map()
  return (style, text) => {
    const key = style + '|' + text
    if (!cache.has(key)) {
      if (cache.size > 12000) cache.clear()
      context.font = type[style][0]
      cache.set(key, context.measureText(text).width)
    }
    return cache.get(key)
  }
}

function* layout(book, measure) {
  let gap = 0
  function* text(value, style, opts = {}) {
    const { inset = 0, limit = BODY - inset, lead = '', before = 0, after = 0, keep = false, bg } = opts
    const lines = wrapText(value, limit, s => measure(style, s))
    for (let i = 0; i < lines.length; i++) {
      const fields = [{ x: MARGIN + inset, width: limit, style, text: lines[i] }]
      if (!i && lead) fields.push({ x: MARGIN, width: inset - 12, style: 'tag', text: lead })
      yield { fields, h: type[style][1], gap: i ? 0 : Math.max(gap, before), bg,
        keep: i + 1 === lines.length ? keep : i === 0 || i + 2 === lines.length }
      gap = 0
    }
    gap = after
  }
  function* table(block) {
    const count = block.rows[0].length
    if (count > 6) {
      // Wide tables become labelled rows rather than columns of tiny, unreadable type.
      const headers = block.rows[0].map(plain)
      yield* text(headers.join('　/　'), 'tag', { before: 28, keep: true })
      for (const cells of block.rows.slice(1)) {
        for (let col = 0; col < count; col++) yield* text(`${headers[col]}　${plain(cells[col])}`, 'td', { inset: 28, bg: 'code' })
        gap = 20
      }
      return
    }
    const width = BODY / count
    for (let r = 0; r < block.rows.length; r++) {
      const style = r === 0 ? 'th' : 'td'
      const lines = block.rows[r].map(cell => wrapText(plain(cell), width - 36, s => measure(style, s)))
      const total = Math.max(...lines.map(c => c.length))
      for (let i = 0; i < total; i++) {
        const fields = lines.map((parts, n) => ({ x: MARGIN + width * n + 18, width: width - 36, text: parts[i] || '', style }))
        yield { fields, h: 68, gap, keep: r === 0 || i + 1 < total, bg: r ? 'cell' : 'th', border: i + 1 === total }
        gap = 0
      }
    }
    gap = 32
  }
  function* nodes(blocks) {
    for (const b of blocks) {
      switch (b.type) {
        case 'heading': yield* text(plain(b.spans), b.level === 1 ? 'heading' : 'subhead', { before: 64, after: 18, keep: true }); break
        case 'paragraph': yield* text(plain(b.spans), 'body', { after: 34 }); break
        case 'quote': yield* text(plain(b.spans), 'quote', { inset: 54, limit: BODY - 80, before: 18, after: 42, bg: 'quote' }); break
        case 'code': yield* text(b.text.replace(/\t/g, '    '), 'code', { inset: 26, limit: BODY - 52, before: 18, after: 42, bg: 'code' }); break
        case 'list': {
          for (let i = 0; i < b.items.length; i++) {
            const item = b.items[i], lead = bullet(b, item, i)
            yield* text(plain(item.spans), 'body', { inset: Math.max(72, measure('tag', lead) + 24), lead, after: 12 })
          }
          gap = 38
          break
        }
        case 'rule': yield { fields: [], h: 72, gap, bg: 'rule' }; gap = 32; break
        case 'table': yield* table(b); break
        case 'reply': yield* text(b.question, 'tag', { before: 40, after: 14, keep: true }); yield* nodes(b.body); break
      }
    }
  }
  if (book.papers.length > 1) yield* text(book.title, 'title', { keep: true, after: 60 })
  if (book.author) yield* text(book.author, 'caption', { keep: true, after: 35 })
  for (const [n, paper] of book.papers.entries()) {
    const label = [book.papers.length > 1 ? String(n + 1).padStart(2, '0') : '', paper.meta].filter(Boolean).join('　·　')
    if (n > 0) gap = 98
    if (label) yield* text(label, 'tag', { keep: true, after: 12 })
    yield* text(paper.title, book.papers.length > 1 ? 'heading' : 'title', { keep: true, after: 56 })
    yield* nodes(paper.body)
  }
}

export function paginate(rows, maxHeight) {
  const sheets = []
  let page = [], y = TOP
  const finish = () => {
    if (page.length) sheets.push({ rows: page, height: Math.ceil(y + BOTTOM) })
    page = []
    y = TOP
  }
  for (let i = 0; i < rows.length; i++) {
    const row = rows[i]
    // Keep headings with at least the first line of the following paragraph where possible.
    let needed = row.h
    for (let n = i; n < i + 3 && rows[n].keep && rows[n + 1]; n++) needed += rows[n + 1].gap + rows[n + 1].h
    if (page.length && y + row.gap + needed + BOTTOM > maxHeight) finish()
    if (page.length) y += row.gap
    page.push({ ...row, y })
    y += row.h
  }
  finish()
  return sheets
}

function draw(context, sheet, number, count, book) {
  const rect = (color, x, y, w, h) => { context.fillStyle = color; context.fillRect(x, y, w, h) }
  const write = (text, x, y, width, style) => {
    context.font = type[style][0]
    context.fillStyle = type[style][2]
    context.fillText(text, x, y, width)
  }
  rect('#FFFFFF', 0, 0, WIDTH, sheet.height)
  context.textBaseline = 'middle'
  rect(accent, MARGIN, 72, 7, 40)
  write('M E A N', MARGIN + 32, 92, 200, 'tag')
  rect(hairline, MARGIN + 230, 92, BODY - 230, 2)
  for (const row of sheet.rows) {
    if (row.bg === 'code' || row.bg === 'th') rect('#F4F4F5', MARGIN, row.y, BODY, row.h)
    if (row.bg === 'quote') rect('#969698', MARGIN, row.y, 5, row.h)
    if (row.bg === 'rule') rect('#969698', WIDTH / 2 - 65, row.y + row.h / 2, 130, 3)
    if (row.border) rect(hairline, MARGIN, row.y + row.h - 2, BODY, 2)
    for (const f of row.fields) write(f.text, f.x, row.y + row.h / 2, f.width, f.style)
  }
  rect(hairline, MARGIN, sheet.height - 118, BODY, 2)
  const label = [...clusters(book.title.slice(0, 256))].slice(0, 24).join('')
  write(label, MARGIN, sheet.height - 71, BODY - 260, 'caption')
  context.textAlign = 'right'
  write(`${number}  /  ${count}`, WIDTH - MARGIN, sheet.height - 71, 240, 'caption')
  context.textAlign = 'left'
}

function makeCanvas() {
  if (globalThis.document?.createElement) return document.createElement('canvas')
  if (typeof OffscreenCanvas === 'function') return new OffscreenCanvas(32, 32)
  throw new Error('导出图片需要支持 Canvas 的浏览器')
}

export async function poster(book, options) {
  const cap = Math.min(12000, Math.max(1600, Math.floor(Number(options.maxHeight) || 8192)))
  const canvas = makeCanvas()
  const result = []
  try {
    canvas.width = canvas.height = 32
    const context = canvas.getContext('2d', { alpha: false })
    if (!context) throw new Error('无法初始化绘图，请关闭其他大型文档后重试')
    const rows = []
    for (const row of layout(book, measureFactory(context))) {
      rows.push(row)
      if (rows.length % 120 === 0) await yieldToUI(options.signal)
    }
    const sheets = paginate(rows, cap)
    for (let i = 0; i < sheets.length; i++) {
      checkpoint(options.signal)
      canvas.width = WIDTH
      canvas.height = sheets[i].height
      draw(context, sheets[i], i + 1, sheets.length, book)
      const blob = canvas.convertToBlob ? await canvas.convertToBlob({ type: 'image/png' })
        : await new Promise(resolve => canvas.toBlob(resolve, 'image/png'))
      if (!blob?.size) throw new Error('图片生成失败，请降低分片高度重试')
      result.push(blob)
      await yieldToUI(options.signal)
    }
    return result
  } finally {
    canvas.width = canvas.height = 1
  }
}
