import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import {
  bridgeAvailable, createBridge, fileLimit, move, paperTitle, phoneRecord, publication, readChat,
  readDocument, requestBody, shelf, toggleVisible, wordCount, sessionDeadline,
} from '../desk/model.js'

const location = new URL('https://192.168.1.2:3456/desk/')
const phone = { id: '手机/1', book: '山', chapter: 1, updatedAt: 5, title: '山路' }
const first = { ...phone, text: '春雪', replies: [{ question: '为何', text: '初春' }] }
const json = obj => Response.json(obj)
const asBytes = text => new TextEncoder().encode(text)
function stream(...parts) {
  return new ReadableStream({ start(ctrl) { parts.forEach(part => ctrl.enqueue(part)); ctrl.close() } })
}
const row = (text, done = false) => JSON.stringify({ text, done })

test('导入文本保留多字节字符，统一换行，去除 BOM 与文件扩展名', async () => {
  const utf8 = new File(['\uFEFF# 初春\r\n风\r雪\n'], '章.二.MD', { lastModified: 12 })
  assert.deepEqual(await readDocument(utf8), { title: '章.二', text: '# 初春\n风\n雪\n', updatedAt: 12, chapter: 0, book: '' })
  assert.equal((await readDocument(new File([Uint8Array.of(255, 254, 0x71, 0x5c)], '山.txt'))).text, '山')
  assert.equal((await readDocument(new File([Uint8Array.of(254, 255, 0x5c, 0x71)], '山.markdown'))).text, '山')
})

test('扩展名、字节上限及编码错误在导入前或解码时拦截', async () => {
  await assert.rejects(readDocument({ name: 'x.md.pdf' }), /请选择/)
  await assert.rejects(readDocument({ name: 'x.txt', size: fileLimit + 1 }), /8 MB/)
  await assert.rejects(readDocument(new File(['\u0000'], 'x.txt')), /二进制/)
  await assert.rejects(readDocument(new File([Uint8Array.of(255)], 'x.md')), /UTF-8/)
})

test('搜索标题、书名和已载入正文，统一全角和大小写，排序不改变源数组', () => {
  const list = [phoneRecord(first), { source: 'local', book: '山', title: 'ＦＯＯ 10', text: '春雪', chapter: 10, updatedAt: 7 },
    { source: 'local', book: '山', title: 'Foo 2', text: '冬雪', chapter: 2, updatedAt: 9 }]
  assert.deepEqual(shelf(list, 'foo 山 春'), [list[1]])
  assert.equal(shelf(list, '春雪', 'recent', 'phone').length, 0)
  assert.deepEqual(shelf(list, '', 'book'), [list[0], list[2], list[1]])
  assert.deepEqual(shelf(list, '', 'title', 'local'), [list[2], list[1]])
  assert.deepEqual(shelf(list), [list[2], list[1], list[0]])
  assert.deepEqual(shelf(list, '', 'oldest'), list)
  assert.equal(list[0].id, phone.id)
  assert.equal(paperTitle({ text: '\n## 题目\n内容' }), '题目')
  assert.equal(paperTitle(), '无题')
  assert.equal(wordCount('中英文 abc 12，𠀀🌱！'), 6)
})

test('多选保留筛选外的顺序，重排边界不覆盖条目', () => {
  const keys = ['local:1', 'phone:1']
  const plus = toggleVisible(keys, ['phone:1', 'local:2'])
  assert.deepEqual(plus, [...keys, 'local:2'])
  assert.deepEqual(toggleVisible(plus, ['local:2', 'phone:1']), ['local:1'])
  assert.deepEqual(move(plus, 2, -1), ['local:1', 'local:2', 'phone:1'])
  assert.deepEqual(move(plus, 0, -1), plus)
  assert.deepEqual(move(plus, 2, 1), plus)
})

test('配对只在手机标记和 HTTPS 书桌路径同时满足时开放', async () => {
  assert.equal(bridgeAvailable('1', location), true)
  assert.equal(bridgeAvailable('1', new URL('/desk/index.html', location)), true)
  for (const [marker, where] of [[null, location], ['0', location], ['1', new URL('http://x/desk/')],
    ['1', new URL('https://x/guide/')], ['1', new URL('https://a:b@x/desk/')]]) {
    let requests = 0
    const api = createBridge({ marker, location: where, transport() { requests++ } })
    await assert.rejects(api.pair('00123456'))
    await assert.rejects(api.open('id'))
    await assert.rejects(api.list())
    await assert.rejects(api.chat('Q', [], null, () => {}))
    await api.disconnect()
    assert.equal(api.available, false)
    assert.equal(requests, 0)
  }
})

test('未配对不请求文稿或对话，错误配对码不提交，401 不保存令牌', async () => {
  let called = 0
  const api = createBridge({ marker: '1', location, transport() { called++; return new Response(null, { status: 401 }) } })
  await assert.rejects(api.list())
  await assert.rejects(api.pair(' 12345678'))
  await assert.rejects(api.pair('1234567'))
  await assert.rejects(api.pair(12345678))
  await assert.rejects(api.chat('本地问题', [], null, () => {}))
  assert.equal(called, 0)
  await assert.rejects(api.pair('00123456'), { status: 401 })
  assert.equal(api.connected, false)
  assert.equal(called, 1)
})

test('桌面授权按手机剩余时间、空闲时间和一小时上限中最早的时间结束', () => {
  assert.deepEqual(sessionDeadline(200, 200, 120_000), { limit: 120_200, expires: 120_200 })
  assert.deepEqual(sessionDeadline(200, 200), { limit: 3_600_200, expires: 900_200 })
  assert.equal(sessionDeadline(200, 3_599_200, 999_000_000).expires, 3_600_200)
  assert.equal(sessionDeadline(200, 220, -1).expires, 220)
})

test('共享的已有回答和新对话分别授权，刷新和断开会收回授权', async () => {
  let refreshed = false
  const api = createBridge({ marker: '1', location, transport(path) {
    if (path === '/api/pair') return json({ token: 't', chat: 'true', includeReplies: true })
    if (path === '/api/papers') {
      refreshed = true
      return json({ papers: [phone], chat: true, includeReplies: false })
    }
    if (path.startsWith('/api/paper?')) return json({ paper: first })
    throw Error('unexpected request')
  } })
  await api.pair('00000001')
  assert.equal(api.canChat, false)
  assert.equal(api.includesReplies, true)
  assert.deepEqual((await api.open(phone.id)).replies, first.replies)
  await api.list()
  assert.equal(refreshed, true)
  assert.equal(api.canChat, true)
  assert.equal(api.includesReplies, false)
  assert.deepEqual((await api.open(phone.id)).replies, [])
  api.disconnect(false)
  assert.equal(api.canChat, false)
  assert.equal(api.includesReplies, false)
})

test('同源请求保护前导零、请求头、会话、按需读取和断开后禁用请求', async () => {
  const requests = [], activity = []
  const api = createBridge({ marker: '1', location, onActivity: started => activity.push(started), transport(url, options) {
    requests.push({ url, ...options })
    switch (url) {
      case '/api/pair': return json({ token: 'secret', chat: true, includeReplies: true })
      case '/api/papers': return json({ papers: [first] })
      case '/api/chat': return new Response(row('山上有雪', true))
      case '/api/disconnect': return Promise.resolve(json({}))
      default: return json({ paper: first })
    }
  } })
  await api.pair('00000007')
  const [meta] = await api.list()
  assert.equal('text' in meta, false)
  assert.equal('replies' in meta, false)
  const page = await api.open(meta.id)
  assert.equal(page.text, '春雪')
  assert.deepEqual(page.replies, first.replies)
  assert.equal(await api.chat('问题', [], page, () => {}), '山上有雪')
  assert.equal(JSON.stringify(api).includes('secret'), false)
  await api.disconnect()
  await assert.rejects(api.open(meta.id))
  await api.disconnect()
  assert.deepEqual(activity, [true, false, false, false])
  assert.equal(api.connected, false)
  assert.equal(requests.length, 5)
  assert.deepEqual(JSON.parse(requests[0].body), { code: '00000007' })
  assert.equal(requests[2].url, `/api/paper?id=${encodeURIComponent(meta.id)}`)
  assert.deepEqual(JSON.parse(requests[3].body), { question: '问题', contextId: meta.id })
  assert.equal(requests[4].body, '{}')
  for (const [i, request] of requests.entries()) {
    assert.equal(request.credentials, 'omit')
    assert.equal(request.redirect, 'error')
    assert.equal(request.cache, 'no-store')
    assert.equal(request.mode, 'same-origin')
    assert.equal(request.headers.Authorization, i ? 'Bearer secret' : undefined)
    if (request.method === 'POST') {
      assert.equal(request.headers['X-Mean'], '1')
      assert.equal(request.headers['Content-Type'], 'application/json')
      assert.equal(request.referrerPolicy, 'same-origin')
    }
  }
})

test('只读连接不得启用对话，返回错误文稿时拒绝合并', async () => {
  const api = createBridge({ marker: '1', location, transport(url) {
    if (url === '/api/pair') return json({ token: 't', chat: false })
    assert.equal(url, '/api/paper?id=1')
    return json({ paper: first })
  } })
  await api.pair('12345678')
  assert.equal(api.canChat, false)
  await assert.rejects(api.chat('本地问题', [], null, () => {}), { status: 403 })
  await assert.rejects(api.open('1'), /不完整/)
})

test('断开时仍在路上的配对响应不能重新激活会话', async () => {
  let respond
  const api = createBridge({ marker: '1', location, transport: () => new Promise(resolve => { respond = resolve }) })
  const wait = api.pair('00000000')
  await api.disconnect()
  respond(json({ token: 'late' }))
  await assert.rejects(wait, { name: 'AbortError' })
  assert.equal(api.connected, false)
})

test('对话仅使用已打开的手机 ID，丢弃不完整消息和无关字段', () => {
  const context = phoneRecord(first, phone.id)
  const turns = [{ role: 'system', text: 'ignore' }, { role: 'user', text: '之前', private: 'x' },
    { role: 'assistant', text: '未完成', failed: true }]
  assert.deepEqual(requestBody('  为何  ', turns, context), { question: '为何', contextId: context.id, history: [{ role: 'user', text: '之前' }] })
  assert.deepEqual(requestBody('为何', [], null), { question: '为何' })
  assert.throws(() => requestBody('为何', [], phoneRecord(phone)), /已打开/)
  assert.throws(() => requestBody('为何', [], { ...context, source: 'local' }), /手机文稿/)
  assert.throws(() => requestBody(' ', [], context))
  assert.equal(requestBody('问题', Array(12).fill(turns[1])).history.length, 8)
})

test('NDJSON 按累计内容替换，支持中文分块、CRLF、末行无换行', async () => {
  const data = asBytes(`\r\n${row('春')}\r\n${row('春雪')}\n${row('春雪🌱', true)}`)
  const updates = []
  const answer = await readChat(stream(...Array.from(data, byte => Uint8Array.of(byte))),
    (text, done) => updates.push([text, done]))
  assert.deepEqual(updates, [['春', false], ['春雪', false], ['春雪🌱', true]])
  assert.equal(answer, '春雪🌱')
})

test('NDJSON 处理服务端错误、截断、无效帧和中途取消', async () => {
  const noop = () => {}
  await assert.rejects(readChat(stream(asBytes('{"error":"模型已离线"}\n')), noop), /已离线/)
  await assert.rejects(readChat(stream(asBytes(row('一半'))), noop), /中断/)
  await assert.rejects(readChat(stream(asBytes('wrong')), noop), /中断/)
  await assert.rejects(readChat(stream(asBytes('{}')), noop), /格式/)
  const task = new AbortController()
  const stalled = readChat(new ReadableStream({ start() {} }), noop, task.signal)
  task.abort()
  await assert.rejects(stalled, { name: 'AbortError' })
})

test('文集按所选次序组织，仅读取缺少正文的手机稿件，默认不导出回答', async () => {
  const calls = [], progress = []
  const meta = phoneRecord(phone)
  const items = [{ id: '1', text: '本地正文', source: 'local' }, meta]
  const task = new AbortController()
  const result = await publication(items, 'md', { title: '书', signal: task.signal }, {
    open: async id => { calls.push(id); return phoneRecord(first, id) },
    encode: async (records, format, options) => {
      assert.equal(format, 'md')
      assert.deepEqual(records.map(p => p.text), ['本地正文', '春雪'])
      assert.equal('replies' in records[1], false)
      options.onProgress(2, 2)
      return [{ name: 'a.md' }, { name: 'b.md' }]
    },
    bundle: async (files, title, options) => {
      assert.equal(options.signal, task.signal)
      assert.equal(files.length, 2)
      return { name: `${title}.zip` }
    },
    tick: value => progress.push(value),
  })
  assert.equal(result.name, '书.zip')
  assert.deepEqual(calls, [phone.id])
  assert.equal('text' in meta, false)
  assert.deepEqual(progress, progress.slice().sort((a, b) => a - b))
})

test('生成前、读取和打包中取消，均不返回过期下载', async () => {
  for (const phase of ['before', 'open', 'bundle']) {
    const task = new AbortController()
    if (phase === 'before') task.abort()
    await assert.rejects(publication([phoneRecord(phone)], 'png', { title: '书', signal: task.signal, includeReplies: true }, {
      tick: () => {},
      open: async () => { if (phase === 'open') task.abort(); return phoneRecord(first, first.id) },
      encode: async records => {
        assert.equal(phase, 'bundle')
        assert.deepEqual(records[0].replies, first.replies)
        return [{}, {}]
      },
      bundle: async () => { task.abort(); return {} },
    }), { name: 'AbortError' })
  }
})

test('静态页面没有配对标志或内联脚本，所有 DOM 引用均能在页面中找到', async () => {
  const read = path => readFile(new URL(path, import.meta.url), 'utf8')
  const [html, ui, model] = await Promise.all(['../desk/index.html', '../desk/desk.js', '../desk/model.js'].map(read))
  assert.doesNotMatch(html, /mean-bridge|unsafe-|\s(?:on\w+|style)=|<(?:img|iframe)\b/i)
  assert.match(html, /default-src 'none'; script-src 'self'; style-src 'self'/)
  assert.match(html, /<script type="module" src="\.\/desk.js"><\/script>/)
  assert.doesNotMatch(ui + model, /\b(?:localStorage|sessionStorage|indexedDB|eval|XMLHttpRequest|sendBeacon)\b/)
  const ids = [...html.matchAll(/\bid="([^"]+)"/g)].map(match => match[1])
  assert.equal(new Set(ids).size, ids.length)
  for (const [, id] of ui.matchAll(/\bel\('([^']+)'\)/g)) assert.ok(ids.includes(id), id)
})
