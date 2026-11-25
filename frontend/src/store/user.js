import {reactive} from 'vue'

/**
 * 极简全局用户状态（reactive 模块，替代 Pinia）
 * user：/api/user/profile 校验通过后写入，供顶栏与首页欢迎语共享
 */
export const userStore = reactive({
    user: '',
    nickname: '',
    avatar: ''
})

/**
 * 登录 / 刷新成功后统一落盘。
 * token：短期访问凭证（15 分钟）；refreshToken：续期凭证（7 天）
 */
export function saveAuth(data) {
    if (!data) return
    if (data.token) localStorage.setItem('token', data.token)
    if (data.refreshToken) localStorage.setItem('refreshToken', data.refreshToken)
    if (data.username) localStorage.setItem('loginUser', data.username)
}

export function clearAuth() {
    localStorage.removeItem('token')
    localStorage.removeItem('refreshToken')
    localStorage.removeItem('loginUser')
    userStore.user = ''
    userStore.nickname = ''
    userStore.avatar = ''
}

export function currentToken() {
    return localStorage.getItem('token') || ''
}

export function currentRefreshToken() {
    return localStorage.getItem('refreshToken') || ''
}
