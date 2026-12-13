// Pure shelf operations deliberately work on the loaded records only. Search never opens a phone file.
export const fileLimit = 8 * 1024 * 1024
export const batchLimit = 32 * 1024 * 1024
export const formats = ['md', 'html', 'docx', 'epub', 'png']

export function paperTitle(paper) {
  return paper?.title?.trim() || paper?.text?.trimStart().split('\n', 1)[0].replace(/^#{1,6}\s+/, '').trim().slice(0, 60) || '无题'
}

export function wordCount(text) {
  let count = 0, inWord = false
  for (const character of text) {
    if (/[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}]/u.test(character)) { count++; inWord = false }
    else if (/[\p{L}\p{N}]/u.test(character)) { if (!inWord) count++; inWord = true }
    else inWord = false
  }
  return count
}

const collator = new Intl.Collator('zh-CN', { numeric: true, sensitivity: 'base' })
const normalize = text => String(text ?? '').normalize('NFKC').toLocaleLowerCase('zh-CN')
export function shelf(papers, query = '', sort = 'recent', source = 'all') {
  const tokens = normalize(query).trim().split(/\s+/).filter(Boolean)
  const result = papers.filter(p => {
    if (source !== 'all' && p.source !== source) return false
    if (!tokens.length) return true
    const haystack = normalize([paperTitle(p), p.book, p.text].join('\n'))
    return tokens.every(t => haystack.includes(t))
  })
  return result.sort((a, b) => {
    if (sort === 'title') return collator.compare(paperTitle(a), paperTitle(b))
    if (sort === 'book') {
      return collator.compare(a.book || '￿', b.book || '￿') ||
        (a.chapter || 0) - (b.chapter || 0) || collator.compare(paperTitle(a), paperTitle(b))
    }
    return (sort === 'oldest' ? 1 : -1) * (a.updatedAt - b.updatedAt)
  })
}

export function move(keys, at, delta) {
  const next = keys.slice()
  const to = at + delta
  if (at >= 0 && at < next.length && to >= 0 && to < next.length) {
    next.splice(to, 0, next.splice(at, 1)[0])
  }
  return next
}

export function toggleVisible(keys, visible) {
  const current = new Set(keys)
  if (visible.every(key => current.has(key))) visible.forEach(k => current.delete(k))
  else visible.forEach(k => current.add(k))
  return Array.from(current)
}

/** Read only the chosen remote records, in user order. Do not change the shelf or the reading view. */
export async function publication(items, format, options, { open, encode, bundle, tick }) {
  const { signal, title } = options
  if (!formats.includes(format) || !items.length) throw new Error('请选择格式和文稿')
  const inputs = []
  for (const [index, paper] of items.entries()) {
    signal.throwIfAborted()
    tick(.3 * index / items.length, `读取文稿 ${index + 1} / ${items.length}`)
    let data = paper
    if (typeof paper.text !== 'string') {
      if (paper.source !== 'phone') throw new Error('缺少本地正文')
      data = await open(paper.id, signal)
    }
    signal.throwIfAborted()
    const { id, book, chapter, updatedAt, text } = data
    const entry = { id, title: paperTitle(data), book, chapter, updatedAt, text }
    if (options.includeReplies && data.replies) entry.replies = data.replies
    inputs.push(entry)
  }
  tick(.3, '正在排版…')
  const result = await encode(inputs, format, {
    ...options,
    onProgress: (done, total) => tick(.3 + .6 * done / Math.max(total, 1), `排版 ${done} / ${total}`),
  })
  signal.throwIfAborted()
  if (!result?.length) throw new Error('没有可导出的内容')
  tick(.93, '正在整理文件…')
  const file = result.length > 1 ? await bundle(result, title, { signal }) : result[0]
  signal.throwIfAborted()
  return file
}

export async function readDocument(file) {
  if (!/\.(?:md|markdown|txt)$/iu.test(file.name)) throw new Error('请选择 .md、.markdown 或 .txt 文稿')
  if (file.size > fileLimit) throw new Error('单篇文稿最大 8 MB')
  const data = new Uint8Array(await file.arrayBuffer())
  const encoding = data[0] === 255 && data[1] === 254 ? 'utf-16le' :
    data[0] === 254 && data[1] === 255 ? 'utf-16be' : 'utf-8'
  let text
  try { text = new TextDecoder(encoding, { fatal: true }).decode(data) }
  catch { throw new Error('请将文稿另存为 UTF-8 后导入') }
  if (text.includes('\u0000')) throw new Error('无法把二进制文件作为文稿打开')
  return {
    text: text.replace(/\r\n?/g, '\n'), title: file.name.replace(/\.[^.]+$/, ''),
    updatedAt: file.lastModified || Date.now(), book: '', chapter: 0,
  }
}

export function phoneRecord(raw, expectedId) {
  if (!raw || typeof raw.id !== 'string' || !raw.id || raw.id.length > 256 ||
      (expectedId !== undefined && (raw.id !== expectedId || typeof raw.text !== 'string'))) {
    throw new Error('手机返回的文稿不完整，请重新打开')
  }
  const record = {
    source: 'phone', id: raw.id, key: `phone:${raw.id}`,
    title: typeof raw.title === 'string' ? raw.title : '',
    book: typeof raw.book === 'string' ? raw.book : '',
    chapter: Number.isSafeInteger(raw.chapter) ? raw.chapter : 0,
    updatedAt: Number.isFinite(raw.updatedAt) && Math.abs(raw.updatedAt) <= 8.64e15 ? raw.updatedAt : 0,
  }
  if (expectedId !== undefined) {
    record.text = raw.text
    record.replies = Array.isArray(raw.replies) ? raw.replies.filter(r => r && typeof r.text === 'string')
      .map(r => ({ text: r.text, question: typeof r.question === 'string' ? r.question : '' })) : []
  }
  return record
}

export function bridgeAvailable(marker, location) {
  return marker === '1' && location?.protocol === 'https:' && !!location.hostname &&
    !location.username && !location.password && /^\/desk\/(?:index\.html)?$/.test(location.pathname)
}

export function sessionDeadline(started, now, serviceRemainingMs) {
  const remaining = Number.isFinite(serviceRemainingMs) ? Math.max(0, serviceRemainingMs) : 3_600_000
  const limit = Math.min(started + 3_600_000, now + remaining)
  return { limit, expires: Math.min(limit, now + 900_000) }
}

export class BridgeError extends Error {
  constructor(status, fallback) {
    super(({
      400: '请求不完整，请核对后重试', 401: '配对码或会话已失效，请在手机上重新配对',
      403: '手机没有授权此操作，请检查分享范围', 404: '文稿已不可用，请刷新目录',
      413: '内容过长，请缩短后重试', 429: '请求过于频繁，稍后再试', 503: '手机暂时无法处理请求',
    })[status] || fallback || '手机返回异常，请稍后重试')
    this.status = status
  }
}

/** Each chat frame contains the accumulated answer, even when its Chinese text crosses chunks. */
export async function readChat(body, onText, signal) {
  if (!body?.getReader) throw new BridgeError(0, '手机没有返回回答')
  const stream = body.getReader()
  const decode = new TextDecoder('utf-8', { fatal: true })
  let rest = '', answer = '', finished = false
  const frame = line => {
    if (!line.trim()) return
    let item
    try { item = JSON.parse(line) } catch { throw new BridgeError(0, '回答数据中断，请重新提问') }
    if (item?.error) throw new BridgeError(0, String(item.error).slice(0, 300))
    if (typeof item?.text !== 'string' || typeof item.done !== 'boolean') throw new BridgeError(0, '回答格式有误')
    answer = item.text
    finished = item.done
    onText(answer, finished)
  }
  const abort = () => { stream.cancel().catch(() => {}) }
  signal?.addEventListener('abort', abort, { once: true })
  try {
    while (!finished) {
      signal?.throwIfAborted()
      const { value, done } = await stream.read()
      signal?.throwIfAborted()
      rest += decode.decode(value, { stream: !done })
      let eol
      while (!finished && (eol = rest.indexOf('\n')) !== -1) {
        frame(rest.slice(0, eol))
        rest = rest.slice(eol + 1)
      }
      if (rest.length > 8 * 1024 * 1024) throw new BridgeError(0, '回答过长，请分次提问')
      if (done) {
        if (!finished) frame(rest)
        break
      }
    }
    if (!finished) throw new BridgeError(0, '连接已中断，已保留收到的文字')
    return answer
  } finally {
    signal?.removeEventListener('abort', abort)
    await stream.cancel().catch(() => {})
    stream.releaseLock()
  }
}

export function requestBody(question, history, context) {
  const body = { question: question.trim() }
  if (!body.question) throw new Error('请先写下问题')
  if (context) {
    if (context.source !== 'phone' || typeof context.text !== 'string' || !context.id) throw new Error('只能引用当前已打开的手机文稿')
    body.contextId = context.id
  }
  const previous = history.filter(m => (m.role === 'user' || m.role === 'assistant') && typeof m.text === 'string' && !m.failed)
    .slice(-8).map(({ role, text }) => ({ role, text: text.slice(0, 2000) }))
  if (previous.length) body.history = previous
  return body
}

// The pairing token never leaves this closure. Even a page served over HTTPS must have the phone marker.
export function createBridge({ marker, location, transport = globalThis.fetch, onActivity = () => {} }) {
  const available = bridgeAvailable(marker, location)
  let token = '', session = new AbortController()
  let generation = 0, chatAllowed = false, repliesAllowed = false
  const request = async (path, data, signal) => {
    const pair = path === 'pair'
    if (!available || (!pair && !token)) throw new BridgeError(0, '请从手机提供的书桌地址连接')
    const headers = { Accept: path === 'chat' ? 'application/x-ndjson' : 'application/json' }
    if (!pair) headers.Authorization = `Bearer ${token}`
    if (data !== undefined) {
      headers['Content-Type'] = 'application/json'
      headers['X-Mean'] = '1'
    }
    const current = generation
    const started = Date.now()
    const response = await transport(`/api/${path}`, {
      method: data === undefined ? 'GET' : 'POST', headers,
      body: data === undefined ? undefined : JSON.stringify(data),
      mode: 'same-origin', redirect: 'error', cache: 'no-store', credentials: 'omit', referrerPolicy: 'same-origin',
      signal: signal ? AbortSignal.any([session.signal, signal]) : session.signal,
    })
    if (current !== generation) throw new DOMException('连接已更改', 'AbortError')
    if (!response.ok) throw new BridgeError(response.status)
    if (!pair) onActivity(false, started)
    return response
  }
  return {
    available,
    get connected() { return Boolean(token) },
    get canChat() { return Boolean(token) && chatAllowed },
    get includesReplies() { return Boolean(token) && repliesAllowed },
    async pair(code, signal) {
      if (typeof code !== 'string' || !/^\d{8}$/.test(code) || token) throw new Error('请填写手机上的 8 位配对码')
      const current = generation
      const started = Date.now()
      const data = await (await request('pair', { code }, signal)).json()
      signal?.throwIfAborted()
      if (current !== generation || typeof data.token !== 'string' || !data.token || /[\r\n]/.test(data.token)) {
        throw new BridgeError(0, '配对已过期，请重试')
      }
      token = data.token
      chatAllowed = data.chat === true
      repliesAllowed = data.includeReplies === true
      onActivity(true, started, data.serviceRemainingMs)
    },
    async list(signal) {
      const current = generation
      const data = await (await request('papers', undefined, signal)).json()
      signal?.throwIfAborted()
      if (current !== generation) throw new DOMException('连接已更改', 'AbortError')
      if (!Array.isArray(data.papers)) throw new BridgeError(0, '文稿目录格式有误')
      if (typeof data.chat === 'boolean') chatAllowed = data.chat
      if (typeof data.includeReplies === 'boolean') repliesAllowed = data.includeReplies
      return data.papers.map(item => phoneRecord(item))
    },
    async open(id, signal) {
      const current = generation
      const data = await (await request(`paper?id=${encodeURIComponent(id)}`, undefined, signal)).json()
      if (current !== generation) throw new DOMException('连接已更改', 'AbortError')
      signal?.throwIfAborted()
      const record = phoneRecord(data.paper, id)
      if (!repliesAllowed) record.replies = []
      return record
    },
    async chat(question, history, context, onText, signal) {
      if (!chatAllowed) throw new BridgeError(403)
      const current = generation
      const connection = session.signal
      const response = await request('chat', requestBody(question, history, context), signal)
      if (current !== generation || !chatAllowed) throw new DOMException('授权已变更', 'AbortError')
      return readChat(response.body, onText, AbortSignal.any([connection, signal].filter(Boolean)))
    },
    disconnect(notify = true) {
      const key = token
      token = ''
      chatAllowed = false
      repliesAllowed = false
      generation++
      session.abort()
      session = new AbortController()
      if (key && notify && available) return transport('/api/disconnect', {
        method: 'POST', body: '{}', credentials: 'omit', keepalive: true, cache: 'no-store',
        mode: 'same-origin', redirect: 'error', referrerPolicy: 'same-origin',
        headers: { Authorization: `Bearer ${key}`, 'X-Mean': '1', 'Content-Type': 'application/json' },
      }).catch(() => null)
      return Promise.resolve()
    },
  }
}
