import { blocks, clean, plain } from './markdown.js'
import { checkpoint, yieldToUI, zip } from './zip.js'
import { html, epub } from './publication.js'
import { docx } from './docx.js'
import { poster } from './poster.js'

export { renderMarkdown } from './markdown.js'

const line = value => clean(value).replace(/\s+/g, ' ').trim()
const short = (value, max) => Array.from(value).slice(0, max).join('')
const formats = new Set(['md', 'html', 'epub', 'docx', 'png'])

function safeName(raw) {
  const stem = short(line(raw).normalize('NFC').replace(/[<>:"/\\|?*\p{Cf}]/gu, ' ')
    .replace(/\s+/g, ' ').trim().replace(/^[. ]+/, ''), 52).replace(/[. ]+$/, '') || 'Mean 文稿'
  return /^(?:con|prn|aux|nul|com\d|lpt\d)(?:[. ]|$)/i.test(stem) ? '_' + stem : stem
}

function uniqueName(known, stem, extension, suffix = '') {
  let number = 1
  const base = safeName(stem) + suffix
  let name = `${base}.${extension}`
  while (known.has(name.toLowerCase())) name = `${base} (${++number}).${extension}`
  known.add(name.toLowerCase())
  return name
}

function dateText(timestamp) {
  if (!timestamp) return ''
  const date = new Date(timestamp)
  if (!Number.isFinite(date.getTime())) return ''
  return `${date.getFullYear()} / ${String(date.getMonth() + 1).padStart(2, '0')} / ${String(date.getDate()).padStart(2, '0')}`
}

function prepare(input, n, options, format) {
  if (!input || typeof input.text !== 'string') throw new TypeError(`第 ${n + 1} 篇文稿缺少正文`)
  const raw = input.text
  const body = blocks(format === 'md' ? raw.slice(0, 8192).split(/\r?\n/, 1)[0] : raw)
  const first = body[0]?.type === 'heading' && body[0].level === 1 ? line(plain(body[0].spans)) : ''
  const title = line(input.title) || first || short(line(raw.slice(0, 256)), 28) || `未命名文稿 ${n + 1}`
  const duplicate = !!first && first === title
  if (duplicate) body.shift()
  const chapter = Number(input.chapter) > 0 ? `第 ${line(input.chapter)} 章` : ''
  const meta = [line(input.book), chapter, options.includeDate === false ? '' : dateText(input.updatedAt)].filter(Boolean).join('　·　')
  const replies = []
  if (options.includeReplies && Array.isArray(input.replies)) {
    for (const item of input.replies) {
      if (!item || item.streaming || item.error || item.accepted || !line(item.text)) continue
      const question = line(item.question) || '讨论'
      replies.push(`> **${question.replace(/[\\*[\]`_]/g, '\\$&')}**\n>\n` + clean(item.text).split('\n').map(s => '> ' + s).join('\n'))
      if (format !== 'md') body.push({ type: 'reply', question, body: blocks(item.text) })
    }
  }
  return { title, body, raw, duplicate, meta, replies }
}

function markdown(book) {
  const lines = []
  if (book.papers.length > 1) lines.push('# ' + book.title)
  if (book.author) lines.push(book.author)
  for (const p of book.papers) {
    if (book.papers.length > 1) {
      lines.push('---')
      if (!p.duplicate) lines.push('## ' + p.title)
    }
    lines.push(p.raw, ...p.replies)
  }
  return lines.join('\n\n')
}

async function make(book, format, options) {
  switch (format) {
    case 'md': return [new Blob([markdown(book)], { type: 'text/markdown;charset=utf-8' })]
    case 'html': return [new Blob([html(book)], { type: 'text/html;charset=utf-8' })]
    case 'docx': return [await docx(book, options.signal)]
    case 'epub': return [await epub(book, options.signal)]
    case 'png': return poster(book, options)
  }
}

/** Output stays in memory. The caller controls download, saving and object-URL lifetime. */
export async function exportPapers(papers, format, options = {}) {
  if (!formats.has(format)) throw new RangeError('请选择 Markdown、HTML、DOCX、EPUB 或 PNG')
  if (!Array.isArray(papers) || !papers.length) throw new RangeError('请先选择文稿')
  const signal = options.signal
  checkpoint(signal)
  const author = line(options.author)
  const names = new Set(), files = [], collection = []
  const sharedBook = line(papers[0]?.book)
  const title = line(options.title) || (sharedBook && papers.every(p => line(p?.book) === sharedBook) ? sharedBook : 'Mean 文集')
  async function encode(group, bookTitle) {
    const pieces = await make({ title: bookTitle, author, papers: group }, format, options)
    checkpoint(signal)
    for (let n = 0; n < pieces.length; n++) {
      const suffix = pieces.length < 2 ? '' : `-${String(n + 1).padStart(Math.max(2, String(pieces.length).length), '0')}`
      files.push({ name: uniqueName(names, bookTitle, format, suffix), blob: pieces[n] })
    }
  }
  for (const [i, paper] of papers.entries()) {
    checkpoint(signal)
    const entry = prepare(paper, i, options, format)
    if (options.separate || papers.length === 1) {
      const override = papers.length === 1 ? line(options.title) : ''
      if (override) entry.title = override
      await encode([entry], entry.title)
    } else {
      collection.push(entry)
      if (i + 1 === papers.length) await encode(collection, title)
    }
    options.onProgress?.(i + 1, papers.length)
    if (i % 8 === 0) await yieldToUI(signal)
  }
  checkpoint(signal)
  return files
}

export async function bundleFiles(files, name = 'Mean 文稿', options = {}) {
  const names = new Set()
  const entries = files.map(file => {
    const match = /^(.*)\.(md|html|epub|docx|png)$/i.exec(file.name)
    if (!match || !(file.blob instanceof Blob)) throw new TypeError('无法识别要打包的导出文件')
    return [uniqueName(names, match[1], match[2].toLowerCase()), file.blob]
  })
  return { name: safeName(name) + '.zip', blob: await zip(entries, 'application/zip', options.signal) }
}
