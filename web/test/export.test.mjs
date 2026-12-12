import test from 'node:test'
import assert from 'node:assert/strict'
import { bundleFiles, exportPapers, renderMarkdown } from '../export/index.js'
import { paginate, wrapText } from '../export/poster.js'
import { crc32 } from '../export/zip.js'

const papers = [
  { id: 'a', title: '海面 & 风', book: '回声', chapter: 1, updatedAt: 1700000000000,
    text: '# 海面 & 风\n\n**清晨**，风从海上来。🌊\n\n> 记下这句话。\n\n[参考](https://example.org/q?a=1&b=2)\n\n|日期|事件|\n|---|---|\n|周一|散步|',
    replies: [{ question: '问？', text: '选择性导出' }, { accepted: true, text: '已经插入的内容' }] },
  { id: 'b', title: '夜色', book: '回声', chapter: 2, text: '这是第二篇。\n\n- [x] 完成\n- [ ] 明天\n\n```html\n<script>bad()</script>\n```' },
]
const decoder = new TextDecoder()

// Read the central directory independently of the writer, then verify names, offsets and CRCs.
async function unzip(blob) {
  const bytes = new Uint8Array(await blob.arrayBuffer())
  const view = new DataView(bytes.buffer)
  const u16 = n => view.getUint16(n, true), u32 = n => view.getUint32(n, true)
  const eocd = bytes.length - 22
  assert.equal(u32(eocd), 0x06054b50)
  let index = u32(eocd + 16)
  assert.equal(index + u32(eocd + 12), eocd)
  const result = new Map()
  for (let n = 0; n < u16(eocd + 10); n++) {
    assert.equal(u32(index), 0x02014b50)
    const offset = u32(index + 42), length = u16(index + 28)
    assert.equal(u32(offset), 0x04034b50)
    assert.equal(u16(offset + 8), 0)
    assert.equal(u16(offset + 26), length)
    assert.equal(u16(offset + 28), 0)
    const name = decoder.decode(bytes.slice(index + 46, index + 46 + length))
    assert.equal(name, decoder.decode(bytes.slice(offset + 30, offset + 30 + length)))
    const data = bytes.slice(offset + 30 + length, offset + 30 + length + u32(index + 24))
    assert.equal(crc32(data), u32(index + 16))
    assert.equal(crc32(data), u32(offset + 14))
    assert.equal(result.has(name), false)
    result.set(name, decoder.decode(data))
    index += 46 + length + u16(index + 30) + u16(index + 32)
  }
  assert.equal(index, eocd)
  return result
}

test('single Markdown keeps source bytes, replies are opt-in, original input remains unchanged', async () => {
  const [single] = await exportPapers([papers[0]], 'md')
  assert.equal(await single.blob.text(), papers[0].text)
  const all = await exportPapers(papers, 'md', { includeReplies: true, title: '我的札记' })
  assert.equal(all.length, 1)
  assert.equal(all[0].name, '我的札记.md')
  const value = await all[0].blob.text()
  assert.match(value, /^# 我的札记/)
  assert.ok(value.indexOf('清晨') < value.indexOf('夜色'))
  assert.match(value, /> 选择性导出/)
  assert.doesNotMatch(value, /已经插入的内容/)
  assert.equal(papers[0].title, '海面 & 风')
})

test('untrusted prose cannot produce active HTML or external images', () => {
  const prose = `<img src="http://example.org/p" onerror="alert(1)">\n` +
    `[run](javascript:alert(1)) [embed](data:text/html,test) [file](file:///abc)\n` +
    `![desc](https://example.org/resource) [URL](https://example.org/q?a=1&b=2)\n\n` +
    `\`\`\`\n</code><script>bad()</script>\n\`\`\``
  const result = renderMarkdown(prose)
  assert.doesNotMatch(result, /<(?:img|script|iframe|svg|object)\b/i)
  assert.doesNotMatch(result, /(?:href|src)="(?:javascript|data|file):/i)
  assert.match(result, /href="https:\/\/example.org\/q\?a=1&amp;b=2" rel="noreferrer noopener" target="_blank"/)
  assert.match(result, /&lt;script&gt;/)
  assert.match(result, /图片 · desc/)
  assert.equal((result.match(/<a /g) || []).length, 1)
})

test('Markdown covers emphasis, line breaks, ordered starting numbers and escaped pipes', () => {
  const value = renderMarkdown('### 我们\n\n3. *今晚*\n4. ~~再见~~\n\n一行\n下一行\n\n| A | B |\n| --- | --- |\n| x\\|y | z |')
  assert.match(value, /<h3>我们<\/h3>/)
  assert.match(value, /<ol start="3"><li><em>今晚<\/em><\/li><li><s>再见<\/s><\/li><\/ol>/)
  assert.match(value, /一行<br \/>下一行/)
  assert.match(value, /<td>x\|y<\/td>/)
  assert.match(renderMarkdown('~~~\n<p>\n```\n~~~~\n正文'), /&lt;p&gt;\n```<\/code><\/pre>\n<p>正文<\/p>/)
})

test('HTML has a private offline reading layout, escaped metadata and navigable contents', async () => {
  const [file] = await exportPapers(papers, 'html', { title: '<svg onload=bad()>', author: '作者 & 同伴' })
  const html = await file.blob.text()
  assert.match(html, /default-src 'none'/)
  assert.match(html, /作者 &amp; 同伴/)
  assert.match(html, /<nav[^>]+>.*href="#p1"/)
  assert.equal((html.match(/<article /g) || []).length, 2)
  assert.equal((html.match(/<h1>海面 &amp; 风<\/h1>/g) || []).length, 1)
  assert.match(html, /<strong>清晨<\/strong>/)
  assert.match(html, /<table>.*<td>散步<\/td>/)
  assert.match(html, /☑ 完成/)
  assert.doesNotMatch(html, /<script|<svg|选择性导出/)
})

test('DOCX contains real body runs, TOC anchors, links, numbered pages and Word tables', async () => {
  const [file] = await exportPapers(papers, 'docx', { includeReplies: true })
  const entries = await unzip(file.blob)
  assert.match(entries.get('[Content_Types].xml'), /wordprocessingml.document.main\+xml/)
  assert.match(entries.get('_rels/.rels'), /word\/document.xml/)
  const word = entries.get('word/document.xml')
  assert.match(word, /<w:tbl>/)
  assert.match(word, /<w:hyperlink w:anchor="Paper1">/)
  assert.match(word, /<w:bookmarkStart w:id="1" w:name="Paper1"/)
  assert.match(word, /<w:b\/>/)
  assert.match(word, /选择性导出/)
  assert.match(word, /海面 &amp; 风/)
  assert.doesNotMatch(word, /<script/)
  assert.match(entries.get('word/styles.xml'), /w:eastAsia="SimSun"/)
  assert.match(entries.get('word/footer1.xml'), /w:instr="PAGE"/)
  assert.match(entries.get('word/_rels/document.xml.rels'), /a=1&amp;b=2/)
})

test('EPUB stores mimetype first, package spine and chapter navigation agree', async () => {
  const [file] = await exportPapers(papers, 'epub', { author: 'A&B' })
  assert.equal(file.blob.type, 'application/epub+zip')
  const entries = await unzip(file.blob)
  assert.equal(entries.keys().next().value, 'mimetype')
  assert.equal(entries.get('mimetype'), 'application/epub+zip')
  assert.match(entries.get('META-INF/container.xml'), /full-path="EPUB\/book.opf"/)
  assert.match(entries.get('EPUB/book.opf'), /<dc:creator>A&amp;B<\/dc:creator>/)
  assert.match(entries.get('EPUB/book.opf'), /idref="p1"\/><itemref idref="p2"/)
  assert.match(entries.get('EPUB/nav.xhtml'), /href="p2.xhtml">夜色/)
  assert.match(entries.get('EPUB/p2.xhtml'), /这是第二篇/)
  assert.doesNotMatch(entries.get('EPUB/p2.xhtml'), /<script/)
})

test('separate files and ZIP avoid path traversal, Windows reserved names and collisions', async () => {
  assert.equal(crc32(new TextEncoder().encode('123456789')), 0xcbf43926)
  const files = await exportPapers(['../隐私', '隐私', 'CON', 'con'].map(title => ({ title, text: title })), 'md', { separate: true })
  assert.equal(new Set(files.map(f => f.name.toLowerCase())).size, 4)
  assert.ok(files.every(f => !/[\\/:]/.test(f.name) && !/^con\./i.test(f.name)))
  const bundle = await bundleFiles(files, '合集')
  assert.equal(bundle.name, '合集.zip')
  const entries = await unzip(bundle.blob)
  assert.equal(entries.size, 4)
  assert.deepEqual([...entries.values()], ['../隐私', '隐私', 'CON', 'con'])
})

test('pagination keeps complete CJK lines and emoji clusters without cropping or duplication', () => {
  const sample = '一天，海上升起🌊。👨‍👩‍👧‍👧在看落日。'.repeat(100)
  const lines = wrapText(sample, 8, () => 1)
  assert.equal(lines.join(''), sample)
  assert.ok(lines.every(s => !/^[，。\u200d]/u.test(s) && !s.endsWith('\u200d')))
  const rows = lines.map((text, i) => ({ text, h: 84, gap: i % 5 === 0 ? 30 : 0, keep: i % 5 === 0 }))
  const pages = paginate(rows, 1600)
  assert.ok(pages.length > 1)
  assert.deepEqual(pages.flatMap(page => page.rows.map(row => row.text)), lines)
  for (const page of pages) {
    assert.ok(page.height <= 1600)
    assert.ok(page.rows.every(r => r.y >= 170 && r.y + r.h <= page.height - 154))
  }
})

test('PNG production writes one safe-height canvas per sheet, then releases it', async t => {
  const previous = globalThis.OffscreenCanvas
  t.after(() => { if (previous === undefined) delete globalThis.OffscreenCanvas; else globalThis.OffscreenCanvas = previous })
  const frames = []
  let instance
  globalThis.OffscreenCanvas = class {
    constructor() { instance = this }
    getContext() {
      return { measureText: text => ({ width: [...text].length * 46 }), fillRect() {}, fillText() {} }
    }
    convertToBlob() {
      frames.push([this.width, this.height])
      return new Blob(['mock'], { type: 'image/png' })
    }
  }
  const images = await exportPapers([{ title: '分片', text: '一整行中文。'.repeat(400) }], 'png', { maxHeight: 1600 })
  assert.ok(images.length > 1)
  assert.equal(images[0].name, '分片-01.png')
  assert.equal(images.length, frames.length)
  assert.ok(frames.every(([width, height]) => width === 1440 && height <= 1600))
  assert.equal(instance.width, 1)
})

test('errors and aborts are explicit, progress respects input order', async () => {
  await assert.rejects(exportPapers([], 'md'), RangeError)
  await assert.rejects(exportPapers(papers, 'exe'), RangeError)
  const ctrl = new AbortController(), calls = []
  await assert.rejects(exportPapers(papers, 'md', { signal: ctrl.signal,
    onProgress(done, total) { calls.push([done, total]); ctrl.abort() } }), { name: 'AbortError' })
  assert.deepEqual(calls, [[1, 2]])
})
