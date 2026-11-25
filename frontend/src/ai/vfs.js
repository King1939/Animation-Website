import {reactive, ref} from 'vue'

/**
 * 前端虚拟文件系统（VFS）——AI 可读写的「前端源码」唯一入口。
 *
 * 安全边界：
 *   1. 基线代码只来自构建期 import.meta.glob('?raw')，物理上只有 frontend/src 下的源码，
 *      不含任何后端 Java / SQL / 配置，也没有任何后端读取接口；
 *   2. /src/ai/** 自身代码不进入基线，AI 看不到也改不了（防止把助手自己改坏后无法恢复）；
 *   3. main.js / App.vue / router/index.js 属于启动链路，运行时无法替换，标记为只读；
 *   4. store/user.js、api/request.js、api/notifySocket.js 是全站单例，默认只读，
 *      用户显式授权后才允许写入，且必须通过导出符号契约校验。
 *
 * 四层状态：
 *   基线层 Baseline（构建期快照，只读）
 *   历史栈 History（每次 Save 前压栈，最多 10 步，用于「撤销到上次代码」）
 *   已保存层 Saved（localStorage + IndexedDB，刷新后自动生效）
 *   暂存层 Staged（内存，AI 刚生成、用户尚未 Save）
 *
 * 多用户隔离：所有持久化键都以登录身份命名空间结尾，例如
 *   ai_vfs_overrides_v1::alice
 * 同一浏览器内切换账号调试时，各自的源码缓存互不干扰。
 * 未登录时命名空间为空，助手与全部缓存停用，也不会写入任何持久化数据。
 */

const RAW_BASELINE = import.meta.glob('/src/**/*.{vue,js,css}', {
    query: '?raw',
    import: 'default',
    eager: true
})

/** 路径 -> 出厂源码（构建期注入的纯字符串字典） */
const BASELINE = {}
for (const [path, raw] of Object.entries(RAW_BASELINE)) {
    if (path.startsWith('/src/ai/')) continue
    BASELINE[path] = typeof raw === 'string' ? raw : (raw && raw.default) || ''
}

/** 启动链路文件：运行时无法重新执行，读了可以，改了不生效，因此禁止写 */
export const RUNTIME_LOCKED = new Set([
    '/src/main.js',
    '/src/App.vue',
    '/src/router/index.js'
])

/** 全站共享的单例基础模块：永远只读，AI 不得改写登录态与请求链路 */
const CORE_PATHS = [
    '/src/store/user.js',
    '/src/api/request.js',
    '/src/api/notifySocket.js'
]

const KEY_OVERRIDES = 'ai_vfs_overrides_v1'
const KEY_HISTORY = 'ai_vfs_history_v1'
const KEY_SAVED_AT = 'ai_vfs_saved_at_v1'
const KEY_ORB_POS = 'ai_orb_pos_v1'
const MAX_HISTORY = 10
const MAX_FILE_BYTES = 400 * 1024

/** 任一缓存状态变化 +1，运行时引擎据此重新编译、UI 据此刷新 */
export const vfsVersion = ref(0)

export const vfsState = reactive({
    /** 当前缓存命名空间（登录用户名小写）；未登录为空字符串 */
    scope: '',
    /** 已保存覆盖层：path -> {content, savedAt} */
    overrides: {},
    /** 暂存层：path -> {content, base, source, at} */
    staged: {},
    /** 历史快照栈（最新的在末尾） */
    history: [],
    /** 预览层：path -> content，仅内存，用于「预览未保存修改」 */
    preview: {},
    lastSavedAt: 0
})

/* ------------------------------------------------------------------ *
 * 路径与基线
 * ------------------------------------------------------------------ */

/** 归一化并折叠 ..，越界返回 ''，从根上杜绝读到 frontend/src 之外的路径 */
export function normalizePath(input) {
    if (!input) return ''
    let s = String(input).trim().replace(/\\/g, '/')
    const cut = s.search(/[?#]/)
    if (cut >= 0) s = s.slice(0, cut)
    if (!s.startsWith('/')) s = '/' + s
    const out = []
    for (const seg of s.split('/')) {
        if (!seg || seg === '.') continue
        if (seg === '..') {
            if (!out.length) return ''
            out.pop()
            continue
        }
        out.push(seg)
    }
    return '/' + out.join('/')
}

export function baselineOf(path) {
    return BASELINE[normalizePath(path)]
}

/** 暴露给 AI 的文件清单（已剔除助手自身代码） */
export function listBaselineFiles() {
    return Object.keys(BASELINE).sort()
}

function isCorePath(path) {
    return CORE_PATHS.includes(normalizePath(path))
}

/* ------------------------------------------------------------------ *
 * 用户命名空间
 * ------------------------------------------------------------------ */

function sanitizeScope(name) {
    return String(name || '').trim().toLowerCase().replace(/[^\w.-]/g, '_').slice(0, 40)
}

/** 只有登录用户才有缓存命名空间；未登录返回空字符串 */
function currentScopeName() {
    try {
        return sanitizeScope(localStorage.getItem('loginUser'))
    } catch (e) {
        return ''
    }
}

const keyOf = (base, scope) => `${base}::${scope}`

function readJson(key, fallback) {
    try {
        const raw = localStorage.getItem(key)
        if (!raw) return fallback
        return JSON.parse(raw)
    } catch (e) {
        return fallback
    }
}

function writeJson(key, value) {
    try {
        localStorage.setItem(key, JSON.stringify(value))
        return true
    } catch (e) {
        // 配额写满时不能中断业务：IndexedDB 仍会兜底
        console.warn('[vfs] localStorage 写入失败', e)
        return false
    }
}

export function fastHash(str) {
    if (!str) return ''
    let h = 5381
    for (let i = 0; i < str.length; i++) h = ((h << 5) + h + str.charCodeAt(i)) | 0
    return (h >>> 0).toString(36)
}

/**
 * 旧版本允许「授权后修改核心模块」，现在核心模块永久只读。
 * 载入时把这些历史残留剔掉，避免老缓存劫持登录态或请求链路。
 */
function sanitizeOverrides(raw) {
    const out = {}
    for (const [path, rec] of Object.entries(raw || {})) {
        if (path === '__savedAt') continue
        if (isCorePath(path) || path.startsWith('/src/ai/')) continue
        if (rec && typeof rec === 'object') {
            out[path] = {
                content: rec.content,
                savedAt: rec.savedAt || Date.now(),
                enabled: rec.enabled !== false,
                baseHash: rec.baseHash || (BASELINE[path] ? fastHash(BASELINE[path]) : '')
            }
        } else if (typeof rec === 'string') {
            out[path] = {
                content: rec,
                savedAt: Date.now(),
                enabled: true,
                baseHash: BASELINE[path] ? fastHash(BASELINE[path]) : ''
            }
        }
    }
    return out
}

function sanitizeHistory(list) {
    const out = []
    for (const snap of Array.isArray(list) ? list : []) {
        const files = {}
        for (const [path, content] of Object.entries((snap && snap.files) || {})) {
            if (isCorePath(path) || path.startsWith('/src/ai/')) continue
            files[path] = content
        }
        if (Object.keys(files).length) out.push({...snap, files})
    }
    return out
}

/** 从 localStorage 同步载入某个身份的全部缓存；空身份表示未登录，一切清空 */
function loadScope(scope) {
    vfsState.scope = scope
    if (!scope) {
        vfsState.overrides = {}
        vfsState.history = []
        vfsState.staged = {}
        vfsState.preview = {}
        vfsState.lastSavedAt = 0
        return
    }
    const rawOv = readJson(keyOf(KEY_OVERRIDES, scope), {})
    const rawHis = readJson(keyOf(KEY_HISTORY, scope), [])
    const ov = sanitizeOverrides(rawOv)
    const his = sanitizeHistory(rawHis).slice(-MAX_HISTORY)
    // 有残留就顺手清掉，避免旧数据一直躺在浏览器里
    if (Object.keys(ov).length !== Object.keys(rawOv || {}).filter(k => k !== '__savedAt').length) {
        writeJson(keyOf(KEY_OVERRIDES, scope), ov)
    }
    if (his.length !== (Array.isArray(rawHis) ? rawHis.length : 0)) {
        writeJson(keyOf(KEY_HISTORY, scope), his)
    }
    vfsState.overrides = ov
    vfsState.history = his
    vfsState.staged = {}
    vfsState.preview = {}
    vfsState.lastSavedAt = readJson(keyOf(KEY_SAVED_AT, scope), 0) || 0
}

/**
 * 路由切换 / 登录登出后调用：身份变了就整体换一套缓存，并触发运行时重编译。
 * @returns {boolean} 是否发生了切换
 */
export function syncScope() {
    const next = currentScopeName()
    if (next === vfsState.scope && vfsState.scopeLoaded) return false
    vfsState.scopeLoaded = true
    loadScope(next)
    vfsVersion.value += 1
    if (next) hydrateFromIdb(next)
    return true
}

/* ------------------------------------------------------------------ *
 * 读写
 * ------------------------------------------------------------------ */

function hasOverride(path) {
    const p = normalizePath(path)
    return Object.prototype.hasOwnProperty.call(vfsState.overrides, p)
}

/** 某个覆盖是否开启生效（未显式设为 false 即默认开启） */
export function isOverrideEnabled(path) {
    const p = normalizePath(path)
    const ov = vfsState.overrides[p]
    if (!ov) return false
    return ov.enabled !== false
}

/** 该文件的覆盖是否真正生效：存在覆盖 且 处于开启状态 */
function hasEffectiveOverride(path) {
    return hasOverride(path) && isOverrideEnabled(path)
}

/** 页面实际渲染用的源码：预览 > 已保存且开启 > 基线 */
export function getEffectiveFile(path) {
    const p = normalizePath(path)
    if (!p) return ''
    // 核心模块永远走原生实现，哪怕缓存里还留着旧版本
    if (isCorePath(p)) return BASELINE[p] || ''
    if (Object.prototype.hasOwnProperty.call(vfsState.preview, p)) return vfsState.preview[p]
    const ov = vfsState.overrides[p]
    if (ov && typeof ov.content === 'string' && ov.enabled !== false) return ov.content
    return BASELINE[p] || ''
}

/** 当前页面真正在用缓存版本（已保存或预览中） */
export function hasLiveOverride(path) {
    const p = normalizePath(path)
    if (Object.prototype.hasOwnProperty.call(vfsState.preview, p)) return true
    return hasEffectiveOverride(p)
}

/** 当前生效的覆盖文件数（悬浮球徽章用） */
export function effectiveOverrideCount() {
    return Object.keys(vfsState.overrides).filter(p => hasEffectiveOverride(p)).length
}

/* ------------------------------------------------------------------ *
 * 写入策略
 * ------------------------------------------------------------------ */

/** 统一的写入闸门。任何来源（AI / 导入备份）都必须过这里。 */
export function canWrite(path) {
    const p = normalizePath(path)
    if (!p || !p.startsWith('/src/')) {
        return {ok: false, reason: '只允许修改 frontend/src 下的前端源码'}
    }
    if (p.startsWith('/src/ai/')) {
        return {ok: false, reason: 'AI 助手自身代码受保护，避免改坏后无法恢复'}
    }
    if (RUNTIME_LOCKED.has(p)) {
        return {ok: false, reason: '启动链路文件（main.js / App.vue / router）运行时锁定'}
    }
    // 允许在 /src/components/ 目录下新建自定义独立子组件（如 /src/components/custom/*.vue）
    const isCustomComponent = p.startsWith('/src/components/') && (p.endsWith('.vue') || p.endsWith('.js') || p.endsWith('.css'))
    if (!(p in BASELINE) && !isCustomComponent) {
        return {ok: false, reason: '不在前端源码白名单内'}
    }
    if (isCorePath(p)) {
        return {ok: false, reason: '账号与接口等底层模块受保护，不开放修改'}
    }
    return {ok: true}
}

/**
 * 写入暂存区（不落盘）。AI 生成的修改先到这里，等用户点保存。
 */
export function stageFile(path, content, meta = {}) {
    if (!vfsState.scope) return {ok: false, reason: '请先登录后再使用 AI 助手'}
    const p = normalizePath(path)
    const guard = canWrite(p)
    if (!guard.ok) return guard
    if (typeof content !== 'string') return {ok: false, reason: '内容不是字符串'}
    if (new Blob([content]).size > MAX_FILE_BYTES) {
        return {ok: false, reason: `文件超过 ${Math.round(MAX_FILE_BYTES / 1024)}KB，已拒绝写入`}
    }
    vfsState.staged[p] = {
        content,
        base: getEffectiveFile(p),
        source: meta.source || 'ai',
        at: Date.now()
    }
    return {ok: true, path: p}
}

export function clearStaged() {
    vfsState.staged = {}
    vfsState.preview = {}
    vfsVersion.value += 1
}

/* ------------------------------------------------------------------ *
 * 保存 / 撤销 / 回滚
 * ------------------------------------------------------------------ */

function snapshotOf(paths) {
    const files = {}
    for (const p of paths) {
        files[p] = hasOverride(p) ? vfsState.overrides[p].content : null
    }
    return {at: Date.now(), scope: vfsState.scope, files}
}

function pushHistory(snapshot) {
    vfsState.history.push(snapshot)
    if (vfsState.history.length > MAX_HISTORY) {
        vfsState.history = vfsState.history.slice(-MAX_HISTORY)
    }
}

function persistOverrides() {
    if (!vfsState.scope) return
    const now = Date.now()
    writeJson(keyOf(KEY_OVERRIDES, vfsState.scope), vfsState.overrides)
    writeJson(keyOf(KEY_HISTORY, vfsState.scope), vfsState.history)
    try {
        localStorage.setItem(keyOf(KEY_SAVED_AT, vfsState.scope), String(now))
    } catch (e) {
        /* 忽略 */
    }
    idbPut(vfsState.scope, {
        overrides: vfsState.overrides,
        history: vfsState.history,
        updatedAt: now
    })
}

/**
 * 保存暂存区到浏览器缓存：先压历史栈，再写覆盖层，最后热更新。
 * @returns {{ok:boolean, saved:string[], failed:Array<{path:string,reason:string}>}}
 */
export function saveStaged() {
    if (!vfsState.scope) {
        return {ok: false, saved: [], failed: [{path: '', reason: '请先登录后再使用 AI 助手'}]}
    }
    const paths = Object.keys(vfsState.staged)
    if (!paths.length) return {ok: false, saved: [], failed: [{path: '', reason: '没有待保存的修改'}]}
    const failed = []
    const accepted = []
    for (const p of paths) {
        const guard = canWrite(p)
        if (!guard.ok) {
            failed.push({path: p, reason: guard.reason})
            continue
        }
        accepted.push(p)
    }
    if (!accepted.length) return {ok: false, saved: [], failed}

    pushHistory(snapshotOf(accepted))
    const now = Date.now()
    for (const p of accepted) {
        vfsState.overrides[p] = {
            content: vfsState.staged[p].content,
            savedAt: now,
            enabled: true,
            baseHash: BASELINE[p] ? fastHash(BASELINE[p]) : ''
        }
        delete vfsState.staged[p]
    }
    vfsState.preview = {}
    vfsState.lastSavedAt = now
    persistOverrides()
    vfsVersion.value += 1
    return {ok: true, saved: accepted, failed}
}

/** 撤销：回到上一次保存之前的代码状态（可连续撤销） */
export function undoLastSave() {
    if (!vfsState.scope) return {ok: false, reason: '请先登录后再使用 AI 助手'}
    if (!vfsState.history.length) return {ok: false, reason: '没有可撤销的历史记录'}
    const snap = vfsState.history.pop()
    for (const [p, content] of Object.entries(snap.files || {})) {
        if (content === null || content === undefined) delete vfsState.overrides[p]
        else vfsState.overrides[p] = {content, savedAt: Date.now()}
    }
    vfsState.preview = {}
    persistOverrides()
    vfsVersion.value += 1
    return {ok: true, restored: Object.keys(snap.files || {})}
}

/**
 * 回滚到出厂默认代码。清空前先压历史栈，避免误触丢成果。
 * @param {string[]} [paths] 不传则全站回滚
 */
export function resetToDefault(paths) {
    if (!vfsState.scope) return {ok: false, reason: '请先登录后再使用 AI 助手'}
    const targets = Array.isArray(paths) && paths.length
        ? paths.map(normalizePath).filter(p => hasOverride(p))
        : Object.keys(vfsState.overrides)
    if (!targets.length) return {ok: false, reason: '当前没有缓存修改'}
    pushHistory(snapshotOf(targets))
    for (const p of targets) delete vfsState.overrides[p]
    vfsState.preview = {}
    persistOverrides()
    vfsVersion.value += 1
    return {ok: true, reset: targets}
}

/* ------------------------------------------------------------------ *
 * 预览（未保存修改的实时效果）
 * ------------------------------------------------------------------ */

export function startPreview() {
    if (!vfsState.scope) return false
    const paths = Object.keys(vfsState.staged)
    if (!paths.length) return false
    vfsState.preview = {}
    for (const p of paths) vfsState.preview[p] = vfsState.staged[p].content
    vfsVersion.value += 1
    return true
}

export function stopPreview() {
    if (!Object.keys(vfsState.preview).length) return false
    vfsState.preview = {}
    vfsVersion.value += 1
    return true
}

export function isPreviewing() {
    return Object.keys(vfsState.preview).length > 0
}

/* ------------------------------------------------------------------ *
 * 依赖图：判断某个组件及其子依赖里有没有被改过
 * ------------------------------------------------------------------ */

const IMPORT_RE = /(?:^|\n)\s*import\s+(?:[^'"\n]*?\s+from\s+)?['"]([^'"]+)['"]/g

/** 抽出某文件 import 的相对路径依赖（只算项目内文件） */
function projectDeps(path) {
    const src = getEffectiveFile(path) || BASELINE[path]
    if (!src) return []
    const out = new Set()
    IMPORT_RE.lastIndex = 0
    let m
    while ((m = IMPORT_RE.exec(src))) {
        const spec = m[1]
        if (!spec.startsWith('.') && !spec.startsWith('/') && !spec.startsWith('src/') && !spec.startsWith('@/')) continue
        const dep = resolveSpecifier(path, spec)
        if (dep && (BASELINE[dep] || hasOverride(dep) || Object.prototype.hasOwnProperty.call(vfsState.staged, dep)) && !dep.endsWith('.css')) {
            out.add(dep)
        }
    }
    return [...out]
}

/** 把 import 说明符解析成 VFS 路径 */
export function resolveSpecifier(fromPath, spec) {
    let base
    if (spec.startsWith('@/')) {
        base = normalizePath(`/src/${spec.slice(2)}`)
    } else if (spec.startsWith('.')) {
        const dir = fromPath.slice(0, fromPath.lastIndexOf('/'))
        base = normalizePath(`${dir}/${spec}`)
    } else {
        base = normalizePath(spec)
    }
    if (!base) return ''
    const candidates = [base, `${base}.js`, `${base}.vue`, `${base}/index.js`, `${base}/index.vue`]
    for (const c of candidates) {
        if (c in BASELINE || hasOverride(c) || Object.prototype.hasOwnProperty.call(vfsState.staged, c)) return c
    }
    return base
}

const graphMemo = new Map()
let graphVersion = -1

/**
 * 该文件自身或它的任意子依赖是否被缓存修改。
 * 有修改才需要浏览器端编译；没有就走 Vite 预编译组件，零编译开销。
 */
export function hasOverrideInGraph(path) {
    const p = normalizePath(path)
    if (graphVersion !== vfsVersion.value) {
        graphMemo.clear()
        graphVersion = vfsVersion.value
    }
    if (graphMemo.has(p)) return graphMemo.get(p)
    const seen = new Set()
    const walk = (cur) => {
        if (seen.has(cur)) return false
        seen.add(cur)
        if (hasLiveOverride(cur)) return true
        return projectDeps(cur).some(walk)
    }
    const result = walk(p)
    graphMemo.set(p, result)
    return result
}

/* ------------------------------------------------------------------ *
 * IndexedDB 双保险（localStorage 满了或被清掉时兜底）
 * ------------------------------------------------------------------ */

const DB_NAME = 'ai_vfs_db'
const STORE = 'scopes'
let dbPromise = null

function openDb() {
    if (dbPromise) return dbPromise
    dbPromise = new Promise((resolve, reject) => {
        if (typeof indexedDB === 'undefined') {
            reject(new Error('IndexedDB 不可用'))
            return
        }
        const req = indexedDB.open(DB_NAME, 1)
        req.onupgradeneeded = () => {
            const db = req.result
            if (!db.objectStoreNames.contains(STORE)) db.createObjectStore(STORE)
        }
        req.onsuccess = () => resolve(req.result)
        req.onerror = () => reject(req.error)
    })
    return dbPromise
}

async function idbPut(scope, data) {
    try {
        const db = await openDb()
        // 必须转成纯对象：IndexedDB 的结构化克隆不接受 Vue 的 reactive Proxy
        const plain = JSON.parse(JSON.stringify({
            overrides: data.overrides || {},
            history: data.history || [],
            updatedAt: data.updatedAt || Date.now()
        }))
        await new Promise((resolve, reject) => {
            const tx = db.transaction(STORE, 'readwrite')
            tx.objectStore(STORE).put(plain, scope)
            tx.oncomplete = resolve
            tx.onerror = () => reject(tx.error)
            tx.onabort = () => reject(tx.error || new Error('IndexedDB 事务被中止'))
        })
    } catch (e) {
        console.warn('[vfs] IndexedDB 写入失败', e)
    }
}

async function idbGet(scope) {
    try {
        const db = await openDb()
        return await new Promise((resolve, reject) => {
            const tx = db.transaction(STORE, 'readonly')
            const req = tx.objectStore(STORE).get(scope)
            req.onsuccess = () => resolve(req.result || null)
            req.onerror = () => reject(req.error)
        })
    } catch (e) {
        return null
    }
}

async function idbDelete(scope) {
    try {
        const db = await openDb()
        await new Promise((resolve, reject) => {
            const tx = db.transaction(STORE, 'readwrite')
            tx.objectStore(STORE).delete(scope)
            tx.oncomplete = resolve
            tx.onerror = () => reject(tx.error)
        })
    } catch (e) {
        /* 忽略 */
    }
}

/**
 * 启动后异步比对 IndexedDB：如果它比 localStorage 新（例如 localStorage 被清过），
 * 就把覆盖层恢复回来。
 */
async function hydrateFromIdb(scope) {
    const rec = await idbGet(scope)
    if (!rec || !rec.updatedAt) return
    if (vfsState.scope !== scope) return
    if (Number(rec.updatedAt) <= Number(vfsState.lastSavedAt || 0)) return
    vfsState.overrides = sanitizeOverrides(rec.overrides)
    vfsState.history = sanitizeHistory(rec.history).slice(-MAX_HISTORY)
    vfsState.lastSavedAt = Number(rec.updatedAt)
    writeJson(keyOf(KEY_OVERRIDES, scope), vfsState.overrides)
    writeJson(keyOf(KEY_HISTORY, scope), vfsState.history)
    try {
        localStorage.setItem(keyOf(KEY_SAVED_AT, scope), String(vfsState.lastSavedAt))
    } catch (e) {
        /* 忽略 */
    }
    vfsVersion.value += 1
}

/* ------------------------------------------------------------------ *
 * 备份 / 悬浮球位置
 * ------------------------------------------------------------------ */

/** 导出当前身份的缓存备份（不含 API Key） */
export function exportBundle() {
    return JSON.stringify({
        app: 'animation-website',
        kind: 'ai-vfs-bundle',
        version: 1,
        scope: vfsState.scope,
        exportedAt: new Date().toISOString(),
        overrides: vfsState.overrides,
        history: vfsState.history
    }, null, 2)
}

/**
 * 导入备份。默认合并到当前身份，因此可以把 A 用户调好的前端搬到 B 用户。
 * @returns {{ok:boolean, imported:number, skipped:Array<{path:string,reason:string}>}}
 */
export function importBundle(text, {replace = false} = {}) {
    if (!vfsState.scope) {
        return {ok: false, imported: 0, skipped: [{path: '', reason: '请先登录后再导入备份'}]}
    }
    let data
    try {
        data = JSON.parse(text)
    } catch (e) {
        return {ok: false, imported: 0, skipped: [{path: '', reason: 'JSON 解析失败'}]}
    }
    if (!data || data.kind !== 'ai-vfs-bundle' || typeof data.overrides !== 'object') {
        return {ok: false, imported: 0, skipped: [{path: '', reason: '不是有效的缓存备份文件'}]}
    }
    const incoming = Object.entries(data.overrides).filter(([p]) => p !== '__savedAt')
    if (!incoming.length) {
        return {ok: false, imported: 0, skipped: [{path: '', reason: '备份里没有源码覆盖'}]}
    }
    const skipped = []
    const accepted = []
    for (const [path, rec] of incoming) {
        const p = normalizePath(path)
        const guard = canWrite(p)
        if (!guard.ok) {
            skipped.push({path: p, reason: guard.reason})
            continue
        }
        const content = rec && typeof rec === 'object' ? rec.content : rec
        if (typeof content !== 'string') {
            skipped.push({path: p, reason: '内容格式不正确'})
            continue
        }
        const enabled = rec && typeof rec === 'object' && rec.enabled === false ? false : true
        accepted.push([p, content, enabled])
    }
    if (!accepted.length) return {ok: false, imported: 0, skipped}
    if (replace) {
        pushHistory(snapshotOf(Object.keys(vfsState.overrides)))
        vfsState.overrides = {}
    }
    const now = Date.now()
    for (const [p, content, enabled] of accepted) {
        vfsState.overrides[p] = {content, savedAt: now, enabled}
    }
    persistOverrides()
    vfsVersion.value += 1
    return {ok: true, imported: accepted.length, skipped}
}

/**
 * 旧版本给未登录用户单独建过 guest 缓存，现已废弃。
 * 启动时清一次，避免遗留数据占空间或被误认为仍生效。
 */
function purgeLegacyGuestCache() {
    try {
        for (const key of Object.keys(localStorage)) {
            if (!key.endsWith('::guest')) continue
            if (key.startsWith(KEY_OVERRIDES) || key.startsWith(KEY_HISTORY) || key.startsWith(KEY_SAVED_AT)) {
                localStorage.removeItem(key)
            }
        }
    } catch (e) {
        /* 忽略 */
    }
    idbDelete('guest')
}

/* ------------------------------------------------------------------ *
 * 初始化
 * ------------------------------------------------------------------ */

purgeLegacyGuestCache()
loadScope(currentScopeName())
vfsState.scopeLoaded = true
if (vfsState.scope) hydrateFromIdb(vfsState.scope)

// 跨标签页同步：另一个标签页保存/回滚后，本页也跟上（同一身份才同步）
if (typeof window !== 'undefined') {
    window.addEventListener('storage', (ev) => {
        if (!ev.key || !ev.key.startsWith(`${KEY_OVERRIDES}::`)) return
        const scope = ev.key.split('::')[1]
        if (!vfsState.scope || scope !== vfsState.scope) return
        const ov = readJson(ev.key, {})
        vfsState.overrides = ov && typeof ov === 'object' ? ov : {}
        vfsState.lastSavedAt = readJson(keyOf(KEY_SAVED_AT, scope), 0) || 0
        vfsVersion.value += 1
    })
}

export function saveOrbPosition(pos) {
    try {
        localStorage.setItem(KEY_ORB_POS, JSON.stringify(pos))
    } catch (e) {
        /* 忽略 */
    }
}

export function loadOrbPosition() {
    return readJson(KEY_ORB_POS, null)
}

/* ------------------------------------------------------------------ *
 * 组件存档与开关管理
 * ------------------------------------------------------------------ */

/**
 * 常用组件的中文友好名称映射
 */
export const COMPONENT_LABELS = {
    '/src/views/HomeView.vue': '首页视图',
    '/src/views/DetailView.vue': '详情页视图',
    '/src/views/CatalogView.vue': '分类索引视图',
    '/src/views/WatchView.vue': '视频播放页',
    '/src/views/MyCollectionView.vue': '我的收藏视图',
    '/src/views/PlayHistoryView.vue': '播放历史视图',
    '/src/views/ProfileView.vue': '个人中心视图',
    '/src/views/ChatView.vue': '聊天室视图',
    '/src/views/LoginView.vue': '登录页视图',
    '/src/views/RegisterView.vue': '注册页视图',
    '/src/layout/MainLayout.vue': '主应用框架布局',
    '/src/components/TopBar.vue': '顶部导航栏',
    '/src/components/SideBar.vue': '侧边导航栏',
    '/src/components/NotificationBell.vue': '通知铃铛组件',
    '/src/components/CommentItem.vue': '评论卡片组件',
    '/src/components/StarRating.vue': '星级评分组件',
    '/src/components/Pager.vue': '分页控制器组件'
}

/**
 * 常用组件的中文功能与用途简述
 */
export const COMPONENT_DESCRIPTIONS = {
    '/src/views/HomeView.vue': '全站首页核心展示区，包含主轮播推荐、精选动漫排行与最新番剧动态',
    '/src/views/DetailView.vue': '动漫详情页，展示剧集列表、剧情简介、演职员信息及观众评分',
    '/src/views/CatalogView.vue': '全站番剧分类检索库，支持按题材、年份、地区多维度筛选与排序',
    '/src/views/WatchView.vue': '核心视频播放器界面，支持弹幕互动、清晰度切换与剧集连播',
    '/src/views/MyCollectionView.vue': '个人追番收藏夹，提供追番进度跟踪与快速一键续看',
    '/src/views/PlayHistoryView.vue': '历史播放记录，支持播放进度记忆同步与历史足迹一键清空',
    '/src/views/ProfileView.vue': '个人中心设置，管理个人资料、账号安全、会员状态与个性化选项',
    '/src/views/ChatView.vue': '追番聊天室与社区讨论，支持多人即时互动与交流',
    '/src/views/LoginView.vue': '用户身份验证登录界面，提供账号密码与安全登录认证',
    '/src/views/RegisterView.vue': '新用户账号注册界面，包含信息填写与协议确认',
    '/src/layout/MainLayout.vue': '全站主应用基础框架，整合侧边菜单、顶部导航与主展示区域',
    '/src/components/TopBar.vue': '顶部操作导航栏，包含全站搜索框、通知铃铛与个人头像菜单',
    '/src/components/SideBar.vue': '侧边导航菜单，提供全站核心功能模块的快捷折叠与路由跳转',
    '/src/components/NotificationBell.vue': '站内未读通知与剧集更新提醒组件，支持下拉弹窗查看',
    '/src/components/CommentItem.vue': '番剧评论列表卡片，支持用户发表评价、点赞与回复互动',
    '/src/components/StarRating.vue': '五星评价与实时打分交互小组件',
    '/src/components/Pager.vue': '列表内容分页控制器，支持前后翻页与指定页数直达'
}

/**
 * 从组件源码中智能提取用途说明，或根据文件名推断中文描述
 * @param {string} content 组件源码
 * @param {string} filename 文件名
 * @param {string} defaultDesc 默认回退说明
 * @returns {string} 友好的组件用途说明
 */
export function extractComponentDescription(content, filename = '', defaultDesc = '') {
    if (typeof content === 'string' && content.trim()) {
        // 1. 尝试匹配开头的 HTML 注释：<!-- 说明文字 -->
        const htmlMatch = content.match(/<!--\s*([^\r\n]{2,120}?)\s*-->/)
        if (htmlMatch && htmlMatch[1]) {
            const t = htmlMatch[1].trim()
            if (!t.startsWith('@vite') && !t.startsWith('eslint') && !t.includes('<') && t.length >= 3) {
                return t
            }
        }

        // 2. 尝试匹配 script 中的 JSDoc 或块级注释：/** 说明文字 */
        const jsDocMatch = content.match(/\/\*\*?\s*([^\r\n*]{2,120}?)\s*\*?\//)
        if (jsDocMatch && jsDocMatch[1]) {
            const t = jsDocMatch[1].trim()
            if (!t.startsWith('@ts') && !t.startsWith('eslint') && t.length >= 3) {
                return t
            }
        }

        // 3. 尝试匹配 script 开头的单行注释：// 说明文字
        const lineMatch = content.match(/(?:<script[^>]*>[\s\n]*)?\/\/\s*([^\r\n]{3,100})/)
        if (lineMatch && lineMatch[1]) {
            const t = lineMatch[1].trim()
            if (!t.startsWith('@ts') && !t.startsWith('eslint')) {
                return t
            }
        }
    }

    // 4. 根据文件名进行语义推断
    const name = String(filename || '').replace(/\.vue$/, '')
    const lower = name.toLowerCase()
    if (lower.includes('stars') || lower.includes('star')) return '星空粒子与星光闪烁特效，在背景呈现梦幻星空氛围'
    if (lower.includes('meteor') || lower.includes('shooting')) return '流星划过动态粒子特效，增添浪漫视觉层次'
    if (lower.includes('glow') || lower.includes('light')) return '呼吸发光与光影边框动效，高亮突出视觉焦点'
    if (lower.includes('balloon') || lower.includes('bubble')) return '气球/气泡浮动动画挂件，营造活泼动感交互'
    if (lower.includes('particle')) return '全息动态粒子漂浮背景，提供富有科技感的环境动效'
    if (lower.includes('snow')) return '唯美雪花飘落粒子特效，营造冬季浪漫氛围'
    if (lower.includes('rain')) return '雨滴微风氛围动态特效，提供细腻的环境渲染'
    if (lower.includes('sakura') || lower.includes('cherry')) return '樱花花瓣飘落氛围特效，呈现和风唯美视感'
    if (lower.includes('music') || lower.includes('audio') || lower.includes('player')) return '迷你音乐播放与律动动效挂件，支持背景音乐播放'
    if (lower.includes('anime') || lower.includes('effect') || lower.includes('anim')) return '独立自定义动效挂件，可自由勾选开启或关闭'

    return defaultDesc || '独立自定义定制组件，提供个性化视图展示与交互'
}

/**
 * 切换某组件/文件的自定义生效开关
 * @param {string} path 文件路径
 * @param {boolean} [forcedState] 指定开关状态，不传则自动取反
 */
export function toggleOverride(path, forcedState) {
    if (!vfsState.scope) return false
    const p = normalizePath(path)
    const ov = vfsState.overrides[p]
    if (!ov) return false
    ov.enabled = typeof forcedState === 'boolean' ? forcedState : (ov.enabled === false)
    persistOverrides()
    vfsVersion.value += 1
    return ov.enabled
}

/**
 * 批量切换所有已存档组件的开关
 * @param {boolean} enabled 是否开启
 */
export function toggleAllOverrides(enabled) {
    if (!vfsState.scope) return
    let changed = false
    for (const ov of Object.values(vfsState.overrides)) {
        if (ov && ov.enabled !== enabled) {
            ov.enabled = enabled
            changed = true
        }
    }
    if (changed) {
        persistOverrides()
        vfsVersion.value += 1
    }
}

/**
 * 获取所有已存档的自定义组件列表（供 UI 面板展示）
 */
export function listArchivedComponents() {
    // 建立 Vue 响应式依赖
    vfsVersion.value
    const list = []
    for (const [path, rec] of Object.entries(vfsState.overrides)) {
        if (!rec || typeof rec.content !== 'string') continue
        const filename = path.split('/').pop()
        let label = COMPONENT_LABELS[path]
        if (!label) {
            if (path.startsWith('/src/components/custom/')) {
                label = `自定义动效 · ${filename.replace(/\.vue$/, '')}`
            } else {
                label = filename
            }
        }

        // 优先使用预设的中文用途说明，没有则从源码提取或推断
        let description = COMPONENT_DESCRIPTIONS[path]
        if (!description) {
            description = extractComponentDescription(rec.content, filename, '独立自定义定制组件，提供个性化样式与交互')
        }

        // 核心检测：比对官方原生代码是否有变动升级
        let hasUpdate = false
        if (BASELINE[path]) {
            const currentOfficialHash = fastHash(BASELINE[path])
            if (rec.baseHash && rec.baseHash !== currentOfficialHash) {
                hasUpdate = true
            }
        }

        list.push({
            path,
            filename,
            label,
            description,
            enabled: rec.enabled !== false,
            savedAt: rec.savedAt || 0,
            hasUpdate,
            isOfficial: !!BASELINE[path]
        })
    }
    return list.sort((a, b) => b.savedAt - a.savedAt)
}
