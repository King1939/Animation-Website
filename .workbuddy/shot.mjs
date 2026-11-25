import puppeteer from 'puppeteer-core'
import fs from 'node:fs'

const EDGE = 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'
const BASE = 'http://127.0.0.1:4173'
const [token, refresh] = fs.readFileSync('.token', 'utf8').trim().split('\n')

const pages = JSON.parse(fs.readFileSync('pages.json', 'utf8'))

const browser = await puppeteer.launch({
  executablePath: EDGE,
  headless: 'new',
  args: ['--hide-scrollbars', '--disable-gpu', '--no-first-run', '--no-default-browser-check', '--host-resolver-rules=MAP lain.bgm.tv 127.0.0.1']
})

const page = await browser.newPage()
await page.setViewport({ width: 1440, height: 900, deviceScaleFactor: 2 })

// 先注入凭证（同源）
await page.goto(BASE + '/__seed.html?t=' + encodeURIComponent(token) + '&r=' + encodeURIComponent(refresh) + '&u=demo_user&next=/login', { waitUntil: 'networkidle2', timeout: 60000 })

for (const p of pages) {
  await page.goto(BASE + p.path, { waitUntil: 'networkidle2', timeout: 60000 }).catch(e => console.log('nav', p.path, e.message))
  await new Promise(r => setTimeout(r, p.wait || 2500))
  if (p.scroll) {
    await page.evaluate(y => window.scrollTo(0, y), p.scroll)
    await new Promise(r => setTimeout(r, 800))
  }
  await page.screenshot({ path: 'shots/' + p.name + '.png', fullPage: !!p.full })
  console.log('ok', p.name)
}

await browser.close()
