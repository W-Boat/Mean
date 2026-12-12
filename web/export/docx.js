import { bullet, escape as x } from './markdown.js'
import { zip } from './zip.js'

const xml = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
const ns = 'http://schemas.openxmlformats.org/wordprocessingml/2006/main'
const rel = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
const packageNs = 'http://schemas.openxmlformats.org/package/2006/relationships'
const mime = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'
const types = `${xml}<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/word/document.xml" ContentType="${mime}.main+xml"/>
<Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
<Override PartName="/word/footer1.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml"/>
<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/></Types>`
const relationships = body => `${xml}<Relationships xmlns="${packageNs}">${body}</Relationships>`
const root = relationships(`<Relationship Id="doc" Type="${rel}/officeDocument" Target="word/document.xml"/><Relationship Id="info" Type="${packageNs}/metadata/core-properties" Target="docProps/core.xml"/>`)
const footer = `${xml}<w:ftr xmlns:w="${ns}"><w:p><w:pPr><w:pStyle w:val="Meta"/><w:jc w:val="center"/></w:pPr><w:fldSimple w:instr="PAGE"/></w:p></w:ftr>`

function style(id, size, color, spacing, options = {}) {
  const { bold, font = 'Microsoft YaHei', outline, indent = '', mono = false } = options
  const named = id.startsWith('Heading') ? `heading ${id.at(-1)}` : id
  const base = id === 'Normal' ? '' : '<w:basedOn w:val="Normal"/>'
  const heading = outline != null ? `<w:outlineLvl w:val="${outline}"/>` : ''
  const english = mono ? 'Consolas' : font === 'SimSun' ? 'Cambria' : 'Calibri'
  return `<w:style w:type="paragraph" w:styleId="${id}"${id === 'Normal' ? ' w:default="1"' : ''}><w:name w:val="${named}"/>${base}<w:next w:val="Normal"/><w:qFormat/>
<w:pPr>${outline != null || id === 'Title' ? '<w:keepNext/>' : ''}<w:widowControl/><w:spacing w:before="${spacing[0]}" w:after="${spacing[1]}" w:line="${spacing[2]}" w:lineRule="auto"/>${indent}${heading}</w:pPr>
<w:rPr><w:rFonts w:ascii="${english}" w:hAnsi="${english}" w:eastAsia="${font}"/>${bold ? '<w:b/>' : ''}<w:color w:val="${color}"/><w:sz w:val="${size}"/><w:lang w:val="en-US" w:eastAsia="zh-CN"/></w:rPr></w:style>`
}

const styles = `${xml}<w:styles xmlns:w="${ns}">${[
  style('Normal', 23, '252527', [0, 160, 385], { font: 'SimSun' }),
  style('Title', 46, '171719', [280, 380, 310], { bold: true }),
  style('Meta', 19, '656567', [120, 60, 300]),
  style('Quote', 22, '535355', [120, 240, 375], { font: 'SimSun', indent: '<w:ind w:left="420" w:right="280"/>' }),
  style('Code', 19, '252527', [20, 120, 280], { mono: true }),
  style('List', 23, '252527', [0, 85, 355], { font: 'SimSun', indent: '<w:ind w:left="460" w:hanging="460"/>' }),
  style('Cell', 20, '252527', [70, 70, 310]),
  ...[36, 31, 28, 26, 25, 24].map((size, i) => style(`Heading${i+1}`, size, '171719', [320, 175, 315], { bold: true, outline: i })),
].join('')}</w:styles>`

const wrap = (tag, body) => `<w:${tag}>${body}</w:${tag}>`
const shade = '<w:shd w:val="clear" w:fill="F4F4F5"/>'
function run(text, properties = '') {
  const content = text.split(/([\n\t])/).map(part => {
    if (part === '\n') return '<w:br/>'
    if (part === '\t') return '<w:tab/>'
    return `<w:t xml:space="preserve">${x(part)}</w:t>`
  }).join('')
  return wrap('r', (properties ? wrap('rPr', properties) : '') + content)
}

function p(id, content, extra = '') {
  return wrap('p', `<w:pPr><w:pStyle w:val="${id}"/>${extra}</w:pPr>${content}`)
}

function table(rows, render) {
  const width = Math.floor(8800 / rows[0].length)
  const grid = rows[0].map(() => `<w:gridCol w:w="${width}"/>`).join('')
  const properties = '<w:tblPr><w:tblW w:w="5000" w:type="pct"/><w:tblBorders><w:bottom w:val="single" w:sz="5" w:color="B6B6B8"/><w:insideH w:val="single" w:sz="4" w:color="DEDEE0"/></w:tblBorders><w:tblCellMar><w:left w:w="110" w:type="dxa"/><w:right w:w="110" w:type="dxa"/></w:tblCellMar></w:tblPr>'
  return wrap('tbl', properties + wrap('tblGrid', grid) + rows.map((row, n) =>
    wrap('tr', (n ? '' : '<w:trPr><w:tblHeader/></w:trPr>') + row.map(cell =>
      wrap('tc', `<w:tcPr><w:tcW w:w="${width}" w:type="dxa"/>${n ? '' : shade}</w:tcPr>` + p('Cell', render(cell, n ? '' : '<w:b/>')))
    ).join(''))).join(''))
}

export function docx(book, signal) {
  const links = new Map()
  function render(spans, props = '') {
    return spans.map(span => {
      switch (span.type) {
        case 'strong': return render(span.children, props + '<w:b/>')
        case 'em': return render(span.children, props + '<w:i/>')
        case 'strike': return render(span.children, props + '<w:strike/>')
        case 'code': return run(span.text, '<w:rFonts w:ascii="Consolas" w:hAnsi="Consolas"/>' + props + shade)
        case 'link': {
          if (!links.has(span.href)) links.set(span.href, `link${links.size + 1}`)
          return `<w:hyperlink r:id="${links.get(span.href)}">${run(span.text, props + '<w:color w:val="171719"/><w:u w:val="single"/>')}</w:hyperlink>`
        }
        default: return run(span.text, props)
      }
    }).join('')
  }
  function body(blocks) {
    return blocks.map(block => {
      switch (block.type) {
        case 'heading': return p('Heading' + Math.min(6, block.level + 1), render(block.spans))
        case 'quote': return p('Quote', render(block.spans), '<w:pBdr><w:left w:val="single" w:sz="12" w:space="10" w:color="969698"/></w:pBdr>')
        case 'code': return p('Code', run(block.text), shade)
        case 'rule': return p('Meta', run('·　·　·'), '<w:jc w:val="center"/>')
        case 'list': return block.items.map((item, i) => p('List', run(bullet(block, item, i) + '\t') + render(item.spans))).join('')
        case 'table': return table(block.rows, render)
        case 'reply': return p('Quote', run(block.question, '<w:b/>'), '<w:keepNext/>') + body(block.body)
        default: return p('Normal', render(block.spans))
      }
    }).join('')
  }
  const multi = book.papers.length > 1
  const pieces = []
  if (multi) {
    pieces.push(p('Title', run(book.title)))
    if (book.author) pieces.push(p('Meta', run(book.author)))
    pieces.push(p('Meta', run('目录')))
    book.papers.forEach((paper, i) => pieces.push(p('Normal', `<w:hyperlink w:anchor="Paper${i}">${run(`${i + 1}　${paper.title}`)}</w:hyperlink>`)))
  }
  book.papers.forEach((paper, i) => {
    const mark = `<w:bookmarkStart w:id="${i}" w:name="Paper${i}"/>${run(paper.title)}<w:bookmarkEnd w:id="${i}"/>`
    pieces.push(p('Heading1', mark, multi ? '<w:pageBreakBefore/>' : ''))
    const meta = [!multi && book.author, paper.meta].filter(Boolean).join('　·　')
    if (meta) pieces.push(p('Meta', run(meta), '<w:keepNext/>'))
    pieces.push(body(paper.body))
  })
  const sect = '<w:sectPr><w:footerReference w:type="default" r:id="footer"/><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1550" w:right="1550" w:bottom="1550" w:left="1550" w:header="720" w:footer="720" w:gutter="0"/></w:sectPr>'
  const documentXml = `${xml}<w:document xmlns:w="${ns}" xmlns:r="${rel}"><w:body>${pieces.join('')}${sect}</w:body></w:document>`
  const docRels = relationships(`<Relationship Id="styles" Type="${rel}/styles" Target="styles.xml"/><Relationship Id="footer" Type="${rel}/footer" Target="footer1.xml"/>` +
    Array.from(links, ([url, id]) => `<Relationship Id="${id}" Type="${rel}/hyperlink" Target="${x(url)}" TargetMode="External"/>`).join(''))
  const meta = `${xml}<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>${x(book.title)}</dc:title><dc:creator>${x(book.author)}</dc:creator></cp:coreProperties>`
  return zip([['[Content_Types].xml', types], ['_rels/.rels', root], ['docProps/core.xml', meta],
    ['word/document.xml', documentXml], ['word/styles.xml', styles], ['word/footer1.xml', footer],
    ['word/_rels/document.xml.rels', docRels]], mime, signal)
}
