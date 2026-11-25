<script setup>
import {ref} from 'vue'
import {useRouter} from 'vue-router'

const router = useRouter()
const username = ref('')
const nickname = ref('')
const password = ref('')
const confirm = ref('')
const message = ref('')
const success = ref(false)
const loading = ref(false)

async function register() {
    message.value = ''
    success.value = false
    if (!username.value || !password.value) {
        message.value = '用户名和密码不能为空'
        return
    }
    if (password.value !== confirm.value) {
        message.value = '两次输入的密码不一致'
        return
    }
    loading.value = true
    try {
        const res = await fetch('/user/register', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({
                username: username.value,
                password: password.value,
                nickname: nickname.value
            })
        })
        const data = await res.json()
        if (data.code === 0) {
            success.value = true
            message.value = '注册成功，即将跳转登录...'
            setTimeout(() => router.push('/login'), 800)
        } else {
            message.value = data.msg
        }
    } catch (e) {
        message.value = '注册请求失败，请重试'
    } finally {
        loading.value = false
    }
}
</script>

<template>
  <div class="auth-page">
    <div class="login-box">
      <h2>用户注册</h2>
      <div class="form-item">
        <label>用户名</label>
        <input v-model="username" type="text" placeholder="请输入用户名">
      </div>
      <div class="form-item">
        <label>昵称</label>
        <input v-model="nickname" type="text" placeholder="选填，不填默认与用户名相同">
      </div>
      <div class="form-item">
        <label>密码</label>
        <input v-model="password" type="password" placeholder="请输入密码">
      </div>
      <div class="form-item">
        <label>确认密码</label>
        <input v-model="confirm" type="password" placeholder="请再次输入密码" @keyup.enter="register">
      </div>
      <button @click="register" :disabled="loading">{{ loading ? '提交中...' : '注册' }}</button>
      <p class="msg" :class="{ ok: success }">{{ message }}</p>
      <p class="foot">已有账号？<router-link to="/login">去登录</router-link></p>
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
.msg.ok {
    color: #2ecc71;
}
.foot {
    margin-top: 12px;
    text-align: center;
    font-size: 13px;
}
.foot a {
    color: #667eea;
    text-decoration: none;
}
</style>
