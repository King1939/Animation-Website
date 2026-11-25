import puppeteer from 'puppeteer-core'
import fs from 'node:fs'
const dir = "E:/Intellij+datagrip/Intellij idea/Code/Aniamtion Website/动画网站系统设计汇报"
const browser = await puppeteer.launch({executablePath:'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',headless:'new',args:['--hide-scrollbars','--disable-gpu','--allow-file-access-from-files']})
const page = await browser.newPage()
await page.setViewport({width:1280,height:720,deviceScaleFactor:1.4})
for (let i=1;i<=16;i++){
  const f = `${dir}/_preview/${String(i).padStart(2,'0')}.html`
  await page.goto('file:///'+f.replace(/\\/g,'/'),{waitUntil:'load'})
  await new Promise(r=>setTimeout(r,250))
  await page.screenshot({path:`${dir}/_preview/s${String(i).padStart(2,'0')}.png`})
}
await browser.close()
console.log('done')
