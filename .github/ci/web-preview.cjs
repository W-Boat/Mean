// This runs only on a hosted runner, after Android Lint. Synthetic text only.
if (process.env.GITHUB_ACTIONS !== 'true') throw Error('GitHub Actions only')
const { chromium } = require('playwright-core')
const { buildSync } = require('esbuild')
const fs = require('node:fs')
const path = require('node:path')
const http = require('node:http')
const { pathToFileURL } = require('node:url')
const assert = require('node:assert/strict')
const base = path.resolve('web')
const previews = path.resolve('web-preview')
const output = path.resolve('Mean-Web')
const mime = { '.js': 'text/javascript', '.css': 'text/css', '.html': 'text/html', '.svg': 'image/svg+xml' }
const server = http.createServer((request, response) => {
  let url = new URL(request.url, 'http://127.0.0.1').pathname
  if (url.endsWith('/')) url += 'index.html'
  const file = path.resolve(base, '.' + url)
  if (!file.startsWith(base + path.sep) || !fs.existsSync(file) || !mime[path.extname(file)]) return response.writeHead(404).end()
  response.setHeader('Content-Type', mime[path.extname(file)] + '; charset=utf-8')
  fs.createReadStream(file).pipe(response)
})

async function check() {
  // Build a separate offline copy. Classic scripts load under file:// without a localhost server.
  fs.mkdirSync(path.join(output, 'desk'), {recursive: true})
  fs.cpSync('web/guide', path.join(output, 'guide'), {recursive: true})
  fs.copyFileSync('web/mean.svg', path.join(output, 'mean.svg'))
  const manual = fs.readFileSync('web/index.html', 'utf8').replaceAll('href="./desk/"', 'href="./desk/index.html"')
  fs.writeFileSync(path.join(output, 'index.html'), manual)
  fs.copyFileSync('web/desk/desk.css', path.join(output, 'desk/desk.css'))
  const html = fs.readFileSync('web/desk/index.html', 'utf8').replace('type="module"', 'defer')
  fs.writeFileSync(path.join(output, 'desk/index.html'), html)
  buildSync({entryPoints: ['web/desk/desk.js'], bundle: true, format: 'iife', outfile: path.join(output, 'desk/desk.js')})
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
  const origin = `http://127.0.0.1:${server.address().port}`
  const browser = await chromium.launch({channel:'chrome', headless:true})
  const errors = []
  try {
    for (const [name, width, height, scheme] of [['desktop',1440,960,'light'],['compact',390,844,'dark'],['offline',1280,800,'light']]) {
      const page = await browser.newPage({viewport:{width,height}, colorScheme:scheme, locale:'zh-CN'})
      page.setDefaultTimeout(8000)
      page.on('pageerror', error => errors.push(String(error)))
      page.on('request', request => { if (request.url().includes('/api/')) errors.push('Unexpected phone access from static mode') })
      const offline = name === 'offline'
      const go = file => page.goto(offline ? pathToFileURL(path.join(output,file)).href : `${origin}/${file}`)
      const shot = async target => {
        await page.screenshot({path:path.join(previews, `${name}-${target}.png`)})
        assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth + 1), false, `${name} ${target} overflow`)
      }
      await go('index.html')
      await shot('guide')
      await page.click('#sample-handle')
      await page.locator('#sample-tools a[href="#ask"]').waitFor()
      await shot('guide-sample')
      await page.click('#sample-handle')
      await page.locator('#sample-tools').waitFor({state:'hidden'})
      await page.click('.toc-link')
      await page.locator('#contents a[href="#writing"]').click()
      await page.waitForURL('**#writing')
      if (offline) await page.emulateMedia({reducedMotion:'reduce'})
      if (name === 'desktop') await page.keyboard.press('/')
      else await page.click('#find')
      await page.locator('#query').fill('配对')
      await page.locator('#hits a').first().waitFor()
      await page.evaluate(() => Promise.all(document.getAnimations().map(a => a.finished.catch(() => {}))))
      await shot('search')
      await page.keyboard.press('Enter')
      await page.waitForURL('**#desktop')
      await page.locator('#lookup').waitFor({state:'hidden'})
      await go('desk/index.html')
      await page.locator('#body').waitFor()
      assert.equal(await page.locator('#library').isVisible(), false)
      assert.equal(await page.locator('#tools').isVisible(), false)
      await shot('blank')
      await page.click('#handle')
      await page.click('#add-title')
      await page.locator('#title').fill('写在海风里')
      await page.locator('#body').fill('日落以前，海边有一小段安静的时间。\n\n## 回程\n\n木船靠了岸，**灯一盏盏亮起来**。\n\n> 海鸟从远处经过。')
      await page.locator('#mode').click()
      await page.locator('#rendered strong').waitFor()
      assert.notEqual(await page.locator('#count').textContent(), '0 字')
      await shot('reader')
      await page.locator('#export').click()
      await page.locator('#generate').waitFor()
      await shot('export')
      if (name === 'desktop') {
        const picture = await page.evaluate(async () => {
          const {exportPapers} = await import('/export/index.js')
          const [file] = await exportPapers([{title:document.querySelector('#title').value,text:document.querySelector('#body').value}],'png')
          return await new Promise(resolve => {const f = new FileReader(); f.onload=()=>resolve(f.result); f.readAsDataURL(file.blob)})
        })
        const bytes = Buffer.from(picture.split(',')[1], 'base64')
        assert.equal(bytes.readUInt32BE(16),1440)
        fs.writeFileSync(path.join(previews, 'poster.png'),bytes)
      }
      await page.close({runBeforeUnload:false})
    }
    // Drive the same client over an intercepted, synthetic HTTPS origin. No real device or model.
    const paired = await browser.newPage({viewport:{width:1440,height:960},locale:'zh-CN'})
    paired.setDefaultTimeout(8000)
    paired.on('pageerror', error => errors.push(String(error)))
    const paper = {id:'sample-1', title:'灯塔来信', text:'第一封信从海岛寄来。', updatedAt:1700000000000}
    await paired.route('**/*', async route => {
      const req = route.request(), url = new URL(req.url())
      assert.equal(url.origin,'https://mean.invalid')
      if (url.pathname.startsWith('/api/')) {
        if (req.method() === 'POST') {
          assert.equal(req.headers()['x-mean'], '1')
          assert.equal((await req.allHeaders()).origin, url.origin)
        }
        if (url.pathname === '/api/pair') {
          assert.deepEqual(req.postDataJSON(),{code:'00001234'})
          return route.fulfill({json:{token:'synthetic',chat:true}})
        }
        assert.equal(req.headers().authorization, 'Bearer synthetic')
        if (url.pathname === '/api/papers') return route.fulfill({json:{papers:[paper],chat:true}})
        if (url.pathname === '/api/paper') return route.fulfill({json:{paper}})
        if (url.pathname === '/api/chat') {
          assert.equal(req.postDataJSON().question,'来信写了什么？')
          return route.fulfill({contentType:'application/x-ndjson',body:'{"text":"来自","done":false}\n{"text":"来自海岛的一封信。","done":true}\n'})
        }
        return route.fulfill({json:{}})
      }
      const file = path.resolve(base,'.' + url.pathname.replace(/\/$/,'/index.html'))
      if (!file.startsWith(base + path.sep) || !fs.existsSync(file)) return route.fulfill({status:404})
      const body = fs.readFileSync(file,'utf8').replace('<head>', '<head><meta name="mean-bridge" content="1">')
      return route.fulfill({contentType:mime[path.extname(file)]+'; charset=utf-8',body})
    })
    await paired.goto('https://mean.invalid/desk/')
    await paired.click('#handle')
    await paired.click('#link')
    await paired.fill('#code','00001234')
    await paired.click('#pair')
    await paired.locator('#notice').waitFor()
    assert.ok(await paired.evaluate(() => document.querySelector('#notice').getBoundingClientRect().bottom <=
      document.querySelector('#handle').getBoundingClientRect().top), 'connection message covers desk controls')
    await paired.locator('#shelf').getByText('灯塔来信').first().click()
    await paired.locator('#rendered').getByText('第一封信从海岛寄来。').waitFor()
    await paired.click('#chat-toggle')
    await paired.fill('#question','来信写了什么？')
    await paired.click('#send')
    await paired.locator('#thread').getByText('来自海岛的一封信。').waitFor()
    await paired.screenshot({path:path.join(previews,'desktop-chat.png')})
    await paired.click('#link')
    await paired.click('#disconnect')
    await paired.locator('#chat-toggle').waitFor({state:'hidden'})
    assert.equal(await paired.locator('#shelf').getByText('灯塔来信').count(),0)
    await require('./mobile-preview.cjs')(browser, previews, errors)
    assert.deepEqual(errors, [])
    console.log('Verified handbook search, writing, reading, export UI, native Canvas PNG and local file mode.')
  } finally { await browser.close() }
}
check().catch(error => { console.error(error); process.exitCode = 1 }).finally(() => server.close())
