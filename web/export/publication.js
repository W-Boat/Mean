import { escape as x, renderBlocks } from './markdown.js'
import { zip } from './zip.js'

const css = `
*{box-sizing:border-box}
body{margin:0;color:#282e2b;background:#fcfbf8;font:1.09em/1.95 "Songti SC","Noto Serif CJK SC","Source Han Serif SC","SimSun",serif;text-rendering:optimizeLegibility;overflow-wrap:anywhere}
main{max-width:42em;margin:auto;padding:3em 1.4em 5em}
h1,h2,h3,h4,h5,h6,nav,small,.meta,th{font-family:"PingFang SC","Microsoft YaHei","Noto Sans CJK SC",sans-serif}
h1,h2,h3,h4,h5,h6{font-weight:600;line-height:1.48;margin:1.7em 0 .6em;break-after:avoid}
h1{font-size:1.92em;letter-spacing:.035em;margin:.42em 0 .65em}h2{font-size:1.42em}h3{font-size:1.18em}
article+article{margin-top:5em;break-before:page}article>header{margin-bottom:2em}
header:after{content:"";display:block;background:#568476;width:1.8em;height:2px;margin-top:1.5em}
.meta,small{color:#596e64;letter-spacing:.06em;font-size:.8em;line-height:1.8}
nav{margin:2.3em 0 5em}nav ol{padding:0 0 0 2em}nav li{padding:.42em .5em;border-bottom:1px solid #dde3df}
p{margin:0 0 1em;orphans:2;widows:2}a{color:#305f53;text-decoration-thickness:1px;text-underline-offset:.26em}
blockquote,.reply{margin:1.5em 0;padding:.3em 1.25em;border-left:2px solid #709588;color:#4e635b}
blockquote p:last-child,.reply p:last-child{margin-bottom:0}.reply h3{margin:0 0 .7em;font-size:.96em}
code,pre{font: .9em/1.7 ui-monospace,Consolas,monospace;background:#eef1eb;border-radius:.35em}
code{padding:.1em .24em}pre{padding:1em;white-space:pre-wrap}pre code{font-size:inherit;padding:0}
ul,ol{padding-left:1.6em}.task{list-style:none}.image-alt{color:#55675d;font-size:.9em}
hr{width:4em;border:0;border-top:1px solid #88a299;margin:2.5em auto}.table-wrap{overflow-x:auto}
table{width:100%;border-collapse:collapse;margin:1em 0 1.7em;font-size:.93em}th,td{padding:.5em .7em;border-bottom:1px solid #d4dbd4;text-align:start;vertical-align:top}th{background:#edf2ed}tr{break-inside:avoid}
@media print{body{background:white;color:black}main{padding:0;max-width:none}.table-wrap{overflow:visible}nav{break-after:page}}
@media(max-width:32em){body{font-size:1em}main{padding:2em 1em}h1{font-size:1.6em}}`

function article(paper, n, total) {
  const label = [total > 1 ? String(n + 1).padStart(2, '0') : '', paper.meta].filter(Boolean).join('　·　')
  return `<article id="p${n + 1}"><header>${label ? `<div class="meta">${x(label)}</div>` : ''}<h1>${x(paper.title)}</h1></header>${renderBlocks(paper.body, 1)}</article>`
}

function contents(book, path) {
  return `<ol>${book.papers.map((paper, i) => `<li><a href="${path(i + 1)}">${x(paper.title)}</a></li>`).join('')}</ol>`
}

export function html(book) {
  const collection = book.papers.length > 1
  const header = collection ? `<header><h1>${x(book.title)}</h1>${book.author ? `<small>${x(book.author)}</small>` : ''}</header><nav aria-label="目录">${contents(book, i => '#p' + i)}</nav>` : ''
  const credit = !collection && book.author ? `<small>${x(book.author)}</small>` : ''
  const body = book.papers.map((paper, i) => article(paper, i, book.papers.length)).join('\n')
  return `<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">
<meta name="referrer" content="no-referrer"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${x(book.title)}</title><style>${css}</style></head><body><main>${header}${credit}${body}</main></body></html>`
}

const xml = '<?xml version="1.0" encoding="utf-8"?>'
const xhtml = (title, body) => `${xml}<!DOCTYPE html><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="zh-CN" xml:lang="zh-CN"><head><title>${x(title)}</title><link rel="stylesheet" type="text/css" href="book.css" /></head><body><main>${body}</main></body></html>`

export function epub(book, signal) {
  // A phone-hosted HTTP page may expose getRandomValues but not the secure-context randomUUID.
  const bytes = globalThis.crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 15) | 64
  bytes[8] = (bytes[8] & 63) | 128
  const hex = [...bytes].map(b => b.toString(16).padStart(2, '0')).join('')
  const id = `urn:uuid:${hex.slice(0,8)}-${hex.slice(8,12)}-${hex.slice(12,16)}-${hex.slice(16,20)}-${hex.slice(20)}`
  const stamp = new Date().toISOString().replace(/\.\d+Z$/, 'Z')
  const nav = xhtml('目录', `<header><h1>${x(book.title)}</h1>${book.author ? `<small>${x(book.author)}</small>` : ''}</header><nav epub:type="toc" id="toc"><h2>目录</h2>${contents(book, i => `p${i}.xhtml`)}</nav>`)
  const packageXml = `${xml}<package xmlns="http://www.idpf.org/2007/opf" unique-identifier="uid" version="3.0" xml:lang="zh-CN">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="uid">${id}</dc:identifier><dc:title>${x(book.title)}</dc:title><dc:language>zh-CN</dc:language>${book.author ? `<dc:creator>${x(book.author)}</dc:creator>` : ''}<meta property="dcterms:modified">${stamp}</meta></metadata>
<manifest><item id="css" href="book.css" media-type="text/css"/><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
${book.papers.map((_, i) => `<item id="p${i+1}" href="p${i+1}.xhtml" media-type="application/xhtml+xml"/>`).join('\n')}</manifest>
<spine><itemref idref="nav"/>${book.papers.map((_, i) => `<itemref idref="p${i+1}"/>`).join('')}</spine></package>`
  const mime = 'application/epub+zip'
  const entries = [
    ['mimetype', mime],
    ['META-INF/container.xml', `${xml}<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="EPUB/book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>`],
    ['EPUB/book.opf', packageXml], ['EPUB/book.css', css], ['EPUB/nav.xhtml', nav],
    ...book.papers.map((p, i) => [`EPUB/p${i + 1}.xhtml`, xhtml(p.title, article(p, i, book.papers.length))]),
  ]
  return zip(entries, mime, signal)
}
