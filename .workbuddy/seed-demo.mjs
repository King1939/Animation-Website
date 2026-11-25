import fs from 'node:fs'

const BASE = 'http://127.0.0.1:4173'
const token = fs.readFileSync('.token', 'utf8').trim().split('\n')[0]
const H = { 'Content-Type': 'application/json', token }

const rows = fs.readFileSync('tue.tsv', 'utf8').trim().split('\n').map(l => l.split('\t'))
const items = rows.map(r => ({ id: +r[0], name: r[1], cover: r[2], eps: +r[3] || 12 }))

async function post(path, body) {
  const res = await fetch(BASE + path, { method: 'POST', headers: H, body: JSON.stringify(body) })
  const t = await res.text()
  console.log(path, res.status, t.slice(0, 90))
}

// 追番：想看 / 在看 / 看过 / 搁置 / 丢弃
const statuses = ['doing', 'doing', 'collect', 'wish', 'wish', 'collect', 'hold', 'dropped']
for (let i = 0; i < statuses.length && i < items.length; i++) {
  await post('/api/collection/set', { subjectId: items[i].id, status: statuses[i] })
}

// 评论
const comments = [
  ['赛博朋克：边缘行者 2 的作画密度依旧惊人，第 3 集的追车段落镜头调度比第一季更克制。', 4.5],
  ['被放逐的作弊赋予魔术师——典型的爽番节奏，前两集铺垫略慢，第四集之后开始有意思。', 4.0],
  ['乱世千金倪亚的转生设定并不新，但人物塑造意外扎实，值得一追。', 4.0]
]
for (let i = 0; i < comments.length; i++) {
  await post('/api/comment/save', { subjectId: items[i].id, score: comments[i][1], content: comments[i][0] })
}

// 播放记录
for (let i = 0; i < 3; i++) {
  await post('/api/play-history/report', {
    subjectId: items[i].id,
    animeName: items[i].name,
    cover: items[i].cover,
    ruleId: 1,
    ruleName: '示例资源站',
    detailUrl: 'https://example.com/detail/' + items[i].id,
    episodeName: '第0' + (i + 3) + '集',
    episodeUrl: 'https://example.com/play/' + items[i].id + '-' + (i + 3),
    positionSeconds: 300 + i * 240,
    durationSeconds: 1440
  })
}

console.log('done')
