import puppeteer from 'puppeteer-core'
import fs from 'node:fs'
import path from 'node:path'

const EDGE = 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'
const dir = 'dia'
const outDir = 'shots/dia'
fs.mkdirSync(outDir, { recursive: true })

const files = fs.readdirSync(dir).filter(f => f.endsWith('.html'))
const only = process.argv[2]

const browser = await puppeteer.launch({
  executablePath: EDGE,
  headless: 'new',
  args: ['--hide-scrollbars', '--disable-gpu', '--no-first-run', '--force-color-profile=srgb']
})
const page = await browser.newPage()
await page.setViewport({ width: 1600, height: 1000, deviceScaleFactor: 2 })

for (const f of files) {
  if (only && !f.includes(only)) continue
  const abs = path.resolve(dir, f)
  await page.goto('file:///' + abs.replace(/\\/g, '/'), { waitUntil: 'networkidle0', timeout: 60000 })
  await new Promise(r => setTimeout(r, 1200))
  const el = await page.$('#canvas')
  const name = f.replace(/\.html$/, '.png')
  await el.screenshot({ path: path.join(outDir, name) })
  console.log('ok', name)
}
await browser.close()
