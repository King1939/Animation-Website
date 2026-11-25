<script setup>
import {computed, onBeforeUnmount, onMounted, reactive, ref} from 'vue'
import {useRouter} from 'vue-router'
import {request as apiRequest} from '../api/request'
import {disconnect, subscribe} from '../api/notifySocket'

/**
 * 顶栏消息铃铛：红点 = 未读通知（回复/点赞） + 未读私信。
 * 点击展开三个板块：点赞 / 回复 / 私信。
 * 实时链路：WebSocket 统一由 api/notifySocket.js 管理（与聊天页共用一条连接），
 * 服务端推 {"type":"unread","count":n} 或 {"type":"dm",...}，前端以 count 覆盖本地值。
 * 通知列表走 /api/notify/*（按 type 过滤）；私信会话列表走 /api/dm/conversations。
 * 点通知里对方的名字会弹出「私信」按钮，点开在浏览器新标签页打开聊天页 /chat/{peer}。
 */
const router = useRouter()

/** 面板三个板块 */
const TABS = [
  {key: 'like', label: '点赞'},
  {key: 'reply', label: '回复'},
  {key: 'dm', label: '私信'}
]

const open = ref(false)
const unread = ref(0)
/** 按板块缓存列表，切换 tab 不重复请求 */
const lists = reactive({like: [], reply: []})
const tab = ref('like')
const loading = ref(false)
/** 加载失败的提示：以前这里静默吞掉，后端没启动时面板看着就像「一条消息都没有」 */
const loadError = ref('')
const wrapEl = ref(null)
/** 私信会话列表（对方 + 最新消息摘要 + 该会话未读数） */
const conversations = ref([])
/** 正在显示「私信」小按钮的通知 id（点对方名字才出现） */
const dmPopId = ref(null)
/** 取消订阅函数（组件卸载时调用，引用计数归零后连接自动断开） */
let unsubscribe = null

const badgeText = computed(() => (unread.value > 99 ? '99+' : String(unread.value)))
/** 当前板块的列表（点赞 / 回复；私信读 conversations） */
const currentList = computed(() => lists[tab.value] || [])
/** 当前登录用户名：私信条目里「我：」前缀用 */
const myName = computed(() => localStorage.getItem('loginUser') || '')

function api(path, options = {}) {
  // token 头由 request 填，access 过期会自动换新并重放
  return apiRequest(path, {
    ...options,
    headers: {'Content-Type': 'application/json', ...(options.headers || {})}
  })
}

/** WebSocket 消息：未读数覆盖；私信到达时若面板开着就刷新会话列表 */
function onSocketMessage(msg) {
  if (!msg) return
  if (msg.type === 'unread' && typeof msg.count === 'number') {
    unread.value = msg.count
    if (open.value) {
      if (tab.value === 'dm') loadConversations()
      else loadList()
    }
  } else if (msg.type === 'dm') {
    if (open.value && tab.value === 'dm') loadConversations()
  }
}

/* ===== 接口 ===== */
async function loadUnread() {
  try {
    const res = await api('/api/notify/unread-count')
    if (res.status === 401) {
      disconnect()
      return
    }
    const data = await res.json()
    if (data.code === 0) unread.value = data.data || 0
  } catch (e) { /* 静默 */ }
}

async function loadList() {
  const type = tab.value
  if (type === 'dm') return
  loading.value = true
  try {
    const res = await api(`/api/notify/list?type=${type}&limit=20`)
    if (res.status === 401) {
      disconnect()
      loadError.value = '登录状态已失效，请刷新页面重新登录'
      return
    }
    const data = await res.json()
    if (data.code === 0) {
      lists[type] = data.data || []
      loadError.value = ''
    } else {
      loadError.value = data.msg || '加载失败'
    }
  } catch (e) {
    // 后端没启动 / 代理连不上时也走到这里，必须说出来，否则和「确实没消息」分不清
    loadError.value = '连不上后端，请确认服务已启动'
  } finally {
    loading.value = false
  }
}

/** 私信会话列表：发送人 + 最新消息摘要（过长前端省略号）+ 该会话未读数 */
async function loadConversations() {
  loading.value = true
  try {
    const res = await api('/api/dm/conversations')
    if (res.status === 401) {
      disconnect()
      loadError.value = '登录状态已失效，请刷新页面重新登录'
      return
    }
    const data = await res.json()
    if (data.code === 0) {
      conversations.value = data.data || []
      loadError.value = ''
    } else {
      loadError.value = data.msg || '加载失败'
    }
  } catch (e) {
    loadError.value = '连不上后端，请确认服务已启动'
  } finally {
    loading.value = false
  }
}

async function markRead(ids, all = false) {
  try {
    const res = await api('/api/notify/read', {
      method: 'POST',
      body: JSON.stringify(all ? {all: true} : {ids})
    })
    const data = await res.json()
    if (data.code === 0) unread.value = data.data || 0
  } catch (e) { /* 静默 */ }
}

async function toggle() {
  open.value = !open.value
  dmPopId.value = null
  if (!open.value) return
  if (tab.value === 'dm') await loadConversations()
  else await loadList()
}

/** 切换板块：私信拉会话列表，其它拉通知 */
function switchTab(key) {
  if (tab.value === key) return
  tab.value = key
  dmPopId.value = null
  loadError.value = ''
  if (key === 'dm') loadConversations()
  else loadList()
}

// 点击通知里对方的名字：就地弹出「私信」按钮
function toggleDmPop(n) {
  dmPopId.value = dmPopId.value === n.id ? null : n.id
}

/**
 * 在浏览器新标签页打开与对方的聊天页（保留当前页面的浏览位置）。
 * 新标签页与当前页同源，直接复用 localStorage 里的 token。
 */
function openChat(peer) {
  if (!peer) return
  dmPopId.value = null
  open.value = false
  window.open(`/chat/${encodeURIComponent(peer)}`, '_blank', 'noopener')
}

// 点击某条通知：置已读 → 关面板 → 跳到对应番剧详情
async function openItem(n) {
  if (dmPopId.value === n.id) return
  if (!n.readFlag) {
    await markRead([n.id])
    n.readFlag = 1
  }
  open.value = false
  router.push(`/anime/${n.subjectId}`)
}

async function markAll() {
  await markRead([], true)
  Object.values(lists).forEach(arr => arr.forEach(n => { n.readFlag = 1 }))
}

/** 打开某人的私信会话（新标签页） */
function openConversation(c) {
  openChat(c.peer)
}

function fmtTime(v) {
  return v ? String(v).replace('T', ' ').slice(5, 16) : ''
}

function onDocClick(e) {
  if (open.value && wrapEl.value && !wrapEl.value.contains(e.target)) {
    open.value = false
    dmPopId.value = null
  }
}

// 页面回到前台：补拉一次未读数，连接已断则模块内部会自动重连
function onVisible() {
  if (document.visibilityState !== 'visible') return
  loadUnread()
}

onMounted(() => {
  loadUnread()
  unsubscribe = subscribe(onSocketMessage)
  document.addEventListener('click', onDocClick)
  document.addEventListener('visibilitychange', onVisible)
})

onBeforeUnmount(() => {
  if (unsubscribe) {
    unsubscribe()
    unsubscribe = null
  }
  document.removeEventListener('click', onDocClick)
  document.removeEventListener('visibilitychange', onVisible)
})
</script>

<template>
  <div ref="wrapEl" class="bell-wrap">
    <button class="bell-btn" :title="unread > 0 ? unread + ' 条未读消息' : '消息通知'" @click="toggle">
      <span class="bell-icon">🔔</span>
      <span v-if="unread > 0" class="bell-badge">{{ badgeText }}</span>
    </button>

    <div v-if="open" class="bell-panel">
      <div class="bp-head">
        <div class="bp-tabs">
          <button v-for="t in TABS" :key="t.key" class="bp-tab"
                  :class="{ active: tab === t.key }" @click="switchTab(t.key)">
            {{ t.label }}
          </button>
        </div>
        <button v-if="unread > 0 && tab !== 'dm'" class="bp-readall" @click="markAll">全部已读</button>
      </div>

      <!-- 加载失败：后端没启动/登录过期时会走到这里，不能显示成「暂无消息」 -->
      <p v-if="loadError" class="bp-error">{{ loadError }}</p>

      <!-- 私信：发送人 + 最新消息（过长省略号） + 该会话未读数 -->
      <div v-if="tab === 'dm'">
        <p v-if="loading" class="bp-empty">加载中…</p>
        <div v-else-if="!conversations.length" class="bp-dm">
          <svg class="bp-dm-icon" viewBox="0 0 24 24" width="46" height="46" aria-hidden="true">
            <path fill="none" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round"
                  d="M3 6.5h18v11H3zM3 7l9 6 9-6" />
          </svg>
          <p class="bp-dm-title">私信</p>
          <p class="bp-dm-tip">还没有私信，收到后会出现在这里</p>
        </div>
        <ul v-else class="bp-list">
          <li v-for="c in conversations" :key="c.peer" class="bp-item" :class="{ unread: c.unread > 0 }"
              @click="openConversation(c)">
            <img v-if="c.peerAvatar" :src="c.peerAvatar" class="bp-avatar" alt="" referrerpolicy="no-referrer">
            <span v-else class="bp-avatar fallback">{{ (c.peerName || c.peer || '?').slice(0, 1).toUpperCase() }}</span>
            <div class="bp-body">
              <div class="dm-row">
                <span class="dm-name">{{ c.peerName || c.peer }}</span>
                <span class="bp-time">{{ fmtTime(c.lastTime) }}</span>
              </div>
              <div class="dm-row">
                <span class="dm-last">{{ c.lastSender === myName ? '我：' : '' }}{{ c.lastMessage || '（暂无消息）' }}</span>
                <span v-if="c.unread > 0" class="dm-badge">{{ c.unread > 99 ? '99+' : c.unread }}</span>
              </div>
            </div>
          </li>
        </ul>
      </div>

      <template v-else>
        <p v-if="loading" class="bp-empty">加载中…</p>
        <p v-else-if="!currentList.length" class="bp-empty">
          {{ tab === 'like' ? '还没有人给你的评论点赞' : '暂无回复消息' }}
        </p>
        <ul v-else class="bp-list">
          <li v-for="n in currentList" :key="n.id" class="bp-item" :class="{ unread: !n.readFlag }" @click="openItem(n)">
            <img v-if="n.actorAvatar" :src="n.actorAvatar" class="bp-avatar" alt="" referrerpolicy="no-referrer">
            <span v-else class="bp-avatar fallback">{{ (n.actorName || '?').slice(0, 1).toUpperCase() }}</span>
            <div class="bp-body">
              <p class="bp-text">
                <span class="bp-name-wrap">
                  <button class="bp-name" title="点击可发私信" @click.stop="toggleDmPop(n)">{{ n.actorName }}</button>
                  <Transition name="pop">
                    <button v-if="dmPopId === n.id" class="bp-dm-btn"
                            @click.stop="openChat(n.actorUsername)">
                      <svg viewBox="0 0 24 24" width="12" height="12" aria-hidden="true">
                        <path fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"
                              d="M3 6.5h18v11H3zM3 7l9 6 9-6" />
                      </svg>
                      私信
                    </button>
                  </Transition>
                </span>
                <template v-if="n.type === 'like'">赞了你在</template>
                <template v-else>回复了你在</template>
                <span v-if="n.subjectName">《{{ n.subjectName }}》</span>的评论：
                <span class="bp-quote">{{ n.content }}</span>
              </p>
              <span class="bp-time">{{ fmtTime(n.createTime) }}</span>
            </div>
          </li>
        </ul>
      </template>
    </div>
  </div>
</template>

<style scoped>
.bell-wrap {
    position: relative;
    display: flex;
    align-items: center;
}
.bell-btn {
    position: relative;
    width: 34px;
    height: 34px;
    border: none;
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.16);
    cursor: pointer;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    transition: background 0.15s ease;
}
.bell-btn:hover {
    background: rgba(255, 255, 255, 0.3);
}
.bell-icon {
    font-size: 17px;
    line-height: 1;
}
.bell-badge {
    position: absolute;
    top: -3px;
    right: -4px;
    min-width: 16px;
    height: 16px;
    padding: 0 4px;
    box-sizing: border-box;
    border-radius: 8px;
    background: #e74c3c;
    color: #fff;
    font-size: 11px;
    font-weight: bold;
    line-height: 16px;
    text-align: center;
    box-shadow: 0 0 0 2px rgba(102, 126, 234, 0.9);
}
.bell-panel {
    position: absolute;
    top: 46px;
    right: 0;
    width: 340px;
    background: #fff;
    border-radius: 12px;
    box-shadow: 0 12px 32px rgba(0, 0, 0, 0.18);
    overflow: hidden;
    z-index: 20;
    color: #2c3e50;
}
.bp-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    padding: 10px 12px 10px 16px;
    border-bottom: 1px solid #eef1f7;
}
.bp-tabs {
    display: flex;
    align-items: center;
    gap: 2px;
}
.bp-tab {
    padding: 5px 11px;
    border: none;
    border-radius: 8px;
    background: none;
    color: #7f8c8d;
    font-size: 13px;
    cursor: pointer;
    transition: color 0.15s ease, background 0.15s ease;
}
.bp-tab:hover {
    background: #f4f6ff;
    color: #667eea;
}
.bp-tab.active {
    background: #eef1ff;
    color: #667eea;
    font-weight: 600;
}
/* 私信占位 */
.bp-dm {
    display: flex;
    flex-direction: column;
    align-items: center;
    padding: 34px 20px 40px;
}
.bp-dm-icon {
    color: #c9d0e6;
}
.bp-dm-title {
    margin: 10px 0 4px;
    font-size: 14px;
    font-weight: 600;
    color: #8a93b8;
}
.bp-dm-tip {
    margin: 0;
    font-size: 12px;
    color: #b0b7c3;
}
.bp-readall {
    border: none;
    background: none;
    color: #667eea;
    font-size: 12px;
    cursor: pointer;
    padding: 0;
}
.bp-readall:hover {
    text-decoration: underline;
}
.bp-empty {
    margin: 0;
    padding: 28px 0;
    text-align: center;
    color: #b0b7c3;
    font-size: 13px;
}
.bp-error {
    margin: 0;
    padding: 10px 16px;
    background: #fff4f3;
    color: #d8564b;
    font-size: 12px;
    line-height: 1.5;
}
.bp-list {
    list-style: none;
    margin: 0;
    padding: 0;
    max-height: 380px;
    overflow-y: auto;
}
.bp-item {
    display: flex;
    gap: 10px;
    padding: 12px 16px;
    border-bottom: 1px dashed #f0f2f8;
    cursor: pointer;
    transition: background 0.15s ease;
}
.bp-item:hover {
    background: #f7f9ff;
}
.bp-item.unread {
    background: #f4f7ff;
}
.bp-avatar {
    width: 32px;
    height: 32px;
    border-radius: 50%;
    object-fit: cover;
    flex-shrink: 0;
    background: #eef1ff;
}
.bp-avatar.fallback {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    color: #667eea;
    font-weight: bold;
    font-size: 14px;
}
.bp-body {
    flex: 1;
    min-width: 0;
}
.bp-text {
    margin: 0;
    font-size: 13px;
    line-height: 1.6;
    color: #555;
    word-break: break-word;
}
.bp-quote {
    color: #8a93b8;
}
.bp-time {
    display: block;
    margin-top: 4px;
    font-size: 11px;
    color: #b0b7c3;
}

/* 通知里点对方名字 → 就地弹「私信」 */
.bp-name-wrap {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    vertical-align: baseline;
}
.bp-name {
    padding: 0;
    border: none;
    background: none;
    color: #4a5a8a;
    font-size: 13px;
    font-weight: 600;
    font-family: inherit;
    cursor: pointer;
    border-bottom: 1px dashed transparent;
    transition: color 0.15s ease, border-color 0.15s ease;
}
.bp-name:hover {
    color: #667eea;
    border-bottom-color: #667eea;
}
.bp-dm-btn {
    display: inline-flex;
    align-items: center;
    gap: 3px;
    padding: 1px 7px 1px 5px;
    border: none;
    border-radius: 9px;
    background: #eef1ff;
    color: #667eea;
    font-size: 11px;
    line-height: 16px;
    cursor: pointer;
    transition: background 0.15s ease, color 0.15s ease;
}
.bp-dm-btn:hover {
    background: #667eea;
    color: #fff;
}
.pop-enter-active,
.pop-leave-active {
    transition: opacity 0.16s ease, transform 0.16s ease;
}
.pop-enter-from,
.pop-leave-to {
    opacity: 0;
    transform: scale(0.7);
}

/* 私信会话条目 */
.dm-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
}
.dm-row + .dm-row {
    margin-top: 3px;
}
.dm-row .bp-time {
    display: inline;
    margin-top: 0;
    flex-shrink: 0;
}
.dm-name {
    font-size: 13px;
    font-weight: 600;
    color: #2c3e50;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
}
.dm-last {
    flex: 1;
    min-width: 0;
    font-size: 12px;
    color: #8a93b8;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
}
.dm-badge {
    flex-shrink: 0;
    min-width: 16px;
    height: 16px;
    padding: 0 4px;
    box-sizing: border-box;
    border-radius: 8px;
    background: #e74c3c;
    color: #fff;
    font-size: 10px;
    font-weight: bold;
    line-height: 16px;
    text-align: center;
}
</style>
