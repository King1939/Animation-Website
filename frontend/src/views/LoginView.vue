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
    <div class="login-box">
      <h2>用户登录</h2>
      <div class="form-item">
        <label>用户名</label>
        <input v-model="username" type="text" autocomplete="off" placeholder="请输入用户名" @keyup.enter="login">
      </div>
      <div class="form-item">
        <label>密码</label>
        <input v-model="password" type="password" autocomplete="off" placeholder="请输入密码" @keyup.enter="login">
      </div>
      <button @click="login" :disabled="loading">{{ loading ? '登录中...' : '登录' }}</button>
      <p class="msg">{{ errorMsg }}</p>
      <p class="tip">请使用已注册的账号登录</p>
      <p class="foot">没有账号？<router-link to="/register">去注册</router-link></p>
    </div>
  </div>
</template>

<style scoped>
.auth-page {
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
.login-box {
    background: #fff;
    padding: 40px 36px;
    border-radius: 12px;
    box-shadow: 0 10px 30px rgba(0, 0, 0, 0.2);
    width: 340px;
}
.login-box h2 {
    margin: 0 0 24px;
    text-align: center;
    color: #333;
}
.form-item {
    margin-bottom: 18px;
}
.form-item label {
    display: block;
    margin-bottom: 6px;
    color: #666;
    font-size: 14px;
}
.form-item input {
    width: 100%;
    box-sizing: border-box;
    padding: 10px 12px;
    border: 1px solid #ddd;
    border-radius: 6px;
    font-size: 14px;
}
button {
    width: 100%;
    padding: 11px;
    border: none;
    border-radius: 6px;
    background: #667eea;
    color: #fff;
    font-size: 15px;
    cursor: pointer;
}
button:hover {
    background: #5568d3;
}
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
    color: #667eea;
    text-decoration: none;
}
</style>
