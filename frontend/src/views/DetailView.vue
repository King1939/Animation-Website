<script setup>
import {computed, onBeforeUnmount, onMounted, ref} from 'vue'
import {useRouter} from 'vue-router'
import {request} from '../api/request'
import StarRating from '../components/StarRating.vue'
import CommentItem from '../components/CommentItem.vue'

const props = defineProps({id: {type: String, required: true}})
const router = useRouter()

const detail = ref(null)
const loading = ref(true)
const errorMsg = ref('')

const WEEKDAY = ['', '周一', '周二', '周三', '周四', '周五', '周六', '周日']
const weekdayText = computed(() => {
    const w = detail.value?.airWeekday
    return w ? WEEKDAY[w] + '更新' : '—'
})

/* ===== 倒计时（翻牌得分板） ===== */
const cdD = ref('')
const cdH = ref('')
const cdM = ref('')
const cdS = ref('')
const cdDone = ref(false)
const countdownLabel = ref('距下次更新')
let timerId = null

function isSameDayJst(weekday) {
    if (!weekday) return false
    const jstNow = new Date(Date.now() + 9 * 3600 * 1000)
    return jstNow.getUTCDay() % 7 === weekday % 7
}

function tickCountdown() {
    const next = detail.value?.nextEpisodeAt
    if (!next) { resetCd(); return }
    const diff = next * 1000 - Date.now()
    if (diff <= 0) {
        cdDone.value = true
        cdD.value = cdH.value = cdM.value = cdS.value = ''
        countdownLabel.value = '最新一集已更新'
        if (timerId) { clearInterval(timerId); timerId = null }
        return
    }
    const d = Math.floor(diff / 86400000)
    const h = Math.floor((diff % 86400000) / 3600000)
    const m = Math.floor((diff % 3600000) / 60000)
    const s = Math.floor((diff % 60000) / 1000)
    cdD.value = String(d).padStart(2, '0')
    cdH.value = String(h).padStart(2, '0')
    cdM.value = String(m).padStart(2, '0')
    cdS.value = String(s).padStart(2, '0')
}

function resetCd() {
    cdD.value = cdH.value = cdM.value = cdS.value = ''
    cdDone.value = false
}

function startCountdown() {
    if (timerId) { clearInterval(timerId); timerId = null }
    const next = detail.value?.nextEpisodeAt
    if (!next) return
    tickCountdown()
    countdownLabel.value = isSameDayJst(detail.value.airWeekday) ? '今日更新' : '距下次更新'
    timerId = setInterval(tickCountdown, 1000)
}

const hasCountdown = computed(() => cdD.value || cdH.value || cdM.value || cdS.value || cdDone.value)

// 主标题优先简体中文，回退原始标题
const mainTitle = computed(() => {
    const d = detail.value
    if (!d) return ''
    return d.nameCn || d.name || '未知标题'
})

// 评分 0-10（Bangumi 原生十分制，直接一位小数展示）
const scoreText = computed(() => {
    const v = detail.value?.ratingScore
    return v == null ? null : Number(v).toFixed(1)
})

// 人数格式化
function fmtCount(n) {
    if (n == null) return '—'
    return n >= 1000 ? (n / 1000).toFixed(1) + 'k' : String(n)
}

// SVG 评分环（0-10 换算成描边长度）
const RING_C = 2 * Math.PI * 34
const ringOffset = computed(() => {
    const v = detail.value?.ratingScore
    const pct = v == null ? 0 : Math.min(Math.max(Number(v), 0), 10) / 10
    return RING_C * (1 - pct)
})

// 追番人数分布：堆叠条 + 图例
const collectStats = computed(() => {
    const d = detail.value
    if (!d) return {list: [], total: 0}
    const list = [
        {key: 'wish', label: '想看', color: '#ff8fab', v: d.wish || 0},
        {key: 'doing', label: '在看', color: '#667eea', v: d.doing || 0},
        {key: 'collect', label: '看过', color: '#2ec4b6', v: d.collect || 0},
        {key: 'hold', label: '搁置', color: '#ffb703', v: d.hold || 0},
        {key: 'dropped', label: '丢弃', color: '#adb5bd', v: d.dropped || 0}
    ]
    const total = list.reduce((n, x) => n + x.v, 0)
    return {list: list.map(x => ({...x, pct: total ? (x.v / total) * 100 : 0})), total}
})

// 顶部小字：更新日 · 开播 · 集数
const kicker = computed(() => {
    const d = detail.value
    if (!d) return []
    const arr = []
    if (d.airWeekday) arr.push(weekdayText.value)
    if (d.airDate) arr.push(d.airDate + ' 开播')
    if (d.totalEpisodes != null) arr.push('全 ' + d.totalEpisodes + ' 话')
    return arr
})

// 简介过长时折叠
const synExpanded = ref(false)
const synLong = computed(() => summaryText.value.length > 220)

// Bangumi 简介是中文纯文本，偶尔带 & 实体，做一次轻量还原
const summaryText = computed(() => {
    const s = detail.value?.summary
    if (!s) return ''
    return s
        .replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>')
        .replace(/&quot;/g, '"').replace(/&#0?39;/g, "'").replace(/&nbsp;/g, ' ')
        .trim()
})

/* 详情回源为后端异步：首次可能缺总集数，3 秒后静默补拉 */
let enrichTimerId = null
let enrichAttempts = 0

async function refreshDetailQuietly() {
    try {
        const res = await request(`/api/anime/detail?id=${Number(props.id)}`)
        if (!res.ok) return
        const data = await res.json()
        if (data.code === 0 && data.data) detail.value = data.data
    } catch (e) { /* 静默 */ }
}

function scheduleQuietRefresh() {
    if (enrichTimerId || enrichAttempts >= 3) return
    enrichTimerId = setTimeout(async () => {
        enrichTimerId = null
        enrichAttempts++
        await refreshDetailQuietly()
        if (detail.value && detail.value.totalEpisodes == null) scheduleQuietRefresh()
    }, 3000)
}

async function loadDetail() {
    loading.value = true
    errorMsg.value = ''
    if (enrichTimerId) { clearTimeout(enrichTimerId); enrichTimerId = null }
    enrichAttempts = 0
    try {
        const res = await request(`/api/anime/detail?id=${Number(props.id)}`)
        if (res.status === 401) {
            return // 续期也失败，request 已经清凭证并跳登录
        }
        const data = await res.json()
        if (data.code === 0 && data.data) {
            detail.value = data.data
            if (detail.value.totalEpisodes == null) scheduleQuietRefresh()
        } else {
            errorMsg.value = data.msg || '未找到该番剧数据'
        }
    } catch (e) {
        errorMsg.value = '获取详情失败，请稍后重试'
    } finally {
        loading.value = false
    }
}

function goBack() {
    // 有站内历史就回上一页（目录/首页/追番都能回去），否则回首页
    if (window.history.state && window.history.state.back) router.back()
    else router.push('/')
}

// 立即观看：新标签页打开观看页，由该页按番剧名在各源里搜索并自动播第一集
function openWatch() {
    const title = encodeURIComponent(mainTitle.value || '')
    window.open(`/watch/${Number(props.id)}?title=${title}`, '_blank', 'noopener')
}

// 点击标签 → 目录页并带上分类筛选参数
function goTag(tag) {
    router.push({path: '/catalog', query: {tag}})
}

/* ===== 我的追番状态 ===== */
const COLLECT_STATUSES = [
    {key: 'wish', label: '想看', icon: '💛'},
    {key: 'doing', label: '在看', icon: '📺'},
    {key: 'collect', label: '看过', icon: '✅'},
    {key: 'hold', label: '搁置', icon: '📦'},
    {key: 'dropped', label: '丢弃', icon: '🗑️'}
]
const myCollectStatus = ref(null)
const collectBusy = ref(false)

async function fetchMyStatus() {
    try {
        const res = await request(`/api/collection/my?subjectId=${Number(props.id)}`)
        if (res.ok) {
            const data = await res.json()
            myCollectStatus.value = data.data || null
        }
    } catch (e) { /* 静默 */ }
}

async function toggleCollect(status) {
    if (collectBusy.value) return
    collectBusy.value = true
    try {
        if (myCollectStatus.value === status) {
            // 取消追番
            const res = await request(`/api/collection/remove?subjectId=${Number(props.id)}`, {
                method: 'DELETE'
            })
            if (res.ok) myCollectStatus.value = null
        } else {
            // 设置新状态
            const res = await request('/api/collection/set', {
                method: 'POST',
                headers: {'Content-Type': 'application/json'},
                body: JSON.stringify({subjectId: Number(props.id), status})
            })
            if (res.ok) myCollectStatus.value = status
        }
    } catch (e) { /* 网络错误忽略 */ }
    finally { collectBusy.value = false }
}

/* ===== 用户评论 ===== */
const comments = ref([])
const commentOpen = ref(false)
const commentBusy = ref(false)
const commentError = ref('')
const commentScore = ref(5)
const commentText = ref('')
const myComment = ref(null)

async function loadComments() {
    try {
        const res = await request(`/api/comment/list?subjectId=${Number(props.id)}`)
        if (res.ok) {
            const data = await res.json()
            if (data.code === 0) comments.value = data.data || []
        }
    } catch (e) { /* 静默 */ }
}

async function fetchMyComment() {
    try {
        const res = await request(`/api/comment/mine?subjectId=${Number(props.id)}`)
        if (!res.ok) return
        const data = await res.json()
        myComment.value = (data.code === 0 && data.data) ? data.data : null
    } catch (e) { /* 静默 */ }
}

async function openComment() {
    commentError.value = ''
    commentScore.value = 5
    commentText.value = ''
    // 回填自己已有的评论（有则视为修改）
    await fetchMyComment()
    if (myComment.value) {
        commentScore.value = myComment.value.score || 5
        commentText.value = myComment.value.content || ''
    }
    commentOpen.value = true
}

async function submitComment() {
    if (commentBusy.value) return
    if (!commentText.value.trim()) {
        commentError.value = '请先填写评论内容'
        return
    }
    commentBusy.value = true
    commentError.value = ''
    try {
        const res = await request('/api/comment/save', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({
                subjectId: Number(props.id),
                score: commentScore.value,
                content: commentText.value.trim()
            })
        })
        if (res.status === 401) {
            return // 续期也失败，request 已经处理跳转
        }
        const data = await res.json()
        if (data.code === 0) {
            commentOpen.value = false
            await loadComments()
        } else {
            commentError.value = data.msg || '保存失败，请稍后重试'
        }
    } catch (e) {
        commentError.value = '网络异常，请稍后重试'
    } finally {
        commentBusy.value = false
    }
}

// 发表时间精确到分：2026-10-20T11:08:34 → 2026-10-20 11:08
function fmtCommentTime(v) {
    if (!v) return ''
    return String(v).replace('T', ' ').slice(0, 16)
}

// 扁平评论列表 → 楼层树：主评论时间倒序，回复按时间正序挂在父级下
const commentTree = computed(() => {
    const map = new Map()
    const roots = []
    comments.value.forEach(c => {
        c.children = []
        map.set(c.id, c)
    })
    comments.value.forEach(c => {
        if (c.parentId && map.has(c.parentId)) {
            map.get(c.parentId).children.push(c)
        } else {
            roots.push(c)
        }
    })
    return roots.reverse()
})

// 各主评论楼层的展开状态（默认折叠，只显示“查看 N 条评论”）
const expandedThreads = ref(new Set())

function toggleThread(id) {
    const next = new Set(expandedThreads.value)
    if (next.has(id)) next.delete(id)
    else next.add(id)
    expandedThreads.value = next
}

/* ===== 回复（楼中楼，回复本身也可被回复） ===== */
const replyOpen = ref(false)
const replyTarget = ref(null)
const replyText = ref('')
const replyBusy = ref(false)
const replyError = ref('')

function openReply(c) {
    replyTarget.value = c
    replyText.value = ''
    replyError.value = ''
    replyOpen.value = true
}

async function submitReply() {
    if (replyBusy.value) return
    if (!replyText.value.trim()) {
        replyError.value = '请先填写回复内容'
        return
    }
    replyBusy.value = true
    replyError.value = ''
    try {
        const res = await request('/api/comment/reply', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({
                subjectId: Number(props.id),
                parentId: replyTarget.value.id,
                content: replyText.value.trim()
            })
        })
        if (res.status === 401) {
            return // 续期也失败，request 已经处理跳转
        }
        const data = await res.json()
        if (data.code === 0) {
            // 回复成功后自动展开对应楼层，便于立刻看到刚发出的回复
            const rootId = replyTarget.value?.rootId || replyTarget.value?.id
            if (rootId) {
                const next = new Set(expandedThreads.value)
                next.add(rootId)
                expandedThreads.value = next
            }
            replyOpen.value = false
            await loadComments()
        } else {
            replyError.value = data.msg || '回复失败，请稍后重试'
        }
    } catch (e) {
        replyError.value = '网络异常，请稍后重试'
    } finally {
        replyBusy.value = false
    }
}

onMounted(() => {
    loadDetail().then(() => startCountdown())
    fetchMyStatus()
    loadComments()
    // 提前拉一次“我的评论”，让底部按钮直接显示“修改评论”
    fetchMyComment()
})
onBeforeUnmount(() => {
    if (timerId) clearInterval(timerId)
    if (enrichTimerId) clearTimeout(enrichTimerId)
})
</script>

<template>
  <div class="detail-page">
    <button class="back-btn" @click="goBack">
      <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M15 5l-7 7 7 7" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/></svg>
      返回
    </button>

    <!-- 骨架屏 -->
    <div v-if="loading" class="skeleton">
      <div class="sk-hero">
        <div class="sk-cover shimmer"></div>
        <div class="sk-lines">
          <div class="sk-line shimmer" style="width: 55%; height: 30px"></div>
          <div class="sk-line shimmer" style="width: 35%"></div>
          <div class="sk-line shimmer" style="width: 70%"></div>
          <div class="sk-line shimmer" style="width: 45%; height: 44px; margin-top: 26px"></div>
        </div>
      </div>
    </div>

    <div v-else-if="errorMsg" class="state-card">
      <div class="state-emoji">🥲</div>
      <p>{{ errorMsg }}</p>
      <button class="retry-btn" @click="loadDetail">重新加载</button>
    </div>

    <template v-else-if="detail">
      <!-- ===== 顶部横幅：封面虚化背景 + 渐变遮罩 ===== -->
      <section class="hero fade-up">
        <div class="hero-bg" :style="{ backgroundImage: `url(${detail.cover})` }"></div>
        <div class="hero-mask"></div>
        <div class="hero-glow"></div>
        <div class="hero-inner">
          <div class="cover-wrap">
            <img :src="detail.cover" :alt="mainTitle" referrerpolicy="no-referrer" @error="(e) => e.target.style.opacity = 0.3">
            <span v-if="detail.ratingRank" class="cover-rank">
              <small>RANK</small>#{{ detail.ratingRank }}
            </span>
          </div>

          <div class="hero-text">
            <div v-if="kicker.length" class="kicker">
              <span v-for="(k, i) in kicker" :key="k" class="kicker-item">
                <i v-if="i" class="dot"></i>{{ k }}
              </span>
            </div>
            <h1 class="main-title">{{ mainTitle }}</h1>
            <p v-if="detail.nameCn && detail.name !== detail.nameCn" class="romaji">{{ detail.name }}</p>

            <div v-if="detail.tags && detail.tags.length" class="genre-chips">
              <span v-for="t in detail.tags" :key="t" class="chip"
                    role="button" tabindex="0" :title="'查看「' + t + '」分类'"
                    @click="goTag(t)" @keyup.enter="goTag(t)"># {{ t }}</span>
            </div>

            <div class="hero-stats">
              <div v-if="scoreText != null" class="score-ring">
                <svg viewBox="0 0 80 80">
                  <defs>
                    <linearGradient id="scoreGrad" x1="0" y1="0" x2="1" y2="1">
                      <stop offset="0%" stop-color="#ffe29a"/>
                      <stop offset="100%" stop-color="#ff9a5a"/>
                    </linearGradient>
                  </defs>
                  <circle cx="40" cy="40" r="34" class="ring-track"/>
                  <circle cx="40" cy="40" r="34" class="ring-bar"
                          :stroke-dasharray="RING_C" :stroke-dashoffset="ringOffset"/>
                </svg>
                <div class="score-center">
                  <span class="score-num">{{ scoreText }}</span>
                  <span class="score-max">/ 10</span>
                </div>
              </div>
              <div class="stat-inline">
                <div><b>{{ fmtCount(detail.ratingTotal) }}</b><span>评分人数</span></div>
                <div><b>{{ fmtCount(detail.doing) }}</b><span>正在追</span></div>
                <div><b>{{ fmtCount(detail.collect) }}</b><span>已看完</span></div>
              </div>
            </div>

            <div class="hero-actions">
              <button class="watch-btn" @click="openWatch">
                <span class="play-ico">
                  <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 5.5 19 12 8 18.5z" fill="currentColor"/></svg>
                </span>
                立即观看
              </button>
              <button class="glass-btn" @click="openComment">
                <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 20l1.2-4A8 8 0 1 1 8 18.8z" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linejoin="round"/></svg>
                {{ myComment ? '修改评论' : '写评论' }}
              </button>
              <a :href="detail.bgmUrl" target="_blank" rel="noopener" class="glass-btn">
                Bangumi
                <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 17 17 7M9 7h8v8" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>
              </a>
            </div>
          </div>
        </div>
      </section>

      <!-- ===== 追番状态：分段按钮 ===== -->
      <section class="collect-bar fade-up" style="animation-delay: .06s">
        <div class="cb-label">
          <span class="cb-title">{{ myCollectStatus ? '我的追番状态' : '加入我的追番' }}</span>
          <span class="cb-sub">{{ myCollectStatus ? '再次点击当前状态可取消' : '标记一下，方便在「我的追番」里找到它' }}</span>
        </div>
        <div class="seg">
          <button v-for="s in COLLECT_STATUSES" :key="s.key"
                  class="seg-btn"
                  :class="{active: myCollectStatus === s.key}"
                  :disabled="collectBusy"
                  @click="toggleCollect(s.key)">
            <span class="seg-ico">{{ s.icon }}</span>{{ s.label }}
          </button>
        </div>
      </section>

      <div class="detail-body">
        <!-- ===== 左侧主栏 ===== -->
        <div class="main-col">
          <!-- 更新倒计时（翻牌得分板） -->
          <section v-if="hasCountdown" class="next-ep fade-up" style="animation-delay: .1s">
            <div class="ne-left">
              <span class="ne-pulse"></span>
              <div>
                <p class="cd-label">{{ countdownLabel }}</p>
                <p class="cd-sub">{{ weekdayText }} · 日本时间播出</p>
              </div>
            </div>
            <div v-if="!cdDone" class="flip-board">
              <div class="flip-group">
                <div class="flip-cards">
                  <span class="flip-card" :key="'d0'+cdD[0]"><i>{{ cdD[0] }}</i></span>
                  <span class="flip-card" :key="'d1'+cdD[1]"><i>{{ cdD[1] }}</i></span>
                </div>
                <span class="flip-unit">天</span>
              </div>
              <span class="flip-sep">:</span>
              <div class="flip-group">
                <div class="flip-cards">
                  <span class="flip-card" :key="'h0'+cdH[0]"><i>{{ cdH[0] }}</i></span>
                  <span class="flip-card" :key="'h1'+cdH[1]"><i>{{ cdH[1] }}</i></span>
                </div>
                <span class="flip-unit">时</span>
              </div>
              <span class="flip-sep">:</span>
              <div class="flip-group">
                <div class="flip-cards">
                  <span class="flip-card" :key="'m0'+cdM[0]"><i>{{ cdM[0] }}</i></span>
                  <span class="flip-card" :key="'m1'+cdM[1]"><i>{{ cdM[1] }}</i></span>
                </div>
                <span class="flip-unit">分</span>
              </div>
              <span class="flip-sep blink">:</span>
              <div class="flip-group">
                <div class="flip-cards">
                  <span class="flip-card" :key="'s0'+cdS[0]"><i>{{ cdS[0] }}</i></span>
                  <span class="flip-card" :key="'s1'+cdS[1]"><i>{{ cdS[1] }}</i></span>
                </div>
                <span class="flip-unit">秒</span>
              </div>
            </div>
            <div v-else class="cd-done">⚡ 已更新！快去看吧</div>
          </section>

          <!-- 简介 -->
          <section class="card synopsis fade-up" style="animation-delay: .14s">
            <h2 class="card-title"><span class="bar"></span>剧情简介</h2>
            <template v-if="summaryText">
              <p class="syn-text" :class="{clamped: synLong && !synExpanded}">{{ summaryText }}</p>
              <button v-if="synLong" class="syn-toggle" @click="synExpanded = !synExpanded">
                {{ synExpanded ? '收起' : '展开全文' }}
                <span class="arrow" :class="{up: synExpanded}">▾</span>
              </button>
            </template>
            <p v-else class="syn-empty">暂无简介数据（首次访问会自动去 Bangumi 补全，稍后刷新即可）</p>
          </section>

          <!-- 用户评论（楼中楼，回复可继续回复） -->
          <section class="card comments fade-up" style="animation-delay: .18s">
            <div class="cm-head">
              <h2 class="card-title">
                <span class="bar"></span>用户评论
                <span class="cm-count">{{ commentTree.length }}</span>
                <span v-if="comments.length > commentTree.length" class="cm-total">含 {{ comments.length - commentTree.length }} 条回复</span>
              </h2>
              <button class="cm-write" @click="openComment">✍️ {{ myComment ? '修改我的评论' : '写评论' }}</button>
            </div>
            <div v-if="!comments.length" class="cm-empty">
              <div class="cm-empty-ico">💬</div>
              <p>还没有评论，来写第一条吧～</p>
            </div>
            <div v-else class="cm-list">
              <CommentItem v-for="c in commentTree" :key="c.id" :comment="c"
                           :expanded="expandedThreads.has(c.id)"
                           @reply="openReply" @toggle-thread="toggleThread(c.id)" />
            </div>
          </section>
        </div>

        <!-- ===== 右侧信息栏 ===== -->
        <aside class="side-col">
          <section class="card info-card fade-up" style="animation-delay: .12s">
            <h2 class="card-title"><span class="bar"></span>番剧信息</h2>
            <dl class="info-list">
              <div><dt>开播日期</dt><dd>{{ detail.airDate || '—' }}</dd></div>
              <div><dt>更新日</dt><dd>{{ weekdayText }}</dd></div>
              <div><dt>总集数</dt><dd>{{ detail.totalEpisodes == null ? '—' : detail.totalEpisodes + ' 话' }}</dd></div>
              <div><dt>用户评分</dt><dd class="score">{{ scoreText == null ? '—' : scoreText + ' / 10' }}</dd></div>
              <div><dt>Bangumi 排名</dt><dd>{{ detail.ratingRank ? 'No.' + detail.ratingRank : '—' }}</dd></div>
              <div><dt>数据同步</dt><dd class="muted">{{ detail.syncTime || '—' }}</dd></div>
            </dl>
          </section>

          <section class="card stats-card fade-up" style="animation-delay: .16s">
            <h2 class="card-title"><span class="bar"></span>追番分布
              <span class="stats-total">{{ fmtCount(collectStats.total) }} 人</span>
            </h2>
            <div class="stack-bar">
              <span v-for="s in collectStats.list" :key="s.key" v-show="s.pct > 0"
                    :style="{ width: s.pct + '%', background: s.color }" :title="s.label + ' ' + s.v"></span>
            </div>
            <ul class="legend">
              <li v-for="s in collectStats.list" :key="s.key" :class="{mine: myCollectStatus === s.key}">
                <i :style="{ background: s.color }"></i>
                <span class="lg-k">{{ s.label }}</span>
                <span class="lg-v">{{ fmtCount(s.v) }}</span>
                <span class="lg-p">{{ s.pct.toFixed(1) }}%</span>
              </li>
            </ul>
          </section>
        </aside>
      </div>
    </template>

    <!-- 写评论弹窗：评分（0.5-5 星，支持半星）+ 评论内容 -->
    <Transition name="pop">
      <div v-if="commentOpen" class="cm-mask" @click.self="commentOpen = false">
        <div class="cm-dialog" role="dialog" aria-modal="true">
          <div class="dlg-head">
            <img v-if="detail?.cover" :src="detail.cover" class="dlg-cover" alt="" referrerpolicy="no-referrer">
            <div>
              <h3 class="cm-dialog-title">{{ myComment ? '修改评论' : '写评论' }}</h3>
              <p class="dlg-sub">{{ mainTitle }}</p>
            </div>
          </div>

          <div class="star-row">
            <StarRating v-model="commentScore" :size="32" show-label />
          </div>

          <textarea v-model="commentText" class="cm-input" rows="5" maxlength="1000"
                    placeholder="说说你的观后感…（最多 1000 字）"></textarea>
          <div class="cm-meta">
            <span v-if="commentError" class="cm-error">{{ commentError }}</span>
            <span class="cm-length">{{ commentText.length }}/1000</span>
          </div>

          <div class="cm-actions">
            <button class="cm-btn ghost" :disabled="commentBusy" @click="commentOpen = false">取消</button>
            <button class="cm-btn primary" :disabled="commentBusy" @click="submitComment">
              {{ commentBusy ? '保存中…' : (myComment ? '更新评论' : '发表评论') }}
            </button>
          </div>
        </div>
      </div>
    </Transition>

    <!-- 回复弹窗（回复本身也可被回复） -->
    <Transition name="pop">
      <div v-if="replyOpen" class="cm-mask" @click.self="replyOpen = false">
        <div class="cm-dialog" role="dialog" aria-modal="true">
          <h3 class="cm-dialog-title">回复 <span class="at">@{{ replyTarget?.nickname || replyTarget?.username }}</span></h3>
          <p v-if="replyTarget" class="cm-quote">{{ replyTarget.content }}</p>

          <textarea v-model="replyText" class="cm-input" rows="4" maxlength="1000"
                    placeholder="写下你的回复…（最多 1000 字）"></textarea>
          <div class="cm-meta">
            <span v-if="replyError" class="cm-error">{{ replyError }}</span>
            <span class="cm-length">{{ replyText.length }}/1000</span>
          </div>

          <div class="cm-actions">
            <button class="cm-btn ghost" :disabled="replyBusy" @click="replyOpen = false">取消</button>
            <button class="cm-btn primary" :disabled="replyBusy" @click="submitReply">
              {{ replyBusy ? '发送中…' : '发表回复' }}
            </button>
          </div>
        </div>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.detail-page {
    --c1: #667eea;
    --c2: #764ba2;
    --accent: #ff5f6d;
    --ink: #1f2340;
    --sub: #8a90a8;
    --line: #eef0f7;
    max-width: 1180px;
    margin: 0 auto;
    color: var(--ink);
}

/* ===== 通用 ===== */
.fade-up {
    animation: fadeUp .5s cubic-bezier(.2, .7, .3, 1) both;
}
@keyframes fadeUp {
    from { opacity: 0; transform: translateY(14px); }
    to { opacity: 1; transform: none; }
}
.card {
    background: rgba(255, 255, 255, .82);
    -webkit-backdrop-filter: blur(18px) saturate(1.4);
    backdrop-filter: blur(18px) saturate(1.4);
    border: 1px solid rgba(255, 255, 255, .9);
    border-radius: 18px;
    padding: 22px 24px;
    box-shadow: 0 1px 2px rgba(30, 40, 90, .04), 0 8px 24px rgba(30, 40, 90, .06);
    transition: transform .3s cubic-bezier(.2, .8, .2, 1), box-shadow .3s ease, border-color .3s ease;
}
.card:hover {
    transform: translateY(-3px);
    border-color: rgba(102, 126, 234, .35);
    box-shadow: 0 1px 2px rgba(30, 40, 90, .04), 0 20px 40px -16px rgba(102, 126, 234, .45);
}
.card-title {
    display: flex;
    align-items: center;
    gap: 8px;
    margin: 0 0 16px;
    font-size: 17px;
    font-weight: 700;
    color: var(--ink);
}
.card-title .bar {
    width: 4px;
    height: 16px;
    border-radius: 2px;
    background: linear-gradient(180deg, var(--c1), var(--c2));
}

.back-btn {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    margin-bottom: 14px;
    padding: 7px 14px 7px 10px;
    border: none;
    border-radius: 20px;
    background: #fff;
    color: #5a6080;
    font-size: 13px;
    cursor: pointer;
    box-shadow: 0 2px 10px rgba(30, 40, 90, .08);
    transition: all .18s ease;
}
.back-btn svg { width: 16px; height: 16px; }
.back-btn:hover {
    color: var(--c1);
    transform: translateX(-2px);
    box-shadow: 0 4px 14px rgba(102, 126, 234, .22);
}

/* ===== 骨架屏 / 错误 ===== */
.skeleton .sk-hero {
    display: flex;
    gap: 28px;
    padding: 32px;
    border-radius: 24px;
    background: #fff;
}
.sk-cover { width: 220px; height: 310px; border-radius: 14px; flex-shrink: 0; }
.sk-lines { flex: 1; display: flex; flex-direction: column; gap: 14px; padding-top: 10px; }
.sk-line { height: 16px; border-radius: 8px; }
.shimmer {
    background: linear-gradient(90deg, #eef0f6 0%, #f8f9fc 40%, #eef0f6 80%);
    background-size: 200% 100%;
    animation: shimmer 1.3s linear infinite;
}
@keyframes shimmer {
    from { background-position: 200% 0; }
    to { background-position: -200% 0; }
}
.state-card {
    padding: 60px 20px;
    text-align: center;
    background: #fff;
    border-radius: 20px;
    color: #e5484d;
}
.state-emoji { font-size: 46px; margin-bottom: 8px; }
.retry-btn {
    margin-top: 8px;
    padding: 8px 22px;
    border: none;
    border-radius: 20px;
    background: linear-gradient(135deg, var(--c1), var(--c2));
    color: #fff;
    cursor: pointer;
}

/* ===== 顶部横幅 ===== */
.hero {
    position: relative;
    border-radius: 24px;
    overflow: hidden;
    isolation: isolate;
    box-shadow: 0 20px 50px rgba(30, 25, 70, .28);
}
.hero-bg {
    position: absolute;
    inset: -40px;
    background-size: cover;
    background-position: center 25%;
    filter: blur(28px) saturate(1.4) brightness(.75);
    z-index: -3;
}
.hero-mask {
    position: absolute;
    inset: 0;
    background:
        linear-gradient(90deg, rgba(14, 14, 32, .92) 0%, rgba(20, 18, 48, .72) 50%, rgba(30, 24, 70, .35) 100%),
        linear-gradient(0deg, rgba(10, 10, 25, .6), transparent 50%);
    z-index: -2;
}
.hero-glow {
    position: absolute;
    right: -120px;
    top: -120px;
    width: 420px;
    height: 420px;
    border-radius: 50%;
    background: radial-gradient(circle, rgba(118, 75, 162, .55), transparent 65%);
    z-index: -1;
    animation: hero-glow 10s ease-in-out infinite alternate;
}
/* 第二团光：左下角的樱花粉，让横幅两侧都有流动的光 */
.hero-glow::after {
    content: '';
    position: absolute;
    left: -520px;
    top: 240px;
    width: 380px;
    height: 380px;
    border-radius: 50%;
    background: radial-gradient(circle, rgba(255, 95, 109, .38), transparent 65%);
}
@keyframes hero-glow {
    from { transform: translate3d(0, 0, 0) scale(1); }
    to { transform: translate3d(-60px, 40px, 0) scale(1.18); }
}
.hero-inner {
    display: flex;
    gap: 34px;
    padding: 34px;
    flex-wrap: wrap;
}
.cover-wrap {
    position: relative;
    flex-shrink: 0;
    width: 220px;
    align-self: flex-start;
}
.cover-wrap img {
    width: 100%;
    aspect-ratio: 3 / 4.2;
    object-fit: cover;
    border-radius: 16px;
    display: block;
    box-shadow: 0 18px 40px rgba(0, 0, 0, .5), 0 0 0 1px rgba(255, 255, 255, .12);
    transition: transform .35s ease;
}
.cover-wrap:hover img {
    transform: translateY(-4px) rotate(-.6deg) scale(1.02);
}
.cover-rank {
    position: absolute;
    left: -8px;
    top: 14px;
    display: flex;
    flex-direction: column;
    align-items: center;
    padding: 5px 11px;
    border-radius: 10px;
    background: linear-gradient(135deg, #ffcf5c, #ff8a3d);
    color: #3b1d00;
    font-size: 16px;
    font-weight: 800;
    line-height: 1.1;
    box-shadow: 0 6px 16px rgba(255, 138, 61, .45);
}
.cover-rank small {
    font-size: 9px;
    letter-spacing: 1.5px;
    opacity: .75;
}
.hero-text {
    flex: 1;
    min-width: 280px;
    color: #fff;
    display: flex;
    flex-direction: column;
}
.kicker {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 0;
    font-size: 13px;
    color: rgba(255, 255, 255, .7);
    margin-bottom: 10px;
}
.kicker-item { display: inline-flex; align-items: center; }
.kicker .dot {
    width: 4px;
    height: 4px;
    margin: 0 10px;
    border-radius: 50%;
    background: rgba(255, 255, 255, .45);
}
.main-title {
    margin: 0;
    font-size: 34px;
    font-weight: 800;
    line-height: 1.2;
    letter-spacing: .5px;
    /* 白 → 樱花粉 → 白 的流动高光，比纯白标题更有二次元的「发光」感 */
    background: linear-gradient(100deg, #fff 15%, #ffd3e0 45%, #fff 75%);
    background-size: 240% 100%;
    -webkit-background-clip: text;
    background-clip: text;
    color: transparent;
    filter: drop-shadow(0 4px 18px rgba(0, 0, 0, .4));
    animation: fx-gradient-flow 6s ease-in-out infinite;
}
.romaji {
    margin: 8px 0 0;
    font-size: 14px;
    color: rgba(255, 255, 255, .62);
}
.genre-chips {
    margin: 18px 0 4px;
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
}
.chip {
    padding: 4px 12px;
    border-radius: 20px;
    background: rgba(255, 255, 255, .1);
    border: 1px solid rgba(255, 255, 255, .18);
    font-size: 12px;
    color: rgba(255, 255, 255, .88);
    cursor: pointer;
    backdrop-filter: blur(6px);
    transition: all .18s ease;
}
.chip:hover,
.chip:focus-visible {
    background: rgba(255, 255, 255, .26);
    border-color: rgba(255, 255, 255, .5);
    color: #fff;
    transform: translateY(-2px);
    outline: none;
}
.hero-stats {
    display: flex;
    align-items: center;
    gap: 28px;
    margin: 22px 0 26px;
    flex-wrap: wrap;
}
.score-ring {
    position: relative;
    width: 84px;
    height: 84px;
    flex-shrink: 0;
}
.score-ring svg {
    width: 100%;
    height: 100%;
    transform: rotate(-90deg);
}
.ring-track {
    fill: rgba(0, 0, 0, .25);
    stroke: rgba(255, 255, 255, .14);
    stroke-width: 6;
}
.ring-bar {
    fill: none;
    stroke: url(#scoreGrad);
    stroke-width: 6;
    stroke-linecap: round;
    transition: stroke-dashoffset 1.2s cubic-bezier(.2, .7, .3, 1);
    filter: drop-shadow(0 0 6px rgba(255, 180, 90, .55));
}
.score-center {
    position: absolute;
    inset: 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    line-height: 1;
}
.score-num {
    font-size: 25px;
    font-weight: 800;
    background: linear-gradient(135deg, #ffe29a, #ff9a5a);
    -webkit-background-clip: text;
    background-clip: text;
    color: transparent;
}
.score-max {
    margin-top: 3px;
    font-size: 10px;
    color: rgba(255, 255, 255, .55);
}
.stat-inline {
    display: flex;
    gap: 0;
}
.stat-inline > div {
    display: flex;
    flex-direction: column;
    padding: 0 22px;
    border-left: 1px solid rgba(255, 255, 255, .14);
}
.stat-inline > div:first-child {
    padding-left: 0;
    border-left: none;
}
.stat-inline b {
    font-size: 22px;
    font-weight: 700;
}
.stat-inline span {
    font-size: 12px;
    color: rgba(255, 255, 255, .6);
    margin-top: 4px;
}
.hero-actions {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 12px;
    margin-top: auto;
}
.watch-btn {
    position: relative;
    display: inline-flex;
    align-items: center;
    gap: 10px;
    padding: 8px 26px 8px 8px;
    border: none;
    border-radius: 30px;
    background: linear-gradient(135deg, #ff7a59 0%, #ff4d6d 55%, #e0368a 100%);
    color: #fff;
    font-size: 16px;
    font-weight: 700;
    letter-spacing: 1px;
    cursor: pointer;
    overflow: hidden;
    box-shadow: 0 10px 28px rgba(255, 77, 109, .45);
    transition: transform .18s ease, box-shadow .18s ease;
}
.watch-btn::after {
    content: '';
    position: absolute;
    top: 0;
    left: -60%;
    width: 40%;
    height: 100%;
    background: linear-gradient(100deg, transparent, rgba(255, 255, 255, .45), transparent);
    transform: skewX(-20deg);
    animation: sheen 3.2s ease-in-out infinite;
}
@keyframes sheen {
    0%, 60% { left: -60%; }
    100% { left: 130%; }
}
.watch-btn:hover {
    transform: translateY(-2px) scale(1.02);
    box-shadow: 0 14px 34px rgba(255, 77, 109, .55);
}
.play-ico {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 34px;
    height: 34px;
    border-radius: 50%;
    background: rgba(255, 255, 255, .22);
}
.play-ico svg { width: 18px; height: 18px; }
.glass-btn {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    height: 44px;
    padding: 0 18px;
    border: 1px solid rgba(255, 255, 255, .22);
    border-radius: 24px;
    background: rgba(255, 255, 255, .1);
    color: #fff;
    font-size: 14px;
    text-decoration: none;
    cursor: pointer;
    backdrop-filter: blur(8px);
    transition: all .18s ease;
}
.glass-btn svg { width: 16px; height: 16px; }
.glass-btn:hover {
    background: rgba(255, 255, 255, .22);
    border-color: rgba(255, 255, 255, .45);
}

/* ===== 追番状态分段按钮 ===== */
.collect-bar {
    margin-top: 18px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    flex-wrap: wrap;
    padding: 16px 20px;
    background: #fff;
    border-radius: 18px;
    box-shadow: 0 1px 2px rgba(30, 40, 90, .04), 0 8px 24px rgba(30, 40, 90, .06);
}
.cb-label { display: flex; flex-direction: column; gap: 3px; }
.cb-title { font-size: 15px; font-weight: 700; }
.cb-sub { font-size: 12px; color: var(--sub); }
.seg {
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
    padding: 4px;
    border-radius: 16px;
    background: #f3f4fa;
}
.seg-btn {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    padding: 9px 16px;
    border: none;
    border-radius: 12px;
    background: transparent;
    color: #5a6080;
    font-size: 14px;
    font-weight: 500;
    cursor: pointer;
    transition: all .2s ease;
}
.seg-ico { font-size: 15px; filter: grayscale(.6); transition: filter .2s; }
.seg-btn:hover:not(:disabled) {
    background: #fff;
    color: var(--c1);
}
.seg-btn:hover .seg-ico { filter: none; }
.seg-btn.active {
    background: linear-gradient(135deg, var(--c1), var(--c2));
    color: #fff;
    box-shadow: 0 6px 16px rgba(102, 126, 234, .4);
}
.seg-btn.active .seg-ico { filter: none; }
.seg-btn:disabled { cursor: wait; }

/* ===== 双栏主体 ===== */
.detail-body {
    margin-top: 18px;
    display: grid;
    grid-template-columns: minmax(0, 1fr) 320px;
    gap: 18px;
    align-items: start;
}
.main-col, .side-col {
    display: flex;
    flex-direction: column;
    gap: 18px;
    min-width: 0;
}
.side-col {
    position: sticky;
    top: 76px;
}

/* ===== 信息卡 ===== */
.info-list { margin: 0; }
.info-list > div {
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 12px;
    padding: 11px 0;
    border-top: 1px dashed var(--line);
}
.info-list > div:first-child { border-top: none; padding-top: 0; }
.info-list dt { font-size: 13px; color: var(--sub); }
.info-list dd {
    margin: 0;
    font-size: 14px;
    font-weight: 600;
    text-align: right;
}
.info-list dd.score { color: #f08c00; }
.info-list dd.muted { font-size: 12px; font-weight: 400; color: var(--sub); }

/* ===== 追番分布 ===== */
.stats-total {
    margin-left: auto;
    font-size: 12px;
    font-weight: 500;
    color: var(--sub);
}
.stack-bar {
    display: flex;
    height: 12px;
    border-radius: 6px;
    overflow: hidden;
    background: #f1f2f8;
    gap: 2px;
}
.stack-bar span {
    height: 100%;
    transition: width .8s cubic-bezier(.2, .7, .3, 1);
}
.legend {
    list-style: none;
    margin: 16px 0 0;
    padding: 0;
    display: flex;
    flex-direction: column;
    gap: 4px;
}
.legend li {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 7px 10px;
    border-radius: 10px;
    font-size: 13px;
    transition: background .15s;
}
.legend li:hover { background: #f7f8fc; }
.legend li.mine { background: #f0f2ff; }
.legend i {
    width: 10px;
    height: 10px;
    border-radius: 3px;
    flex-shrink: 0;
}
.lg-k { color: #4a5070; }
.lg-v { margin-left: auto; font-weight: 700; }
.lg-p { width: 48px; text-align: right; font-size: 12px; color: var(--sub); font-variant-numeric: tabular-nums; }

/* ===== 翻牌倒计时 ===== */
.next-ep {
    position: relative;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 18px;
    flex-wrap: wrap;
    padding: 22px 26px;
    border-radius: 18px;
    background:
        radial-gradient(circle at 0% 0%, rgba(118, 75, 162, .55), transparent 55%),
        radial-gradient(circle at 100% 100%, rgba(102, 126, 234, .4), transparent 55%),
        #16172b;
    box-shadow: 0 12px 30px rgba(22, 23, 43, .3);
    overflow: hidden;
}
.ne-left { display: flex; align-items: center; gap: 14px; }
.ne-pulse {
    position: relative;
    width: 12px;
    height: 12px;
    border-radius: 50%;
    background: #ff5f6d;
    flex-shrink: 0;
}
.ne-pulse::after {
    content: '';
    position: absolute;
    inset: 0;
    border-radius: 50%;
    background: #ff5f6d;
    animation: ping 1.6s ease-out infinite;
}
@keyframes ping {
    from { transform: scale(1); opacity: .7; }
    to { transform: scale(3); opacity: 0; }
}
.cd-label {
    margin: 0;
    font-size: 17px;
    font-weight: 700;
    color: #fff;
    letter-spacing: 1px;
}
.cd-sub { margin: 4px 0 0; font-size: 12px; color: #9aa3c7; }
.flip-board {
    display: flex;
    align-items: center;
    gap: 6px;
}
.flip-group {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 6px;
}
.flip-cards {
    display: flex;
    gap: 4px;
    perspective: 200px;
}
.flip-card {
    position: relative;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 38px;
    height: 52px;
    background: linear-gradient(180deg, #2e3052 0%, #1c1d36 100%);
    border-radius: 8px;
    overflow: hidden;
    box-shadow: 0 4px 12px rgba(0, 0, 0, .45), inset 0 1px 0 rgba(255, 255, 255, .1);
}
.flip-card::after {
    content: '';
    position: absolute;
    left: 0;
    right: 0;
    top: 50%;
    height: 1px;
    background: rgba(0, 0, 0, .5);
}
.flip-card i {
    font-style: normal;
    font-size: 28px;
    font-weight: 700;
    color: #ffd166;
    font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
    text-shadow: 0 0 10px rgba(255, 209, 102, .45);
    animation: flipIn .35s ease-out;
    display: block;
}
@keyframes flipIn {
    0% { transform: rotateX(90deg) translateY(-50%); opacity: 0; }
    60% { transform: rotateX(-10deg) translateY(3%); opacity: 1; }
    100% { transform: rotateX(0) translateY(0); opacity: 1; }
}
.flip-unit { font-size: 11px; color: #8a92b8; letter-spacing: 1px; }
.flip-sep {
    font-size: 24px;
    font-weight: bold;
    color: #ffd166;
    align-self: flex-start;
    padding-top: 10px;
}
.flip-sep.blink { animation: sepBlink 1s step-end infinite; }
@keyframes sepBlink {
    0%, 100% { opacity: 1; }
    50% { opacity: .25; }
}
.cd-done {
    font-size: 20px;
    font-weight: bold;
    color: #64ffda;
    animation: pulse 1.5s ease-in-out infinite;
}
@keyframes pulse {
    0%, 100% { transform: scale(1); }
    50% { transform: scale(1.05); }
}

/* ===== 简介 ===== */
.syn-text {
    margin: 0;
    color: #4a5070;
    font-size: 14.5px;
    line-height: 2;
    white-space: pre-line;
    text-align: justify;
}
.syn-text.clamped {
    display: -webkit-box;
    -webkit-line-clamp: 6;
    -webkit-box-orient: vertical;
    overflow: hidden;
    -webkit-mask-image: linear-gradient(180deg, #000 70%, transparent);
    mask-image: linear-gradient(180deg, #000 70%, transparent);
}
.syn-toggle {
    margin-top: 10px;
    padding: 5px 14px;
    border: none;
    border-radius: 14px;
    background: #f0f2ff;
    color: var(--c1);
    font-size: 13px;
    cursor: pointer;
}
.syn-toggle:hover { background: #e3e7ff; }
.arrow { display: inline-block; transition: transform .2s; }
.arrow.up { transform: rotate(180deg); }
.syn-empty { color: #b0b7c3; font-size: 14px; margin: 0; }

/* ===== 评论 ===== */
.cm-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    margin-bottom: 6px;
}
.cm-head .card-title { margin: 0; }
.cm-count {
    font-size: 12px;
    color: #fff;
    background: linear-gradient(135deg, var(--c1), var(--c2));
    border-radius: 10px;
    padding: 1px 9px;
    font-weight: 600;
}
.cm-total { font-size: 12px; color: var(--sub); font-weight: 400; }
.cm-write {
    padding: 7px 16px;
    border: 1px solid #ffe08a;
    border-radius: 18px;
    background: #fffaeb;
    color: #a67400;
    font-size: 13px;
    cursor: pointer;
    transition: all .18s ease;
    flex-shrink: 0;
}
.cm-write:hover { background: #ffd166; color: #5c4000; border-color: #ffd166; }
.cm-empty {
    padding: 34px 0 20px;
    text-align: center;
    color: #a6adc2;
    font-size: 14px;
}
.cm-empty p { margin: 6px 0 0; }
.cm-empty-ico { font-size: 38px; opacity: .8; }
.cm-list { display: flex; flex-direction: column; }

/* ===== 弹窗 ===== */
.cm-mask {
    position: fixed;
    inset: 0;
    background: rgba(14, 16, 34, .55);
    backdrop-filter: blur(6px);
    display: flex;
    align-items: center;
    justify-content: center;
    z-index: 1000;
    padding: 20px;
}
.cm-dialog {
    width: 100%;
    max-width: 540px;
    background: #fff;
    border-radius: 22px;
    padding: 24px 26px;
    box-shadow: 0 30px 70px rgba(0, 0, 0, .35);
}
.pop-enter-active, .pop-leave-active { transition: opacity .22s ease; }
.pop-enter-active .cm-dialog, .pop-leave-active .cm-dialog { transition: transform .26s cubic-bezier(.2, .9, .3, 1.2); }
.pop-enter-from, .pop-leave-to { opacity: 0; }
.pop-enter-from .cm-dialog, .pop-leave-to .cm-dialog { transform: translateY(16px) scale(.96); }
.dlg-head {
    display: flex;
    align-items: center;
    gap: 14px;
    margin-bottom: 18px;
}
.dlg-cover {
    width: 48px;
    height: 64px;
    border-radius: 8px;
    object-fit: cover;
    box-shadow: 0 4px 12px rgba(0, 0, 0, .15);
}
.dlg-sub { margin: 4px 0 0; font-size: 13px; color: var(--sub); }
.cm-dialog-title {
    margin: 0 0 16px;
    font-size: 19px;
    color: var(--ink);
}
.dlg-head .cm-dialog-title { margin: 0; }
.cm-dialog-title .at { color: var(--c1); }
.star-row {
    margin-bottom: 14px;
    padding: 12px 14px;
    border-radius: 14px;
    background: #fffbf0;
}
.cm-quote {
    margin: -6px 0 14px;
    padding: 10px 14px;
    border-left: 3px solid var(--c1);
    background: #f6f7fd;
    border-radius: 0 10px 10px 0;
    color: #6b7290;
    font-size: 13px;
    line-height: 1.7;
    display: -webkit-box;
    -webkit-line-clamp: 3;
    -webkit-box-orient: vertical;
    overflow: hidden;
}
.cm-input {
    width: 100%;
    box-sizing: border-box;
    border: 1.5px solid #e6e8f2;
    border-radius: 14px;
    padding: 12px 14px;
    font-size: 14px;
    font-family: inherit;
    line-height: 1.7;
    resize: vertical;
    outline: none;
    background: #fafbfe;
    transition: all .15s ease;
}
.cm-input:focus {
    border-color: var(--c1);
    background: #fff;
    box-shadow: 0 0 0 4px rgba(102, 126, 234, .12);
}
.cm-meta {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-top: 6px;
    min-height: 18px;
}
.cm-error { color: #e5484d; font-size: 12px; }
.cm-length { margin-left: auto; color: #b0b7c3; font-size: 12px; }
.cm-actions {
    display: flex;
    justify-content: flex-end;
    gap: 10px;
    margin-top: 14px;
}
.cm-btn {
    padding: 9px 24px;
    border-radius: 22px;
    font-size: 14px;
    cursor: pointer;
    border: 1px solid transparent;
    transition: all .15s ease;
}
.cm-btn.ghost { background: #f3f4fa; color: #5a6080; }
.cm-btn.ghost:hover { background: #e8eaf4; }
.cm-btn.primary {
    background: linear-gradient(135deg, var(--c1), var(--c2));
    color: #fff;
    box-shadow: 0 6px 16px rgba(102, 126, 234, .38);
}
.cm-btn.primary:hover:not(:disabled) { transform: translateY(-1px); filter: brightness(1.06); }
.cm-btn:disabled { opacity: .6; cursor: not-allowed; }

/* ===== 响应式 ===== */
@media (max-width: 1080px) {
    .detail-body { grid-template-columns: 1fr; }
    .side-col { position: static; display: grid; grid-template-columns: 1fr 1fr; }
}
@media (max-width: 720px) {
    .hero-inner { padding: 22px; gap: 22px; }
    .cover-wrap { width: 150px; }
    .main-title { font-size: 26px; }
    .side-col { grid-template-columns: 1fr; }
    .stat-inline > div { padding: 0 14px; }
    .flip-card { width: 30px; height: 42px; }
    .flip-card i { font-size: 22px; }
}

@media (prefers-reduced-motion: reduce) {
    .hero-glow,
    .main-title,
    .watch-btn::after,
    .ne-pulse::after,
    .flip-card i,
    .flip-sep.blink,
    .cd-done {
        animation: none;
    }
    .card:hover { transform: none; }
}
</style>
