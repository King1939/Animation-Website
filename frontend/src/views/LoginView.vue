<script setup>
import {ref} from 'vue'
import {useRouter} from 'vue-router'
import {saveAuth} from '../store/user'

const router = useRouter()
const username = ref('')
const password = ref('')
const errorMsg = ref('')
const loading = ref(false)

async function login() {
    errorMsg.value = ''
    if (!username.value || !password.value) {
        errorMsg.value = '用户名和密码不能为空'
        return
    }
    loading.value = true
    try {
        const res = await fetch('/user/login', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({username: username.value, password: password.value})
        })
        const data = await res.json()
        if (data.code === 0) {
            // 保存双 token：access 用于请求，refresh 用于 15 分钟后的静默续期
            saveAuth(data.data)
            router.push('/')
        } else {
            errorMsg.value = data.msg
        }
    } catch (e) {
        errorMsg.value = '登录请求失败，请重试'
    } finally {
        loading.value = false
    }
}
</script>

<template>
  <div class="auth-page">
    <!-- 漂浮的光球：纯装饰 -->
    <span class="auth-orb o1" aria-hidden="true"></span>
    <span class="auth-orb o2" aria-hidden="true"></span>
    <span class="auth-orb o3" aria-hidden="true"></span>

    <div class="login-box">
      <p class="box-brand">🎬 动漫之家</p>
      <h2>用户登录</h2>
      <div class="form-item">
        <label>用户名</label>
        <input v-model="username" type="text" autocomplete="off" placeholder="请输入用户名" @keyup.enter="login">
      </div>
      <div class="form-item">
        <label>密码</label>
        <input v-model="password" type="password" autocomplete="off" placeholder="请输入密码" @keyup.enter="login">
      </div>
      <button class="submit-btn" @click="login" :disabled="loading">{{ loading ? '登录中...' : '登录' }}</button>
      <p class="msg">{{ errorMsg }}</p>
      <p class="tip">请使用已注册的账号登录</p>
      <p class="foot">没有账号？<router-link to="/register">去注册</router-link></p>
    </div>
  </div>
</template>

<style scoped>
.auth-page {
    position: relative;
    overflow: hidden;
    min-height: 100vh;
    display: flex;
    align-items: center;
    justify-content: center;
    /* 三层背景：暗色遮罩(保证表单可读) + 动漫封面背景墙 + 紫色渐变兑底（图缺失时仍不白屏） */
    background-image: linear-gradient(rgba(24, 22, 48, 0.55), rgba(24, 22, 48, 0.62)),
        url('/login-bg.jpg'),
        linear-gradient(135deg, #667eea 0%, #764ba2 100%);
    background-size: cover, cover, cover;
    background-position: center, center, center;
    background-repeat: no-repeat;
}

/* 漂浮光球 */
.auth-orb {
    position: absolute;
    border-radius: 50%;
    filter: blur(60px);
    pointer-events: none;
    opacity: .55;
    animation: fx-float-xy 16s ease-in-out infinite alternate;
}
.auth-orb.o1 { top: -80px; left: -60px; width: 360px; height: 360px; background: #ff8fab; }
.auth-orb.o2 { bottom: -120px; right: -40px; width: 420px; height: 420px; background: #667eea; animation-duration: 22s; }
.auth-orb.o3 { top: 40%; left: 62%; width: 240px; height: 240px; background: #ffd166; opacity: .35; animation-duration: 26s; }

.login-box {
    position: relative;
    isolation: isolate;
    width: 360px;
    max-width: calc(100vw - 40px);
    box-sizing: border-box;
    padding: 38px 36px 30px;
    border-radius: 22px;
    background: rgba(255, 255, 255, .86);
    -webkit-backdrop-filter: blur(22px) saturate(1.5);
    backdrop-filter: blur(22px) saturate(1.5);
    box-shadow: 0 30px 70px -20px rgba(20, 14, 60, .65), inset 0 1px 0 rgba(255, 255, 255, .9);
    animation: auth-in .7s cubic-bezier(.2, .8, .2, 1) both;
}
/* 卡片外圈的流动渐变描边 */
.login-box::before {
    content: '';
    position: absolute;
    inset: 0;
    z-index: -1;
    padding: 2px;
    border-radius: inherit;
    background: linear-gradient(130deg, #667eea, #ff5f6d, #ffd166, #5eead4, #667eea);
    background-size: 300% 300%;
    -webkit-mask: linear-gradient(#000 0 0) content-box, linear-gradient(#000 0 0);
    -webkit-mask-composite: xor;
    mask: linear-gradient(#000 0 0) content-box, linear-gradient(#000 0 0);
    mask-composite: exclude;
    animation: fx-gradient-flow 6s linear infinite;
}
@keyframes auth-in {
    from { opacity: 0; transform: translateY(26px) scale(.96); }
    to { opacity: 1; transform: none; }
}
.box-brand {
    margin: 0 0 6px;
    text-align: center;
    font-size: 13px;
    font-weight: 700;
    letter-spacing: 3px;
    color: #764ba2;
}
.login-box h2 {
    margin: 0 0 24px;
    text-align: center;
    font-size: 24px;
    font-weight: 800;
    letter-spacing: 2px;
    background: linear-gradient(100deg, #4f63d8 0%, #764ba2 40%, #ff5f6d 80%, #4f63d8 100%);
    background-size: 260% 100%;
    -webkit-background-clip: text;
    background-clip: text;
    color: transparent;
    animation: fx-gradient-flow 7s ease-in-out infinite;
}
.form-item {
    margin-bottom: 18px;
}
.form-item label {
    display: block;
    margin-bottom: 6px;
    color: #5d6385;
    font-size: 13px;
    font-weight: 600;
}
.form-item input {
    width: 100%;
    box-sizing: border-box;
    padding: 11px 14px;
    border: 1.5px solid #e0e4f0;
    border-radius: 12px;
    background: rgba(255, 255, 255, .8);
    font-size: 14px;
    outline: none;
    transition: border-color .2s ease, box-shadow .25s ease, transform .25s ease, background .2s ease;
}
.form-item input:focus {
    border-color: #667eea;
    background: #fff;
    box-shadow: 0 0 0 4px rgba(102, 126, 234, .14);
    transform: translateY(-1px);
}
.submit-btn {
    position: relative;
    overflow: hidden;
    width: 100%;
    margin-top: 6px;
    padding: 12px;
    border: none;
    border-radius: 12px;
    background: linear-gradient(135deg, #667eea, #764ba2 55%, #ff5f6d);
    background-size: 200% 100%;
    color: #fff;
    font-size: 15px;
    font-weight: 700;
    letter-spacing: 2px;
    cursor: pointer;
    box-shadow: 0 10px 24px -8px rgba(102, 126, 234, .7);
    transition: transform .22s cubic-bezier(.2, .8, .2, 1), box-shadow .22s ease, filter .2s ease;
    animation: fx-gradient-flow 6s ease-in-out infinite;
}
/* 按钮扫光 */
.submit-btn::after {
    content: '';
    position: absolute;
    top: 0;
    left: -70%;
    width: 45%;
    height: 100%;
    background: linear-gradient(100deg, transparent, rgba(255, 255, 255, .5), transparent);
    transform: skewX(-22deg);
    animation: fx-sheen 3.2s ease-in-out infinite;
}
.submit-btn:hover:not(:disabled) {
    transform: translateY(-2px);
    box-shadow: 0 16px 30px -8px rgba(255, 95, 109, .6);
    filter: brightness(1.05);
}
.submit-btn:active:not(:disabled) { transform: scale(.98); }
.submit-btn:disabled { opacity: .7; cursor: wait; }
.msg {
    margin-top: 14px;
    text-align: center;
    font-size: 14px;
    color: #e74c3c;
    min-height: 18px;
}
.tip {
    margin-top: 10px;
    text-align: center;
    color: #999;
    font-size: 12px;
}
.foot {
    margin-top: 8px;
    text-align: center;
    font-size: 13px;
}
.foot a {
    position: relative;
    color: #667eea;
    font-weight: 600;
    text-decoration: none;
}
.foot a::after {
    content: '';
    position: absolute;
    left: 0;
    right: 0;
    bottom: -2px;
    height: 2px;
    border-radius: 2px;
    background: linear-gradient(90deg, #667eea, #ff5f6d);
    transform: scaleX(0);
    transform-origin: left center;
    transition: transform .28s cubic-bezier(.2, .8, .2, 1);
}
.foot a:hover::after { transform: scaleX(1); }

@media (prefers-reduced-motion: reduce) {
    .auth-orb,
    .login-box,
    .login-box::before,
    .login-box h2,
    .submit-btn,
    .submit-btn::after { animation: none; }
}
</style>
