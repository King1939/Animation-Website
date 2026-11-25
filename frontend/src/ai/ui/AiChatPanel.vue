<script setup>
import {computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch} from 'vue'
import {useRoute} from 'vue-router'
import {
    clearStaged,
    isPreviewing,
    resetToDefault,
    saveStaged,
    startPreview,
    stopPreview,
    undoLastSave,
    vfsState,
    vfsVersion
} from '../vfs'
import {buildSystemPrompt, isConfigured, runAgent, saveModelConfig} from '../llmClient'
import AiLockScreen from './AiLockScreen.vue'
import AiWorking from './AiWorking.vue'

const emit = defineEmits(['go-settings', 'go-components'])
const route = useRoute()

const KEY_ACTIVE_CHAT = 'ai_chat_active_v1'
const KEY_ARCHIVE_CHAT = 'ai_chat_archives_v1'

const messages = ref([])
const historySessions = ref([])
const showHistoryList = ref(false)
const clearArmed = ref(false)
let clearTimer = null

const input = ref('')
const busy = ref(false)
const msgsEl = ref(null)
const textareaEl = ref(null)
const resetArmed = ref(false)
const noticeText = ref('')
let noticeTimer = null
let resetTimer = null
let controller = null
let rafPending = false

/**
 * 工作期间锁住整页。
 *
 * 延迟 800ms 再出现：一问一答的秒回不值得闪一下遮罩，而真正改代码的请求
 * 动辄十几秒，这 800ms 看不出来。busy 归零（成功 / 失败 / 中止）立刻解锁。
 */
const LOCK_DELAY = 800
const locked = ref(false)
let lockTimer = null

watch(busy, (working) => {
    if (lockTimer) {
        clearTimeout(lockTimer)
        lockTimer = null
    }
    if (!working) {
        locked.value = false
        return
    }
    lockTimer = setTimeout(() => {
        lockTimer = null
        locked.value = true
    }, LOCK_DELAY)
})

/** 只给用户看页面名，不暴露源文件名 */
const pageLabel = computed(() => route.meta?.title || '当前页面')

const quickPrompts = [
    '把当前页面的主色调换成星空蓝',
    '给顶栏加一点毛玻璃质感',
    '把卡片圆角和间距调得更舒服'
]

const stagedItems = computed(() => {
    vfsVersion.value
    return Object.values(vfsState.staged)
})

const historyCount = computed(() => {
    vfsVersion.value
    return vfsState.history.length
})

const previewing = computed(() => {
    vfsVersion.value
    return isPreviewing()
})

function notify(msg) {
    window.dispatchEvent(new CustomEvent('ai-vfs-toast', {detail: msg}))
}

function flash(msg) {
    noticeText.value = msg
    if (noticeTimer) clearTimeout(noticeTimer)
    noticeTimer = setTimeout(() => {
        noticeText.value = ''
        noticeTimer = null
    }, 3600)
}

/** 流式阶段同样不能把协议标签和代码吐给用户看 */
function streamPreview(text, keepCode = false) {
    const raw = String(text || '')
    const cut = raw.search(/<(read_file|write_file|replace_file|self_check|item)\b/)
    const head = cut >= 0 ? raw.slice(0, cut) : raw
    const body = keepCode
        // 提问场景答案本身可能是代码：围栏符号去掉，内容留着
        ? head.replace(/```[\w-]*\n?/g, '')
        : head.replace(/```[\s\S]*$/, '')
    return body
        .replace(/<intent\b[^>]*>[\s\S]*?<\/intent>/gi, '')
        .replace(/<\/?intent\b[^>]*>/gi, '')
        .replace(/\/src\/[\w./-]+/g, '相关页面')
        .replace(/[\w-]+\.(vue|js|css)\b/g, '页面文件')
        .replace(/`[^`\n]*`/g, '')
        .trim()
}

/** 把技术原因翻译成用户能看懂的一句话，避免出现「没生效」却没有解释 */
function plainReason(reason) {
    const r = String(reason || '')
    if (/安全|白名单|锁定|不允许|受保护|不开放/.test(r)) return '这个位置不允许修改，已经跳过'
    if (/未找到|出现多次/.test(r)) return '要改的那段原内容没对上，这次改动没有写进去'
    if (/相同|没有产生/.test(r)) return '改完和原来一模一样，等于没有生效'
    if (/超过|太大/.test(r)) return '文件太大，已经拒绝写入'
    if (/格式|格式不正确/.test(r)) return '内容格式不对，没有写进去'
    return '这次改动没有写进去'
}

function uniqueReasons(list) {
    return [...new Set((list || []).map(plainReason))]
}

function scrollToBottom() {
    if (rafPending) return
    rafPending = true
    requestAnimationFrame(() => {
        rafPending = false
        const el = msgsEl.value
        if (el) el.scrollTop = el.scrollHeight
    })
}

function autoGrow() {
    const el = textareaEl.value
    if (!el) return
    el.style.height = 'auto'
    el.style.height = `${Math.min(el.scrollHeight, 128)}px`
}

async function send(preset) {
    const text = String(preset || input.value || '').trim()
    if (!text || busy.value) return
    if (!isConfigured()) {
        flash('还差一步：先在右上角「模型配置」里填好接口和 Key')
        return
    }
    saveModelConfig()
    input.value = ''
    await nextTick(autoGrow)

    messages.value.push({id: `u${Date.now()}`, role: 'user', text, raw: text, status: 'done'})
    const assistant = reactive({
        id: `a${Date.now()}`,
        role: 'assistant',
        text: '',
        raw: '',
        status: 'streaming',
        streamText: '',
        readCount: 0,
        patchOk: 0,
        patchBad: 0,
        failures: [],
        notice: '',
        errorText: '',
        checking: false,
        verified: 0,
        asks: [],
        incomplete: false,
        missing: [],
        verifyReason: '',
        resumeNote: '',
        truncated: false,
        mode: 'edit',
        askMode: false
    })
    messages.value.push(assistant)
    busy.value = true
    persistActiveChat()
    scrollToBottom()

    const history = messages.value
        .slice(0, -1)
        .filter(m => (m.raw || m.text || '').trim())
        .map(m => ({role: m.role, content: m.raw || m.text}))

    controller = new AbortController()
    try {
        const result = await runAgent({
            messages: history,
            request: text,
            systemPrompt: buildSystemPrompt({
                routePath: route.fullPath,
                viewFile: route.meta?.vfsView || '',
                request: text
            }),
            signal: controller.signal,
            onEvent: (evt) => {
                if (evt.type === 'delta') {
                    // 核对阶段的正文是「都改好了 + 自查表」，没必要混进已经说过的说明里
                    if (!assistant.checking) assistant.streamText += evt.text
                    // 模型一表态是提问，就把工作动画从「动手改」切成「回答」
                    if (!assistant.askMode && /<intent>\s*ask\s*<\/intent>/i.test(assistant.streamText)) {
                        assistant.askMode = true
                    }
                    // 续写接上了，提示可以撤掉，正文会自然往下长
                    if (assistant.resumeNote) assistant.resumeNote = ''
                    scrollToBottom()
                } else if (evt.type === 'read') {
                    assistant.readCount += evt.paths.length
                } else if (evt.type === 'resume') {
                    // 输出撞到长度上限：不清空已显示的正文，接着往下写
                    assistant.resumeNote = '这段比较长，正在自动接着写…'
                } else if (evt.type === 'phase') {
                    assistant.checking = evt.phase === 'verify'
                } else if (evt.type === 'notice') {
                    assistant.notice = evt.text || ''
                    // 换了一轮重新来，上一轮的半成品文字不再展示
                    assistant.streamText = ''
                } else if (evt.type === 'verify') {
                    // 收尾核对：动画切成「核对」状态，但已经说过的正文保留，不再清空
                    if (evt.phase === 'start') {
                        assistant.checking = true
                    } else if (evt.phase === 'retry') {
                        assistant.checking = true
                        assistant.notice = evt.reason ? `自查没通过（${evt.reason}），正在补齐` : '自查没通过，正在补齐'
                    } else if (evt.phase === 'pass') {
                        assistant.verified = evt.total || 0
                        assistant.asks = evt.asks || []
                        assistant.checking = false
                    } else if (evt.phase === 'fail') {
                        assistant.incomplete = true
                        assistant.missing = evt.pending || []
                        assistant.verifyReason = evt.reason || ''
                        assistant.checking = false
                    }
                } else if (evt.type === 'patch') {
                    if (evt.patch.ok) {
                        assistant.patchOk += 1
                    } else {
                        assistant.patchBad += 1
                        assistant.failures.push(evt.patch.reason || '')
                    }
                }
            }
        })
        assistant.raw = result.raw || result.reply || ''
        assistant.text = result.reply || '（模型没有返回文字说明）'
        assistant.status = 'done'
        assistant.checking = false
        assistant.resumeNote = ''
        assistant.mode = result.mode || 'edit'
        assistant.askMode = assistant.mode === 'ask'
        // 自动续写了几次仍被截断：如实说一声，别让用户以为已经说完了
        assistant.truncated = !!result.truncated
        if (result.incomplete) assistant.incomplete = true
        if (assistant.notice && /第一版没对上原文/.test(assistant.notice)) {
            assistant.notice = assistant.patchOk ? '第一版没对上原文，已经自动重新核对' : ''
        }
        if (assistant.patchOk) {
            notify(`已生成 ${assistant.patchOk} 处改动，确认后点「保存并生效」`)
        }
    } catch (e) {
        if (e.name === 'AbortError') {
            assistant.status = 'done'
            assistant.text = assistant.streamText ? '已停止生成（本轮没有产生改动）' : '已停止生成'
        } else {
            assistant.status = 'error'
            assistant.errorText = e.message || String(e)
            assistant.text = ''
        }
    } finally {
        busy.value = false
        controller = null
        persistActiveChat()
        scrollToBottom()
    }
}

function stop() {
    if (controller) controller.abort()
}

function activeChatKey(scope) {
    return `${KEY_ACTIVE_CHAT}::${scope || 'default'}`
}

function archiveChatKey(scope) {
    return `${KEY_ARCHIVE_CHAT}::${scope || 'default'}`
}

function loadChatData(scope) {
    if (!scope) {
        messages.value = []
        historySessions.value = []
        return
    }
    try {
        const rawActive = localStorage.getItem(activeChatKey(scope))
        messages.value = rawActive ? JSON.parse(rawActive) : []
    } catch (e) {
        messages.value = []
    }

    try {
        const rawArchives = localStorage.getItem(archiveChatKey(scope))
        historySessions.value = rawArchives ? JSON.parse(rawArchives) : []
    } catch (e) {
        historySessions.value = []
    }
}

function persistActiveChat() {
    if (!vfsState.scope) return
    try {
        const toSave = messages.value
            .filter(m => m.role === 'user' || m.text || m.raw || m.status === 'done')
            .map(m => ({
                id: m.id,
                role: m.role,
                text: m.text,
                raw: m.raw || m.text,
                status: m.status === 'streaming' ? 'done' : m.status,
                mode: m.mode || 'edit',
                askMode: !!m.askMode,
                patchOk: m.patchOk || 0,
                patchBad: m.patchBad || 0,
                verified: m.verified || 0,
                truncated: !!m.truncated,
                asks: Array.isArray(m.asks) ? m.asks : [],
                at: m.at || Date.now()
            }))
            .slice(-60)
        localStorage.setItem(activeChatKey(vfsState.scope), JSON.stringify(toSave))
    } catch (e) {
        /* 忽略存储配额错误 */
    }
}

function persistArchives() {
    if (!vfsState.scope) return
    try {
        localStorage.setItem(archiveChatKey(vfsState.scope), JSON.stringify(historySessions.value.slice(0, 15)))
    } catch (e) {
        /* 忽略 */
    }
}

/** 开启新对话：自动保存上轮对话到历史归档 */
function startNewChat() {
    if (busy.value) return
    if (!messages.value.length) {
        flash('当前已经是新对话了')
        return
    }
    const firstUser = messages.value.find(m => m.role === 'user')
    const title = firstUser && firstUser.text ? firstUser.text.slice(0, 24) : '历史对话'
    historySessions.value.unshift({
        id: `sess_${Date.now()}`,
        title,
        time: Date.now(),
        messages: JSON.parse(JSON.stringify(messages.value))
    })
    persistArchives()

    messages.value = []
    persistActiveChat()
    showHistoryList.value = false
    notify('已开启新对话，上一轮对话已自动归档至历史记录')
}

/** 清空当前记录（二次点击确认防误触） */
function doClearActive() {
    if (!clearArmed.value) {
        clearArmed.value = true
        if (clearTimer) clearTimeout(clearTimer)
        clearTimer = setTimeout(() => {
            clearArmed.value = false
            clearTimer = null
        }, 4000)
        return
    }
    clearArmed.value = false
    if (clearTimer) clearTimeout(clearTimer)
    messages.value = []
    persistActiveChat()
    showHistoryList.value = false
    notify('当前对话记录已清空')
}

function restoreSession(session) {
    if (!session || !session.messages) return
    messages.value = JSON.parse(JSON.stringify(session.messages))
    persistActiveChat()
    showHistoryList.value = false
    notify(`已恢复历史对话：${session.title}`)
    nextTick(scrollToBottom)
}

function deleteSession(idx) {
    historySessions.value.splice(idx, 1)
    persistArchives()
}

function formatSessionTime(timestamp) {
    if (!timestamp) return ''
    const d = new Date(timestamp)
    const pad = (n) => String(n).padStart(2, '0')
    return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function discard() {
    clearStaged()
    notify('已丢弃本次改动，页面回到原来的样子')
}

function togglePreview() {
    if (previewing.value) {
        stopPreview()
        notify('已退出预览')
    } else {
        const ok = startPreview()
        notify(ok ? '正在预览：页面暂时使用这份改动' : '没有可预览的改动')
    }
}

function doSave() {
    const r = saveStaged()
    if (r.ok) {
        notify(`已生效：${r.saved.length} 处改动已保存到本机浏览器`)
    }
    if (r.failed && r.failed.length) {
        notify(`有 ${r.failed.length} 处改动未保存：${r.failed.map(f => f.reason).join('；')}`)
    }
}

function doUndo() {
    const r = undoLastSave()
    notify(r.ok ? `已撤销上一步，恢复 ${r.restored.length} 处改动` : (r.reason || '没有可撤销的历史'))
}

function doReset() {
    if (!resetArmed.value) {
        resetArmed.value = true
        if (resetTimer) clearTimeout(resetTimer)
        resetTimer = setTimeout(() => {
            resetArmed.value = false
            resetTimer = null
        }, 4000)
        return
    }
    resetArmed.value = false
    if (resetTimer) clearTimeout(resetTimer)
    const r = resetToDefault()
    notify(r.ok ? `已全部还原（${r.reset.length} 处）` : (r.reason || '还原失败'))
}

function onPrefill(e) {
    if (e.detail) {
        input.value = e.detail
        nextTick(() => {
            autoGrow()
            if (textareaEl.value) textareaEl.value.focus()
        })
    }
}

onMounted(() => {
    autoGrow()
    loadChatData(vfsState.scope)
    window.addEventListener('ai-chat-prefill', onPrefill)
    nextTick(scrollToBottom)
})

onBeforeUnmount(() => {
    window.removeEventListener('ai-chat-prefill', onPrefill)
    if (noticeTimer) clearTimeout(noticeTimer)
    if (resetTimer) clearTimeout(resetTimer)
    if (lockTimer) clearTimeout(lockTimer)
    if (clearTimer) clearTimeout(clearTimer)
    if (controller) controller.abort()
})

watch(() => vfsState.scope, (next) => {
    loadChatData(next)
    if (controller) controller.abort()
})
</script>

<template>
  <div class="chat">
    <div class="chat-head">
      <div class="where">
        <span class="where-dot"></span>
        正在改<b>{{ pageLabel }}</b>
      </div>
      <div class="chat-head-btns">
        <button class="aiv-btn sm ghost head-btn" title="开启新一轮对话（自动归档当前对话）" @click="startNewChat">
          ➕ 新对话
        </button>
        <button
            v-if="historySessions.length"
            class="aiv-btn sm ghost head-btn"
            :class="{ on: showHistoryList }"
            title="查看历史对话记录"
            @click="showHistoryList = !showHistoryList"
        >
          📜 历史 ({{ historySessions.length }})
        </button>
        <button
            v-if="messages.length"
            class="aiv-btn sm danger ghost head-btn clear-btn"
            :class="{ armed: clearArmed }"
            title="彻底清空当前对话记录"
            @click="doClearActive"
        >
          {{ clearArmed ? '确认清空？' : '🗑 清空' }}
        </button>
      </div>
    </div>

    <!-- 历史对话抽屉卡片 -->
    <transition name="aiv-pop">
      <div v-if="showHistoryList" class="history-drawer">
        <div class="history-head">
          <span class="history-title">📜 历史对话归档 ({{ historySessions.length }})</span>
          <button class="history-close-btn" @click="showHistoryList = false">✕</button>
        </div>
        <div class="history-list">
          <div v-for="(session, idx) in historySessions" :key="session.id" class="history-item">
            <div class="item-info" title="点击恢复此对话" @click="restoreSession(session)">
              <div class="item-title">{{ session.title }}</div>
              <div class="item-meta">{{ formatSessionTime(session.time) }} · {{ session.messages.length }} 条记录</div>
            </div>
            <button class="item-del" title="删除此历史" @click.stop="deleteSession(idx)">✕</button>
          </div>
        </div>
      </div>
    </transition>

    <div ref="msgsEl" class="msgs">
      <div v-if="!messages.length" class="empty">
        <div class="empty-orb">✦</div>
        <p class="empty-title">说说你想改什么</p>
        <p class="empty-sub">
          AI 会自己找到该改的地方，先给你预览，满意了再保存。改坏了也能一键还原。
        </p>
        <div class="quick">
          <button v-for="q in quickPrompts" :key="q" @click="send(q)">{{ q }}</button>
        </div>
        <div v-if="!isConfigured()" class="cfg-hint">
          <span>还差一步：填好模型接口才能开始</span>
          <button class="aiv-btn sm" @click="emit('go-settings')">去配置</button>
        </div>
      </div>

      <div v-for="m in messages" :key="m.id" class="msg" :class="m.role">
        <div v-if="m.role === 'assistant'" class="avatar">✦</div>
        <div class="bubble">
          <template v-if="m.role === 'user'">
            <span class="user-text">{{ m.text }}</span>
          </template>
          <template v-else>
            <div v-if="m.status === 'streaming'" class="stream">
              <AiWorking :mode="m.askMode ? 'answer' : (m.checking ? 'verify' : 'work')"/>
              <div v-if="streamPreview(m.streamText, m.askMode)" class="stream-body">
                <pre>{{ streamPreview(m.streamText, m.askMode) }}</pre>
                <span class="caret"></span>
              </div>
              <div v-if="m.resumeNote" class="resume-tip" data-testid="resume-tip">{{ m.resumeNote }}</div>
            </div>
            <template v-else>
              <p v-if="m.text" class="reply">{{ m.text }}</p>
              <div v-if="m.truncated" class="cut-tip" data-testid="truncated-tip">
                这段回复太长，还没说完。可以说「接着说」让我接着往下写。
              </div>
              <div v-if="m.notice" class="auto-read">{{ m.notice }}</div>
              <div v-if="m.readCount" class="auto-read">已自动查看页面相关代码</div>
              <div v-if="m.patchOk" class="changed">
                <span class="changed-ico">✎</span>
                {{ m.patchOk }} 处改动已准备好，等你确认
              </div>
              <div v-if="m.patchBad" class="changed bad">
                <div class="bad-head">
                  <span class="changed-ico">⚠</span>
                  {{ m.patchBad }} 处改动没能写进去
                </div>
                <ul class="why">
                  <li v-for="(r, i) in uniqueReasons(m.failures)" :key="i">{{ r }}</li>
                </ul>
                <div v-if="!m.patchOk" class="bad-tip">页面还是原来的样子，可以让助手再来一次。</div>
              </div>
              <div v-if="m.verified" class="verified" data-testid="verify-pass">
                <span class="verified-ico">✓</span>
                已逐条核对 {{ m.verified }} 项需求，全部做到
              </div>
              <div v-if="m.asks.length" class="ask-card" data-testid="verify-ask">
                <div class="ask-head">还有 {{ m.asks.length }} 项需要你确认</div>
                <ul class="why">
                  <li v-for="(a, i) in m.asks" :key="i">{{ a }}</li>
                </ul>
              </div>
              <div v-if="m.incomplete" class="changed bad verify-bad" data-testid="verify-bad">
                <div class="bad-head">
                  <span class="changed-ico">⚠</span>
                  这次只做到一部分
                </div>
                <ul v-if="m.missing.length" class="why">
                  <li v-for="(p, i) in m.missing" :key="i">{{ p }}</li>
                </ul>
                <div class="bad-tip">{{ m.verifyReason || '有一条没能改进去' }}，可以再具体说一句，我接着改。</div>
              </div>
              <div v-if="m.status === 'error'" class="err">
                <b>请求失败</b>
                <span>{{ m.errorText }}</span>
              </div>
            </template>
          </template>
        </div>
      </div>

      <div v-if="stagedItems.length" class="staged-card" data-testid="staged-card">
        <div class="staged-head">
          <span class="staged-title">✦ {{ stagedItems.length }} 处改动等你验收</span>
          <button class="aiv-btn sm ghost" @click="discard">全部丢弃</button>
        </div>
        <p class="staged-tip">可以先预览效果，满意再保存；保存后也能随时撤销。</p>
        <div class="staged-foot">
          <button class="aiv-btn sm" @click="togglePreview">
            {{ previewing ? '⏹ 退出预览' : '👁 预览效果' }}
          </button>
          <span v-if="previewing" class="preview-tip">预览中，刷新页面即恢复</span>
        </div>
      </div>
    </div>

    <div class="composer">
      <textarea ref="textareaEl" v-model="input" data-testid="ai-input" rows="1"
                placeholder="例如：把这一页的配色换成星空蓝，标题再大一点"
                @input="autoGrow" @keydown.enter.exact.prevent="send()"></textarea>
      <button v-if="!busy" class="send-btn" data-testid="ai-send" :disabled="!input.trim()" title="发送"
              @click="send()">↑
      </button>
      <button v-else class="stop-btn" title="停止生成" @click="stop">■</button>
    </div>

    <div class="foot">
      <div class="aiv-warning">
        <span class="warn-ico">⚠</span>
        <span>
          改动保存在当前账号的<b>本机浏览器</b>里。换设备或清除站点数据会失效，重要调整建议先用「导出备份」留一份。
        </span>
      </div>

      <div v-if="stagedItems.length" class="row">
        <button class="aiv-btn primary grow" data-testid="save-btn" @click="doSave">
          保存并生效（{{ stagedItems.length }} 处）
        </button>
        <button class="aiv-btn" @click="discard">丢弃</button>
      </div>

      <div class="row">
        <button class="aiv-btn grow" title="查看并管理所有已存档的自定义组件与生效开关" @click="emit('go-components')">
          🧩 我的组件存档与开关
        </button>
      </div>

      <div class="row">
        <button class="aiv-btn grow" data-testid="undo-btn" :disabled="!historyCount" @click="doUndo">
          ↩ 撤销上一步
        </button>
        <button class="aiv-btn danger grow" data-testid="reset-btn" :class="{armed: resetArmed}" @click="doReset">
          {{ resetArmed ? '再点一次确认还原' : '↺ 全部还原' }}
        </button>
      </div>
      <div v-if="noticeText" class="foot-meta">
        <span class="foot-notice">{{ noticeText }}</span>
      </div>
    </div>

    <AiLockScreen v-if="locked" @stop="stop"/>
  </div>
</template>

<style scoped>
.chat {
    height: 100%;
    display: flex;
    flex-direction: column;
    min-height: 0;
}

/* 顶部当前页面：只显示页面名称 */
.chat-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    padding: 11px 16px;
    border-bottom: 1px solid rgba(126, 152, 255, .12);
    background: rgba(8, 12, 28, .5);
}

.where {
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: var(--aiv-fs-sm);
    color: var(--aiv-muted);
    min-width: 0;
}

.where b {
    color: #dfe8ff;
    font-weight: 600;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
}

.where-dot {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: var(--aiv-cyan);
    box-shadow: 0 0 8px rgba(111, 227, 255, .9);
    flex-shrink: 0;
}

.chat-head-btns {
    display: flex;
    align-items: center;
    gap: 6px;
}

.head-btn {
    padding: 4px 8px;
    font-size: 11.5px;
    border-radius: 8px;
}

.head-btn.on {
    background: rgba(126, 157, 255, .2);
    border-color: rgba(126, 157, 255, .4);
    color: #fff;
}

.clear-btn.armed {
    background: rgba(255, 107, 129, .22) !important;
    border-color: rgba(255, 107, 129, .6) !important;
    color: #ffa8b5 !important;
}

/* 历史对话抽屉卡片 */
.history-drawer {
    margin: 10px 14px 4px;
    padding: 12px 14px;
    background: rgba(13, 17, 38, .96);
    border: 1px solid rgba(130, 160, 255, .28);
    border-radius: 12px;
    box-shadow: 0 10px 30px rgba(0, 0, 0, .5);
}

.history-head {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 8px;
    padding-bottom: 6px;
    border-bottom: 1px solid rgba(255, 255, 255, .08);
}

.history-title {
    font-size: var(--aiv-fs-xs);
    font-weight: 600;
    color: var(--aiv-ink);
}

.history-close-btn {
    background: transparent;
    border: none;
    color: var(--aiv-muted);
    cursor: pointer;
    font-size: 13px;
    padding: 2px 6px;
    border-radius: 4px;
}

.history-close-btn:hover {
    color: #fff;
}

.history-list {
    max-height: 180px;
    overflow-y: auto;
    display: flex;
    flex-direction: column;
    gap: 6px;
}

.history-item {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 8px 10px;
    background: rgba(255, 255, 255, .03);
    border: 1px solid rgba(255, 255, 255, .07);
    border-radius: 8px;
    transition: all .18s ease;
    gap: 8px;
}

.history-item:hover {
    background: rgba(126, 157, 255, .1);
    border-color: rgba(126, 157, 255, .25);
}

.item-info {
    flex: 1;
    min-width: 0;
    cursor: pointer;
}

.item-title {
    font-size: var(--aiv-fs-xs);
    color: var(--aiv-ink);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    font-weight: 500;
}

.item-meta {
    font-size: 11px;
    color: var(--aiv-faint);
    margin-top: 2px;
}

.item-del {
    background: transparent;
    border: none;
    color: var(--aiv-faint);
    cursor: pointer;
    padding: 4px 6px;
    border-radius: 4px;
    font-size: 12px;
}

.item-del:hover {
    color: var(--aiv-danger);
    background: rgba(255, 107, 129, .15);
}

/* 消息区 */
.msgs {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    padding: 16px 16px 14px;
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.empty {
    margin: auto;
    text-align: center;
    padding: 12px 6px;
    max-width: 356px;
}

.empty-orb {
    width: 56px;
    height: 56px;
    margin: 0 auto 14px;
    border-radius: 18px;
    display: grid;
    place-items: center;
    font-size: 24px;
    color: #dcecff;
    background: radial-gradient(circle at 34% 28%, rgba(110, 150, 255, .4), rgba(20, 16, 50, .9));
    border: 1px solid rgba(150, 190, 255, .26);
    box-shadow: 0 0 26px rgba(110, 120, 255, .3), inset 0 0 18px rgba(130, 170, 255, .25);
    text-shadow: 0 0 10px rgba(160, 210, 255, .9);
}

.empty-title {
    margin: 0 0 8px;
    font-size: var(--aiv-fs-xl);
    font-weight: 700;
    color: #f0f4ff;
    letter-spacing: .3px;
}

.empty-sub {
    margin: 0 0 18px;
    font-size: var(--aiv-fs-sm);
    line-height: 1.75;
    color: var(--aiv-muted);
}

.quick {
    display: flex;
    flex-direction: column;
    gap: 8px;
}

.quick button {
    border: 1px solid var(--aiv-line);
    background: rgba(255, 255, 255, .04);
    color: #c6d1f2;
    border-radius: 12px;
    padding: 11px 13px;
    font-size: var(--aiv-fs-sm);
    text-align: left;
    cursor: pointer;
    transition: all .18s ease;
}

.quick button:hover {
    border-color: rgba(140, 180, 255, .45);
    color: #fff;
    background: rgba(126, 157, 255, .12);
    transform: translateY(-1px);
}

.cfg-hint {
    margin-top: 18px;
    padding: 11px 12px;
    border-radius: 11px;
    background: rgba(255, 190, 90, .09);
    border: 1px solid rgba(255, 190, 90, .26);
    color: #ffd79a;
    font-size: var(--aiv-fs-xs);
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
}

/* 消息气泡 */
.msg {
    display: flex;
    gap: 9px;
    align-items: flex-start;
}

.msg.user {
    justify-content: flex-end;
}

.avatar {
    width: 28px;
    height: 28px;
    flex-shrink: 0;
    border-radius: 9px;
    display: grid;
    place-items: center;
    font-size: 13px;
    color: #e6f4ff;
    background: radial-gradient(circle at 34% 26%, rgba(110, 150, 255, .55), rgba(50, 34, 120, .9));
    border: 1px solid rgba(150, 190, 255, .26);
    box-shadow: 0 0 14px rgba(110, 130, 255, .3);
    margin-top: 3px;
}

.bubble {
    max-width: 86%;
    min-width: 0;
    font-size: var(--aiv-fs-md);
    line-height: 1.75;
}

.msg.user .bubble {
    background: linear-gradient(135deg, rgba(96, 124, 255, .92), rgba(150, 86, 255, .9));
    color: #fff;
    border-radius: 14px 14px 4px 14px;
    padding: 10px 13px;
    box-shadow: 0 8px 22px rgba(90, 90, 255, .3);
    white-space: pre-wrap;
    word-break: break-word;
}

.msg.assistant .bubble {
    background: rgba(255, 255, 255, .045);
    border: 1px solid rgba(140, 170, 255, .18);
    border-radius: 4px 14px 14px 14px;
    padding: 11px 13px;
    color: #dbe3ff;
    min-width: 60px;
    backdrop-filter: blur(3px);
}

.reply {
    margin: 0;
    white-space: pre-wrap;
    word-break: break-word;
}

/* 输出撞到长度上限、正在自动续写时的提示 */
.resume-tip {
    font-size: var(--aiv-fs-xs);
    color: var(--aiv-cyan);
    padding-left: 2px;
    animation: resume-pulse 1.6s ease-in-out infinite;
}

@keyframes resume-pulse {
    0%, 100% { opacity: .55; }
    50% { opacity: 1; }
}

/* 续写几次仍没说完：必须让用户知道，不能装作说完了 */
.cut-tip {
    margin-top: 7px;
    font-size: var(--aiv-fs-sm);
    line-height: 1.55;
    color: #ffd479;
    background: rgba(255, 190, 92, .09);
    border: 1px solid rgba(255, 190, 92, .3);
    border-radius: 9px;
    padding: 7px 10px;
}

.stream {
    display: flex;
    flex-direction: column;
    gap: 4px;
}

.stream-body {
    display: flex;
    align-items: flex-end;
    gap: 5px;
}

.stream pre {
    margin: 0;
    flex: 1;
    min-width: 0;
    font-family: inherit;
    font-size: var(--aiv-fs-md);
    line-height: 1.75;
    white-space: pre-wrap;
    word-break: break-word;
    color: #b7c4e8;
    max-height: 210px;
    overflow: auto;
}

.caret {
    display: inline-block;
    flex-shrink: 0;
    width: 7px;
    height: 14px;
    background: var(--aiv-cyan);
    border-radius: 2px;
    animation: blink 1s steps(2) infinite;
    vertical-align: -2px;
    margin-bottom: 5px;
    box-shadow: 0 0 8px rgba(111, 227, 255, .8);
}

.auto-read {
    margin-top: 8px;
    font-size: 12.5px;
    color: var(--aiv-faint);
}

.changed {
    display: flex;
    align-items: center;
    gap: 6px;
    margin-top: 10px;
    padding: 7px 10px;
    border-radius: 9px;
    background: rgba(69, 224, 164, .09);
    border: 1px solid rgba(69, 224, 164, .24);
    color: #8cf0c8;
    font-size: var(--aiv-fs-xs);
}

.changed.bad {
    display: block;
    background: rgba(255, 107, 129, .09);
    border-color: rgba(255, 107, 129, .26);
    color: #ffaab7;
}

.bad-head {
    display: flex;
    align-items: center;
    gap: 6px;
    font-weight: 600;
}

.why {
    margin: 6px 0 0;
    padding-left: 17px;
    font-size: var(--aiv-fs-xs);
    line-height: 1.7;
    color: #ffbcc6;
}

.bad-tip {
    margin-top: 7px;
    font-size: var(--aiv-fs-xs);
    color: #ff9fae;
    opacity: .9;
}

.changed-ico {
    font-size: 12px;
}

/* 收尾核对：通过 / 待确认 / 未完成 */
.verified {
    display: flex;
    align-items: center;
    gap: 7px;
    margin-top: 10px;
    padding: 7px 10px;
    border-radius: 9px;
    background: linear-gradient(90deg, rgba(69, 224, 164, .13), rgba(69, 224, 164, .03));
    border: 1px solid rgba(69, 224, 164, .28);
    color: #8cf0c8;
    font-size: var(--aiv-fs-xs);
}

.verified-ico {
    width: 16px;
    height: 16px;
    flex-shrink: 0;
    border-radius: 50%;
    display: grid;
    place-items: center;
    font-size: 10px;
    background: rgba(69, 224, 164, .2);
    box-shadow: 0 0 10px rgba(69, 224, 164, .35);
}

.ask-card {
    margin-top: 10px;
    padding: 8px 10px;
    border-radius: 9px;
    background: rgba(255, 190, 90, .08);
    border: 1px solid rgba(255, 190, 90, .26);
    color: #ffd79a;
    font-size: var(--aiv-fs-xs);
}

.ask-head {
    font-weight: 600;
}

.verify-bad .bad-tip {
    opacity: .85;
}

.err {
    margin-top: 8px;
    padding: 9px 11px;
    border-radius: 9px;
    background: rgba(255, 107, 129, .08);
    border: 1px solid rgba(255, 107, 129, .26);
    color: #ffa8b5;
    font-size: var(--aiv-fs-xs);
    word-break: break-word;
    line-height: 1.6;
}

.err b {
    display: block;
    margin-bottom: 3px;
    color: #ff8b9d;
}

/* 待验收卡片 */
.staged-card {
    border: 1px solid rgba(180, 124, 255, .32);
    background: linear-gradient(180deg, rgba(120, 80, 220, .16), rgba(20, 16, 50, .35));
    border-radius: 14px;
    padding: 12px 13px;
    box-shadow: 0 10px 28px rgba(70, 40, 150, .2), inset 0 0 24px rgba(140, 100, 255, .08);
}

.staged-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
}

.staged-title {
    font-size: var(--aiv-fs-md);
    font-weight: 600;
    color: #e2d6ff;
}

.staged-tip {
    margin: 8px 0 10px;
    font-size: var(--aiv-fs-xs);
    line-height: 1.65;
    color: var(--aiv-muted);
}

.staged-foot {
    display: flex;
    align-items: center;
    gap: 9px;
    padding-top: 10px;
    border-top: 1px dashed rgba(180, 124, 255, .22);
}

.preview-tip {
    font-size: 12.5px;
    color: #c9a8ff;
}

/* 输入区 */
.composer {
    display: flex;
    align-items: flex-end;
    gap: 9px;
    padding: 11px 16px 8px;
    border-top: 1px solid rgba(126, 152, 255, .12);
    background: rgba(8, 12, 28, .55);
}

.composer textarea {
    flex: 1;
    resize: none;
    border: 1px solid var(--aiv-line);
    border-radius: 13px;
    padding: 10px 13px;
    font-size: var(--aiv-fs-md);
    line-height: 1.6;
    color: var(--aiv-ink);
    background: rgba(3, 6, 16, .6);
    outline: none;
    max-height: 128px;
    transition: border-color .18s, box-shadow .18s, background .18s;
}

.composer textarea::placeholder {
    color: #6f7aa1;
}

.composer textarea:focus {
    border-color: rgba(140, 180, 255, .55);
    background: rgba(6, 10, 26, .85);
    box-shadow: 0 0 0 4px rgba(126, 157, 255, .1), 0 0 22px rgba(90, 130, 255, .12);
}

.send-btn,
.stop-btn {
    width: 40px;
    height: 40px;
    flex-shrink: 0;
    border-radius: 12px;
    border: none;
    cursor: pointer;
    font-size: 17px;
    color: #fff;
    background: linear-gradient(135deg, #5b7cff, #9b5cff 60%, #4fd4ff);
    background-size: 180% 180%;
    animation: send-flow 7s ease infinite;
    box-shadow: 0 8px 20px rgba(100, 100, 255, .36);
    transition: filter .16s;
}

.send-btn:hover:not(:disabled) {
    filter: brightness(1.1);
}

.send-btn:disabled {
    opacity: .35;
    box-shadow: none;
    cursor: not-allowed;
}

.stop-btn {
    background: linear-gradient(135deg, #ff6b81, #ff9a6b);
    font-size: 12px;
}

/* 底部操作区 */
.foot {
    padding: 0 16px 10px;
    background: rgba(8, 12, 28, .55);
    display: flex;
    flex-direction: column;
    gap: 7px;
}

.row {
    display: flex;
    gap: 8px;
}

.grow {
    flex: 1;
}

.danger.armed {
    background: rgba(255, 107, 129, .85);
    color: #fff;
    border-color: rgba(255, 107, 129, .9);
}

.foot-meta {
    display: flex;
    align-items: center;
    font-size: 12.5px;
    color: var(--aiv-faint);
}

.foot-notice {
    color: #b9a6ff;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

@keyframes blink {
    50% {
        opacity: 0;
    }
}

@keyframes send-flow {
    0%, 100% {
        background-position: 0 50%;
    }
    50% {
        background-position: 100% 50%;
    }
}
</style>
