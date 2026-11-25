<script setup>
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue'
import {useRoute} from 'vue-router'
import {request as apiRequest} from '../api/request'
import {isOpen, subscribe} from '../api/notifySocket'
import {userStore} from '../store/user'

/**
 * 私信聊天页（独立页面，由铃铛在浏览器新标签页打开 /chat/{peer}）。
 * 头部展示对方头像与姓名；每条消息上方展示发送时间，我方靠右、对方靠左并带头像。
 * 实时链路：与服务端共用 api/notifySocket.js 的连接，收到 {"type":"dm","from":对端} 直接追加气泡；
 * 只有 WebSocket 断开时才启用 20 秒兜底轮询，避免「在线人数 × 每 3 秒」的空转查询。
 * 兜底轮询间隔之所以能放宽到 20 秒：正常状态下有推送，轮询只是断线时的保险。
 */
const props = defineProps({
  peer: {type: String, default: ''}
})
const route = useRoute()

/** 兜底轮询间隔（仅 WebSocket 断开时生效） */
const FALLBACK_MS = 20000

/** 对方用户名：优先取路由 props，其次取路径参数 */
const peer = computed(() => String(props.peer || route.params.peer || ''))
const peerName = ref('')
const peerAvatar = ref('')
const peerInitial = computed(() => (peerName.value || peer.value || '?').slice(0, 1).toUpperCase())
// 我方头像：取全局登录信息（MainLayout 已拉过 profile）
const myInitial = computed(() => (userStore.nickname || userStore.user || '我').slice(0, 1).toUpperCase())

const messages = ref([])
const text = ref('')
const loading = ref(true)
const sending = ref(false)
const error = ref('')
const listEl = ref(null)
const inputEl = ref(null)
let timer = null
let unsubscribe = null
let disposed = false
let readTimer = null

function api(path, options = {}) {
  // token 头由 request 填，access 过期会自动换新并重放
  return apiRequest(path, {
    ...options,
    headers: {'Content-Type': 'application/json', ...(options.headers || {})}
  })
}

/** 对方资料：头像 + 昵称（昵称未设置后端已回退用户名） */
async function loadPeer() {
  try {
    const res = await api(`/api/dm/peer?username=${encodeURIComponent(peer.value)}`)
    if (res.status === 401) return // 续期也失败，request 已清凭证并跳登录
    const data = await res.json()
    if (data.code === 0 && data.data) {
      peerName.value = data.data.nickname || data.data.username
      peerAvatar.value = data.data.avatar || ''
    } else {
      error.value = data.msg || '对方不存在'
    }
  } catch (e) { /* 静默 */ }
}

/**
 * 拉最近 50 条记录（后端时间正序）。
 * scroll=true 且原本就在底部时才滚到底，避免抢走正在翻历史记录的视口。
 */
async function loadHistory(scroll = true) {
  const el = listEl.value
  const nearBottom = !el || el.scrollHeight - el.scrollTop - el.clientHeight < 80
  try {
    const res = await api(`/api/dm/history?peer=${encodeURIComponent(peer.value)}&limit=50`)
    if (res.status === 401) return // 续期也失败，request 已清凭证并跳登录
    const data = await res.json()
    if (data.code === 0 && !disposed) {
      messages.value = data.data || []
      if (scroll && nearBottom) scrollToBottom(false)
    }
  } catch (e) { /* 静默 */ }
  finally {
    loading.value = false
  }
}

/** 进入会话即已读 */
async function markRead() {
  try {
    await api('/api/dm/read', {
      method: 'POST',
      body: JSON.stringify({peer: peer.value})
    })
  } catch (e) { /* 静默 */ }
}

/** 收到新消息后防抖标记已读：连发多条只打一次接口 */
function scheduleMarkRead() {
  if (readTimer) clearTimeout(readTimer)
  readTimer = setTimeout(() => {
    readTimer = null
    markRead()
  }, 500)
}

/** 发送消息：成功追加气泡并滚到底，失败展示后端提示 */
async function send() {
  const content = text.value.trim()
  if (!content || sending.value) return
  sending.value = true
  error.value = ''
  try {
    const res = await api('/api/dm/send', {
      method: 'POST',
      body: JSON.stringify({to: peer.value, content})
    })
    if (res.status === 401) return // 续期也失败，request 已清凭证并跳登录
    const data = await res.json()
    if (data.code === 0) {
      messages.value.push(data.data)
      text.value = ''
      scrollToBottom(true)
      nextTick(() => inputEl.value?.focus())
    } else {
      error.value = data.msg || '发送失败'
    }
  } catch (e) {
    error.value = '网络异常，请稍后重试'
  } finally {
    sending.value = false
  }
}

// Enter 发送，Shift + Enter 换行
function onKeydown(e) {
  if (e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    send()
  }
}

function scrollToBottom(smooth) {
  nextTick(() => {
    const el = listEl.value
    if (!el) return
    el.scrollTo({top: el.scrollHeight, behavior: smooth ? 'smooth' : 'auto'})
  })
}

/** 时间显示：MM-DD HH:mm */
function fmtTime(v) {
  return v ? String(v).replace('T', ' ').slice(5, 16) : ''
}

/* ===== 展示层：时间分隔条 + 连续消息合并头像 ===== */
/** 两条消息间隔超过 5 分钟才插一条时间分隔 */
const GROUP_GAP_MS = 5 * 60 * 1000

function toMs(v) {
  if (!v) return 0
  const t = new Date(String(v).replace(' ', 'T')).getTime()
  return Number.isFinite(t) ? t : 0
}

/** 分隔条文案：今天 HH:mm / 昨天 HH:mm / MM-DD HH:mm */
function fmtDivider(v) {
  const t = toMs(v)
  if (!t) return fmtTime(v)
  const d = new Date(t)
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  const diffDay = Math.floor((today.getTime() - new Date(d).setHours(0, 0, 0, 0)) / 86400000)
  if (diffDay === 0) return hm
  if (diffDay === 1) return '昨天 ' + hm
  return fmtTime(v)
}

const rows = computed(() => messages.value.map((m, i) => {
  const prev = messages.value[i - 1]
  const next = messages.value[i + 1]
  const t = toMs(m.createTime)
  const divider = !prev || !t || t - toMs(prev.createTime) > GROUP_GAP_MS
  const nextBreak = !next || !!next.mine !== !!m.mine || toMs(next.createTime) - t > GROUP_GAP_MS
  return {
    m,
    divider,
    // 同一方连续发的第一条 / 最后一条：决定气泡圆角和是否显示头像
    first: divider || !!prev.mine !== !!m.mine,
    last: nextBreak
  }
}))

/* ===== 连接状态：只读本地 socket 状态，不产生网络请求 ===== */
const connected = ref(isOpen())
let connTimer = null

/* ===== 输入框随内容自动长高 ===== */
function autoGrow() {
  const el = inputEl.value
  if (!el) return
  el.style.height = 'auto'
  el.style.height = Math.min(el.scrollHeight, 140) + 'px'
}
watch(text, () => nextTick(autoGrow))

/** WebSocket 推送：只处理当前会话对端发来的私信 */
function onSocketMessage(msg) {
  if (!msg || msg.type !== 'dm' || !msg.msg) return
  if (msg.from !== peer.value) return
  if (messages.value.some(m => m.id === msg.msg.id)) return // 兜底轮询与推送可能重复
  const el = listEl.value
  const nearBottom = !el || el.scrollHeight - el.scrollTop - el.clientHeight < 80
  messages.value.push(msg.msg)
  if (nearBottom) scrollToBottom(true)
  scheduleMarkRead()
}

/**
 * 兜底轮询：WebSocket 断开期间才真正发请求，连上了就空转跳过。
 * 这样在线用户不产生任何轮询流量，断线用户仍能收到消息。
 */
function startFallback() {
  stopFallback()
  timer = setInterval(async () => {
    if (disposed || isOpen() || document.visibilityState !== 'visible' || sending.value) return
    const before = messages.value.length
    await loadHistory(true)
    if (messages.value.length !== before) await markRead()
  }, FALLBACK_MS)
}

function stopFallback() {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
}

function onVisible() {
  if (document.visibilityState !== 'visible') return
  loadHistory(true)
  markRead()
}

onMounted(async () => {
  loadPeer()
  await loadHistory(true)
  markRead()
  unsubscribe = subscribe(onSocketMessage)
  startFallback()
  nextTick(() => inputEl.value?.focus())
  document.addEventListener('visibilitychange', onVisible)
  connTimer = setInterval(() => { connected.value = isOpen() }, 3000)
})

onBeforeUnmount(() => {
  disposed = true
  if (connTimer) {
    clearInterval(connTimer)
    connTimer = null
  }
  if (unsubscribe) {
    unsubscribe()
    unsubscribe = null
  }
  stopFallback()
  if (readTimer) {
    clearTimeout(readTimer)
    readTimer = null
  }
  document.removeEventListener('visibilitychange', onVisible)
})
</script>

<template>
  <div class="chat-page">
    <header class="chat-head">
      <div class="chat-peer">
        <div class="peer-avatar-wrap">
          <img v-if="peerAvatar" :src="peerAvatar" class="peer-avatar" alt="" referrerpolicy="no-referrer">
          <span v-else class="peer-avatar fallback">{{ peerInitial }}</span>
        </div>
        <div class="peer-meta">
          <span class="peer-name">{{ peerName || peer }}</span>
          <span class="peer-id">@{{ peer }}</span>
        </div>
      </div>
      <span class="conn" :class="{ on: connected }" :title="connected ? '实时推送已连接' : '推送断开，每 20 秒自动同步'">
        <i></i>{{ connected ? '实时连接' : '离线同步中' }}
      </span>
    </header>

    <div ref="listEl" class="chat-list">
      <div v-if="loading" class="chat-loading">
        <span></span><span></span><span></span>
      </div>
      <div v-else-if="!messages.length" class="chat-empty">
        <div class="wave">👋</div>
        <p class="ce-title">和 {{ peerName || peer }} 打个招呼吧</p>
        <p class="ce-sub">消息会实时送达，对方上线即可看到</p>
      </div>

      <template v-for="row in rows" :key="row.m.id">
        <div v-if="row.divider" class="time-divider"><span>{{ fmtDivider(row.m.createTime) }}</span></div>
        <div class="msg" :class="{ mine: row.m.mine, first: row.first, last: row.last }">
          <!-- 对方头像：只在一组消息的最后一条显示，其余留位对齐 -->
          <template v-if="!row.m.mine">
            <template v-if="row.last">
              <img v-if="peerAvatar" :src="peerAvatar" class="msg-avatar" alt="" referrerpolicy="no-referrer">
              <span v-else class="msg-avatar fallback">{{ peerInitial }}</span>
            </template>
            <span v-else class="msg-avatar ghost"></span>
          </template>

          <div class="msg-bubble" :title="fmtTime(row.m.createTime)">{{ row.m.content }}</div>

          <template v-if="row.m.mine">
            <template v-if="row.last">
              <img v-if="userStore.avatar" :src="userStore.avatar" class="msg-avatar" alt="" referrerpolicy="no-referrer">
              <span v-else class="msg-avatar fallback me">{{ myInitial }}</span>
            </template>
            <span v-else class="msg-avatar ghost"></span>
          </template>
        </div>
      </template>
    </div>

    <Transition name="slide">
      <p v-if="error" class="chat-error">⚠️ {{ error }}</p>
    </Transition>

    <footer class="chat-input">
      <div class="composer" :class="{ focus: !!text }">
        <textarea ref="inputEl" v-model="text" class="chat-textarea" rows="1" maxlength="1000"
                  placeholder="输入消息…" @keydown="onKeydown"></textarea>
        <span v-if="text.length > 800" class="count">{{ text.length }}/1000</span>
        <button class="chat-send" :disabled="sending || !text.trim()" title="发送 (Enter)" @click="send">
          <span v-if="sending" class="send-spin"></span>
          <svg v-else viewBox="0 0 24 24" aria-hidden="true">
            <path d="M3.4 20.4 21 12 3.4 3.6 3.4 10.2 15 12 3.4 13.8z" fill="currentColor"/>
          </svg>
        </button>
      </div>
      <p class="hint">Enter 发送 · Shift + Enter 换行</p>
    </footer>
  </div>
</template>

<style scoped>
.chat-page {
    --c1: #667eea;
    --c2: #764ba2;
    display: flex;
    flex-direction: column;
    max-width: 900px;
    height: calc(100vh - 56px - 48px);
    min-height: 460px;
    margin: 0 auto;
    background: #fff;
    border-radius: 22px;
    box-shadow: 0 1px 2px rgba(30, 40, 90, .05), 0 16px 40px rgba(30, 40, 90, .12);
    overflow: hidden;
    color: #1f2340;
}

/* ===== 头部 ===== */
.chat-head {
    position: relative;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 14px;
    padding: 14px 20px;
    background: linear-gradient(120deg, #667eea 0%, #764ba2 100%);
    color: #fff;
    overflow: hidden;
}
.chat-head::before {
    content: '';
    position: absolute;
    right: -60px;
    top: -80px;
    width: 220px;
    height: 220px;
    border-radius: 50%;
    background: rgba(255, 255, 255, .1);
}
.chat-head::after {
    content: '';
    position: absolute;
    right: 120px;
    bottom: -70px;
    width: 120px;
    height: 120px;
    border-radius: 50%;
    background: rgba(255, 255, 255, .07);
}
.chat-peer {
    position: relative;
    z-index: 1;
    display: flex;
    align-items: center;
    gap: 12px;
    min-width: 0;
}
.peer-avatar-wrap {
    padding: 2px;
    border-radius: 50%;
    background: linear-gradient(135deg, #ffd166, #ff7a9c);
    flex-shrink: 0;
}
.peer-avatar {
    display: block;
    width: 44px;
    height: 44px;
    border-radius: 50%;
    object-fit: cover;
    border: 2px solid #fff;
    box-sizing: border-box;
    background: #eef1ff;
}
.peer-avatar.fallback {
    display: flex;
    align-items: center;
    justify-content: center;
    color: var(--c1);
    font-size: 18px;
    font-weight: 800;
}
.peer-meta {
    display: flex;
    flex-direction: column;
    min-width: 0;
}
.peer-name {
    font-size: 16px;
    font-weight: 700;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
}
.peer-id {
    font-size: 12px;
    opacity: .75;
}
.conn {
    position: relative;
    z-index: 1;
    display: inline-flex;
    align-items: center;
    gap: 6px;
    padding: 5px 12px;
    border-radius: 14px;
    background: rgba(255, 255, 255, .16);
    font-size: 12px;
    white-space: nowrap;
    backdrop-filter: blur(6px);
}
.conn i {
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: #ffc857;
}
.conn.on i {
    background: #4ade80;
    box-shadow: 0 0 0 0 rgba(74, 222, 128, .7);
    animation: live 2s infinite;
}
@keyframes live {
    0% { box-shadow: 0 0 0 0 rgba(74, 222, 128, .7); }
    70% { box-shadow: 0 0 0 7px rgba(74, 222, 128, 0); }
    100% { box-shadow: 0 0 0 0 rgba(74, 222, 128, 0); }
}

/* ===== 消息区 ===== */
.chat-list {
    flex: 1;
    overflow-y: auto;
    padding: 18px 20px 10px;
    background-color: #f6f7fc;
    background-image:
        radial-gradient(rgba(102, 126, 234, .09) 1px, transparent 1px),
        radial-gradient(circle at 0% 0%, rgba(118, 75, 162, .06), transparent 40%),
        radial-gradient(circle at 100% 100%, rgba(102, 126, 234, .07), transparent 40%);
    background-size: 18px 18px, 100% 100%, 100% 100%;
    scroll-behavior: auto;
}
.chat-list::-webkit-scrollbar { width: 6px; }
.chat-list::-webkit-scrollbar-thumb { background: rgba(102, 126, 234, .25); border-radius: 3px; }

.chat-loading {
    display: flex;
    justify-content: center;
    gap: 6px;
    margin: 40px 0;
}
.chat-loading span {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: var(--c1);
    animation: bounce 1s infinite ease-in-out;
}
.chat-loading span:nth-child(2) { animation-delay: .15s; }
.chat-loading span:nth-child(3) { animation-delay: .3s; }
@keyframes bounce {
    0%, 80%, 100% { transform: translateY(0); opacity: .4; }
    40% { transform: translateY(-8px); opacity: 1; }
}

.chat-empty {
    margin: 60px auto;
    text-align: center;
}
.wave {
    display: inline-block;
    font-size: 54px;
    transform-origin: 70% 70%;
    animation: wave 2.4s ease-in-out infinite;
}
@keyframes wave {
    0%, 60%, 100% { transform: rotate(0); }
    10%, 30% { transform: rotate(16deg); }
    20%, 40% { transform: rotate(-8deg); }
}
.ce-title { margin: 12px 0 4px; font-size: 16px; font-weight: 700; color: #3a4060; }
.ce-sub { margin: 0; font-size: 13px; color: #a0a7bf; }

.time-divider {
    display: flex;
    justify-content: center;
    margin: 18px 0 12px;
}
.time-divider span {
    padding: 3px 12px;
    border-radius: 10px;
    background: rgba(31, 35, 64, .06);
    color: #8a90a8;
    font-size: 11px;
}

.msg {
    display: flex;
    align-items: flex-end;
    gap: 8px;
    margin-top: 3px;
    animation: msgIn .28s cubic-bezier(.2, .8, .3, 1.1) both;
}
.msg.first { margin-top: 10px; }
.msg.mine { justify-content: flex-end; }
@keyframes msgIn {
    from { opacity: 0; transform: translateY(8px) scale(.97); }
    to { opacity: 1; transform: none; }
}
.msg.mine { animation-name: msgInMine; }
@keyframes msgInMine {
    from { opacity: 0; transform: translateX(10px) scale(.97); }
    to { opacity: 1; transform: none; }
}

.msg-avatar {
    width: 32px;
    height: 32px;
    border-radius: 50%;
    object-fit: cover;
    flex-shrink: 0;
    background: #eef1ff;
    box-shadow: 0 2px 6px rgba(30, 40, 90, .12);
}
.msg-avatar.ghost { visibility: hidden; box-shadow: none; }
.msg-avatar.fallback {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    color: var(--c1);
    font-size: 13px;
    font-weight: 700;
}
.msg-avatar.fallback.me {
    background: linear-gradient(135deg, #ffd166, #ff7a9c);
    color: #fff;
}

.msg-bubble {
    max-width: min(68%, 520px);
    padding: 10px 14px;
    border-radius: 18px;
    background: #fff;
    font-size: 14.5px;
    line-height: 1.6;
    word-break: break-word;
    white-space: pre-wrap;
    box-shadow: 0 1px 2px rgba(30, 40, 90, .06), 0 2px 8px rgba(30, 40, 90, .05);
}
/* 对方气泡：同组中间几条左侧收窄圆角，最后一条带小尾巴 */
.msg:not(.mine):not(.first) .msg-bubble { border-top-left-radius: 6px; }
.msg:not(.mine):not(.last) .msg-bubble { border-bottom-left-radius: 6px; }
.msg:not(.mine).last .msg-bubble { border-bottom-left-radius: 4px; }

.msg.mine .msg-bubble {
    background: linear-gradient(135deg, var(--c1), var(--c2));
    color: #fff;
    box-shadow: 0 4px 14px rgba(102, 126, 234, .3);
}
.msg.mine:not(.first) .msg-bubble { border-top-right-radius: 6px; }
.msg.mine:not(.last) .msg-bubble { border-bottom-right-radius: 6px; }
.msg.mine.last .msg-bubble { border-bottom-right-radius: 4px; }

.chat-error {
    margin: 0;
    padding: 8px 20px;
    font-size: 12px;
    color: #c53030;
    background: #fff5f5;
    border-top: 1px solid #ffe3e3;
}
.slide-enter-active, .slide-leave-active { transition: all .2s ease; }
.slide-enter-from, .slide-leave-to { opacity: 0; transform: translateY(6px); }

/* ===== 输入区 ===== */
.chat-input {
    padding: 12px 18px 10px;
    background: #fff;
    border-top: 1px solid #f0f1f7;
}
.composer {
    display: flex;
    align-items: flex-end;
    gap: 8px;
    padding: 6px 6px 6px 16px;
    border: 1.5px solid #e8eaf3;
    border-radius: 24px;
    background: #f8f9fd;
    transition: all .18s ease;
}
.composer:focus-within {
    border-color: var(--c1);
    background: #fff;
    box-shadow: 0 0 0 4px rgba(102, 126, 234, .12);
}
.chat-textarea {
    flex: 1;
    min-width: 0;
    max-height: 140px;
    padding: 8px 0;
    border: none;
    background: transparent;
    font-size: 14.5px;
    line-height: 1.5;
    resize: none;
    outline: none;
    font-family: inherit;
    color: #1f2340;
}
.chat-textarea::placeholder { color: #b0b6c9; }
.count {
    align-self: center;
    font-size: 11px;
    color: #b0b6c9;
    font-variant-numeric: tabular-nums;
}
.chat-send {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 40px;
    height: 40px;
    flex-shrink: 0;
    border: none;
    border-radius: 50%;
    background: linear-gradient(135deg, var(--c1), var(--c2));
    color: #fff;
    cursor: pointer;
    box-shadow: 0 4px 12px rgba(102, 126, 234, .4);
    transition: transform .15s ease, box-shadow .15s ease, opacity .15s;
}
.chat-send svg { width: 18px; height: 18px; margin-left: 2px; }
.chat-send:hover:not(:disabled) {
    transform: scale(1.08) rotate(-8deg);
    box-shadow: 0 6px 16px rgba(102, 126, 234, .5);
}
.chat-send:active:not(:disabled) { transform: scale(.95); }
.chat-send:disabled {
    background: #d6dbef;
    box-shadow: none;
    cursor: not-allowed;
}
.send-spin {
    width: 16px;
    height: 16px;
    border: 2px solid rgba(255, 255, 255, .4);
    border-top-color: #fff;
    border-radius: 50%;
    animation: spin .7s linear infinite;
}
@keyframes spin { to { transform: rotate(360deg); } }
.hint {
    margin: 6px 0 0 18px;
    font-size: 11px;
    color: #b8bdd0;
}

@media (max-width: 720px) {
    .chat-page {
        height: calc(100vh - 56px - 32px);
        border-radius: 16px;
    }
    .msg-bubble { max-width: 78%; }
    .conn { display: none; }
    .hint { display: none; }
}
</style>
