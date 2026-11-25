import http from 'node:http'
import fs from 'node:fs'

function loadMap(file, map) {
  const txt = fs.readFileSync(file, 'utf8')
  for (const line of txt.split('\n')) {
    if (!line) continue
    const i = line.indexOf('\t')
    if (i < 0) continue
    const id = line.slice(0, i)
    if (!map.has(id)) map.set(id, line.slice(i + 1).trim())
  }
}
const titles = new Map()
loadMap('subj_map.tsv', titles)
loadMap('anime_map.tsv', titles)

function hash(s) {
  let h = 2166136261
  for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 16777619) }
  return h >>> 0
}

function esc(s) {
  return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
}

function wrap(text, per) {
  const out = []
  let cur = ''
  for (const ch of text) {
    cur += ch
    if (cur.length >= per) { out.push(cur); cur = '' }
  }
  if (cur) out.push(cur)
  return out.slice(0, 5)
}

function poster(path) {
  const base = path.split('/').pop() || ''
  const id = base.split('_')[0] || base
  const h = hash(path)
  const hue = h % 360
  const hue2 = (hue + 42) % 360
  const title = titles.get(id) || ''
  const lines = wrap(title, 7)
  const fs0 = lines.length > 3 ? 40 : 46
  const startY = 500 - (lines.length - 1) * (fs0 * 0.72)
  const tspans = lines.map((l, i) =>
    `<tspan x="375" y="${startY + i * fs0 * 1.45}">${esc(l)}</tspan>`).join('')
  const r1 = 120 + (h % 90)
  const r2 = 60 + (h % 40)
  return `<svg xmlns="http://www.w3.org/2000/svg" width="750" height="1000" viewBox="0 0 750 1000">
<defs>
  <linearGradient id="g" x1="0" y1="0" x2="1" y2="1">
    <stop offset="0%" stop-color="hsl(${hue},58%,62%)"/>
    <stop offset="55%" stop-color="hsl(${hue2},52%,48%)"/>
    <stop offset="100%" stop-color="hsl(${(hue + 300) % 360},45%,38%)"/>
  </linearGradient>
  <radialGradient id="v" cx="50%" cy="42%" r="72%">
    <stop offset="0%" stop-color="#ffffff" stop-opacity="0.18"/>
    <stop offset="100%" stop-color="#000000" stop-opacity="0.28"/>
  </radialGradient>
</defs>
<rect width="750" height="1000" fill="url(#g)"/>
<circle cx="${600 - (h % 120)}" cy="${180 + (h % 90)}" r="${r1}" fill="#ffffff" opacity="0.10"/>
<circle cx="${120 + (h % 90)}" cy="${760 - (h % 110)}" r="${r2}" fill="#ffffff" opacity="0.08"/>
<rect width="750" height="1000" fill="url(#v)"/>
<text x="375" text-anchor="middle" font-family="Microsoft YaHei, PingFang SC, sans-serif"
      font-size="${fs0}" font-weight="700" fill="#ffffff" fill-opacity="0.95" letter-spacing="1">${tspans}</text>
<text x="375" y="905" text-anchor="middle" font-family="Microsoft YaHei, sans-serif"
      font-size="24" fill="#ffffff" fill-opacity="0.55" letter-spacing="6">动画之家</text>
</svg>`
}

const server = http.createServer((req, res) => {
  const p = decodeURIComponent(req.url.split('?')[0])
  res.writeHead(200, { 'Content-Type': 'image/svg+xml; charset=utf-8', 'Cache-Control': 'max-age=60' })
  res.end(poster(p))
})
server.listen(80, '127.0.0.1', () => console.log('cover server on 80'))
