<script setup>
import {computed, onBeforeUnmount, ref} from 'vue'
import {userStore} from '../store/user'
import {request} from '../api/request'

const fileInput = ref(null)
const previewUrl = ref('')
const selectedFile = ref(null)
const uploading = ref(false)
const errorMsg = ref('')
const successMsg = ref('')

const MAX_BYTES = 2 * 1024 * 1024
const ALLOWED = ['image/jpeg', 'image/png', 'image/webp']

const displayName = computed(() => userStore.nickname || userStore.user || '未登录')
const initial = computed(() => (displayName.value || '?').slice(0, 1).toUpperCase())
const shownAvatar = computed(() => previewUrl.value || userStore.avatar)

function chooseFile() {
    if (fileInput.value) fileInput.value.click()
}

// 选图：前端先做格式/大小校验并生成预览，保存时才真正上传
function onFileChange(e) {
    errorMsg.value = ''
    successMsg.value = ''
    const file = e.target.files && e.target.files[0]
    e.target.value = '' // 允许再次选择同一个文件
    if (!file) return
    if (!ALLOWED.includes(file.type)) {
        errorMsg.value = '仅支持 JPG / PNG / WebP 格式'
        return
    }
    if (file.size > MAX_BYTES) {
        errorMsg.value = '图片不能超过 2MB'
        return
    }
    if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
    previewUrl.value = URL.createObjectURL(file)
    selectedFile.value = file
}

function cancelPreview() {
    if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
    previewUrl.value = ''
    selectedFile.value = null
    errorMsg.value = ''
}

async function saveAvatar() {
    if (!selectedFile.value || uploading.value) return
    uploading.value = true
    errorMsg.value = ''
    successMsg.value = ''
    try {
        const form = new FormData()
        form.append('file', selectedFile.value)
        // 这里不设 Content-Type，交给浏览器为 FormData 生成带 boundary 的头部
        const res = await request('/api/user/avatar', {
            method: 'POST',
            body: form
        })
        if (res.status === 401) {
            return // 续期也失败，request 已经清凭证并跳登录
        }
        const data = await res.json()
        if (data.code === 0 && data.data) {
            userStore.avatar = data.data.avatar || ''
            successMsg.value = '头像已更新'
            cancelPreview()
        } else {
            errorMsg.value = data.msg || '上传失败，请稍后重试'
        }
    } catch (e) {
        errorMsg.value = '网络异常，请稍后重试'
    } finally {
        uploading.value = false
    }
}

onBeforeUnmount(() => {
    if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
})
</script>

<template>
  <div class="profile-page">
    <h2 class="page-title fx-gradient-text">个人中心</h2>

    <section class="profile-card">
      <div class="avatar-box">
        <img v-if="shownAvatar" :src="shownAvatar" class="avatar-img" alt="头像" referrerpolicy="no-referrer">
        <span v-else class="avatar-initial">{{ initial }}</span>
      </div>

      <div class="info">
        <p class="name">{{ displayName }}</p>
        <p class="username">@{{ userStore.user }}</p>

        <div class="actions">
          <input ref="fileInput" type="file" accept="image/jpeg,image/png,image/webp"
                 class="file-input" @change="onFileChange">
          <button class="btn primary" :disabled="uploading" @click="chooseFile">选择图片</button>
          <button v-if="selectedFile" class="btn" :disabled="uploading" @click="cancelPreview">取消</button>
          <button v-if="selectedFile" class="btn save" :disabled="uploading" @click="saveAvatar">
            {{ uploading ? '上传中...' : '保存头像' }}
          </button>
        </div>

        <p class="hint">支持 JPG / PNG / WebP，大小不超过 2MB</p>
        <p v-if="errorMsg" class="msg error">{{ errorMsg }}</p>
        <p v-if="successMsg" class="msg success">{{ successMsg }}</p>
      </div>
    </section>
  </div>
</template>

<style scoped>
.profile-page {
    max-width: 760px;
}
.page-title {
    margin: 4px 0 20px;
    font-size: 26px;
    font-weight: 800;
    letter-spacing: 1px;
}
.profile-card {
    position: relative;
    isolation: isolate;
    overflow: hidden;
    display: flex;
    align-items: center;
    gap: 32px;
    background: rgba(255, 255, 255, .78);
    -webkit-backdrop-filter: blur(18px) saturate(1.4);
    backdrop-filter: blur(18px) saturate(1.4);
    border: 1px solid rgba(255, 255, 255, .9);
    border-radius: 20px;
    padding: 32px;
    box-shadow: 0 18px 40px -18px rgba(76, 60, 160, .4), inset 0 1px 0 rgba(255, 255, 255, .9);
    animation: fx-rise .55s cubic-bezier(.2, .8, .2, 1) both;
}
/* 卡片右上角的一抹光晕 */
.profile-card::before {
    content: '';
    position: absolute;
    right: -80px;
    top: -80px;
    width: 240px;
    height: 240px;
    border-radius: 50%;
    background: radial-gradient(circle, rgba(255, 95, 109, .22), transparent 68%);
    z-index: -1;
    animation: fx-breathe 5s ease-in-out infinite;
}
.avatar-box {
    position: relative;
    width: 140px;
    height: 140px;
    flex-shrink: 0;
    border-radius: 50%;
    overflow: hidden;
    border: 4px solid #eef0ff;
    background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
    display: flex;
    align-items: center;
    justify-content: center;
    box-shadow: 0 14px 30px -10px rgba(102, 126, 234, .6);
    transition: transform .4s cubic-bezier(.2, .9, .3, 1.4), box-shadow .3s ease;
}
.avatar-box:hover {
    transform: scale(1.05) rotate(-3deg);
    box-shadow: 0 18px 36px -10px rgba(255, 95, 109, .6);
}
.avatar-img {
    width: 100%;
    height: 100%;
    object-fit: cover;
}
.avatar-initial {
    color: #fff;
    font-size: 52px;
    font-weight: bold;
}
.info {
    flex: 1;
    min-width: 0;
}
.name {
    margin: 0;
    font-size: 22px;
    font-weight: bold;
    color: #2c3e50;
}
.username {
    margin: 6px 0 20px;
    font-size: 14px;
    color: #95a5a6;
}
.actions {
    display: flex;
    flex-wrap: wrap;
    gap: 10px;
}
.file-input {
    display: none;
}
.btn {
    padding: 9px 20px;
    border: 1px solid #d6dae2;
    border-radius: 999px;
    background: #fff;
    color: #2c3e50;
    font-size: 14px;
    cursor: pointer;
    transition: all 0.22s cubic-bezier(.2, .8, .2, 1);
}
.btn:hover:not(:disabled) {
    border-color: #667eea;
    color: #667eea;
    transform: translateY(-2px);
    box-shadow: 0 10px 20px -10px rgba(102, 126, 234, .6);
}
.btn.primary {
    border-color: transparent;
    background: linear-gradient(135deg, #667eea, #764ba2 55%, #ff5f6d);
    background-size: 200% 100%;
    color: #fff;
    box-shadow: 0 10px 22px -10px rgba(102, 126, 234, .8);
}
.btn.primary:hover:not(:disabled) {
    color: #fff;
    filter: brightness(1.06);
    animation: fx-gradient-flow 4s ease-in-out infinite;
}
.btn.save {
    border-color: transparent;
    background: linear-gradient(135deg, #2ecc71, #1fae7a);
    color: #fff;
}
.btn.save:hover:not(:disabled) {
    color: #fff;
    filter: brightness(1.06);
}
.btn:disabled {
    opacity: 0.6;
    cursor: not-allowed;
}
.hint {
    margin: 14px 0 0;
    font-size: 12px;
    color: #95a5a6;
}
.msg {
    margin: 8px 0 0;
    font-size: 13px;
}
.msg.error {
    color: #e74c3c;
}
.msg.success {
    color: #27ae60;
}

@media (prefers-reduced-motion: reduce) {
    .profile-card,
    .profile-card::before,
    .btn.primary:hover:not(:disabled) { animation: none; }
}
</style>
