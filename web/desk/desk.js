import { bundleFiles, exportPapers, renderMarkdown } from '../export/index.js'
import {
  batchLimit, BridgeError, createBridge, formats, move, paperTitle, publication, readDocument,
  shelf, toggleVisible, wordCount, sessionDeadline,
} from './model.js'

const el = id => document.getElementById(id)
const node = (type, text, cls) => {
  const item = document.createElement(type)
  if (cls) item.className = cls
  if (text !== undefined) item.textContent = text
  return item
}
const bridge = createBridge({ marker: document.querySelector('meta[name="mean-bridge"]')?.content, location, onActivity })
const docs = new Map()
const views = new Map()
const discussions = new Map()
const dates = new Intl.DateTimeFormat('zh-CN', { month: 'short', day: 'numeric' })
const stamp = new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: 'long', day: 'numeric' })
const num = new Intl.NumberFormat('zh-CN')
const small = matchMedia('(max-width: 800px), (pointer: coarse) and (max-width: 1024px) and (max-height: 500px)')
const narrow = matchMedia('(max-width: 1130px)')
let serial = 0, active, chosen = [], picking = false, reading = false, full = false, beforeFull = false
let opening, pairing, listing, answering, exporting, exportKeys = [], objectUrl, session = 0
let shelfTimer, notifyTimer, selectionFrame, queryTimer, countTimer, history = [], lastLocal
let expiryTimer, hardExpiry, expiry = 0
const browserOnly = '仅在当前标签页保留，离开前请导出'
const signalText = error => error instanceof BridgeError ? error.message :
  error?.name === 'TimeoutError' ? '连接超时，请检查手机是否仍在运行书桌' : '无法连接手机，请核对书桌地址和网络'

function notice(text) {
  clearTimeout(notifyTimer)
  el('notice').textContent = text
  el('notice').hidden = false
  notifyTimer = setTimeout(() => { el('notice').hidden = true }, 4000)
}

function report(error) {
  if (error?.name === 'AbortError') return
  if (error?.status === 401 && bridge.connected) disconnect(false)
  notice(signalText(error))
}

function onActivity(started, now, serviceRemainingMs) {
  const deadline = sessionDeadline(now, now, serviceRemainingMs)
  if (started) hardExpiry = deadline.limit
  expiry = Math.min(deadline.expires, hardExpiry)
  clearTimeout(expiryTimer)
  expiryTimer = setTimeout(expireSession, Math.max(0, expiry - Date.now()))
  const time = new Intl.DateTimeFormat('zh-CN', { hour: '2-digit', minute: '2-digit' })
  el('expiry').textContent = `若无新请求，预计 ${time.format(expiry)} 断开。离开手机连接页、空闲 15 分钟或服务启动满 1 小时，连接也会结束。`
}
function expireSession() {
  if (bridge.connected && Date.now() >= expiry) {
    disconnect(false)
    notice('本次连接已到期。请在手机上重新开启书桌。')
  }
}
document.addEventListener('visibilitychange', expireSession)

function draft(values = {}) {
  const id = String(++serial)
  const record = {
    title: '', text: '', chapter: 0, book: '', updatedAt: Date.now(), dirty: false,
    ...values, id, key: `local:${id}`, source: 'local',
  }
  docs.set(record.key, record)
  return record
}

function untouched(p) { return p?.source === 'local' && !p.title && !p.text && !p.dirty }
function newPage() {
  el('query').value = ''
  el('origin').value = 'all'
  if (!untouched(active)) openPaper(draft())
  else { collapse(); setReading(false); drawShelf(false) }
  el('body').focus()
}

function compactShelf() {
  if (docs.size > 1) for (const [key, p] of docs) {
    if (p !== active && untouched(p) && !chosen.includes(key) && !discussions.has(key)) {
      docs.delete(key)
      views.delete(key)
    }
  }
}

const handle = el('handle')
function showTools(open) {
  el('tools').hidden = !open
  el('desk').classList.toggle('tools-open', open)
  const label = open ? '收起工具' : '展开工具'
  handle.setAttribute('aria-expanded', String(open))
  handle.setAttribute('aria-label', label)
  handle.title = `${label} · Ctrl + /`
  if (!open) {
    el('library').hidden = el('conversation').hidden = true
    syncPanels()
    if (!el('title').value) el('title').hidden = true
  }
  requestAnimationFrame(syncCaret)
}
// Only the grabber owns this gesture. Text selection and scrolling stay native everywhere else.
let drag, skipClick = false
handle.onpointerdown = event => {
  if (!event.isPrimary || event.button !== 0) return
  skipClick = false
  drag = { id: event.pointerId, x: event.clientX, y: event.clientY }
  handle.setPointerCapture(drag.id)
}
handle.onpointermove = event => {
  if (event.pointerId !== drag?.id) return
  const dy = event.clientY - drag.y
  if (Math.abs(dy) > 8 || Math.abs(event.clientX - drag.x) > 8) skipClick = true
  if (skipClick) handle.style.setProperty('--pull', `${Math.max(-16, Math.min(16, dy / 2))}px`)
}
handle.onpointerup = event => {
  if (event.pointerId !== drag?.id) return
  const dy = event.clientY - drag.y
  if (Math.abs(dy) >= 20 && Math.abs(dy) > Math.abs(event.clientX - drag.x)) {
    skipClick = true
    showTools(dy < 0)
  }
}
handle.onlostpointercapture = handle.onpointercancel = event => {
  if (event.pointerId !== drag?.id) return
  drag = undefined
  handle.style.removeProperty('--pull')
}
handle.onclick = event => {
  if (!skipClick || event.detail === 0) showTools(el('tools').hidden)
  skipClick = false
}
el('add-title').onclick = () => {
  el('title').hidden = false
  el('title').focus()
}
el('title').onkeydown = event => {
  if (!event.isComposing && event.keyCode !== 229 && event.key === 'Enter') { event.preventDefault(); el('body').focus() }
}
function panel(name, open) {
  const closing = !open && !el(name).hidden
  if (open) showTools(true)
  if (open && narrow.matches) el(name === 'library' ? 'conversation' : 'library').hidden = true
  el(name).hidden = !open
  syncPanels()
  if (small.matches && open) el(name).querySelector('[data-close-panel]').focus({ preventScroll: true })
  if (small.matches && closing && el('veil').hidden) {
    const trigger = el(name === 'library' ? 'browse' : 'chat-toggle')
    const target = trigger.hidden ? handle : trigger
    target.focus({ preventScroll: true })
  }
}
function syncPanels() {
  const book = !el('library').hidden, chat = !el('conversation').hidden
  el('browse').setAttribute('aria-expanded', String(book))
  el('chat-toggle').setAttribute('aria-expanded', String(chat))
  el('veil').hidden = !(small.matches && (book || chat))
  el('desk').classList.toggle('panel-open', !el('veil').hidden)
  el('page').inert = !el('veil').hidden
}
function collapse() {
  if (small.matches && !el('veil').hidden) panel(el('library').hidden ? 'conversation' : 'library', false)
  else syncPanels()
}
const foot = document.querySelector('.paper-foot')
function resizePanels() {
  const remove = el('remove-local')
  if (small.matches) {
    document.querySelector('.mast').append(foot)
    document.querySelector('.shelf-foot .row').append(remove)
    remove.textContent = '移除当前文稿'
  } else {
    el('exit').before(foot)
    el('count').after(remove)
    remove.textContent = '移除'
  }
  if (active?.source === 'local') el('persistence').textContent = small.matches ? '仅此标签页保留，离开前请导出' : browserOnly
  if (narrow.matches && !el('library').hidden && !el('conversation').hidden) {
    el(el('conversation').contains(document.activeElement) ? 'library' : 'conversation').hidden = true
  }
  syncPanels()
  syncViewport()
  syncCaret()
}

// Safari can pan the visual viewport when the keyboard opens without changing 100dvh.
const viewport = window.visualViewport
let viewportFrame
function syncViewport() {
  cancelAnimationFrame(viewportFrame)
  viewportFrame = requestAnimationFrame(() => {
    const root = document.documentElement
    const fit = small.matches && viewport && Math.abs(viewport.scale - 1) < .01
    const height = fit ? Math.floor(viewport.height) : window.innerHeight
    root.style.setProperty('--view-height', fit ? `${height}px` : '')
    root.style.setProperty('--view-top', fit ? `${viewport.offsetTop}px` : '')
    root.classList.toggle('short-view', small.matches && height <= 500)
    root.classList.toggle('tiny-view', small.matches && height < 280)
    syncCaret()
  })
}
viewport?.addEventListener('resize', syncViewport)
viewport?.addEventListener('scroll', syncViewport)
small.addEventListener('change', resizePanels)
narrow.addEventListener('change', resizePanels)
el('browse').onclick = () => panel('library', el('library').hidden)
el('veil').onclick = collapse
document.querySelectorAll('[data-close-panel]').forEach(b => { b.onclick = () => panel(b.closest('aside').id, false) })
el('chat-toggle').onclick = () => {
  if (!bridge.connected) return
  panel('conversation', el('conversation').hidden)
  if (!el('conversation').hidden) el('question').focus()
}

const visible = () => shelf(Array.from(docs.values()), el('query').value, el('sort').value, el('origin').value)
function drawShelf(preserve = true) {
  clearTimeout(shelfTimer)
  const results = visible()
  const focus = document.activeElement?.closest('#shelf button')?.dataset.key
  const y = preserve ? el('shelf').scrollTop : 0
  const fragment = document.createDocumentFragment()
  const picked = new Map(chosen.map((key, index) => [key, index + 1]))
  let refocus
  for (const paper of results) {
    const line = node('div', undefined, 'shelf-line')
    line.setAttribute('role', 'listitem')
    const button = node('button', undefined, 'entry')
    button.dataset.key = paper.key
    if (paper.key === focus) refocus = button
    if (paper === active) button.setAttribute('aria-current', 'page')
    if (picking) {
      button.setAttribute('aria-pressed', String(picked.has(paper.key)))
      button.append(node('span', picked.get(paper.key) ?? '', 'ordinal'))
    }
    const main = node('span', undefined, 'entry-text')
    const title = node('span', paperTitle(paper), 'entry-title')
    if (paper.dirty) title.classList.add('dirty')
    const meta = [paper.updatedAt && dates.format(paper.updatedAt), paper.book,
      paper.chapter > 0 ? `第 ${paper.chapter} 章` : '', paper.source === 'phone' ? '手机' : '本地'].filter(Boolean)
    main.append(title, node('span', meta.join('  ·  '), 'entry-meta'))
    button.append(main)
    button.onclick = () => {
      if (!picking) { openPaper(paper); return }
      chosen = toggleVisible(chosen, [paper.key]); drawShelf()
    }
    line.append(button); fragment.append(line)
  }
  if (!results.length) fragment.append(node('p', el('query').value ? '未找到相关文稿' : '这里还没有文稿', 'empty'))
  el('shelf').replaceChildren(fragment)
  el('shelf').scrollTop = y
  refocus?.focus({ preventScroll: true })
  el('selection').hidden = !picking
  el('choose').setAttribute('aria-pressed', String(picking))
  el('choose').textContent = picking ? '完成' : '多选'
  el('pick-all').textContent = results.length && results.every(p => picked.has(p.key)) ? '取消全选' : '全选'
  el('pick-all').disabled = !results.length
  el('batch').disabled = !chosen.length
  el('batch').textContent = `导出所选 · ${chosen.length}`
  el('shelf-info').textContent = el('query').value ? `${results.length} 篇 · 正文仅搜索已打开的文稿` :
    small.matches ? `${results.length} 篇 · 支持导入 Markdown 和 TXT` : '可拖入 Markdown、TXT 文件'
}
el('query').oninput = event => {
  clearTimeout(queryTimer)
  if (!event.isComposing) queryTimer = setTimeout(() => drawShelf(false), 90)
}
el('query').oncompositionend = () => drawShelf(false)
el('sort').onchange = el('origin').onchange = () => drawShelf(false)
el('choose').onclick = () => { picking = !picking; chosen = []; drawShelf() }
el('pick-all').onclick = () => { chosen = toggleVisible(chosen, visible().map(p => p.key)); drawShelf() }
el('new').onclick = newPage
el('remove-local').onclick = () => {
  if (active.source !== 'local') return
  if (!untouched(active) && !confirm(`移除《${paperTitle(active)}》？未导出的修改将丢失。原始文件不会受影响。`)) return
  docs.delete(active.key)
  views.delete(active.key)
  discussions.delete(active.key)
  chosen = chosen.filter(k => k !== active.key)
  openPaper(Array.from(docs.values()).find(p => p.source === 'local') || draft())
}
el('duplicate').onclick = () => {
  if (active.source !== 'phone') return
  const copy = draft({ title: paperTitle(active), text: active.text, book: active.book, chapter: active.chapter, dirty: true })
  el('origin').value = 'all'; el('query').value = ''
  openPaper(copy)
  notice('已另存正文副本。断开后副本仍留在本页。')
}

async function importFiles(files) {
  if (!files.length) return
  if (files.length > 100 || files.reduce((n, f) => n + f.size, 0) > batchLimit) {
    notice('每次最多导入 100 篇，共 32 MB'); return
  }
  const imported = [], skipped = []
  for (const file of files) {
    try { imported.push(draft(await readDocument(file))) }
    catch (error) { skipped.push(`${file.name} · ${error.message}`) }
  }
  if (imported.length) {
    el('query').value = ''; el('origin').value = 'all'
    openPaper(imported[0]); setReading(true)
  }
  notice(`已导入 ${imported.length} 篇${skipped.length ? `，跳过 ${skipped.length} 篇。${skipped[0]}` : '，原文件不会被修改'}`)
}
el('import').onclick = () => el('files').click()
el('files').onchange = () => { importFiles(Array.from(el('files').files)); el('files').value = '' }
let dragging = 0
const hasFiles = event => event.dataTransfer?.types.includes('Files')
window.addEventListener('dragenter', event => {
  if (!hasFiles(event)) return
  event.preventDefault()
  if (!document.querySelector('dialog[open]') && !full) { dragging++; el('drop').hidden = false }
})
window.addEventListener('dragover', event => { if (hasFiles(event)) event.preventDefault() })
window.addEventListener('dragleave', () => { dragging = Math.max(dragging - 1, 0); if (!dragging) el('drop').hidden = true })
window.addEventListener('drop', event => {
  if (!hasFiles(event)) return
  event.preventDefault(); dragging = 0; el('drop').hidden = true
  if (!document.querySelector('dialog[open]') && !full) importFiles(Array.from(event.dataTransfer.files))
})

function syncCount() {
  el('count').textContent = `${num.format(wordCount(active.text))} 字`
}

async function openPaper(paper) {
  opening?.abort(); opening = undefined
  if (typeof paper.text !== 'string') {
    const task = new AbortController()
    opening = task
    el('shelf').setAttribute('aria-busy', 'true')
    try {
      const loaded = await bridge.open(paper.id, task.signal)
      if (opening !== task || !bridge.connected || docs.get(paper.key) !== paper) return
      Object.assign(paper, loaded)
    } catch (error) { if (opening === task) report(error); return }
    finally {
      if (opening === task) { opening = undefined; el('shelf').removeAttribute('aria-busy') }
    }
  }
  el('shelf').removeAttribute('aria-busy')
  if (full) leaveFull()
  if (active && docs.get(active.key) === active) {
    const body = el('body')
    views.set(active.key, { read: reading, offset: el('reader').scrollTop, y: body.scrollTop,
      start: body.selectionStart, end: body.selectionEnd, direction: body.selectionDirection })
  }
  if (active !== paper) changeDiscussion(paper.key)
  active = paper
  const previous = views.get(paper.key)
  const mobile = active.source === 'phone'
  if (!mobile) lastLocal = paper.key
  compactShelf()
  el('context').checked = false
  el('context').disabled = !mobile
  el('context-label').hidden = !mobile
  el('context-title').textContent = mobile ? `《${paperTitle(active)}》` : ''
  el('title').value = mobile ? '' : active.title
  el('title').hidden = !el('title').value
  el('body').value = mobile ? '' : active.text
  el('body').setSelectionRange(previous?.start || 0, previous?.end || 0, previous?.direction || 'none')
  el('paper-meta').textContent = [active.book, active.chapter > 0 && `第 ${active.chapter} 章`,
    active.updatedAt && stamp.format(active.updatedAt)].filter(Boolean).join('   /   ')
  el('persistence').textContent = mobile ? '手机文稿 · 只读' : small.matches ? '仅此标签页保留，离开前请导出' : browserOnly
  el('remove-local').hidden = mobile
  el('duplicate').hidden = !mobile
  el('mode').hidden = mobile
  setReading(mobile || previous?.read || false)
  el('body').scrollTop = previous?.y || 0
  el('reader').scrollTop = previous?.offset || 0
  syncCount(); collapse(); drawShelf(false)
  el('shelf').querySelector('[aria-current]')?.scrollIntoView({ block: 'nearest' })
}

function prose(text) {
  const box = node('div', undefined, 'prose')
  // Only the shared escaping Markdown renderer can produce markup here.
  box.innerHTML = renderMarkdown(text)
  return box
}

function render() {
  const title = paperTitle(active)
  const hasTitle = Boolean(active.title.trim())
  const first = active.text.trimStart().split('\n', 1)[0].replace(/^#\s+/, '').trim()
  el('headline').hidden = !hasTitle || first === title
  el('headline').textContent = hasTitle ? title : ''
  el('rendered').replaceChildren(active.text.trim() ? prose(active.text) : node('p', '这一页还是空白。', 'empty'))
  el('archive').replaceChildren()
  el('archive').hidden = !active.replies?.length
  for (const [i, reply] of (active.replies || []).entries()) {
    const details = node('details')
    details.append(node('summary', reply.question || `回答 ${i + 1}`))
    details.addEventListener('toggle', () => {
      if (details.open && details.childElementCount === 1) details.append(prose(reply.text))
    })
    el('archive').append(details)
  }
}

function setReading(value) {
  el('add-title').hidden = value
  reading = value || active.source === 'phone'
  el('editor').hidden = reading
  el('reader').hidden = !reading
  el('mode').querySelector('use').setAttribute('href', reading ? '#s-write' : '#s-read')
  el('mode').lastChild.textContent = reading ? '编辑' : '阅读'
  if (reading) render()
  else {
    el('headline').textContent = ''
    el('rendered').replaceChildren(); el('archive').replaceChildren()
    syncCaret()
  }
}
el('mode').onclick = () => {
  clearTimeout(countTimer)
  syncCount()
  setReading(!reading)
  if (reading) el('reader').focus(); else el('body').focus()
}
function leaveFull() {
  if (!full) return
  full = false
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {})
  el('page').classList.remove('full')
  el('exit').hidden = true
  el('library').inert = el('conversation').inert = document.querySelector('.mast').inert = false
  if (!beforeFull) setReading(false)
  el('expand').focus()
}
el('expand').onclick = () => {
  beforeFull = reading; full = true
  if (!reading) setReading(true)
  el('page').classList.add('full'); el('exit').hidden = false
  el('library').inert = el('conversation').inert = document.querySelector('.mast').inert = true
  el('reader').focus()
  el('page').requestFullscreen?.().catch(() => {})
}
el('exit').onclick = leaveFull
document.addEventListener('fullscreenchange', () => { if (!document.fullscreenElement) leaveFull() })

// Mirror the textarea's exact line wrapping. Keep the browser caret for IME, very long files and high contrast.
const body = el('body')
let composing = false, mirroredText = '', mirroredOffset = -1
function syncCaret() {
  cancelAnimationFrame(selectionFrame)
  selectionFrame = requestAnimationFrame(() => {
    const visible = !reading && !composing && document.activeElement === body && body.selectionStart === body.selectionEnd &&
      body.value.length < 60_000 && !matchMedia('(forced-colors: active)').matches
    el('writing').classList.toggle('custom', visible)
    if (!visible) {
      if (reading || body.value.length >= 60_000) {
        mirroredText = ''; mirroredOffset = -1
        el('prefix').textContent = ''; el('suffix').textContent = ''
      }
      return
    }
    const i = body.selectionStart
    if (mirroredText !== body.value || mirroredOffset !== i) {
      mirroredText = body.value; mirroredOffset = i
      el('prefix').textContent = mirroredText.slice(0, i)
      el('suffix').textContent = mirroredText.slice(i) + '\u200b'
    }
    el('mirror').scrollTop = body.scrollTop
  })
}
body.addEventListener('compositionstart', () => { composing = true; syncCaret() })
body.addEventListener('compositionend', () => { composing = false; syncCaret() })
for (const event of ['focus', 'blur', 'select', 'keyup', 'pointerup', 'scroll']) body.addEventListener(event, syncCaret)
document.addEventListener('selectionchange', syncCaret)
window.addEventListener('resize', syncViewport)
el('title').oninput = body.oninput = () => {
  if (active.source !== 'local') return
  active.text = body.value; active.title = el('title').value
  active.dirty = true; active.updatedAt = Date.now()
  syncCaret()
  clearTimeout(shelfTimer); clearTimeout(countTimer)
  shelfTimer = setTimeout(drawShelf, 240); countTimer = setTimeout(syncCount, 180)
}

function connectionState() {
  const connected = bridge.connected
  el('link-label').textContent = connected ? '已连接' : bridge.available ? '配对' : '本地'
  el('link').classList.toggle('connected', connected)
  el('pairing').hidden = !bridge.available || connected
  el('paired').hidden = !connected
  el('static-copy').hidden = bridge.available
  el('connection-title').textContent = connected ? '已连接手机' : bridge.available ? '连接手机' : '本地书桌'
  el('refresh').hidden = el('origin').hidden = !connected
  el('chat-toggle').hidden = !bridge.canChat
  const count = [...docs.values()].filter(p => p.source === 'phone').length
  el('sharing').textContent = !connected ? '' : [count ? `可只读查看手机选中的 ${count} 篇文稿。` : '未共享文稿。',
    count ? bridge.includesReplies ? '包含已有提问与回答。' : '不包含已有提问与回答。' : '',
    bridge.canChat ? '已允许模型对话，发送问题和引用可能产生费用。' : '未授权对话。'].join('')
  if (!connected) el('expiry').textContent = ''
  if (!bridge.canChat) panel('conversation', false)
  if (!connected) el('origin').value = 'all'
}
el('link').onclick = () => {
  el('connection').showModal()
  if (!el('pairing').hidden) el('code').focus()
}
document.querySelectorAll('[data-close]').forEach(btn => { btn.onclick = () => btn.closest('dialog').close() })
el('connection').onclose = () => {
  pairing?.abort()
  el('code').value = ''; el('pair-info').textContent = ''
}
el('code').oninput = () => { el('code').value = el('code').value.replace(/\D/g, '') }
el('code').onkeydown = e => { if (e.key === 'Enter' && !e.isComposing && e.keyCode !== 229 && !e.repeat) el('pair').click() }
el('pair').onclick = async () => {
  if (pairing || !bridge.available || bridge.connected) return
  const code = el('code').value
  if (!/^\d{8}$/.test(code)) { el('pair-info').textContent = '请填写 8 位数字'; return }
  const task = new AbortController()
  pairing = task; el('pair').disabled = true
  el('pair-info').textContent = '正在核对…'
  try {
    await bridge.pair(code, AbortSignal.any([task.signal, AbortSignal.timeout(20_000)]))
    connectionState(); el('connection').close(); panel('library', true)
    el('query').value = ''; el('origin').value = 'all'
    await loadList()
  } catch (error) {
    if (!task.signal.aborted) el('pair-info').textContent = signalText(error)
  } finally {
    el('code').value = ''; el('pair').disabled = false; pairing = undefined
  }
}
async function loadList() {
  if (!bridge.connected || listing) return
  const task = new AbortController()
  listing = task
  el('refresh').disabled = true; el('refresh').textContent = '读取中…'
  try {
    const included = bridge.includesReplies
    const result = await bridge.list(AbortSignal.any([task.signal, AbortSignal.timeout(20_000)]))
    if (listing !== task || !bridge.connected) return
    const before = active
    const saved = new Map(docs)
    for (const p of docs.values()) if (p.source === 'phone') docs.delete(p.key)
    for (const record of result) {
      const old = saved.get(record.key)
      docs.set(record.key, old?.updatedAt === record.updatedAt && included === bridge.includesReplies ? old : record)
    }
    for (const [key, old] of saved) if (old.source === 'phone' && docs.get(key) !== old) {
      views.delete(key); discussions.delete(key)
    }
    connectionState()
    if (!bridge.canChat) { clearChat(); discussions.clear() }
    chosen = chosen.filter(k => docs.has(k))
    if (before.source === 'phone' && before !== docs.get(before.key)) {
      openPaper(docs.get(lastLocal) || draft())
      notice('当前手机文稿有变化，请从目录重新打开')
    } else notice(`已连接 · 手机共享了 ${result.length} 篇文稿`)
    drawShelf()
  } catch (error) { if (!task.signal.aborted) report(error) }
  finally {
    if (listing === task) listing = undefined
    el('refresh').disabled = false; el('refresh').textContent = '刷新目录'
  }
}
el('refresh').onclick = loadList
function disconnect(notify = true) {
  session++
  clearTimeout(expiryTimer)
  opening?.abort(); listing?.abort(); pairing?.abort()
  bridge.disconnect(notify)
  if (el('connection').open) el('connection').close()
  if (el('exporter').open) el('exporter').close()
  resetExport()
  clearChat(); el('query').value = ''; el('question').value = ''
  for (const p of docs.values()) if (p.source === 'phone') { docs.delete(p.key); views.delete(p.key) }
  discussions.clear()
  chosen = chosen.filter(k => docs.has(k))
  connectionState()
  if (active?.source === 'phone') openPaper(docs.get(lastLocal) || draft())
  drawShelf()
}
el('disconnect').onclick = () => {
  disconnect()
  notice('已清除本页的手机原稿与对话。请在手机确认连接已结束。')
}

function clearChat() {
  answering?.abort(); answering = undefined
  history = []; el('thread').replaceChildren()
  el('context').checked = false; el('question').value = ''
  chatButtons()
}
// Only explicit consent attaches a manuscript. Never restore the checkbox with a draft.
function changeDiscussion(key) {
  if (!bridge.canChat) return
  const thread = el('thread')
  if (active && docs.get(active.key) === active && (thread.childElementCount || el('question').value)) {
    if (answering) {
      const pending = thread.querySelector('.streaming')
      pending?.classList.remove('streaming')
      pending?.append(node('small', '切换文稿，已停止接收'))
    }
    discussions.set(active.key, { history, draft: el('question').value, scroll: thread.scrollTop,
      content: Array.from(thread.childNodes) })
  }
  clearChat()
  const saved = discussions.get(key)
  discussions.delete(key)
  if (saved) {
    history = saved.history
    thread.replaceChildren(...saved.content)
    thread.scrollTop = saved.scroll
    el('question').value = saved.draft
    chatButtons()
  }
}
function chatButtons() {
  const busy = !!answering
  el('send').disabled = !busy && (!bridge.canChat || !el('question').value.trim())
  el('send').querySelector('use').setAttribute('href', busy ? '#s-close' : '#s-send')
  el('send').querySelector('span').textContent = busy ? '停止' : '发送'
  el('send').setAttribute('aria-label', busy ? '停止回答' : '发送')
  el('send').title = busy ? '停止回答' : '发送'
  el('thread').setAttribute('aria-busy', String(busy))
}
function follow() { el('thread').scrollTop = el('thread').scrollHeight }
async function send() {
  if (answering) { answering.abort(); return }
  const query = el('question').value.trim()
  if (!bridge.canChat || !query) return
  const context = el('context').checked && active.source === 'phone' ? active : null
  el('context').checked = false
  const task = new AbortController()
  answering = task; chatButtons()
  el('thread').querySelector('.empty')?.remove()
  const answer = node('div', '', 'answer streaming')
  const user = node('p', query, 'user')
  if (context) user.prepend(node('small', `《${paperTitle(context)}》`))
  el('thread').append(user, answer); follow()
  el('question').value = ''; el('question').focus({ preventScroll: true })
  try {
    const result = await bridge.chat(query, history, context, text => {
      if (task !== answering) return
      const thread = el('thread')
      const near = thread.scrollHeight - thread.scrollTop - thread.clientHeight < 56
      answer.textContent = text
      if (near) follow()
    }, task.signal)
    if (task !== answering) return
    const near = el('thread').scrollHeight - el('thread').scrollTop - el('thread').clientHeight < 56
    answer.replaceChildren(prose(result))
    if (near) follow()
    history.push({ role: 'user', text: query }, { role: 'assistant', text: result })
    history = history.slice(-8)
  } catch (error) {
    if (task !== answering) return
    if (error.status === 401) { report(error); return }
    answer.append(node('small', task.signal.aborted ? '已停止接收' : signalText(error)))
    if (!el('question').value) el('question').value = query
  } finally {
    if (task === answering) {
      answer.classList.remove('streaming'); answering = undefined; chatButtons()
    }
  }
}
el('send').onclick = send
el('question').oninput = event => {
  chatButtons()
  if (event.isComposing && !answering) el('send').disabled = true
}
el('question').oncompositionend = chatButtons
el('question').onkeydown = event => {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229 && !event.repeat &&
      !answering && !el('send').disabled) { event.preventDefault(); send() }
}
el('clear-chat').onclick = clearChat

function revokeFile() {
  if (objectUrl) URL.revokeObjectURL(objectUrl)
  objectUrl = undefined
  el('download').onclick = null
  el('download').removeAttribute('href'); el('download').removeAttribute('download')
  el('download').textContent = '下载'; el('download').hidden = true
  el('generate').hidden = false
}
function resetExport() {
  exporting?.abort(); exporting = undefined
  revokeFile()
  el('collection').value = ''; el('author').value = ''
  el('order').replaceChildren(); el('export-info').textContent = ''
  el('include-replies').checked = false
  el('progress').hidden = el('cancel-export').hidden = true
  el('settings').disabled = el('generate').disabled = false
  exportKeys = []
}
function drawOrder() {
  revokeFile()
  el('order-title').textContent = `篇目顺序 · ${exportKeys.length}`
  const fragment = document.createDocumentFragment()
  exportKeys.forEach((key, i) => {
    const p = docs.get(key)
    const item = node('li')
    const label = paperTitle(p)
    item.append(node('span', i + 1, 'order-no'), node('span', label, 'order-label'))
    for (const [step, icon, description] of [[-1, '↑', '上移'], [1, '↓', '下移']]) {
      const button = node('button')
      button.append(node('span', icon, 'large-only'), node('span', description, 'small-only'))
      button.setAttribute('aria-label', `${description}《${label}》`)
      button.disabled = !exportKeys[i + step]
      button.onclick = () => {
        exportKeys = move(exportKeys, i, step); drawOrder()
        const target = el('order').children[i + step]
        target.scrollIntoView({ block: 'nearest' })
        const same = target.querySelectorAll('button')[step < 0 ? 0 : 1]
        const next = same.disabled ? target.querySelector('button:not(:disabled)') : same
        next?.focus({ preventScroll: true })
      }
      item.append(button)
    }
    fragment.append(item)
  })
  el('order').replaceChildren(fragment)
}
function exportDialog() {
  if (listing) { notice('正在刷新手机目录，稍后再试'); return }
  resetExport()
  exportKeys = picking && chosen.length ? chosen.slice() : [active.key]
  const first = docs.get(exportKeys[0])
  const sharedBook = first.book && exportKeys.every(key => docs.get(key).book === first.book)
  el('collection').value = exportKeys.length === 1 ? paperTitle(first) : sharedBook ? first.book : 'Mean 文集'
  el('binding').value = 'together'; el('binding').disabled = exportKeys.length < 2
  el('exporter').classList.toggle('single', exportKeys.length === 1)
  el('reply-option').hidden = !bridge.includesReplies || !exportKeys.some(key => docs.get(key).source === 'phone')
  const remote = exportKeys.filter(key => typeof docs.get(key).text !== 'string').length
  el('export-info').textContent = remote ? `生成时将从手机读取 ${remote} 篇文稿。` :
    exportKeys.length === 1 ? '文件在本机生成。' : '在本机生成。多份文件将打包为 ZIP。'
  drawOrder(); el('exporter').showModal()
}
el('export').onclick = el('batch').onclick = exportDialog
el('exporter').onclose = resetExport
el('settings').oninput = () => { revokeFile(); el('export-info').textContent = '已更改设置，请重新生成。' }
el('cancel-export').onclick = () => exporting?.abort()
el('generate').onclick = async () => {
  const format = el('format').value
  if (exporting || !formats.includes(format) || !exportKeys.length) return
  const task = new AbortController(), epoch = session
  exporting = task
  el('settings').disabled = el('generate').disabled = true
  el('cancel-export').hidden = el('progress').hidden = false
  const items = exportKeys.map(key => docs.get(key))
  const tick = (fraction, text) => {
    if (task !== exporting) return
    el('progress').value = Math.min(1, Math.max(0, fraction)); el('export-info').textContent = text
  }
  const title = el('collection').value.trim() || 'Mean 文集'
  try {
    const file = await publication(items, format, {
      title, author: el('author').value.trim(), separate: el('binding').value === 'separate',
      includeReplies: bridge.includesReplies && el('include-replies').checked, signal: task.signal,
    }, { open: bridge.open, encode: exportPapers, bundle: bundleFiles, tick })
    task.signal.throwIfAborted()
    if (task !== exporting || epoch !== session) return
    objectUrl = URL.createObjectURL(file.blob)
    const download = el('download')
    download.href = objectUrl; download.download = file.name
    download.textContent = `下载 ${file.name}`; download.hidden = false; el('generate').hidden = true
    download.onclick = () => {
      for (const original of items) if (original.source === 'local' && format === 'md') original.dirty = false
      el('export-info').textContent = '已请求下载。离开页面前，请确认文件已保存。'
      drawShelf()
    }
    tick(1, `已生成 ${items.length} 篇 · ${num.format(Math.ceil(file.blob.size / 1024))} KB`)
    download.focus()
  } catch (error) {
    if (task !== exporting) return
    if (error.status === 401) { report(error); return }
    el('export-info').textContent = task.signal.aborted ? '已取消，可重新生成' : (error.message || '导出失败，请重试')
  } finally {
    if (task === exporting) {
      exporting = undefined
      el('settings').disabled = el('generate').disabled = false
      el('progress').hidden = el('cancel-export').hidden = true
    }
  }
}

document.addEventListener('keydown', e => {
  if (e.isComposing || e.keyCode === 229 || document.querySelector('dialog[open]')) return
  if (e.key === 'Escape') {
    if (full) leaveFull()
    else if (!el('conversation').hidden) panel('conversation', false)
    else if (!el('library').hidden) panel('library', false)
    else if (!el('tools').hidden) { showTools(false); (reading ? el('reader') : body).focus() }
    return
  }
  if (full || !(e.ctrlKey || e.metaKey)) return
  if (e.key === '/') { e.preventDefault(); showTools(el('tools').hidden); el('handle').focus() }
  if (e.key.toLowerCase() === 'k') { e.preventDefault(); panel('library', true); el('query').focus(); el('query').select() }
  if (e.key.toLowerCase() === 's') { e.preventDefault(); exportDialog() }
})
window.addEventListener('beforeunload', event => {
  if (Array.from(docs.values()).some(p => p.dirty)) { event.preventDefault(); event.returnValue = true }
})
window.addEventListener('pagehide', () => {
  if (bridge.connected) disconnect()
  else {
    pairing?.abort(); el('code').value = ''
    if (el('exporter').open) el('exporter').close()
    resetExport()
  }
})

if (!/Mac|iPhone|iPad/.test(navigator.platform)) document.querySelector('.search kbd').textContent = 'Ctrl K'
connectionState(); clearChat(); resizePanels(); newPage()
