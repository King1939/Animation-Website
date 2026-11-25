<script setup>
import {onMounted, ref} from 'vue'
import {useRouter} from 'vue-router'
import TopBar from '../components/TopBar.vue'
import SideBar from '../components/SideBar.vue'
import {clearAuth, currentRefreshToken, currentToken, userStore} from '../store/user'
import {request} from '../api/request'

const router = useRouter()
const checking = ref(true)

/**
 * 布局挂载时携带 token 请求受保护接口，校验登录真实有效性。
 * access 过期时 request() 会先用 refresh 续期，所以正常不会因为「放着没动」而掉登录；
 * 只有 refresh 也失效（超过 7 天 / 被登出）才回登录页。
 */
async function checkLogin() {
    if (!currentToken() && !currentRefreshToken()) {
        router.push('/login')
        return
    }
    try {
        const res = await request('/api/user/profile')
        if (res.status === 401) {
            clearAuth()
            router.push('/login')
            return
        }
        const data = await res.json()
        if (data.code === 0 && data.data) {
            userStore.user = data.data.username
            userStore.nickname = data.data.nickname || data.data.username
            userStore.avatar = data.data.avatar || ''
        } else {
            router.push('/login')
        }
    } catch (e) {
        router.push('/login')
    } finally {
        checking.value = false
    }
}

onMounted(checkLogin)
</script>

<template>
  <div>
    <!-- 全站统一背景：浅薰衣草底 + 柔光光斑 + 点阵，固定在视口，各页面不再单独写背景 -->
    <div class="app-backdrop" aria-hidden="true">
      <span class="app-blob app-blob-a"></span>
      <span class="app-blob app-blob-b"></span>
      <span class="app-blob app-blob-c"></span>
      <span class="app-dot-grid"></span>
    </div>
    <TopBar :user="userStore.nickname || userStore.user" :avatar="userStore.avatar"/>
    <div class="layout">
      <SideBar active="home"/>
      <main class="content">
        <p v-if="checking" class="checking">正在校验登录状态...</p>
        <router-view v-else/>
      </main>
    </div>
  </div>
</template>

<style>
.content .checking {
    color: #7f8c8d;
    font-size: 14px;
}

/* ===== 全站统一背景 ===== */
.app-backdrop {
    position: fixed;
    inset: 0;
    z-index: -1;
    overflow: hidden;
    pointer-events: none;
    background: linear-gradient(180deg, #f1effc 0%, #f4f3fb 45%, #f4f5fb 100%);
}
.app-blob {
    position: absolute;
    border-radius: 50%;
    filter: blur(80px);
    opacity: 0.5;
    animation: app-blob-float 18s ease-in-out infinite alternate;
}
.app-blob-a {
    top: -60px;
    left: 120px;
    width: 460px;
    height: 420px;
    background: #b9b4ff;
}
.app-blob-b {
    top: 100px;
    right: -120px;
    width: 520px;
    height: 460px;
    background: #d6b8f5;
    animation-duration: 22s;
    animation-delay: -6s;
}
.app-blob-c {
    bottom: -160px;
    left: 35%;
    width: 480px;
    height: 400px;
    background: #a9c8ff;
    opacity: 0.38;
    animation-duration: 26s;
    animation-delay: -12s;
}
.app-dot-grid {
    position: absolute;
    inset: 0;
    background-image: radial-gradient(rgba(102, 126, 234, 0.16) 1px, transparent 1.2px);
    background-size: 22px 22px;
    -webkit-mask-image: linear-gradient(180deg, #000 0%, rgba(0, 0, 0, 0.55) 45%, transparent 90%);
    mask-image: linear-gradient(180deg, #000 0%, rgba(0, 0, 0, 0.55) 45%, transparent 90%);
}
@keyframes app-blob-float {
    from { transform: translate(0, 0) scale(1); }
    to { transform: translate(40px, 30px) scale(1.08); }
}
@media (prefers-reduced-motion: reduce) {
    .app-blob {
        animation: none;
    }
}
</style>
