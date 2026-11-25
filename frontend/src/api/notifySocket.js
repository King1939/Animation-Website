import {ensureFreshToken} from './request'

/**
 * 通知 WebSocket（/ws/notify）的唯一入口：铃铛与聊天页共用同一条连接。
 * 设计：
 *   - 引用计数：subscribe 时连接，最后一个 unsubscribe 时断开，避免聊天页和铃铛各开一条；
 *   - 指数退避 + ±50% 抖动：服务重启时把客户端的重连时间打散，避免同时冲击服务端；
 *   - 心跳 25s：防止代理把空闲连接掐断。
 * 消息协议：
 *   {"type":"unread","count":n}                       未读数（覆盖式，前端直接赋值）
 *   {"type":"dm","from":"xxx","msg":{...}}            私信实时消息
 *   "pong"                                            心跳应答
 * 方法：
 *   subscribe：订阅消息，返回取消订阅函数
 *   disconnect：强制断开（登出时用）
 *   isOpen：当前连接是否可用（聊天页据此决定是否启用兜底轮询）
 */

const handlers = new Set()
let ws = null
let heartbeatId = null
let reconnectId = null
let retry = 0
let connecting = false
let refCount = 0
let disposed = false

function token() {
    return localStorage.getItem('token') || ''
}

export function subscribe(handler) {
    handlers.add(handler)
    refCount += 1
    disposed = false
    connect()
    return () => {
        handlers.delete(handler)
        refCount = Math.max(0, refCount - 1)
        if (refCount === 0) {
            disconnect()
        }
    }
}

export function isOpen() {
    return !!ws && ws.readyState === WebSocket.OPEN
}

export function disconnect() {
    stopHeartbeat()
    if (reconnectId) {
        clearTimeout(reconnectId)
        reconnectId = null
    }
    if (ws) {
        ws.onclose = null
        ws.onerror = null
        try { ws.close() } catch (e) { /* 忽略 */ }
        ws = null
    }
}

async function connect() {
    if (disposed || !token() || refCount === 0) return
    if (ws && (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING)) return
    if (connecting) return
    connecting = true
    let fresh
    try {
        // 握手靠 query 传 token，过期了服务端直接拒连、拿不到 401，所以先确保 token 新鲜
        fresh = await ensureFreshToken()
    } finally {
        connecting = false
    }
    if (disposed || !fresh || refCount === 0) return
    const proto = location.protocol === 'https:' ? 'wss:' : 'ws:'
    try {
        ws = new WebSocket(`${proto}//${location.host}/ws/notify?token=${encodeURIComponent(token())}`)
    } catch (e) {
        scheduleReconnect()
        return
    }
    ws.onopen = () => {
        retry = 0
        startHeartbeat()
    }
    ws.onmessage = (ev) => {
        if (ev.data === 'pong') return
        let msg
        try { msg = JSON.parse(ev.data) } catch (e) { return }
        handlers.forEach(fn => {
            try { fn(msg) } catch (e) { /* 单个订阅者出错不影响其他订阅者 */ }
        })
    }
    ws.onclose = () => {
        stopHeartbeat()
        ws = null
        scheduleReconnect()
    }
    ws.onerror = () => {
        // 交给 onclose 统一重连；这里只保证连接不会卡在 CONNECTING
        try { ws && ws.close() } catch (e) { /* 忽略 */ }
    }
}

/**
 * 指数退避 + 抖动：1s → 2s → 4s … 封顶 30s，实际延迟在基准值的 50%~150% 之间随机。
 * 抖动是重连风暴的关键：没有它，服务重启后所有客户端会落在同一秒重连。
 */
function scheduleReconnect() {
    if (disposed || !token() || refCount === 0 || reconnectId) return
    const base = Math.min(30000, 1000 * 2 ** Math.min(retry, 5))
    const delay = Math.round(base * (0.5 + Math.random()))
    retry += 1
    reconnectId = setTimeout(() => {
        reconnectId = null
        connect()
    }, delay)
}

function startHeartbeat() {
    stopHeartbeat()
    heartbeatId = setInterval(() => {
        if (ws && ws.readyState === WebSocket.OPEN) ws.send('ping')
    }, 25000)
}

function stopHeartbeat() {
    if (heartbeatId) {
        clearInterval(heartbeatId)
        heartbeatId = null
    }
}