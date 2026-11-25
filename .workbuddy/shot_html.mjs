import puppeteer from 'puppeteer-core'
const browser = await puppeteer.launch({executablePath:'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',headless:'new',args:['--hide-scrollbars','--disable-gpu']})
const page = await browser.newPage()
await page.setViewport({width:1000,height:1400,deviceScaleFactor:1.5})
await page.goto('file:///E:/Intellij+datagrip/Intellij idea/Code/Aniamtion Website/.workbuddy/tmp4.html',{waitUntil:'load'})
await new Promise(r=>setTimeout(r,800))
const h = await page.evaluate(()=>document.body.scrollHeight)
console.log('height',h)
const spots = [2600, 4200, 5600, 7000]
for (let i=0;i<spots.length;i++){
  await page.evaluate(y=>window.scrollTo(0,y), spots[i])
  await new Promise(r=>setTimeout(r,400))
  await page.screenshot({path:`shots/doc_p${i}.png`})
}
await browser.close()
