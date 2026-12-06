<script setup>
import {onMounted, ref} from 'vue'
import {useRouter} from 'vue-router'
import TopBar from '../components/TopBar.vue'
import SideBar from '../components/SideBar.vue'
import FxLayer from '../components/FxLayer.vue'
import BackTop from '../components/BackTop.vue'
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
    <!-- 全站统一背景：极光色块 + 漂移网格 + 流星 + 樱花粒子，固定在视口，各页面不再单独写背景 -->
    <div class="app-backdrop" aria-hidden="true">
      <span class="app-blob app-blob-a"></span>
      <span class="app-blob app-blob-b"></span>
      <span class="app-blob app-blob-c"></span>
      <span class="app-blob app-blob-d"></span>
      <span class="app-dot-grid"></span>
      <span class="app-meteor m1"></span>
      <span class="app-meteor m2"></span>
      <span class="app-meteor m3"></span>
      <FxLayer/>
    </div>
    <TopBar :user="userStore.nickname || userStore.user" :avatar="userStore.avatar"/>
    <div class="layout">
      <SideBar active="home"/>
      <main class="content">
        <div v-if="checking" class="checking">
          <span class="checking-ring"></span>
          <span>正在校验登录状态...</span>
        </div>
        <router-view v-else v-slot="{ Component }">
          <Transition name="page" mode="out-in">
            <component :is="Component"/>
          </Transition>
        </router-view>
      </main>
    </div>
    <BackTop/>
  </div>
</template>

<style>
.content .checking {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 40px 0;
    color: #7f8c8d;
    font-size: 14px;
}
.checking-ring {
    width: 22px;
    height: 22px;
    border-radius: 50%;
    background: conic-gradient(from 0deg, transparent 0 30%, #667eea 55%, #ff5f6d 100%);
    -webkit-mask: radial-gradient(circle, transparent 54%, #000 57%);
    mask: radial-gradient(circle, transparent 54%, #000 57%);
    animation: fx-spin .9s linear infinite;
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
/* 新增：右下角一抹樱花粉，让整体配色从「纯紫」走向「紫粉」的二次元色调 */
.app-blob-d {
    bottom: -120px;
    right: 8%;
    width: 420px;
    height: 380px;
    background: #ffc2d4;
    opacity: 0.42;
    animation-duration: 20s;
    animation-delay: -3s;
}
.app-dot-grid {
    position: absolute;
    inset: -44px;
    background-image: radial-gradient(rgba(102, 126, 234, 0.18) 1px, transparent 1.2px);
    background-size: 22px 22px;
    -webkit-mask-image: linear-gradient(180deg, #000 0%, rgba(0, 0, 0, 0.55) 45%, transparent 92%);
    mask-image: linear-gradient(180deg, #000 0%, rgba(0, 0, 0, 0.55) 45%, transparent 92%);
    animation: fx-grid-drift 16s linear infinite;
}

/* 流星：间隔很久才划一次，避免抢内容的注意力 */
.app-meteor {
    position: absolute;
    top: -40px;
    right: 12%;
    width: 160px;
    height: 2px;
    border-radius: 2px;
    background: linear-gradient(90deg, rgba(255, 95, 109, .95), rgba(255, 214, 120, .95), rgba(255, 255, 255, 0));
    box-shadow: 0 0 14px rgba(255, 180, 120, .7);
    opacity: 0;
    animation: fx-meteor 11s ease-in infinite;
}
.app-meteor.m2 {
    right: 42%;
    top: 6%;
    width: 120px;
    animation-duration: 17s;
    animation-delay: 5s;
}
.app-meteor.m3 {
    right: 24%;
    top: 18%;
    width: 200px;
    animation-duration: 23s;
    animation-delay: 12s;
}

@keyframes app-blob-float {
    from { transform: translate(0, 0) scale(1); }
    to { transform: translate(40px, 30px) scale(1.08); }
}
@media (prefers-reduced-motion: reduce) {
    .app-blob,
    .app-dot-grid,
    .app-meteor {
        animation: none;
    }
    .app-meteor { display: none; }
    .checking-ring { animation: none; }
}
</style>
