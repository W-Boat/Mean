// Runs inside the hosted mobile preview against the packaged page and its single MessagePort.
const assert = require('node:assert/strict')
const path = require('node:path')

module.exports = async function checkMobileAnswer(page, dir, width) {
  if (process.env.GITHUB_ACTIONS !== 'true') throw Error('GitHub Actions only')
  const original = await page.locator('#answer').textContent()
  const viewport = page.viewportSize()
  const commandCount = () => page.evaluate(() => window.received.filter(x => x.action === 'ask').length)
  const sent = await commandCount()
  await page.locator('#draft').evaluate(field => {
    field.dispatchEvent(new CompositionEvent('compositionstart', { bubbles: true }))
    field.value = 'yue'
    field.dispatchEvent(new InputEvent('input', { isComposing: true, bubbles: true }))
    field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', ctrlKey: true, bubbles: true }))
    field.value = '月亮'
    field.dispatchEvent(new CompositionEvent('compositionend', { data: '月亮', bubbles: true }))
  })
  await page.waitForFunction(() => window.received.some(cmd => cmd.action === 'draft' && cmd.value === '月亮'))
  assert.equal(await commandCount(), sent)
  assert.equal(await page.evaluate(() => window.received.some(cmd => cmd.value === 'yue')), false)
  await page.fill('#draft', '等一下。\n还在想最后一句。')
  const answer = '她在起雾的车窗上擦了两个圆。一个给自己。\n\n'.repeat(26) + '这个给月亮。'
  const swapAnswer = async value => {
    await page.evaluate(text => window.showAnswer(text), value)
    await page.waitForFunction(text => document.querySelector('#answer').textContent === text, value)
  }
  await swapAnswer(answer)
  const verifyEnd = async compact => {
    const visible = await page.evaluate(short => {
      const reading = document.querySelector('#conversation')
      const answer = document.querySelector('#answer').firstChild
      const field = document.querySelector('.composer')
      const last = document.createRange()
      last.setStart(answer, answer.length - 1)
      last.setEnd(answer, answer.length)
      if (short) {
        const paper = document.querySelector('[data-page="chat"]')
        paper.scrollTop += last.getBoundingClientRect().top - paper.getBoundingClientRect().top - 12
      } else reading.scrollTop = reading.scrollHeight
      const rect = last.getBoundingClientRect()
      const hit = document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2)
      return rect.width > 0 && rect.height > 0 && rect.top >= document.querySelector('header').getBoundingClientRect().bottom &&
        rect.bottom <= Math.min(innerHeight, field.getBoundingClientRect().top) && hit?.id === 'answer' &&
        reading.scrollWidth <= reading.clientWidth + 1
    }, compact)
    assert.equal(visible, true, `末字被遮挡 ${width} ${compact ? '低高度' : '正常高度'}`)
    const more = page.locator('[data-action="advancedReply"]')
    const before = await page.evaluate(() => window.received.filter(cmd => cmd.action === 'advancedReply').length)
    await more.tap()
    await page.waitForFunction(n => window.received.filter(cmd => cmd.action === 'advancedReply').length === n + 1, before)
  }
  await verifyEnd(false)
  await page.screenshot({ path: path.join(dir, `phone-${width}-last-line.png`) })
  await page.setViewportSize({ width, height: 190 })
  await verifyEnd(true)
  await page.locator('[data-action="ask"]').click({ trial: true })
  assert.equal(await page.inputValue('#draft'), '等一下。\n还在想最后一句。')
  assert.equal(await commandCount(), sent)
  await page.setViewportSize(viewport)
  await page.fill('#draft', '')
  await swapAnswer(original)
  await page.evaluate(() => { document.querySelector('#conversation').scrollTop = 0 })
}
