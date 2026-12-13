// Exercise the packaged page with the same origin, CSP and single transferable port as Android.
const assert = require('node:assert/strict')
const path = require('node:path')
const fs = require('node:fs')

module.exports = async function mobilePreview(browser, dir, errors) {
  if (process.env.GITHUB_ACTIONS !== 'true') throw Error('GitHub Actions only')
  for (const [width, height, dark] of [[390, 620, false], [320, 310, true]]) {
    const page = await browser.newPage({viewport:{width,height}, locale:'zh-CN', isMobile:true, hasTouch:true,
      colorScheme: dark ? 'dark' : 'light', reducedMotion: dark ? 'reduce' : 'no-preference'})
    page.setDefaultTimeout(8000)
    page.on('pageerror', error => errors.push(String(error)))
    await page.route('**/*', route => {
      const url = new URL(route.request().url())
      const mime = new Map([['/mobile/index.html','text/html'],['/mobile/mobile.css','text/css'],['/mobile/mobile.js','text/javascript']])
      if (url.origin !== 'https://mean.invalid' || !mime.has(url.pathname)) {
        errors.push(`Unexpected phone request ${url.pathname}`)
        return route.abort()
      }
      return route.fulfill({contentType: mime.get(url.pathname) + '; charset=utf-8',
        body: fs.readFileSync(path.join('web',url.pathname)), headers:{'Cache-Control':'no-store',
          'Content-Security-Policy':"default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'"}})
    })
    await page.goto('https://mean.invalid/mobile/index.html')
    await page.evaluate(({dark}) => {
      const link = new MessageChannel()
      const state = {paperId:'sheet-1',paperTitle:'写在海风里',paperLength:84,route:'home',command:1,dark,motion:!dark,quiet:false,offline:false,
        font:18,spacing:1.75,theme:0,focusChat:false,alias:'@',draft:'',reply:null,recent:[],tasks:[],replies:[],files:0,
        contextBook:true,contextHistory:true,contextLocal:true,breathing:true,autoPairs:true,markdown:true,shortcuts:true,hide:false}
      const send = value => link.port1.postMessage(JSON.stringify(value))
      window.received = []
      link.port1.onmessage = event => {
        const cmd = JSON.parse(event.data)
        if (cmd.paperId !== state.paperId || typeof cmd.value !== 'string') throw Error('Invalid mobile envelope')
        window.received.push(cmd)
        if (cmd.action === 'route') {
          state.route = cmd.value
          state.command++
          state.recent = cmd.value === 'library' ? [{id:'sheet-2',title:'海风里的信',detail:'昨天 · 832 字'},
            {id:'sheet-3',title:'深夜的旧车站',detail:'星期一 · 2,467 字'}] : []
          state.tasks = cmd.value === 'tasks' ? [{id:'task-1',title:'读完这一章',detail:'明天 08:30'}] : []
          send(state)
        } else if (cmd.action === 'stop') {
          state.reply.streaming = false
          send(state)
        } else if (cmd.action === 'ask') {
          send({ack:'ask'})
          state.reply = {id:'answer-1',question:cmd.value,text:'把远处的声音写进来。\n\n风从窗缝里钻进来，桌上的信纸轻轻翻过一页。',error:'',streaming:false,accepted:false,stale:false}
          send(state)
        } else if (cmd.action === 'shortcuts') {
          state.shortcuts = cmd.value === 'on'
          send(state)
        }
      }
      window.postMessage('mean:bind',location.origin,[link.port2])
      window.showAnswer = text => { state.reply.text = text; send(state) }
      window.simulateStream = () => {
        state.reply.streaming = true
        send(state)
      }
      send(state)
    }, {dark})
    const shot = async route => {
      await page.locator(`body[data-route="${route}"]`).waitFor()
      await page.evaluate(() => Promise.all(document.getAnimations().filter(a => Number.isFinite(a.effect.getTiming().iterations)).map(a => a.finished.catch(() => {}))))
      await page.screenshot({path:path.join(dir, `phone-${width}-${route}.png`)})
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1), `overflow ${width} ${route}`)
    }
    const go = async route => {
      await page.locator(`[data-action="route"][data-value="${route}"]:visible`).first().click()
      await page.locator(`body[data-route="${route}"]`).waitFor()
    }
    await page.waitForFunction(() => window.received.some(cmd => cmd.action === 'ready'))
    if (!dark) await page.setViewportSize({width,height:340})
    await shot('home')
    if (!dark) await page.setViewportSize({width,height})
    await go('chat')
    await page.fill('#draft','怎么把这个夜晚写得安静一点？')
    await page.click('[data-action="ask"]')
    await page.waitForFunction(() => document.querySelector('#answer').textContent.includes('把远处的声音写进来'))
    assert.equal(await page.inputValue('#draft'),'')
    await shot('chat')
    await require('../../web/test/mobile-browser.cjs')(page, dir, width)
    await page.evaluate(() => window.simulateStream())
    await page.click('[data-action="stop"]')
    await page.locator('[data-action="stop"]').waitFor({state:'hidden'})
    await page.fill('#draft', '下一句，先留在这里。')
    await go('context'); await shot('context'); await go('chat')
    assert.equal(await page.inputValue('#draft'), '下一句，先留在这里。')
    await go('home')
    await go('library'); await shot('library')
    await page.fill('#search', '海风')
    assert.equal(await page.locator('[data-action="load"]').count(),1)
    await page.click('[data-action="load"]')
    await page.waitForFunction(() => window.received.some(cmd => cmd.action === 'load' && cmd.value === 'sheet-2'))
    await go('home'); await go('tasks'); await shot('tasks')
    await go('home'); await go('settings'); await shot('settings')
    await page.click('[data-action="shortcuts"]')
    await page.locator('[data-action="shortcuts"][aria-checked="false"]').waitFor()
    await page.close()
  }
}
