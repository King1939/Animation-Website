<script setup>
import {useRouter} from 'vue-router'
import {logoutRequest} from '../api/request'
import NotificationBell from './NotificationBell.vue'

defineProps({
    user: {type: String, default: ''},
    avatar: {type: String, default: ''}
})

const router = useRouter()

// 退出登录：先让服务端作废 refresh（否则 7 天内还能被拿来续期），再清本地并跳登录页
async function logout() {
    await logoutRequest()
    router.push('/login')
}

// 点击头像/用户名进入个人中心
function openProfile() {
    router.push('/profile')
}
</script>

<template>
  <header class="top-bar">
    <div class="brand">
      <span class="brand-ico">🎬</span>
      <span class="brand-text">动漫之家</span>
    </div>
    <div class="user-area">
      <template v-if="user">
        <NotificationBell />
        <div class="user-chip" role="button" tabindex="0" title="个人中心"
             @click="openProfile" @keyup.enter="openProfile">
          <img v-if="avatar" :src="avatar" class="avatar" alt="头像" referrerpolicy="no-referrer">
          <span v-else class="avatar avatar-fallback">{{ user.slice(0, 1).toUpperCase() }}</span>
          <span class="user-name">你好，{{ user }}</span>
        </div>
        <button class="logout-btn" @click="logout">退出登录</button>
      </template>
      <span v-else class="user-name gray">未登录</span>
    </div>
  </header>
</template>

<style scoped>
.user-chip {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 4px 12px 4px 4px;
    border-radius: 20px;
    cursor: pointer;
    transition: background 0.2s, transform 0.25s cubic-bezier(.2, .8, .2, 1);
}
.user-chip:hover {
    background: rgba(255, 255, 255, 0.18);
    transform: translateY(-1px);
}
.avatar {
    width: 32px;
    height: 32px;
    border-radius: 50%;
    object-fit: cover;
    border: 2px solid rgba(255, 255, 255, 0.75);
    background: #fff;
    box-sizing: border-box;
    box-shadow: 0 0 0 0 rgba(255, 255, 255, .5);
    transition: box-shadow .3s ease, transform .35s cubic-bezier(.2, .9, .3, 1.4);
}
.user-chip:hover .avatar {
    transform: scale(1.08) rotate(-4deg);
    box-shadow: 0 0 0 4px rgba(255, 255, 255, .28);
}
.avatar-fallback {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    color: #667eea;
    font-weight: bold;
    font-size: 15px;
}
.brand-text {
    text-shadow: none;
    background: linear-gradient(100deg, #fff 20%, #ffe9f0 45%, #fff 70%);
    background-size: 220% 100%;
    -webkit-background-clip: text;
    background-clip: text;
    color: transparent;
    animation: fx-gradient-flow 6s ease-in-out infinite;
}
</style>
