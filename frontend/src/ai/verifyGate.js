/**
 * 验收闸门（verify gate）——把「改完要自查」从提示词里的建议，变成代码里的硬流程。
 *
 * 为什么需要它：只靠提示词要求模型自查，模型经常直接跳过；
 * 更常见的是「一次只做一半需求就收尾」，而它自己觉得已经改好了。
 *
 * 这里的做法：
 *   1. 代码先把用户原话拆成编号需求（R1、R2…），一条都不许漏；
 *   2. 改完之后，代码强制追加一次验收请求，模型必须输出 <self_check> 自查表，
 *      每条需求标注 done / pending / ask；
 *   3. 代码不采信模型的口头声明，而是拿「暂存区里真实发生的改动」去对照：
 *      说 done 却没有任何改动落地、说了 pending、漏了需求、有改动没写进去却报全完成，
 *      一律打回重做，直到通过或次数用尽；
 *   4. 次数用尽仍不通过，就如实告诉用户「哪一条没做到、为什么」，绝不假装成功。
 *
 * 本文件是纯函数，不依赖 Vue / DOM，方便单独跑单测。
 */

/** 句子级切分：句号、问号、叹号、分号、换行 */
const SENTENCE_SPLIT = /[。！？!?；;\n]+/

/** 列表前缀：1. / 1、 / (1) / ① / - / 第1条 */
const LIST_PREFIX = /^\s*(?:[-*·•]|\(?\d{1,2}[.、)）]|[①②③④⑤⑥⑦⑧⑨⑩]|第[一二三四五六七八九十\d]+[、.条])\s*/

/** 承接词：拆句后残留的连接词 */
const CONNECTOR = /^(?:另外|还有|此外|然后|并且|同时|再有|其次|最后|而且|以及)[，,、]?\s*/

/** 常见「改动动作」词，用来判断一句话里是不是塞了好几件事 */
const ACTION_RE = /改成|换成|调成|调淡|调浅|调深|调亮|调暗|改为|变为|变成|放大|缩小|变大|变小|大一点|小一点|加粗|去掉|删掉|删除|新增|加上|添加|移动|挪到|调到|设置|做成|补上/g

/**
 * 从用户原话里拆出编号需求清单。
 * 拆得略细没关系：模型可以在一条自查里用 req="R1,R2" 合并多条。
 *
 * @param {string} text 用户原话
 * @param {number} max 最多拆几条，超出的合并到最后一条
 * @returns {Array<{id:string, text:string}>}
 */
export function splitRequirements(text, max = 6) {
    const raw = String(text || '').trim()
    if (!raw) return []

    const out = []
    const push = (piece) => {
        let v = String(piece || '')
            .replace(LIST_PREFIX, '')
            // 去掉「有几个问题：」「E2E-HALF：」这类引出语
            .replace(/^[^：:]{0,14}[：:]\s*/, '')
            .replace(CONNECTOR, '')
            .replace(/^[，,、\s]+/, '')
            .replace(/[，,、\s]+$/, '')
            .trim()
        if (v.length < 2) return
        if (out.some(x => x === v)) return
        out.push(v)
    }

    for (const line of raw.split(/\n+/)) {
        for (const sentence of line.split(SENTENCE_SPLIT)) {
            const s = sentence.trim()
            if (!s) continue
            // 只以冒号收尾的短句是引出语，本身不是需求
            if (/[：:]$/.test(s) && s.length <= 14) continue
            const actions = (s.match(ACTION_RE) || []).length
            // 一句话里有两个以上「改/换/加…」，说明是并列的多件事，按逗号拆开
            if (actions >= 2 && /[，,]/.test(s)) {
                s.split(/[，,]/).forEach(push)
            } else {
                push(s)
            }
        }
    }

    // 拆不出任何一条时，宁可整句交给模型，也不要把用户后半句话切掉
    if (!out.length) return [{id: 'R1', text: raw}]

    const capped = out.slice(0, max)
    if (out.length > max) capped[max - 1] += `；${out.slice(max).join('；')}`
    // 需求原文一条都不能截：模型看不到的部分，等于没要求过
    return capped.map((t, i) => ({id: `R${i + 1}`, text: t}))
}

/* ------------------------------------------------------------------ *
 * 解析模型的自查表
 * ------------------------------------------------------------------ */

const BLOCK_RE = /<self_check\b[^>]*>([\s\S]*?)<\/self_check>/i
const ITEM_RE = /<item\b([^>]*)>([\s\S]*?)<\/item>/gi
const ATTR_RE = /([\w-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')/g

function attrMap(attrText) {
    const map = {}
    ATTR_RE.lastIndex = 0
    let m
    while ((m = ATTR_RE.exec(attrText || ''))) {
        map[String(m[1]).toLowerCase()] = m[2] !== undefined ? m[2] : m[3]
    }
    return map
}

/** 模型写的中文/英文状态，统一成三种 */
export function normalizeStatus(value) {
    const s = String(value || '').trim().toLowerCase()
    if (!s) return 'pending'
    if (/^(done|ok|pass|success|yes|完成|已完成|好了|没问题|✓|✔)$/.test(s)) return 'done'
    if (/^(ask|question|blocked|confirm|待确认|需要确认|无法|疑问)$/.test(s)) return 'ask'
    if (/^(pending|todo|missing|partial|no|未完成|部分|没做|一半|还没|✗|✘)$/.test(s)) return 'pending'
    // 兜底：带「未/没/缺/部分/无法/待」字样的一律视为没做完
    if (/未|没|缺|部分|无法|待/.test(s)) return 'pending'
    if (/完成|好了|ok|done/.test(s)) return 'done'
    return 'pending'
}

function parseReqs(value) {
    return String(value || '')
        .toUpperCase()
        .split(/[,，、\s/]+/)
        .map(x => x.trim())
        .filter(x => /^R\d+$/.test(x))
}

/**
 * 解析模型回复里的自查表。容错：没有 <self_check> 外壳但写了 <item> 也认。
 * @returns {{found:boolean, items:Array<{reqs:string[], status:string, note:string}>, raw:string}}
 */
export function parseSelfCheck(text) {
    const raw = String(text || '')
    const block = raw.match(BLOCK_RE)
    const body = block ? block[1] : raw

    const items = []
    ITEM_RE.lastIndex = 0
    let m
    while ((m = ITEM_RE.exec(body))) {
        const attrs = attrMap(m[1])
        const note = String(attrs.note || m[2] || '')
            .replace(/<[^>]+>/g, ' ')
            .replace(/\s+/g, ' ')
            .trim()
        items.push({
            reqs: parseReqs(attrs.req || attrs.requirement || attrs.id),
            status: normalizeStatus(attrs.status || attrs.state || attrs.s),
            at: String(attrs.at || attrs.file || attrs.path || '').trim(),
            note: note.slice(0, 160)
        })
    }

    return {found: !!block || items.length > 0, items, raw: body}
}

/* ------------------------------------------------------------------ *
 * 判定：模型的自查表能不能放行
 * ------------------------------------------------------------------ */

/** 归一化模型写的路径，便于和暂存区对账 */
function normPath(p) {
    const s = String(p || '').trim().replace(/\\/g, '/')
    if (!s) return ''
    return s.startsWith('/') ? s : `/${s.replace(/^\.\//, '')}`
}

/**
 * 对照真实事实判定自查结果。
 *
 * @param {object} opts
 * @param {{found:boolean, items:Array}} opts.audit   模型的自查表
 * @param {Array<{id:string, text:string}>} opts.reqs 代码拆出的需求
 * @param {Array} opts.landed      本轮真正写进暂存区的改动
 * @param {Array} opts.unresolved  至今仍没写进去的失败改动
 * @returns {{ok:boolean, code:string, reason?:string, pending?:Array, asks?:Array, done?:Array}}
 */
export function judgeAudit({audit, reqs = [], landed = [], unresolved = []} = {}) {
    const items = (audit && audit.items) || []

    if (!audit || !audit.found || !items.length) {
        return {ok: false, code: 'NO_AUDIT', reason: '没有输出自查表'}
    }

    if (reqs.length) {
        const covered = new Set()
        for (const it of items) for (const r of it.reqs) covered.add(r)
        const missing = reqs.filter(r => !covered.has(r.id))
        if (missing.length) {
            return {
                ok: false,
                code: 'UNCOVERED',
                missing: missing.map(r => r.text),
                reason: `有 ${missing.length} 条需求没有出现在自查表里`
            }
        }
    }

    const pending = items.filter(i => i.status === 'pending')
    if (pending.length) {
        return {
            ok: false,
            code: 'PENDING',
            pending: pending.map(i => ({reqs: i.reqs, note: i.note})),
            reason: `自查里有 ${pending.length} 条还没做完`
        }
    }

    const asks = items.filter(i => i.status === 'ask')
    const done = items.filter(i => i.status === 'done')

    if (!landed.length && done.length) {
        return {
            ok: false,
            code: 'NO_CHANGE',
            reason: '自查填了「已完成」，但代码里一个改动都没有真正写进去'
        }
    }

    // 模型自报「这条改在某个页面」时，去暂存区核对：那个页面本轮确实改了才算数（支持简写如 SideBar.vue）
    const bogus = done.filter(i => {
        if (!i.at) return false
        const at = normPath(i.at)
        return !landed.some(l => {
            const lp = normPath(l.path)
            return lp === at || lp.endsWith(at) || at.endsWith(lp)
        })
    })
    if (bogus.length) {
        return {
            ok: false,
            code: 'FALSE_EVIDENCE',
            reason: '自查里有条目说改在某个页面，但那个页面本轮没有任何改动',
            pending: bogus.map(i => ({reqs: i.reqs, note: i.note || '这个页面本轮没有改动'}))
        }
    }

    if (unresolved.length && !pending.length && !asks.length) {
        return {
            ok: false,
            code: 'HIDDEN_FAILURE',
            reason: `有 ${unresolved.length} 处改动没有写进去，自查却报全部完成`
        }
    }

    return {ok: true, code: 'PASS', asks, done, total: items.length}
}

/* ------------------------------------------------------------------ *
 * 验收提示词
 * ------------------------------------------------------------------ */

function describeLanded(landed) {
    if (!landed.length) return '- （没有任何改动落地）'
    return landed.map(l => {
        const how = l.kind === 'write' ? '整份重写' : '局部替换'
        const delta = Number.isFinite(l.added) ? `，${l.added >= 0 ? '多' : '少'} ${Math.abs(l.added)} 字符` : ''
        return `- ${l.path}：${how}${delta}`
    }).join('\n')
}

function describeUnresolved(unresolved) {
    if (!unresolved.length) return '- （没有失败的改动）'
    return unresolved.map(u => {
        let text = `- ${u.path || '目标位置'}：${u.reason || '没有写进去'}`
        if (u.detail) text += `（${u.detail}）`
        return text
    }).join('\n')
}

/**
 * 生成「验收」指令：附上需求清单 + 真实改动事实 + 强制输出格式。
 */
export function buildVerifyPrompt({request = '', reqs = [], landed = [], unresolved = [], attempt = 1, previous = null} = {}) {
    const lines = []

    if (previous && previous.reason) {
        lines.push(`【系统验收 · 第 ${attempt} 次 · 上一版被打回】`)
        lines.push(`打回原因：${previous.reason}。`)
        if (previous.code === 'NO_AUDIT') {
            lines.push('这次必须带上 <self_check> 自查表，否则不算完成。')
        } else if (previous.code === 'UNCOVERED') {
            lines.push(`漏掉的需求：${(previous.missing || []).join('；')}。每一条都要单独占一行。`)
        } else {
            lines.push('这次必须真的动手补上，不要原样重复上一次的回答。')
        }
    } else {
        lines.push('【系统验收 · 必须执行】')
    }

    lines.push('')
    lines.push(`用户这次的原话：「${String(request || '').trim() || '（未提供）'}」`)
    if (reqs.length) {
        lines.push('')
        lines.push(`系统从中拆出 ${reqs.length} 条需求，每一条都要有明确结果：`)
        for (const r of reqs) lines.push(`[${r.id}] ${r.text}`)
    }
    lines.push('')
    lines.push('代码里实际发生的事（系统从暂存区读到的，不是引用你的说法）：')
    lines.push('已落地：')
    lines.push(describeLanded(landed))
    lines.push('没写进去：')
    lines.push(describeUnresolved(unresolved))
    lines.push('')
    lines.push('现在逐条自查：这条需求的效果，是否真的已经写进代码。然后按下面格式输出：')
    lines.push('')
    lines.push('<self_check>')
    lines.push('<item req="R1" status="done" at="/src/views/HomeView.vue">这条具体改成了什么</item>')
    lines.push('<item req="R2" status="pending">还差什么</item>')
    lines.push('</self_check>')
    lines.push('')
    lines.push('status 只能是 done / pending / ask：')
    lines.push('- done：效果确实已经写进代码，不是「顺手改到相关的地方」；')
    lines.push('- pending：没做、只做了一半、或者你自己也不确定；')
    lines.push('- ask：必须先问用户才能继续。')
    lines.push('')
    lines.push('硬性规则：')
    lines.push('1) 只要出现 pending，就必须在同一轮里继续用 <replace_file> 或 <write_file> 把缺的补上，然后重新输出完整自查表；只解释不动手不算完成。')
    lines.push('2) 每条需求一行，req 必须写全；一处改动同时满足多条就写 req="R1,R2"。')
    lines.push('3) 写 done 时必须用 at 指出这一轮真正改动的文件。系统会拿它跟暂存区核对，对不上直接打回。')
    lines.push('4) 声称 done 却没有对应改动，系统会直接打回，这一轮不算完成。')
    lines.push('5) 确实做不到，就如实写 pending 或 ask 并说明原因，绝对不许谎报 done。')
    lines.push('6) 全部 done 之前，不要说「已经改好了」。')

    return lines.join('\n')
}

/** 把自查备注洗成能直接给用户看的一句话（去掉路径与文件名） */
export function plainNote(note) {
    let s = String(note || '')
        .replace(/```[\s\S]*?```/g, '')
        .replace(/\/src\/[\w./-]+/g, '相关页面')
        .replace(/[\w-]+\.(vue|js|css)\b/g, '页面文件')
        .replace(/<[^>]+>/g, ' ')
        .replace(/\s+/g, ' ')
        .trim()
    if (!s) return '这一条还没做到'
    // 只做兜底的长度保护：太短会把「为什么没做到」的说明掐掉，
    // 用户看到的就是「说到一半变成省略号」
    if (s.length > 400) s = `${s.slice(0, 400)}…`
    return s
}
