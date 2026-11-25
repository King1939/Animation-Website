<script setup>
import {computed, nextTick, ref} from 'vue'
import {useRouter} from 'vue-router'
import StarRating from './StarRating.vue'
import {currentRefreshToken, currentToken} from '../store/user'
import {request} from '../api/request'

/**
 * 单条评论（递归组件）：主评论显示星级，回复显示“回复 @xxx”。，
 * 主评论默认折叠其下回复，点“查看 N 条评论”才展开整个楼层。
 * 评论内容超过 100 字时折叠展示，点击“展开”查看全文。
 */
const props = defineProps({
    comment: {type: Object, required: true},
    depth: {type: Number, default: 0},
    /** 仅根级使用：该楼层是否已展开（状态放在父级，便于回复后自动展开） */
    expanded: {type: Boolean, default: false}
})
const emit = defineEmits(['reply', 'toggle-thread'])

// 折叠阈值：超过该字数（按字符数，含换行）即折叠
const COLLAPSE_LIMIT = 100
const expandedText = ref(false)
// 楼层根节点：底部收起后把视口滚回楼层顶部
const rootEl = ref(null)

const isLong = computed(() => (props.comment.content || '').length > COLLAPSE_LIMIT)
// 折叠时截取前 100 字并补省略号，展开后显示完整内容
const displayContent = computed(() => {
    const text = props.comment.content || ''
    if (!isLong.value || expandedText.value) return text
    return text.slice(0, COLLAPSE_LIMIT) + '…'
})

// 整个楼层（含所有层级的子回复）的条数，用于“查看 N 条评论”
const replyTotal = computed(() => countDescendants(props.comment.children))

function countDescendants(list) {
    if (!list || !list.length) return 0
    return list.reduce((n, c) => n + 1 + countDescendants(c.children), 0)
}

// 头像：有图用图，没有就用昵称首字 + 按用户名散列出的渐变色
const displayName = computed(() => props.comment.nickname || props.comment.username || '?')
const initial = computed(() => displayName.value.slice(0, 1).toUpperCase())
const AVATAR_GRADS = [
    ['#667eea', '#764ba2'], ['#ff7a59', '#ff4d6d'], ['#2ec4b6', '#3a86ff'],
    ['#f7b733', '#fc4a1a'], ['#a18cd1', '#fbc2eb'], ['#43e97b', '#38f9d7']
]
const avatarStyle = computed(() => {
    const s = String(props.comment.username || displayName.value)
    let h = 0
    for (let i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) >>> 0
    const [a, b] = AVATAR_GRADS[h % AVATAR_GRADS.length]
    return {background: `linear-gradient(135deg, ${a}, ${b})`}
})

function fmtTime(v) {
    return v ? String(v).replace('T', ' ').slice(0, 16) : ''
}

function onChildReply(c) {
    emit('reply', c)
}

/** 底部吸底按钮收起：先折叠，再把视口拉回楼层开头（避免内容塔陷后位置错乱） */
async function collapseFromBottom() {
    emit('toggle-thread')
    await nextTick()
    rootEl.value?.scrollIntoView({block: 'start', behavior: 'smooth'})
}

/* ===== 楼层展开/收起高度过渡（内容高度不定，用 scrollHeight 驱动） ===== */
function onThreadEnter(el) {
    el.style.height = '0px'
    el.style.opacity = '0'
    void el.offsetHeight // 强制重排，让起始高度生效
    el.style.height = el.scrollHeight + 'px'
    el.style.opacity = '1'
}

function onThreadAfterEnter(el) {
    // 过渡结束后恢复自适应，否则新增回复时高度会被写死
    el.style.height = 'auto'
    el.style.opacity = ''
}

function onThreadLeave(el) {
    el.style.height = el.scrollHeight + 'px'
    el.style.opacity = '1'
    void el.offsetHeight
    el.style.height = '0px'
    el.style.opacity = '0'
}

function onThreadAfterLeave(el) {
    el.style.height = ''
    el.style.opacity = ''
}

/* ===== 点赞 ===== */
const router = useRouter()
const likeBusy = ref(false)

/** 点赞/取消点赞：同一接口幂等切换，成功后以服务端返回的计数为准（多端不漂移） */
async function toggleLike() {
    if (likeBusy.value) return
    // 连刷新凭证都没有，先登录；只有 access 过期则交给 request 静默续期
    if (!currentToken() && !currentRefreshToken()) {
        router.push('/login')
        return
    }
    likeBusy.value = true
    try {
        const res = await request('/api/comment/like', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({commentId: props.comment.id})
        })
        if (res.status === 401) {
            return // 续期也失败，request 已经清凭证并跳登录
        }
        const data = await res.json()
        if (data.code === 0 && data.data) {
            props.comment.likeCount = data.data.likeCount
            props.comment.liked = data.data.liked
        }
    } catch (e) {
        // 网络异常保持原状态，下次点击重试
    } finally {
        likeBusy.value = false
    }
}
</script>

<template>
  <div ref="rootEl" class="ci" :class="{ 'ci-nested': depth > 0 }">
    <img v-if="comment.avatar" :src="comment.avatar" class="ci-avatar" alt="" referrerpolicy="no-referrer">
    <span v-else class="ci-avatar" :style="avatarStyle">{{ initial }}</span>
    <div class="ci-main">
      <div class="ci-head">
        <span class="ci-user">{{ comment.nickname || comment.username }}</span>
        <StarRating v-if="comment.score != null" :model-value="comment.score" readonly :size="13" />
        <span class="ci-time">{{ fmtTime(comment.createTime) }}</span>
      </div>

      <p class="ci-text">
        <span v-if="comment.replyToName" class="ci-reply-to">回复 @{{ comment.replyToName }}：</span>{{ displayContent }}
        <button v-if="isLong" class="ci-toggle" @click="expandedText = !expandedText">
          {{ expandedText ? '收起' : '展开' }}
        </button>
      </p>

      <div class="ci-actions">
        <button class="ci-reply-btn" @click="emit('reply', comment)">回复</button>
        <button v-if="depth === 0 && replyTotal > 0" class="ci-thread-btn" @click="emit('toggle-thread')">
          {{ expanded ? '收起评论' : '查看 ' + replyTotal + ' 条评论' }}
          <span class="ci-arrow" :class="{ up: expanded }">▾</span>
        </button>
      </div>

      <Transition name="thread" @enter="onThreadEnter" @after-enter="onThreadAfterEnter"
                  @leave="onThreadLeave" @after-leave="onThreadAfterLeave">
        <div v-if="depth > 0 || expanded" class="ci-children" :class="{ 'ci-thread': depth === 0 }">
          <CommentItem v-for="child in comment.children" :key="child.id"
                       :comment="child" :depth="depth + 1" @reply="onChildReply" />
        </div>
      </Transition>

      <!-- 回复一多时顶部按钮已经滑出视口，底部吸底按钮随时可收 -->
      <Transition name="fade">
        <div v-if="depth === 0 && expanded && replyTotal > 0" class="ci-thread-footer">
          <button class="ci-thread-btn collapse" @click="collapseFromBottom">
            收起评论 <span class="ci-arrow up">▾</span>
          </button>
        </div>
      </Transition>
    </div>

    <!-- 评论右侧点赞：已赞变红，再点取消 -->
    <button class="ci-like" :class="{ liked: comment.liked }" :disabled="likeBusy"
            :title="comment.liked ? '取消点赞' : '点赞'" @click.stop="toggleLike">
      <svg viewBox="0 0 24 24" width="17" height="17" aria-hidden="true">
        <path fill="currentColor"
              d="M1 21h4V9H1v12zm22-11c0-1.1-.9-2-2-2h-6.31l.95-4.57.03-.32c0-.41-.17-.79-.44-1.06L14.17 1 7.59 7.59C7.22 7.95 7 8.45 7 9v10c0 1.1.9 2 2 2h9c.83 0 1.54-.5 1.84-1.22l3.02-7.05c.09-.23.14-.47.14-.73v-2z" />
      </svg>
      <span class="ci-like-num">{{ comment.likeCount || 0 }}</span>
    </button>
  </div>
</template>

<style scoped>
.ci {
    display: flex;
    align-items: flex-start;
    gap: 12px;
    padding: 16px 0;
    border-top: 1px solid #f0f1f7;
}
.ci-main {
    flex: 1;
    min-width: 0;
}
.ci-avatar {
    width: 38px;
    height: 38px;
    border-radius: 50%;
    flex-shrink: 0;
    object-fit: cover;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    color: #fff;
    font-size: 15px;
    font-weight: 700;
    box-shadow: 0 3px 10px rgba(40, 50, 100, .15);
}
.ci-nested {
    padding: 12px 0;
    border-top: 1px dashed #eef0f7;
}
.ci-nested .ci-avatar {
    width: 28px;
    height: 28px;
    font-size: 12px;
}
.ci-thread {
    margin-top: 8px;
    padding: 0 12px;
    border-radius: 12px;
    background: #f8f9fd;
}
.ci-head {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
}
.ci-user {
    font-size: 14px;
    font-weight: 600;
    color: #2c3e50;
}
.ci-time {
    margin-left: auto;
    font-size: 12px;
    color: #95a5a6;
}
.ci-text {
    margin: 6px 0 0;
    font-size: 14px;
    color: #555;
    line-height: 1.8;
    white-space: pre-line;
    word-break: break-word;
}
.ci-reply-to {
    color: #667eea;
    font-weight: 500;
}
.ci-toggle {
    margin-left: 4px;
    padding: 0;
    border: none;
    background: none;
    color: #667eea;
    font-size: 13px;
    cursor: pointer;
}
.ci-toggle:hover {
    text-decoration: underline;
}
.ci-actions {
    display: flex;
    align-items: center;
    gap: 14px;
    margin-top: 6px;
}
.ci-reply-btn {
    padding: 0;
    border: none;
    background: none;
    color: #8a93b8;
    font-size: 12px;
    cursor: pointer;
}
.ci-reply-btn:hover {
    color: #667eea;
    text-decoration: underline;
}
.ci-thread-btn {
    padding: 2px 10px;
    border: none;
    border-radius: 12px;
    background: #eef1ff;
    color: #667eea;
    font-size: 12px;
    cursor: pointer;
    transition: background 0.15s ease;
}
.ci-thread-btn:hover {
    background: #e0e6ff;
}
/* 右侧点赞按钮：未赞灰色，已赞变红并轻微弹一下 */
.ci-like {
    flex-shrink: 0;
    display: inline-flex;
    align-items: center;
    gap: 3px;
    padding: 3px 8px;
    border: none;
    border-radius: 14px;
    background: transparent;
    color: #b0b7c3;
    font-size: 12px;
    cursor: pointer;
    transition: color 0.15s ease, background 0.15s ease;
}
.ci-like:hover:not(:disabled) {
    background: #f4f6ff;
    color: #667eea;
}
.ci-like.liked {
    color: #e74c3c;
}
.ci-like.liked:hover:not(:disabled) {
    background: #fff1f0;
    color: #e74c3c;
}
.ci-like:disabled {
    opacity: 0.6;
    cursor: default;
}
.ci-like.liked svg {
    animation: like-pop 0.26s ease;
}
@keyframes like-pop {
    0% { transform: scale(1); }
    45% { transform: scale(1.35); }
    100% { transform: scale(1); }
}
/* 楼层展开/收起：高度 + 透明度过渡（高度由 JS 钩子写入） */
.ci-children {
    overflow: hidden;
    transition: height 0.28s ease, opacity 0.28s ease;
}
.ci-arrow {
    display: inline-block;
    margin-left: 2px;
    transition: transform 0.2s ease;
}
.ci-arrow.up {
    transform: rotate(180deg);
}
/* 吸底按钮淡入淡出 */
.fade-enter-active,
.fade-leave-active {
    transition: opacity 0.2s ease;
}
.fade-enter-from,
.fade-leave-to {
    opacity: 0;
}
/* 底部吸底收起按钮：始终悬浮在当前楼层可视区底部 */
.ci-thread-footer {
    position: sticky;
    bottom: 10px;
    display: flex;
    justify-content: center;
    margin-top: 10px;
    z-index: 3;
    pointer-events: none;
}
.ci-thread-footer .ci-thread-btn {
    pointer-events: auto;
    padding: 5px 16px;
    font-size: 12px;
    background: #fff;
    border: 1px solid #dfe3ff;
    box-shadow: 0 4px 14px rgba(102, 126, 234, 0.25);
}
</style>
