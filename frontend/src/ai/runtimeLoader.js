import {defineComponent, h, onErrorCaptured, onMounted, ref, shallowRef, watch} from 'vue'
import * as VueModule from 'vue'
import * as VueRouterModule from 'vue-router'
import * as UserStoreModule from '../store/user'
import * as RequestModule from '../api/request'
import * as NotifySocketModule from '../api/notifySocket'
import {
    baselineOf,
    getEffectiveFile,
    hasLiveOverride,
    hasOverrideInGraph,
    normalizePath,
    resetToDefault,
    resolveSpecifier,
    undoLastSave,
    vfsState,
    vfsVersion
} from './vfs'

/**
 * 浏览器端运行时编译与热加载引擎。
 *
 * 打开网页时，如果浏览器缓存里有某个 .vue/.js/.css 的覆盖版本，就在浏览器内存里
 * 用 @vue/compiler-sfc 的浏览器构建把它编译成组件并渲染；没有覆盖的文件继续走
 * Vite 预编译产物，首屏零编译开销。
 *
 * 单例桥接：缓存组件里的 `import {request} from '../api/request'`、`useRouter()` 等
 * 一律接到主应用已初始化的原生模块上，绝不产生第二份 userStore 或第二条 WebSocket。
 */

/* ------------------------------------------------------------------ *
 * 原生模块（桥接源）
 * ------------------------------------------------------------------ */

const BARE_MODULES = {
    vue: VueModule,
    'vue-router': VueRouterModule
}

// hls.js 是懒加载的（观看页本来就在需要时才拉），这里保持一致，避免被静态打进主 chunk
let hlsPromise = null

function loadHls() {
    if (!hlsPromise) {
        hlsPromise = import('hls.js').then(m => m.default || m)
    }
    return hlsPromise
}

const CORE_MODULES = {
    '/src/store/user.js': UserStoreModule,
    '/src/api/request.js': RequestModule,
    '/src/api/notifySocket.js': NotifySocketModule
}

/** Vite 预编译好的组件，作为「该文件没被改」时的原生实现 */
const NATIVE_COMPONENTS = import.meta.glob('/src/**/*.vue', {eager: true, import: 'default'})

/* ------------------------------------------------------------------ *
 * 编译器（按需异步加载，没有缓存定制时不会下载这个 chunk）
 * ------------------------------------------------------------------ */

let compilerPromise = null

function loadCompiler() {
    if (!compilerPromise) {
        compilerPromise = import('@vue/compiler-sfc/dist/compiler-sfc.esm-browser.js').catch((e) => {
            compilerPromise = null
            throw new Error(`浏览器端编译器加载失败：${e.message || e}`)
        })
    }
    return compilerPromise
}

function hash(str) {
    let h = 5381
    for (let i = 0; i < str.length; i++) h = ((h << 5) + h + str.charCodeAt(i)) | 0
    return (h >>> 0).toString(36)
}

/* ------------------------------------------------------------------ *
 * import 抽取与改写
 * ------------------------------------------------------------------ */

const SIDE_EFFECT_IMPORT = /(^|\n)[ \t]*import\s*['"]([^'"]+)['"][ \t]*;?/g
const FROM_IMPORT = /(^|\n)[ \t]*import\s+([\s\S]*?)\s+from\s*['"]([^'"]+)['"][ \t]*;?/g

/**
 * 解析出模块里的顶层 import，并把它们从源码里剥掉。
 * 返回 [{clause, source}]，clause 形如 `{ref, computed}`、`Foo`、`Foo, {bar}`、`* as ns`。
 */
function extractImports(code) {
    const found = []
    let out = code.replace(SIDE_EFFECT_IMPORT, (...args) => {
        found.push({clause: '', source: args[2]})
        return args[1] || '\n'
    })
    out = out.replace(FROM_IMPORT, (...args) => {
        found.push({clause: args[2].trim(), source: args[3]})
        return args[1] || '\n'
    })
    return {code: out, imports: found}
}

/** 生成把依赖注入模块作用域的声明语句 */
function buildInjections(imports, declared) {
    const lines = []
    const declare = (name) => {
        if (!name || declared.has(name)) return false
        declared.add(name)
        return true
    }
    for (const imp of imports) {
        const ref = `__deps[${JSON.stringify(imp.source)}]`
        const clause = imp.clause
        if (!clause) continue
        if (clause.startsWith('*')) {
            const m = clause.match(/\*\s*as\s+([\w$]+)/)
            if (m && declare(m[1])) lines.push(`const ${m[1]} = ${ref};`)
            continue
        }
        let rest = clause
        let named = ''
        const namedIdx = rest.indexOf('{')
        if (namedIdx >= 0) {
            const end = rest.indexOf('}', namedIdx)
            named = rest.slice(namedIdx + 1, end)
            rest = rest.slice(0, namedIdx) + rest.slice(end + 1)
        }
        const def = rest.replace(/,/g, ' ').trim()
        if (def && /^[\w$]+$/.test(def) && declare(def)) {
            lines.push(`const ${def} = (${ref} && ${ref}.default !== undefined) ? ${ref}.default : ${ref};`)
        }
        if (named.trim()) {
            const parts = named.split(',').map(s => s.trim()).filter(Boolean).map(s => {
                const m = s.match(/^([\w$]+)(?:\s+as\s+([\w$]+))?$/)
                if (!m) return null
                const from = m[1]
                const to = m[2] || m[1]
                return declare(to) ? (from === to ? from : `${from}: ${to}`) : null
            }).filter(Boolean)
            if (parts.length) lines.push(`const { ${parts.join(', ')} } = ${ref};`)
        }
    }
    return lines.join('\n')
}

/**
 * 把 ESM 源码包成可执行的工厂函数。
 * mode: 'vue' 返回 SFC 组件对象 / 'js' 返回模块命名空间 / 'render' 返回 render 函数
 */
function wrapModule(code, imports, mode) {
    const declared = new Set()
    const injections = buildInjections(imports, declared)
    let body = code
    let tail = ''

    if (mode === 'js') {
        const named = []
        let hasDefault = false
        body = body.replace(/(^|\n)\s*export\s+default\s+/g, (m, p) => {
            hasDefault = true
            return `${p}const __default__ = `
        })
        body = body.replace(/\bexport\s+(async\s+)?(function|const|let|var|class)\s+([\w$]+)/g,
            (m, asyncKw, kw, name) => {
                named.push({exported: name, local: name})
                return `${asyncKw || ''}${kw} ${name}`
            })
        body = body.replace(/\bexport\s*\{([^}]*)\}\s*;?/g, (m, inner) => {
            for (const piece of inner.split(',')) {
                const seg = piece.trim()
                if (!seg) continue
                const mm = seg.match(/^([\w$]+)(?:\s+as\s+([\w$]+))?$/)
                if (mm) named.push({exported: mm[2] || mm[1], local: mm[1]})
            }
            return ''
        })
        body = body.replace(/\bexport\s+\*\s+from\s*['"][^'"]+['"]\s*;?/g, '')
        const props = named.map(n => (n.exported === n.local ? n.local : `${n.exported}: ${n.local}`))
        if (hasDefault) props.push('default: __default__')
        tail = `return { ${props.join(', ')} };`
    } else if (mode === 'render') {
        body = body
            .replace(/\bexport\s+function\s+render\b/, 'function render')
            .replace(/\bexport\s+const\s+render\b/, 'const render')
        tail = 'return render;'
    } else {
        // .vue：compileScript 通过 genDefaultAs 产出 __sfc__；这里再兜一层 export default
        if (!/\b__sfc__\b/.test(body)) {
            body = body.replace(/\bexport\s+default\b/, 'const __sfc__ =')
        }
        body = body.replace(/\bexport\s*\{[^}]*\}\s*;?/g, '')
        tail = 'return __sfc__;'
    }
    return `"use strict";\n${injections}\n${body}\n${tail}`
}

/* ------------------------------------------------------------------ *
 * 样式注入
 * ------------------------------------------------------------------ */

const styleNodes = new Map()

function upsertStyle(key, css, attr) {
    let node = styleNodes.get(key)
    if (!node) {
        node = document.createElement('style')
        node.setAttribute(attr, key.slice(key.indexOf(':') + 1))
        document.head.appendChild(node)
        styleNodes.set(key, node)
    }
    if (node.textContent !== css) node.textContent = css
}

function dropStyle(key) {
    const node = styleNodes.get(key)
    if (node && node.parentNode) node.parentNode.removeChild(node)
    styleNodes.delete(key)
}

/**
 * 让 head 里的样式与当前缓存状态对齐：
 *   - .css 覆盖：有覆盖就注入到 head 末尾，压过 Vite 打包样式；
 *   - SFC scoped 样式：只在对应文件仍处于缓存生效状态时保留。
 */
function syncStyles() {
    for (const key of [...styleNodes.keys()]) {
        const sep = key.indexOf(':')
        const kind = key.slice(0, sep)
        const path = key.slice(sep + 1)
        if (kind === 'css' && !hasLiveOverride(path)) dropStyle(key)
        if (kind === 'sfc' && !hasLiveOverride(path)) dropStyle(key)
    }
    const paths = new Set([...Object.keys(vfsState.overrides), ...Object.keys(vfsState.preview)])
    for (const path of paths) {
        if (!path.endsWith('.css')) continue
        if (!hasLiveOverride(path)) continue
        upsertStyle(`css:${path}`, getEffectiveFile(path), 'data-vfs-css')
    }
}

/** 启动时调用：把缓存里的全局样式挂上去 */
export function initVfsStyles() {
    syncStyles()
    watch(vfsVersion, syncStyles)
}

/* ------------------------------------------------------------------ *
 * 组件编译
 * ------------------------------------------------------------------ */

const compileCache = new Map()
const compilingStack = new Set()

/**
 * 缓存必须跟着 vfsVersion 走：父组件编译时会把子组件「解析结果」一起固定下来，
 * 如果 Save / 撤销后继续复用旧的父组件模块，页面就会一直显示旧子组件。
 * 版本一变就整体清空，只重编受影响的组件图。
 */
let cacheVersion = -1

function ensureCacheVersion() {
    if (cacheVersion !== vfsVersion.value) {
        compileCache.clear()
        cacheVersion = vfsVersion.value
    }
}

async function resolveComponent(path) {
    const p = normalizePath(path)
    if (!hasOverrideInGraph(p)) {
        const native = NATIVE_COMPONENTS[p]
        if (native) return native
        // 新建的自定义子组件（无官方基线）若被用户取消勾选关闭，优雅返回空组件，防止父级崩溃
        return {
            name: `DisabledCustom(${p.split('/').pop()})`,
            render: () => null
        }
    }
    if (compilingStack.has(p)) {
        // 循环 import：退回原生实现或空组件，避免无限递归
        return NATIVE_COMPONENTS[p] || {name: 'VfsCircular', render: () => null}
    }
    return compileComponent(p)
}

/** 把一个 import 说明符解析成模块命名空间 */
async function resolveModule(fromPath, source) {
    if (BARE_MODULES[source]) return BARE_MODULES[source]
    if (source === 'hls.js') return {default: await loadHls()}
    if (!source.startsWith('.') && !source.startsWith('/') && !source.startsWith('src/')) {
        throw new Error(`不支持在缓存代码里 import 新的 npm 包：${source}`)
    }
    const dep = resolveSpecifier(fromPath, source)
    if (!dep) throw new Error(`无法解析 import：${source}`)

    if (dep.endsWith('.css')) {
        if (hasLiveOverride(dep)) upsertStyle(`css:${dep}`, getEffectiveFile(dep), 'data-vfs-css')
        return {}
    }
    if (dep.endsWith('.vue')) {
        return {default: await resolveComponent(dep)}
    }
    if (CORE_MODULES[dep]) {
        return CORE_MODULES[dep]
    }
    if (!baselineOf(dep)) throw new Error(`文件不存在：${dep}`)
    return evalModule(dep)
}

async function evalVueScript(path, code) {
    const {code: stripped, imports} = extractImports(code)
    const deps = {}
    for (const imp of imports) deps[imp.source] = await resolveModule(path, imp.source)
    let factory
    try {
        factory = new Function('__deps', wrapModule(stripped, imports, 'vue'))
    } catch (e) {
        throw new Error(`脚本语法错误：${e.message}`)
    }
    return factory(deps)
}

async function evalRender(path, code) {
    const {code: stripped, imports} = extractImports(code)
    const deps = {}
    for (const imp of imports) deps[imp.source] = BARE_MODULES[imp.source] || {}
    let factory
    try {
        factory = new Function('__deps', wrapModule(stripped, imports, 'render'))
    } catch (e) {
        throw new Error(`模板语法错误：${e.message}`)
    }
    return factory(deps)
}

/** 编译（或取缓存）一个 SFC，返回 Vue 组件对象 */
export async function compileComponent(rawPath) {
    const path = normalizePath(rawPath)
    const source = getEffectiveFile(path)
    if (!source) throw new Error(`文件为空或不存在：${path}`)
    ensureCacheVersion()
    const key = `${path}::${hash(source)}`
    if (compileCache.has(key)) return compileCache.get(key)

    const task = (async () => {
        const sfc = await loadCompiler()
        const id = `data-v-${hash(path)}`
        const {descriptor, errors} = sfc.parse(source, {filename: path})
        if (errors && errors.length) {
            throw new Error(`SFC 解析失败：${errors[0].message || errors[0]}`)
        }
        const hasSetup = !!descriptor.scriptSetup
        if (!descriptor.template && !descriptor.script && !hasSetup) {
            throw new Error('组件既没有 template 也没有 script')
        }

        let scriptCode = ''
        let templateCode = ''
        if (descriptor.script || hasSetup) {
            const compiled = sfc.compileScript(descriptor, {
                id,
                genDefaultAs: '__sfc__',
                inlineTemplate: !!(descriptor.template && hasSetup),
                templateOptions: {compilerOptions: {scopeId: id}}
            })
            scriptCode = compiled.content
            if (descriptor.template && !hasSetup) {
                const tpl = sfc.compileTemplate({
                    source: descriptor.template.content,
                    filename: path,
                    id,
                    compilerOptions: {bindingMetadata: compiled.bindings, scopeId: id}
                })
                if (tpl.errors && tpl.errors.length) {
                    throw new Error(`模板编译失败：${tpl.errors[0].message || tpl.errors[0]}`)
                }
                templateCode = tpl.code
            }
        } else if (descriptor.template) {
            const tpl = sfc.compileTemplate({
                source: descriptor.template.content,
                filename: path,
                id,
                compilerOptions: {scopeId: id}
            })
            if (tpl.errors && tpl.errors.length) {
                throw new Error(`模板编译失败：${tpl.errors[0].message || tpl.errors[0]}`)
            }
            templateCode = tpl.code
            scriptCode = 'const __sfc__ = {};'
        }

        compilingStack.add(path)
        try {
            const mod = await evalVueScript(path, scriptCode || 'const __sfc__ = {};')
            if (templateCode) mod.render = await evalRender(path, templateCode)
            if (!mod || typeof mod !== 'object') throw new Error('组件脚本没有导出组件对象')
            mod.__scopeId = id
            mod.__file = path
            await injectSfcStyles(path, descriptor, sfc, id)
            return mod
        } finally {
            compilingStack.delete(path)
        }
    })()

    compileCache.set(key, task)
    try {
        return await task
    } catch (e) {
        compileCache.delete(key)
        // 记下真正失败的文件：父组件可能因为子组件报错而整体编译失败，
        // 错误卡片必须指向子组件，否则「回滚默认」会打在没改过的父组件上。
        if (e && !e.vfsPath) e.vfsPath = path
        throw e
    }
}

async function injectSfcStyles(path, descriptor, sfc, id) {
    if (!descriptor.styles || !descriptor.styles.length) return
    const chunks = []
    for (const style of descriptor.styles) {
        if (style.lang) throw new Error(`暂不支持预处理器样式：<style lang="${style.lang}">`)
        const res = await sfc.compileStyleAsync({
            source: style.content,
            filename: path,
            id,
            scoped: !!style.scoped,
            isProd: false
        })
        if (res.errors && res.errors.length) {
            throw new Error(`样式编译失败：${res.errors[0].message || res.errors[0]}`)
        }
        chunks.push(res.code)
    }
    upsertStyle(`sfc:${path}`, chunks.join('\n'), 'data-vfs-sfc')
}

/** 求值一个普通 .js 模块（有覆盖时才会走到） */
async function evalModule(path) {
    const source = getEffectiveFile(path)
    ensureCacheVersion()
    const key = `js:${path}::${hash(source)}`
    if (compileCache.has(key)) return compileCache.get(key)
    const task = (async () => {
        const {code, imports} = extractImports(source)
        compilingStack.add(path)
        try {
            const deps = {}
            for (const imp of imports) deps[imp.source] = await resolveModule(path, imp.source)
            let factory
            try {
                factory = new Function('__deps', wrapModule(code, imports, 'js'))
            } catch (e) {
                throw new Error(`脚本语法错误：${e.message}`)
            }
            return factory(deps)
        } finally {
            compilingStack.delete(path)
        }
    })()
    compileCache.set(key, task)
    try {
        return await task
    } catch (e) {
        compileCache.delete(key)
        throw e
    }
}

/* ------------------------------------------------------------------ *
 * 错误边界
 * ------------------------------------------------------------------ */

const boundaryStyle = {
    wrap: {
        margin: '18px',
        padding: '22px 24px',
        borderRadius: '16px',
        border: '1px solid rgba(255, 107, 129, .32)',
        background: 'linear-gradient(160deg, rgba(40, 16, 32, .96), rgba(12, 10, 26, .98))',
        boxShadow: '0 18px 48px rgba(0, 0, 0, .5)',
        fontFamily: '"PingFang SC","Microsoft YaHei",system-ui,sans-serif',
        color: '#f2e6ee'
    },
    title: {fontSize: '18px', fontWeight: '700', marginBottom: '10px', color: '#ffb3bf'},
    msg: {
        fontSize: '14px',
        lineHeight: '1.75',
        color: '#c9b7c8',
        margin: '0 0 16px'
    },
    row: {display: 'flex', gap: '10px', flexWrap: 'wrap'},
    btn: {
        border: '1px solid rgba(140, 170, 255, .34)',
        background: 'rgba(255, 255, 255, .06)',
        color: '#dbe4ff',
        borderRadius: '10px',
        padding: '9px 16px',
        fontSize: '13.5px',
        cursor: 'pointer'
    },
    danger: {
        border: '1px solid rgba(255, 107, 129, .4)',
        background: 'rgba(255, 107, 129, .14)',
        color: '#ffa8b5',
        borderRadius: '10px',
        padding: '9px 16px',
        fontSize: '13.5px',
        cursor: 'pointer'
    }
}

function notify(msg) {
    if (typeof window !== 'undefined') {
        window.dispatchEvent(new CustomEvent('ai-vfs-toast', {detail: msg}))
    }
}

const VfsErrorCard = defineComponent({
    name: 'VfsErrorCard',
    props: {path: String, message: String},
    setup(props) {
        if (props.message) console.error('[vfs] 缓存代码执行异常：', props.path, props.message)
        const undo = () => {
            const r = undoLastSave()
            notify(r.ok ? '已撤销这次改动，页面恢复正常' : (r.reason || '没有可撤销的历史'))
        }
        const reset = () => {
            const r = resetToDefault([props.path])
            notify(r.ok ? '已还原为初始版本' : (r.reason || '还原失败'))
        }
        return () => h('div', {class: 'vfs-error-card', style: boundaryStyle.wrap}, [
            h('div', {style: boundaryStyle.title}, '⚠ 这次的改动没能生效'),
            h('div', {style: boundaryStyle.msg},
                '页面已自动跳过出错的改动，其它内容不受影响。可以撤销这次改动，或全部还原到初始状态。'),
            h('div', {style: boundaryStyle.row}, [
                h('button', {style: boundaryStyle.btn, onClick: undo}, '撤销这次改动'),
                h('button', {style: boundaryStyle.danger, onClick: reset}, '全部还原')
            ])
        ])
    }
})

const VfsLoading = () => h('div', {
    style: {
        margin: '18px',
        padding: '16px 18px',
        borderRadius: '12px',
        border: '1px dashed rgba(102,126,234,.35)',
        color: '#6b72a8',
        fontSize: '13px',
        background: 'rgba(102,126,234,.04)'
    }
}, '⚡ 正在编译浏览器缓存中的前端代码…')

/**
 * 把一个路由组件包成「有缓存修改就编译缓存版本，否则直接用原生组件」的边界组件。
 * 组件内部任何渲染异常都会被接住，并给出两个回滚按钮，避免整页白屏。
 */
export function withVfsComponent(path, Fallback) {
    const p = normalizePath(path)
    return defineComponent({
        name: `VfsBoundary(${p.split('/').pop()})`,
        inheritAttrs: false,
        setup(_, {attrs, slots}) {
            const error = ref(null)
            const loading = ref(false)
            const comp = shallowRef(null)
            let token = 0

            const load = async () => {
                const my = ++token
                error.value = null
                if (!hasOverrideInGraph(p)) {
                    comp.value = null
                    loading.value = false
                    return
                }
                loading.value = true
                try {
                    const c = await compileComponent(p)
                    if (my === token) comp.value = c
                } catch (e) {
                    if (my === token) {
                        comp.value = null
                        error.value = e
                    }
                } finally {
                    if (my === token) loading.value = false
                }
            }

            onMounted(load)
            watch(vfsVersion, load)

            onErrorCaptured((err) => {
                error.value = err
                return false
            })

            return () => {
                if (error.value) {
                    return h(VfsErrorCard, {
                        path: error.value.vfsPath || p,
                        message: String(error.value.message || error.value)
                    })
                }
                const Render = comp.value
                if (Render) return h(Render, attrs, slots)
                if (loading.value) return h(VfsLoading)
                return h(Fallback, attrs, slots)
            }
        }
    })
}
