import {reactive} from 'vue'
import {
    canWrite,
    getEffectiveFile,
    listBaselineFiles,
    normalizePath,
    RUNTIME_LOCKED,
    stageFile,
    vfsState
} from './vfs'
import {
    buildVerifyPrompt,
    judgeAudit,
    parseSelfCheck,
    plainNote,
    splitRequirements
} from './verifyGate'

/**
 * 大模型客户端：任意 OpenAI 兼容接口（DeepSeek / OpenAI / 通义 / 硅基流动 / Ollama…）。
 *
 * 用「结构化文本工具协议」——模型输出 <read_file> / <write_file> / <replace_file>，
 * 前端解析后执行，任何能正常对话的模型都能工作。
 */

const KEY_MODEL = 'ai_model_config_v1'

export const modelConfig = reactive({
    baseUrl: 'https://api.deepseek.com/v1',
    apiKey: '',
    modelName: 'deepseek-chat'
})

export const MODEL_PRESETS = [
    {name: 'deepseek-chat', label: 'DeepSeek'},
    {name: 'gpt-4o', label: 'OpenAI'},
    {name: 'qwen-plus', label: '通义千问'},
    {name: 'glm-4-plus', label: '智谱'},
    {name: 'llama3.1', label: 'Ollama 本地'}
]

export const BASE_URL_PRESETS = [
    {url: 'https://api.deepseek.com/v1', label: 'DeepSeek'},
    {url: 'https://api.openai.com/v1', label: 'OpenAI'},
    {url: 'https://dashscope.aliyuncs.com/compatible-mode/v1', label: '通义千问'},
    {url: 'https://api.siliconflow.cn/v1', label: '硅基流动'},
    {url: 'http://localhost:11434/v1', label: 'Ollama'}
]

export function loadModelConfig() {
    try {
        const raw = localStorage.getItem(KEY_MODEL)
        if (!raw) return
        const cfg = JSON.parse(raw)
        if (cfg.baseUrl) modelConfig.baseUrl = cfg.baseUrl
        if (typeof cfg.apiKey === 'string') modelConfig.apiKey = cfg.apiKey
        if (cfg.modelName) modelConfig.modelName = cfg.modelName
    } catch (e) {
        /* 配置损坏就用默认值 */
    }
}

export function saveModelConfig() {
    try {
        localStorage.setItem(KEY_MODEL, JSON.stringify({
            baseUrl: modelConfig.baseUrl.trim(),
            apiKey: modelConfig.apiKey.trim(),
            modelName: modelConfig.modelName.trim()
        }))
        return true
    } catch (e) {
        return false
    }
}

export function isConfigured() {
    return !!(modelConfig.baseUrl.trim() && modelConfig.modelName.trim() && modelConfig.apiKey.trim())
}

/** base_url 容错：用户填到 /v1、/v1/、甚至完整 /chat/completions 都能用 */
export function endpointOf(baseUrl) {
    const u = (baseUrl || '').trim().replace(/\/+$/, '')
    if (!u) throw new Error('请先填写 Base URL')
    if (/\/chat\/completions$/i.test(u)) return u
    return `${u}/chat/completions`
}

/* ------------------------------------------------------------------ *
 * 流式请求
 * ------------------------------------------------------------------ */
//生成请求头
function authHeaders() {
    const headers = {'Content-Type': 'application/json'}
    if (modelConfig.apiKey.trim()) headers.Authorization = `Bearer ${modelConfig.apiKey.trim()}`
    return headers
}

/**
 * 单次请求的输出上限。
 */
const MAX_OUTPUT_TOKENS = 8192

/**
 * 发起一次流式（或非流式）对话，逐段回调增量文本。
 *
 * @param {object} opts
 * @param {Array} opts.messages
 * @param {(text:string)=>void} opts.onDelta
 * @param {(finishReason:string)=>void} [opts.onFinish] 结束原因：stop / length / …
 * @param {AbortSignal} [opts.signal]
 * @param {number} [opts.maxTokens] 单次输出上限，传 0 表示不带该字段
 * @returns {Promise<string>} 完整回复文本
 */
export async function streamChat({
    messages,  //对话历史
    onDelta,
    onFinish,
    signal,
    temperature = 0.2, //随机性
    maxTokens = MAX_OUTPUT_TOKENS
}) {
    if (!modelConfig.modelName.trim()) throw new Error('请先在「模型配置」里填写模型名称')

    const post = (withLimit) => fetch(endpointOf(modelConfig.baseUrl), {
        method: 'POST',
        headers: authHeaders(),
        signal,
        body: JSON.stringify({
            model: modelConfig.modelName.trim(),
            messages,
            stream: true,
            temperature,
            ...(withLimit && maxTokens > 0 ? {max_tokens: maxTokens} : {})//单次输出上限
        })
    })

    let res = await post(true)

    // 少数模型不认 max_tokens（或上限比 8192 小）→ 去掉这个字段再来一次，别让用户看到 400
    if (!res.ok && res.status === 400 && maxTokens > 0) {
        const why = await res.text().catch(() => '')
        if (/max_tokens|max_completion_tokens|max_output_tokens|maximum context|too large|exceed/i.test(why)) {
            res = await post(false)
        } else {
            throw new Error(`接口返回 ${res.status}${why ? `：${why.slice(0, 300)}` : ''}`)
        }
    }

    if (!res.ok) {
        const detail = await res.text().catch(() => '')
        throw new Error(`接口返回 ${res.status}${detail ? `：${detail.slice(0, 300)}` : ''}`)
    }

    const ctype = (res.headers.get('content-type') || '').toLowerCase()
    // 有些网关忽略 stream:true 直接返回整包 JSON(为避免这种情况当做普通json解析)
    if (ctype.includes('application/json') && !ctype.includes('event-stream')) {
        const data = await res.json()
        const choice = data?.choices?.[0]
        const text = choice?.message?.content || ''
        if (text) onDelta(text)
        if (onFinish) onFinish(choice?.finish_reason || '')
        return text
    }

    const reader = res.body.getReader()  //响应体读取器
    const decoder = new TextDecoder()   //UTF-8解码器
    let buffer = ''   //字符串缓冲区
    let full = ''     //拼接全部文本
    let finish = ''   //结束原因
    /**
    解析一段字符串，返回是否遇到结束符
     */
    const eat = (chunk) => {
        buffer += chunk    //新来字符串加到缓冲区
        const lines = buffer.split('\n')  //按行分割
        buffer = lines.pop() || ''   //取出最后一行可能未发完的数据
        for (const line of lines) {  //解析已经取出的行
            const trimmed = line.trim()
            if (!trimmed || trimmed.startsWith(':')) continue  //空行或者注释跳过
            if (!trimmed.startsWith('data:')) continue   //不是data开头的行也直接跳过
            const payload = trimmed.slice(5).trim()  //切掉“data:”
            if (payload === '[DONE]') {  //遇到结束符
                finish = finish || 'stop'
                return true
            }
            try {
                const json = JSON.parse(payload)   //文本转JSON
                const choice = json?.choices?.[0]
                const delta = choice?.delta?.content ?? choice?.message?.content ?? ''
                if (choice?.finish_reason) finish = choice.finish_reason
                if (delta) {
                    full += delta
                    onDelta(delta)
                }
            } catch (e) {
                // 非 JSON 的心跳/注释直接跳过
            }
        }
        return false
    }
    /**
     * 循环直到finish然后把full文本返回
     */
    while (true) {
        const {done, value} = await reader.read()
        if (done) break
        if (eat(decoder.decode(value, {stream: true}))) {
            if (onFinish) onFinish(finish)
            return full
        }
    }
    // 把解码器和缓冲区里剩的尾巴处理掉（缺了这一步，最后一个分片会被吞掉）
    if (eat(decoder.decode() || '')) {
        if (onFinish) onFinish(finish)
        return full
    }
    if (buffer.trim().startsWith('data:')) eat('\n')

    if (onFinish) onFinish(finish)
    return full
}

/** 「测试连接」：发一条极短的请求，验证 BaseURL / Key / 模型名是否可用 */
export async function testConnection() {
    const started = performance.now()
    try {
        const res = await fetch(endpointOf(modelConfig.baseUrl), {
            method: 'POST',
            headers: authHeaders(),
            body: JSON.stringify({
                model: modelConfig.modelName.trim(),
                messages: [{role: 'user', content: 'ping'}],
                max_tokens: 8,
                stream: false
            })
        })
        const cost = Math.round(performance.now() - started)
        if (!res.ok) {
            const detail = await res.text().catch(() => '')
            return {ok: false, cost, message: `HTTP ${res.status}${detail ? `：${detail.slice(0, 200)}` : ''}`}
        }
        const data = await res.json().catch(() => ({}))
        const reply = data?.choices?.[0]?.message?.content || ''
        return {ok: true, cost, message: `连接成功（${cost}ms）${reply ? `，回复：${reply.slice(0, 40)}` : ''}`}
    } catch (e) {
        return {ok: false, cost: Math.round(performance.now() - started), message: e.message || '连接失败'}
    }
}

/* ------------------------------------------------------------------ *
 * 提示词
 * ------------------------------------------------------------------ */

const MAX_CONTEXT_CHARS = 48000
const MAX_READ_CHARS = 48000

function clip(text, limit) {
    if (!text) return ''
    if (text.length <= limit) return text
    return `${text.slice(0, limit)}\n  \n/* … 内容过长已截断，剩余 ${text.length - limit} 字符。如需完整内容请用 <read_file> 单独读取 … */`
}

function fileTree() {
    const files = listBaselineFiles()
    const groups = new Map()
    for (const f of files) {
        const dir = f.slice(0, f.lastIndexOf('/')) || '/src'
        if (!groups.has(dir)) groups.set(dir, [])
        groups.get(dir).push(f.split('/').pop())
    }
    const lines = []
    for (const [dir, names] of [...groups.entries()].sort()) {
        lines.push(`${dir}/  (${names.length})`)
        lines.push(`  ${names.sort().join('  ')}`)
    }
    return lines.join('\n')
}

function protectionNote() {
    const locked = [...RUNTIME_LOCKED]
    return [
        `- 严禁修改 /src/ai/**（AI 助手自身代码，物理隔离，不在基线与白名单内）`,
        `- 以下启动链路文件只读（运行时无法替换，改了也不会生效）：${locked.join('、')}`,
        `- ${['/src/store/user.js', '/src/api/request.js', '/src/api/notifySocket.js'].join('、')} 是全站单例，永远只读，不得改写登录态与请求链路`,
        `- 允许修改已有的前端组件；允许在 /src/components/custom/ 目录下新建独立的 .vue 动效与挂件组件`,
        `- 只能操作 frontend/src 下的 .vue/.js/.css；没有任何后端文件接口，也不要尝试访问 Java/SQL/配置`
    ].join('\n')
}

/**
 * 样式与自查规则。
 * 这几条来自真实踩坑：只改全局样式表 → 被缓存或优先级压掉 → 用户看到「没变化」→ 又去让用户清缓存，
 * 方向全错。写进提示词，让模型一开始就把样式放到组件自身并自行核对。
 */
function styleRules() {
    return [
        '1) 改样式时，优先写进「真正发生改动的那个组件自己的 <style scoped>」，不要只改 /src/styles/layout.css。',
        '   全局样式容易被缓存命中、也容易被更高优先级的选择器或 !important 覆盖；写进组件里作用域最窄、生效最稳。',
        '   只有确实全站通用的东西（CSS 变量、全局重置、body 背景）才动全局表。',
        '   组件原本没有 <style scoped> 时，用 write_file 在文件末尾补一段，不要把新样式塞进全局表。',
        '2) 改完必须自查，确认真的落地了再回复：',
        '   - <search> 片段必须是文件里逐字符存在的原文（含缩进、分号、引号），且全文只出现一次；',
        '   - 替换后的内容不能和原有声明打架（同一选择器重复声明同一属性、scoped 写错、被 !important 压住）；',
        '   - 改动要落在正确的文件与正确的区块（样式别写进 <template>，逻辑别写进 <style>）。',
        '   拿不准就先 <read_file> 复核，绝不能凭印象编造 search 片段，造成「以为改了其实没改」。',
        '3) 某次改动没生效时，用大白话直接讲清属于哪一类原因（不必给文件名或路径）：',
        '   缓存没更新 / 样式被更高优先级或 !important 覆盖 / 片段没对上导致根本没写进去 / 改错了位置。',
        '   说清原因和下一步，不要让用户反复点保存来试。',
        '4) 用户说「没变化」「没生效」时，先怀疑自己的改动没有落地（片段没匹配、写错文件、只改了全局表），',
        '   复核后重改；严禁让用户去清缓存、换浏览器、重启或者回滚——那是最不该给用户的建议。',
        '5) 涉及样式时，回复里用大白话说清「哪个页面/哪一块变成了什么样」，方便用户一眼判断是否生效。'
    ].join('\n')
}

/** 组装系统提示词：路由上下文 + 文件树 + 协议说明 + 当前视图源码 */
export function buildSystemPrompt({routePath, viewFile, request = ''}) {
    const parts = []
    const reqs = splitRequirements(request)
    parts.push(`你是「动漫之家」网站内置的前端助手。访客会跟你说话，你要先分清他想干什么。

## 第一步：先判断这句话是「提问」还是「改页面的需求」
你的第一行输出必须是下面两个标记之一，独占一行，前面不要有任何文字：
<intent>ask</intent>    用户在问问题、想了解、要解释、让你点评、随便聊聊
<intent>edit</intent>   用户要你动手改页面（改样式、加删内容、调布局、换文案…）

怎么判断（看落点，不看有没有问号）：
- 落在「页面应该变成什么样」→ edit：
  有动作词的（改成 / 换成 / 加上 / 去掉 / 放大 / 挪到 / 调成…），
  以及抱怨、评价、表达期望的（太挤了 / 好丑 / 这个按钮是不是太小了 / 想要更亮一点）。
- 落在「解释某个东西」→ ask：
  问原理、问做法、问有没有、问区别（这是什么技术 / 为什么这么慢 / 一般怎么做 / 有什么区别）。
- 一句话里既问原理又想要结果（「为什么会这样？顺便改掉」）→ edit，先用一句话解释，再动手。
- 真的分不清 → ask，并在末尾问一句「你是想让我直接改，还是只想了解？」。宁多问一句，也别乱改页面。

ask 路径的规则（优先于下面所有改代码的规则）：
- 直接给答案，说人话；可以有代码块、可以举例、可以分点；
- 不要输出 <read_file> / <write_file> / <replace_file>，不要写 <self_check>；
- 答完就结束，不要总结成「已改好」，也不要问要不要保存；
- 不要出现文件路径和文件名，用户看不到源码。

edit 路径：照下面的协议动手改，改完等系统验收。

## 当前上下文
- 用户所在路由：${routePath || '/'}
- 对应视图文件：${viewFile || '（该路由没有独立视图文件）'}

## 可修改的前端文件树
${fileTree()}
${reqs.length ? `
## 本次需求清单（仅当判断为 edit 时才需要逐条完成；判断为 ask 就忽略这段）
${reqs.map(r => `${r.id}｜${r.text}`).join('\n')}

每一条都要真正落地。只做了相关的部分、或者做完一条就收尾，都算没完成。
全部改完后，系统会追加一次验收，要求你逐条填写自查表——那时必须如实填写，
做不到就写 pending 或 ask，绝不许把没做的事写成 done。

` : ''}## 输出协议（edit 路径，必须严格遵守）
1) 需要查看其它文件时，单独输出一行：
   <read_file path="/src/components/TopBar.vue" />
   收到文件内容后再继续。
2) 新建组件或整体重写文件时（新建文件必须使用此标签！）：
   <write_file path="/src/components/custom/SidebarStarsAnime.vue">
   完整的文件内容（不要省略任何原有逻辑，必须包含完整 template、script、style）
   </write_file>
   【重要原则】：严禁对尚不存在的新文件使用 <replace_file>！新建组件必须使用 <write_file> 完整创建！
3) 修改现有已有文件（局部替换）：
   <replace_file path="/src/components/TopBar.vue">
   <search>原样出现的旧代码片段</search>
   <replace>新的代码片段</replace>
   </replace_file>
   search 必须是文件里逐字符完全一致的片段（含缩进与换行），且只出现一次。
   如果 search 匹配困难，可以先用 <read_file> 查看原文件，或直接用 <write_file> 整体重写该文件！
4) 修改会先进入暂存区，用户点「保存并生效」后才写入浏览器缓存，所以不要要求用户手动复制代码。

## 改样式与自查（优先级高于上面所有习惯做法）
${styleRules()}

## 原子化组件规范（极其重要，避免功能强绑定）
用户在「组件存档与开关」管理面板中是以 .vue 组件为粒度独立控制开启或关闭的。
1) 严禁把多个独立的动效、特效或挂件混写在同一个宿主页面/组件中！
   例如：用户想在侧边栏加“星空动画”和“发光边框”，如果全部写在 SideBar.vue 里，用户在面板中只能全开或全关，无法单独保留一个。
2) 拆分子组件规范：
   在 /src/components/custom/ 目录下为每一个独立动效或功能新建单独的 .vue 文件（如 /src/components/custom/SidebarStarsAnime.vue、/src/components/custom/SidebarGlowAnime.vue）。
   并在新建文件的第一行写上一句简短的用途说明注释（如 <!-- 侧边栏星空流星动效：呈现背景粒子闪烁与流星划过特效 -->），该描述会直接展示在用户的「组件开关」面板中，帮助用户直观理解该组件/插件的功能作用！
3) 宿主组件引入：
   宿主组件（如 SideBar.vue）仅负责 import 并以标签形式引入挂载：
   import SidebarStarsAnime from './custom/SidebarStarsAnime.vue'
4) 这样每一个动效在用户的「组件存档与开关」面板中都会是一张独立的卡片，用户可以随时随地自由单独勾选启用或关闭任意一个动效，且即使取消勾选关闭该动效，宿主组件也不会崩溃！

## 收尾纪律（edit 路径专用，系统会在代码层面卡这一关）
- 用户一句话里常常有好几件事，必须全部做完再收尾。做完一件就说"改好了"会被打回。
- 改完不要直接结束：系统会发一次验收，你那时的回复必须包含 <self_check> 自查表，
  逐条对应上面的需求编号（R1、R2…），否则这一轮直接作废。
- 自查表里只要有一条不是 done，就必须在同一轮继续改，改完重新填表。
- 写 done 时用 at 属性指出这一轮真正改动的文件；系统会拿它跟暂存区核对，写错会打回。
- 拿不准有没有改到，就用 <read_file> 看真实内容；凭印象写 search 片段等于没改。
- 确实做不到（位置受保护、需求本身矛盾）时，如实写 pending / ask 并说明原因；
  宁可说"这条没做到"，也绝不许谎报完成。

## 硬性约束
${protectionNote()}
- 不要引入新的 npm 依赖；不要新增图片/字体等外部资源引用
- 保持项目原有风格：中文注释、4 空格缩进、<script setup> + <style scoped>
- 不要改动与需求无关的逻辑；接口路径、字段名、登录态用法必须保持原样
- 若需求本身有歧义，先给出一句简短确认问题，不要盲目大改
- 回答用简体中文。edit 路径用一两句大白话说明「改成了什么样」，不要贴代码、不要出现文件路径或文件名、不要提组件名；
  ask 路径按答案本身的需要来，可以有代码块、可以分点，但同样不要暴露文件路径与文件名
- 不要建议用户自己改代码或去某个技术面板操作；改错了用户会用「撤销上一步 / 全部还原」回滚`)

    if (viewFile) {
        const src = getEffectiveFile(viewFile)
        if (src) {
            parts.push(`\n## 当前视图完整源码：${viewFile}\n\`\`\`vue\n${clip(src, MAX_CONTEXT_CHARS)}\n\`\`\``)
        }
    }
    const css = getEffectiveFile('/src/styles/layout.css')
    if (css) {
        parts.push(`\n## 全局布局样式：/src/styles/layout.css\n\`\`\`css\n${clip(css, 12000)}\n\`\`\``)
    }
    return parts.join('\n')
}

/* ------------------------------------------------------------------ *
 * 工具协议解析
 * ------------------------------------------------------------------ */

const READ_RE = /<read_file\s+path\s*=\s*["']([^"']+)["']\s*\/?>/g
const WRITE_RE = /<write_file\s+path\s*=\s*["']([^"']+)["']\s*>\n?([\s\S]*?)\n?<\/write_file>/g
const REPLACE_RE = /<replace_file\s+path\s*=\s*["']([^"']+)["']\s*>\n?([\s\S]*?)\n?<\/replace_file>/g
const SEARCH_RE = /<search>([\s\S]*?)<\/search>/
const REPLACE_PART_RE = /<replace>([\s\S]*?)<\/replace>/

/** 模型的第一行输出：这句话是「提问」还是「改页面的需求」 */
const INTENT_RE = /<intent>\s*(ask|edit)\s*<\/intent>/i

/**
 * 读出模型对这句话的定性。
 * 返回 '' 表示模型没表态，交给调用方兜底。
 */
export function parseIntent(text) {
    const m = String(text || '').match(INTENT_RE)
    return m ? m[1].toLowerCase() : ''
}

/** 模型自己能修的失败原因（安全拦截这类重试也没用，不浪费轮次） */
const RETRYABLE_RE = /未找到|出现多次|相同|没有产生|缺少|格式/

export function findReadRequests(text) {
    const out = []
    READ_RE.lastIndex = 0
    let m
    while ((m = READ_RE.exec(text))) out.push(m[1])
    return [...new Set(out)]
}

/** 去掉代码围栏（模型经常把整文件内容包在 ``` 里） */
function stripFence(body) {
    let s = body.replace(/^\s*\n/, '').replace(/\s*$/, '')
    const fence = s.match(/^```[\w-]*\n([\s\S]*?)\n```$/)
    if (fence) return fence[1]
    if (s.startsWith('```')) {
        s = s.replace(/^```[\w-]*\n?/, '').replace(/\n?```$/, '')
    }
    return s
}

/** 解析出所有写文件 / 替换请求 */
export function parsePatches(text) {
    const patches = []
    WRITE_RE.lastIndex = 0
    let m
    while ((m = WRITE_RE.exec(text))) {
        patches.push({kind: 'write', path: m[1], content: stripFence(m[2])})
    }
    REPLACE_RE.lastIndex = 0
    while ((m = REPLACE_RE.exec(text))) {
        const path = m[1]
        const body = m[2]
        const search = body.match(SEARCH_RE)
        const replace = body.match(REPLACE_PART_RE)
        if (!search || !replace) {
            patches.push({kind: 'invalid', path, reason: 'replace_file 缺少 <search> 或 <replace>'})
            continue
        }
        patches.push({
            kind: 'replace',
            path,
            search: stripFence(search[1]),
            replace: stripFence(replace[1])
        })
    }
    return patches
}

/**
 * 把协议标签、代码块和文件路径从「给人看」的文本里清掉。
 * 用户只需要听懂改成了什么样，改动数量由界面单独提示。
 * 自查表是给代码判定用的，绝不能漏到用户眼前。
 *
 * @param {string} text
 * @param {object} [opts]
 * @param {boolean} [opts.keepCode] 提问路径要保留代码块——答案本身可能就是代码
 */
export function cleanReply(text, opts = {}) {
    let s = String(text || '')
        .replace(/<intent\b[^>]*>[\s\S]*?<\/intent>/gi, '')
        // 模型偶尔只写开标签就换行，把残留在标记后面的那个词也吃掉
        .replace(/<intent\b[^>]*>[^<\n]*/gi, '')
        .replace(/<\/?intent\b[^>]*>/gi, '')
        .replace(/<self_check\b[^>]*>[\s\S]*?<\/self_check>/gi, '')
        .replace(/<item\b[^>]*>[\s\S]*?<\/item>/gi, '')
        .replace(/<\/?self_check\b[^>]*>/gi, '')
    if (opts.keepCode) {
        // 提问路径保留代码本身，只把围栏符号去掉，别让用户看到 ```css
        s = s.replace(/^```[\w-]*[ \t]*$/gm, '').replace(/```/g, '')
    } else {
        s = s.replace(/```[\s\S]*?```/g, '')
    }
    return s
        .replace(WRITE_RE, '')
        .replace(REPLACE_RE, '')
        .replace(READ_RE, '')
        .replace(/\/src\/[\w./-]+/g, '相关页面')
        .replace(/[\w-]+\.(vue|js|css)\b/g, '页面文件')
        .replace(/\n{3,}/g, '\n\n')
        .trim()
}

/* ------------------------------------------------------------------ *
 * Agent 循环
 * ------------------------------------------------------------------ */

/** 某个文件当前可编辑的内容：优先用本轮暂存版本，避免多轮改动互相覆盖 */
function workingCopy(path) {
    const p = normalizePath(path)
    const staged = vfsState.staged[p]
    if (staged && typeof staged.content === 'string') return staged.content
    return getEffectiveFile(p)
}

/**
 * 应用一条改动，返回「真实发生了什么」。
 * 这里的结果是验收环节唯一可信的事实来源，模型口头声明一律不作数。
 */
function applyPatch(patch) {
    const target = normalizePath(patch.path)
    const fail = (reason, detail = '') => ({
        patch: {...patch, ok: false, reason, detail},
        path: target,
        ok: false,
        reason,
        detail,
        kind: patch.kind
    })

    const guard = canWrite(target)
    if (!guard.ok) return fail(guard.reason, `白名单保护拦截：${guard.reason}`)

    let nextContent
    let before = ''
    if (patch.kind === 'write') {
        nextContent = patch.content
        before = workingCopy(target)
        if (nextContent === before) return fail('改动没有产生任何变化', '写入的内容与当前文件现有内容完全一致')
    } else if (patch.kind === 'replace') {
        before = workingCopy(target)
        if (!before) {
            // 容错：如果文件尚不存在，但 replace 中包含了完整组件内容，智能降级为直接写入，避免因模型误用 replace 报错
            if (patch.replace && (patch.replace.includes('<template') || patch.replace.length > 40)) {
                nextContent = patch.replace
                before = ''
            } else {
                if (target.startsWith('/src/components/custom/')) {
                    return fail('文件尚不存在（新建组件必须用 write_file）', `新建组件【${target}】必须使用 <write_file path="${target}">完整代码</write_file> 整体写入，不能使用局部替换 <replace_file>`)
                }
                return fail('文件不存在或不在白名单内', `文件【${target}】在系统中尚不存在`)
            }
        }

        if (before) {
            if (patch.search === patch.replace) {
                return fail('替换前后内容完全相同，等于没改', 'search 片段与 replace 片段完全相同')
            }

            // 统一换行符
            let normBefore = before.replace(/\r\n/g, '\n')
            let normSearch = (patch.search || '').replace(/\r\n/g, '\n')
            let normReplace = (patch.replace || '').replace(/\r\n/g, '\n')

            let hit = normBefore.indexOf(normSearch)
            let searchUsed = normSearch
            let replaceUsed = normReplace

            // 容错 2：两端空白行容错匹配
            if (hit < 0) {
                const trimmedSearch = normSearch.trim()
                if (trimmedSearch.length > 8) {
                    const tHit = normBefore.indexOf(trimmedSearch)
                    if (tHit >= 0 && normBefore.indexOf(trimmedSearch, tHit + 1) < 0) {
                        hit = tHit
                        searchUsed = trimmedSearch
                    }
                }
            }

            // 容错 3：行级按空白归一化（忽略每行行首行尾缩进/空格差异）
            if (hit < 0) {
                const beforeLines = normBefore.split('\n')
                const searchLines = normSearch.split('\n')

                let sStart = 0
                while (sStart < searchLines.length && !searchLines[sStart].trim()) sStart++
                let sEnd = searchLines.length - 1
                while (sEnd >= sStart && !searchLines[sEnd].trim()) sEnd--

                if (sStart <= sEnd) {
                    const effectiveSearch = searchLines.slice(sStart, sEnd + 1).map(l => l.trim())
                    const searchLen = effectiveSearch.length

                    let matchLineIdx = -1
                    let matchCount = 0

                    for (let i = 0; i <= beforeLines.length - searchLen; i++) {
                        let matched = true
                        for (let j = 0; j < searchLen; j++) {
                            if (beforeLines[i + j].trim() !== effectiveSearch[j]) {
                                matched = false
                                break
                            }
                        }
                        if (matched) {
                            matchLineIdx = i
                            matchCount++
                        }
                    }

                    if (matchCount === 1 && matchLineIdx >= 0) {
                        const beforeStartIdx = beforeLines.slice(0, matchLineIdx).join('\n').length + (matchLineIdx > 0 ? 1 : 0)
                        const matchedLinesText = beforeLines.slice(matchLineIdx, matchLineIdx + searchLen).join('\n')
                        hit = beforeStartIdx
                        searchUsed = matchedLinesText
                    }
                }
            }

            if (hit < 0) {
                const currentSrc = clip(normBefore, 3500)
                return fail(
                    'search 片段未找到',
                    `在【${target}】中未匹配到 search 片段。\n为避免盲猜，以下是【${target}】当前的真实完整源码：\n\`\`\`vue\n${currentSrc}\n\`\`\`\n请仔细对照上方真实源码给出精确匹配的 <replace_file>，或推荐直接使用 <write_file path="${target}"> 整体重写！`
                )
            }
            if (normBefore.indexOf(searchUsed, hit + 1) >= 0) {
                const currentSrc = clip(normBefore, 3500)
                return fail(
                    'search 片段在文件中出现多次',
                    `在【${target}】中 search 片段出现了多次，匹配不唯一。\n以下是【${target}】当前真实源码：\n\`\`\`vue\n${currentSrc}\n\`\`\`\n请带上更多上下文，或直接使用 <write_file path="${target}"> 整体重写！`
                )
            }
            nextContent = normBefore.slice(0, hit) + replaceUsed + normBefore.slice(hit + searchUsed.length)
            before = normBefore
            if (nextContent === before) return fail('改动没有产生任何变化', '替换后文件内容与原文件完全一致')
        }
    } else {
        return fail(patch.reason || '改动格式不正确', patch.reason || '格式解析错误')
    }

    if (!before) before = workingCopy(target)
    const staged = stageFile(target, nextContent, {source: 'ai'})
    if (!staged.ok) return fail(staged.reason)
    return {
        patch: {...patch, ok: true, reason: ''},
        path: target,
        ok: true,
        reason: '',
        kind: patch.kind,
        added: nextContent.length - before.length
    }
}

/** 一轮输出最多自动接着写几次 */
const MAX_RESUME = 3

/** 被长度上限截断时，让模型从断点续写而不是重写 */
const RESUME_PROMPT = `你的上一条回复达到了单次输出长度上限，被硬截断了。请紧接着断点继续输出剩余内容：
- 不要重复已经写过的任何内容，不要重新开头，不要道歉、解释或总结；
- 如果正写到 <replace_file> / <write_file> 的中间，就从被截断的位置继续，把标签和内容补完整；
- 如果上一条其实已经写完了，只输出 <done/> 这一个标记，不要再补任何文字。`

/**
 * 历史里塞完整代码会迅速撑爆上下文（长对话尤其明显）。
 * 后续轮次只需要知道「改过哪个文件」，不需要重看整份代码。
 */
function slimForHistory(text) {
    const t = String(text || '')
    if (t.length < 4000) return t
    return t
        .replace(/(<write_file\b[^>]*>)[\s\S]*?(<\/write_file>)/g, '$1\n/* 整份内容已写入文件，此处省略 */\n$2')
        .replace(/(<replace_file\b[^>]*>)[\s\S]*?(<\/replace_file>)/g, '$1\n/* 替换片段已应用，此处省略 */\n$2')
        .replace(/```[\s\S]{800,}?```/g, '```\n/* 长代码已省略 */\n```')
        .replace(/\n{4,}/g, '\n\n\n')
}

/** 会话里最后一条真实用户消息（找不到就空串） */
function lastUserText(messages) {
    for (let i = messages.length - 1; i >= 0; i--) {
        if (messages[i] && messages[i].role === 'user') return String(messages[i].content || '')
    }
    return ''
}

/**
 * 模型忘了表态时的兜底：明显是问句就当提问，不要硬逼它去改页面。
 * 只要有明确的改动动作，一律按需求处理。
 */
function looksLikeQuestion(text) {
    const t = String(text || '').trim()
    if (!t) return false
    if (/改成|换成|改为|变为|变成|加上|添加|新增|去掉|删掉|删除|放大|缩小|调大|调小|挪到|移到|调成|做成|补上|加个|加一个/.test(t)) {
        return false
    }
    return /[?？]\s*$/.test(t) ||
        /为什么|是什么|怎么|怎样|如何|能不能|可不可以|有哪些|是否|吗[?？]?$|呢[?？]?$/.test(t)
}

/**
 * 跑一轮对话：模型要读文件就喂给它，把修改放进暂存区，
 * 最后强制过一次「验收闸门」——逐条核对需求是否真的落地。
 *
 * @param {object} opts
 * @param {Array} opts.messages 会话消息（会被就地追加）
 * @param {string} opts.systemPrompt
 * @param {string} [opts.request] 用户这次的原话（用于拆需求清单）
 * @param {(evt:object)=>void} opts.onEvent 事件：delta / read / patch / notice / verify
 * @param {AbortSignal} [opts.signal]
 * @param {number} [opts.maxRounds] 干活阶段最多几轮
 * @param {number} [opts.maxVerify] 验收阶段最多几次自查
 */
export async function runAgent({
    messages,
    systemPrompt,
    onEvent,
    signal,
    request = '',
    maxRounds = 6,
    maxVerify = 3
}) {
    const emit = (evt) => {
        if (onEvent) onEvent(evt)
    }
    const userRequest = request || lastUserText(messages)
    const reqs = splitRequirements(userRequest)
    const readPaths = new Set()
    const all = []
    let seq = 0
    let workRounds = 0
    let verifyTries = 0
    let phase = 'work'
    let bestReply = ''
    let lastVerdict = null
    let calls = 0
    let truncated = false

    /** 至今仍没写进去的失败改动（后来在同一文件上改成功了就不算） */
    const unresolved = () => all
        .filter(r => !r.ok)
        .filter(f => !all.some(r => r.ok && r.path === f.path && r.seq > f.seq))

    /** 只把「成功的」和「确实还没解决的失败」报给界面 */
    const flushPatches = () => {
        const bad = unresolved()
        const list = all.filter(r => !r.reported && (r.ok || bad.includes(r)))
        for (const r of list) {
            r.reported = true
            emit({type: 'patch', patch: r.patch, ok: r.ok, reason: r.reason})
        }
        return list
    }

    const packageResult = (extra) => ({
        raw: extra.raw || '',
        patches: all.map(r => ({path: r.path, ok: r.ok, reason: r.reason})),
        rounds: calls,
        mode: 'edit',
        ...extra
    })

    /**
     * 跑完「一轮」输出：被长度上限截断就自动接着写。
     *
     * 只发一次请求时，模型写到一半被切，<replace_file> 少了收尾标签，
     * 解析出来的改动直接作废——表现出来就是「话说了一半没了」「只改了一半」。
     */
    const streamTurn = async (payload) => {
        let raw = ''
        let resumes = 0
        for (;;) {
            let finish = ''
            let piece = ''
            await streamChat({
                messages: payload,
                signal,
                maxTokens: MAX_OUTPUT_TOKENS,
                onDelta: (delta) => {
                    piece += delta
                    raw += delta
                    emit({type: 'delta', text: delta})
                },
                onFinish: (f) => {
                    finish = String(f || '')
                }
            })
            payload.push({role: 'assistant', content: piece})
            // 只有明确说是「长度用尽」才续写；内容审查、工具调用等原因不能瞎补
            if (finish !== 'length' || resumes >= MAX_RESUME) {
                return {raw, cut: finish === 'length', resumes}
            }
            resumes += 1
            emit({type: 'resume', count: resumes})
            payload.push({role: 'user', content: RESUME_PROMPT})
        }
    }

    while (calls < maxRounds + maxVerify + 2) {
        if (phase === 'work' ? workRounds >= maxRounds : verifyTries >= maxVerify) break
        calls += 1
        if (phase === 'work') workRounds += 1
        else verifyTries += 1

        const payload = [{role: 'system', content: systemPrompt}, ...messages]
        const turn = await streamTurn(payload)
        const raw = turn.raw
        truncated = turn.cut
        messages.push({role: 'assistant', content: slimForHistory(raw)})

        const clean = cleanReply(raw)
        if (clean.length > bestReply.length) bestReply = clean

        /* ---------- 1. 模型要看文件 ---------- */
        const wants = findReadRequests(raw).filter(p => !readPaths.has(p))
        if (wants.length) {
            let fed = ''
            for (const p of wants.slice(0, 6)) {
                readPaths.add(p)
                const content = workingCopy(p)
                if (!content) {
                    fed += `<file_content path="${p}" error="文件不存在或不在白名单内" />\n`
                    continue
                }
                fed += `<file_content path="${p}">\n${clip(content, MAX_READ_CHARS)}\n</file_content>\n`
            }
            emit({type: 'read', paths: wants.slice(0, 6)})
            messages.push({
                role: 'user',
                content: `${fed}\n以上是相关文件内容，请继续完成用户的修改需求。`
            })
            continue
        }

        /* ---------- 2. 应用改动 ---------- */
        const roundResults = []
        for (const patch of parsePatches(raw)) {
            const r = applyPatch(patch)
            r.seq = ++seq
            all.push(r)
            roundResults.push(r)
        }

        /* ---------- 2.5 提问：直接给答案，不进改码与验收 ---------- */
        // 只有「一处改动都没有发生过」时才允许走提问路径：
        // 嘴上说提问、实际动了代码的，一律按需求处理，别想绕过验收。
        const intent = parseIntent(raw)
        if (!all.length && (intent === 'ask' || (intent === '' && looksLikeQuestion(userRequest)))) {
            const answer = cleanReply(raw, {keepCode: true})
            return packageResult({
                raw,
                reply: answer || '这个问题我没能答上来，可以换个说法再问一次。',
                verified: false,
                mode: 'ask'
            })
        }

        /* ---------- 2.6 失败诊断与重试：坚守工作模式，绝不提前退出 ---------- */
        const roundFailed = roundResults.filter(r => !r.ok)
        const currentUnresolved = unresolved()

        // 场景 A：本轮有写入失败的改动，且工作轮次未用尽 -> 立刻反馈详细报错及当前真实源码，在工作模式继续修正
        if (roundFailed.length > 0 && workRounds < maxRounds) {
            emit({type: 'phase', phase: 'work'})
            emit({type: 'notice', text: `有 ${roundFailed.length} 处改动未写入，正在向 AI 反馈详细报错并重试…`})
            const errorList = roundFailed.map((f, i) => {
                let msg = `[报错 ${i + 1}] 目标文件：${f.path} (${f.kind === 'write' ? '整份写入' : '局部替换'})\n`
                msg += `失败原因：${f.reason}\n`
                if (f.detail) msg += `详细信息：${f.detail}\n`
                if (f.kind === 'replace') {
                    msg += `建议操作：新建组件文件必须用 <write_file path="${f.path}">；修改已有文件若多次匹配不上，推荐直接使用 <write_file path="${f.path}"> 整体写入！`
                }
                return msg
            }).join('\n\n')

            const succeeded = all.filter(r => r.ok).map(r => r.path)
            const successNote = succeeded.length ? `\n\n（以下文件已成功写入，无需重复创建：${[...new Set(succeeded)].join('、')}）` : ''

            messages.push({
                role: 'user',
                content: `刚才的代码提交中有 ${roundFailed.length} 处未能写入，请仔细阅读以下精准报错并修正：\n\n${errorList}${successNote}\n\n【关键要求】当前处于代码修改工作模式，请直接输出修正后的代码补丁（推荐优先使用 <write_file> 整体写入），不要输出自查表！`
            })
            continue
        }

        // 场景 B：工作模式下，本轮没有新报错，但之前轮次仍有未解决的改动（模型漏写了）
        if (phase === 'work' && currentUnresolved.length > 0 && workRounds < maxRounds) {
            emit({type: 'phase', phase: 'work'})
            emit({type: 'notice', text: `仍有 ${currentUnresolved.length} 处改动未成功写入，保持工作模式继续补全…`})
            const unresList = currentUnresolved.map((f, i) => {
                let msg = `[待修正 ${i + 1}] 目标文件：${f.path}\n`
                msg += `失败原因：${f.reason}\n`
                if (f.detail) msg += `详细信息：${f.detail}\n`
                return msg
            }).join('\n\n')

            messages.push({
                role: 'user',
                content: `【工作模式继续】修改尚未完成，目前仍有 ${currentUnresolved.length} 处改动未成功写入：\n\n${unresList}\n\n请直接使用 <write_file> 或 <replace_file> 将上述文件补全写入，不要提前进入自查收尾！`
            })
            continue
        }

        // 场景 C：工作模式下，没有任何代码落地成功（模型只聊了天或没给标签）
        if (phase === 'work' && !all.some(r => r.ok) && workRounds < maxRounds) {
            emit({type: 'phase', phase: 'work'})
            emit({type: 'notice', text: `未检测到有效代码补丁，正在提示 AI 编写代码…`})
            messages.push({
                role: 'user',
                content: `【工作模式继续】你刚才的回复没有包含任何有效的代码补丁标签（如 <write_file path="..."> 或 <replace_file path="...">）。\n页面尚未发生任何修改。请根据用户需求，直接输出带有标签的代码补丁！`
            })
            continue
        }

        /* ---------- 3. 代码全部落地成功 → 进入强制验收 ---------- */
        if (phase === 'work') {
            phase = 'verify'
            emit({type: 'phase', phase: 'verify'})
            emit({type: 'verify', phase: 'start', total: reqs.length})
            messages.push({
                role: 'user',
                content: buildVerifyPrompt({
                    request: userRequest,
                    reqs,
                    landed: all.filter(r => r.ok),
                    unresolved: unresolved(),
                    attempt: 1
                })
            })
            continue
        }

        /* ---------- 4. 验收判定：只认代码事实 ---------- */
        const audit = parseSelfCheck(raw)
        const verdict = judgeAudit({
            audit,
            reqs,
            landed: all.filter(r => r.ok),
            unresolved: unresolved()
        })
        lastVerdict = verdict

        if (verdict.ok) {
            const asks = (verdict.asks || []).map(i => plainNote(i.note)).filter(Boolean)
            flushPatches()
            emit({
                type: 'verify',
                phase: 'pass',
                // 有待用户确认的事项时，不能显示「全部做到」，只给确认卡片
                total: asks.length ? 0 : (reqs.length || audit.items.length),
                asks
            })
            // 干活轮已经说过的完整说明，不能被收尾的一句「都改好了」盖掉——
            // 从用户视角那就是「话说了一半就没了」
            let reply = clean
            if (bestReply.length > reply.length) reply = bestReply
            if (reply.length < 12) {
                const notes = (audit.items || [])
                    .filter(i => i.status === 'done' && i.note)
                    .map(i => plainNote(i.note))
                    .filter(Boolean)
                if (notes.length) reply = `都改好了：${notes.join('；')}。可以先点「预览效果」看看。`
                else if (bestReply) reply = bestReply
                else reply = '都改好了，可以先点「预览效果」看看。'
            }
            if (asks.length) {
                reply = `${reply}\n\n需要你确认：${asks.join('；')}`
            }
            return packageResult({raw, reply, verified: true, audit, asks, truncated})
        }

        /* ---------- 5. 自查未通过：动态分支处理 ---------- */
        const pending = (verdict.pending || []).map(p => plainNote(p.note)).filter(Boolean)
        const canWorkMore = workRounds < maxRounds && calls < maxRounds + maxVerify + 2

        // 如果是因为代码未完成、有未解决改动或需求遗漏，绝不困在自查循环，必须立刻切回工作模式去改代码！
        const needsCodeWork = verdict.code === 'PENDING' ||
            verdict.code === 'HIDDEN_FAILURE' ||
            verdict.code === 'NO_CHANGE' ||
            verdict.code === 'FALSE_EVIDENCE' ||
            unresolved().length > 0

        if (needsCodeWork && canWorkMore) {
            phase = 'work'
            emit({type: 'phase', phase: 'work'})
            emit({
                type: 'verify',
                phase: 'retry',
                code: verdict.code,
                reason: verdict.reason,
                pending,
                missing: verdict.missing || []
            })
            emit({type: 'notice', text: `核对未通过（${verdict.reason}），保持工作模式让 AI 补齐代码…`})

            const unres = unresolved()
            const unresDetails = unres.length ? `\n仍未成功写入的文件：\n${unres.map(u => `- ${u.path}：${u.reason} (${u.detail || ''})`).join('\n')}` : ''

            messages.push({
                role: 'user',
                content: `【自查未通过 · 保持代码修改工作模式】\n` +
                    `未通过原因：${verdict.reason}。\n` +
                    (pending.length ? `未完成事项：${pending.join('；')}。\n` : '') +
                    (verdict.missing?.length ? `遗漏需求：${verdict.missing.join('；')}。\n` : '') +
                    unresDetails +
                    `\n\n【关键指令】不要仅回复说明或只输出自查表！请立刻使用 <write_file> 或 <replace_file> 将缺失或未写成功的代码补齐！`
            })
            continue
        }

        // 如果只是忘记带自查表（代码已全部落地），或者轮次已达上限
        emit({
            type: 'verify',
            phase: verifyTries >= maxVerify ? 'fail' : 'retry',
            code: verdict.code,
            reason: verdict.reason,
            pending,
            missing: verdict.missing || []
        })

        if (verifyTries >= maxVerify || calls >= maxRounds + maxVerify + 2) {
            flushPatches()
            const landedCount = all.filter(r => r.ok).length
            let reply
            if (verdict.code === 'PENDING' && pending.length) {
                reply = `这次只做到一部分：${pending.slice(0, 3).join('；')}。` +
                    '剩下的我没能改进去，可以再具体说一句，我接着改。'
            } else if (verdict.code === 'NO_CHANGE') {
                reply = '我这边没能把改动真正写进去，页面还是原来的样子。可以换一种说法，或者把要求再说具体一点，我再来一次。'
            } else if (verdict.code === 'NO_AUDIT') {
                reply = landedCount
                    ? '这次我没能完成收尾核对，不敢保证每一条都改好了。改动先放在这里，你可以预览看看，不合适就丢弃。'
                    : '这次我没能完成收尾核对，也不敢说已经改好。页面还是原来的样子，可以再试一次。'
            } else if (verdict.code === 'HIDDEN_FAILURE') {
                reply = '有一处改动没能写进去，所以还差一点。可以再具体说一句，我接着补。'
            } else if (verdict.code === 'FALSE_EVIDENCE') {
                reply = '我核对了一下，有一条说改好了，但对应的页面其实没有变。这条还不算做到，可以再具体说一句，我接着改。'
            } else if (verdict.code === 'UNCOVERED') {
                reply = `有几条要求我没处理到：${(verdict.missing || []).slice(0, 2).join('；')}。可以再提醒我一句，我接着改。`
            } else {
                reply = '这次没能全部做到，页面上的改动可能不完整。可以再具体说一句，我接着改。'
            }
            return packageResult({raw, reply, verified: false, incomplete: true, audit, reason: verdict.reason, truncated})
        }

        messages.push({
            role: 'user',
            content: buildVerifyPrompt({
                request: userRequest,
                reqs,
                landed: all.filter(r => r.ok),
                unresolved: unresolved(),
                attempt: verifyTries + 1,
                previous: verdict
            })
        })
    }

    /* ---------- 轮次用尽：如实收尾，不假装成功 ---------- */
    flushPatches()
    const last = lastVerdict
    const reply = last && last.reason
        ? `这次没能全部做到（${last.reason}）。可以再具体说一句，我接着改。`
        : '我试了几次都没能准确对上要改的内容，先保持原样。可以把需求再说具体一点，或者换个说法我再试。'
    return packageResult({raw: '', reply, verified: false, incomplete: true, audit: null, reason: last ? last.reason : '轮次用尽', truncated})
}
