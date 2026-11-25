import {clearAuth, currentRefreshToken, currentToken, saveAuth} from '../store/user'

/**
 * 统一请求入口：自动带 access token；401 时用 refresh token 静默换新并重放一次。
 * 为什么返回原始 Response：各页面原本就在用 res.status / data.code 判断，
 * 这里只接管「凭证过期」这一件事，业务判断不用跟着改。
 * 方法：
 *   request：带 token 请求，401 时刷新并重放
 *   refreshToken：用 refresh 换一对新 token（并发时只发一次）
 *   ensureFreshToken：token 即将过期就先刷新（WebSocket 握手等拿不到 401 的场景用）
 *   logoutRequest：通知服务端作废 refresh，再清本地凭证
 */
export async function request(path, options = {}) {
    const res = await send(path, options)
    if (res.status !== 401) {
        return res
    }
    // access 过期：换一次再重放，用户无感；换不出来才回登录页
    const ok = await refreshToken()
    if (!ok) {
        goLogin()
        return res
    }
    return send(path, options)
}

async function send(path, options) {
    const headers = {...(options.headers || {})}
    // 页面里原来手写的 token 头一律覆盖成当前值，避免刷新后还在用旧 token
    delete headers.token
    headers.token = currentToken()
    return fetch(path, {...options, headers})
}

// 单飞：一个页面同时发多个请求都 401 时，只换一次 token，其余等这一次的结果
let refreshing = null

export function refreshToken() {
    if (refreshing) {
        return refreshing
    }
    const rt = currentRefreshToken()
    if (!rt) {
        return Promise.resolve(false)
    }
    refreshing = (async () => {
        try {
            const res = await fetch('/user/refresh', {
                method: 'POST',
                headers: {'Content-Type': 'application/json'},
                body: JSON.stringify({refreshToken: rt})
            })
            const data = await res.json()
            if (data.code !== 0 || !data.data) {
                return false
            }
            saveAuth(data.data)
            return true
        } catch (e) {
            return false
        } finally {
            refreshing = null
        }
    })()
    return refreshing
}

/** 解析 JWT 的 exp（只读载荷，验签在服务端；解析失败按「已过期」处理） */
function tokenExpiresAt(token) {
    try {
        const part = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
        const bytes = Uint8Array.from(atob(part), c => c.charCodeAt(0))
        const payload = JSON.parse(new TextDecoder().decode(bytes))
        return Number(payload.exp) * 1000 || 0
    } catch (e) {
        return 0
    }
}

/**
 * 确保 access 还有效：剩余不足 60 秒就先刷新。
 * 用于 WebSocket 握手这种「过期了也拿不到 401」的场景。
 */
export async function ensureFreshToken() {
    const token = currentToken()
    if (token && tokenExpiresAt(token) - Date.now() > 60 * 1000) {
        return true
    }
    return refreshToken()
}

/** 退出登录：先让服务端注销 access 并作废 refresh，再清本地（服务端不可达也照样清） */
export async function logoutRequest() {
    const rt = currentRefreshToken()
    const token = currentToken()
    if (rt || token) {
        // access 必须一起带上：服务端靠它的 jti 把这张票拉黑，否则 15 分钟内还能用
        const headers = {'Content-Type': 'application/json'}
        if (token) {
            headers.token = token
        }
        try {
            await fetch('/user/logout', {
                method: 'POST',
                headers,
                body: JSON.stringify({refreshToken: rt || ''})
            })
        } catch (e) {
            // 网络异常不影响退出，本地照清
        }
    }
    clearAuth()
}

function goLogin() {
    clearAuth()
    if (window.location.pathname !== '/login') {
        window.location.href = '/login'
    }
}
