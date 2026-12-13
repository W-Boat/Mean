import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

const read = path => readFile(new URL(path, import.meta.url), 'utf8')
const fields = (html, attr) => Array.from(html.matchAll(new RegExp(`\\b${attr}="([^"]+)"`, 'g')), match => match[1])

test('内置网页六个入口共用一个提问框，所有控件和标记都能定位', async () => {
  const [page, script] = await Promise.all(['../mobile/index.html', '../mobile/mobile.js'].map(read))
  assert.deepEqual(fields(page, 'data-page').sort(), ['chat', 'context', 'home', 'library', 'settings', 'tasks'])
  const ids = fields(page, 'id')
  assert.equal(new Set(ids).size, ids.length)
  assert.equal(page.match(/<textarea\b/g)?.length, 1)
  for (const [, id] of script.matchAll(/(?:\$|text|renderList)\('#([\w-]+)'/g)) assert.ok(ids.includes(id), id)
  for (const id of fields(page, 'aria-controls')) assert.ok(ids.includes(id), id)
  assert.deepEqual(fields(page, 'src'), ['mobile.js'])
  assert.deepEqual(fields(page, 'href'), ['mobile.css'])
  assert.match(page, /default-src 'none'; script-src 'self'; style-src 'self';.*connect-src 'none'/)
  assert.doesNotMatch(page, /unsafe-|\s(?:on\w+|style)=|<(?:iframe|object|embed)\b/i)
  assert.doesNotMatch(script, /\b(?:localStorage|sessionStorage|indexedDB|innerHTML|eval|fetch|XMLHttpRequest|sendBeacon|WebSocket)\b/)
  assert.doesNotMatch(page, /data-action="(?:approve|network|automaticSend|permission|apiKey)"/)
})

test('手册各章节、示例、搜索和离线书桌入口保持可用', async () => {
  const html = await read('../index.html')
  const ids = fields(html, 'id')
  assert.equal(ids.length, new Set(ids).size)
  for (const target of fields(html, 'href').filter(href => href.startsWith('#'))) {
    assert.ok(ids.includes(target.slice(1)), target)
  }
  for (const target of fields(html, 'popovertarget')) assert.ok(ids.includes(target), target)
  assert.match(html, /href="\.\/desk\/"/)
  assert.match(html, /<section id="desktop"[^>]*配对/)
  for (const term of ['独处', '隐私与联网', '允许自动发送', '资料与共读', '使用内置网页面板', '包含已有提问与回答']) {
    assert.ok(html.includes(term), term)
  }
})
