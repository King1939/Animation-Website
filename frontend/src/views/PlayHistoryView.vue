<script setup>
import AnimeCard from '../components/AnimeCard.vue'
import {computed, onMounted, ref} from 'vue'
import {useRouter} from 'vue-router'
import {request} from '../api/request'
import Pager from '../components/Pager.vue'

const router = useRouter()

const items = ref([])
const total = ref(0)
const page = ref(1)
const PAGE_SIZE = 24
const loading = ref(true)
const errorMsg = ref('')
const clearing = ref(false)
// 正在删除的那条（-1 表示空闲），防重复点，也让垃圾桶有个禁用态
const removingId = ref(-1)

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / PAGE_SIZE)))

function mainTitle(item) {
    return item.animeName || '未知番剧'
}

// 秒 → mm:ss（超过一小时才带小时）
function fmtTime(sec) {
    const s = Math.max(0, Math.floor(Number(sec) || 0))
    const h = Math.floor(s / 3600)
    const m = Math.floor((s % 3600) / 60)
    const ss = String(s % 60).padStart(2, '0')
    return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`
}

// 进度条宽度：总时长未知时不画，避免出现满格误导
function progressWidth(item) {
    const d = Number(item.durationSeconds) || 0
    const p = Number(item.positionSeconds) || 0
    if (d <= 0) return '0%'
    return Math.min(100, Math.round(p / d * 100)) + '%'
}

async function loadList() {
    loading.value = true
    errorMsg.value = ''
    try {
        const res = await request(`/api/play-history/list?page=${page.value}&size=${PAGE_SIZE}`)
        if (res.status === 401) {
            return // 续期也失败，request 已经清凭证并跳登录
        }
        const data = await res.json()
        if (data.code === 0) {
            const pg = data.data || {}
            items.value = pg.list || []
            total.value = pg.total || 0
        } else {
            errorMsg.value = data.msg || '加载失败'
        }
    } catch (e) {
        errorMsg.value = '网络错误，请稍后重试'
    } finally {
        loading.value = false
    }
}

function goToPage(p) {
    if (p < 1 || p > totalPages.value || p === page.value) return
    page.value = p
    loadList()
}

// 点条目 → 新标签页打开观看页，进去后按记录自动定位到上次那一集与进度
function resume(item) {
    const title = encodeURIComponent(mainTitle(item))
    window.open(`/watch/${Number(item.subjectId)}?title=${title}`, '_blank', 'noopener')
}

// 单条删除：只删这一部番的记录，其余记录和分页状态都保留
async function removeOne(item) {
    if (removingId.value >= 0) return
    if (!window.confirm(`确定删除《${mainTitle(item)}》的播放记录吗？`)) return
    removingId.value = item.subjectId
    try {
        const res = await request(`/api/play-history?subjectId=${Number(item.subjectId)}`, {
            method: 'DELETE'
        })
        if (res.status === 401) {
            return // 续期也失败，request 已经清凭证并跳登录
        }
        const data = await res.json()
        if (data.code === 0) {
            // 删掉本页最后一条就回退一页，别把用户留在空列表上
            if (items.value.length === 1 && page.value > 1) page.value -= 1
            await loadList()
        } else {
            errorMsg.value = data.msg || '删除失败'
        }
    } catch (e) {
        errorMsg.value = '网络错误，请稍后重试'
    } finally {
        removingId.value = -1
    }
}

async function clearAll() {
    if (clearing.value || !total.value) return
    if (!window.confirm('确定要清空全部播放记录吗？')) return
    clearing.value = true
    try {
        const res = await request('/api/play-history/clear', {
            method: 'DELETE'
        })
        if (res.status === 401) {
            return // 续期也失败，request 已经清凭证并跳登录
        }
        const data = await res.json()
        if (data.code === 0) {
            page.value = 1
            await loadList()
        } else {
            errorMsg.value = data.msg || '清空失败'
        }
    } catch (e) {
        errorMsg.value = '网络错误，请稍后重试'
    } finally {
        clearing.value = false
    }
}

onMounted(loadList)
</script>

<template>
  <div class="play-history">

    <div class="page-header fx-rise">
      <div>
        <h1 class="fx-gradient-text">🕘 播放记录</h1>
        <p class="sub">共 {{ total }} 条，点卡片从上次看到的地方接着播</p>
      </div>
      <button v-if="total > 0" class="clear-btn" :disabled="clearing" @click="clearAll">
        {{ clearing ? '清空中…' : '清空记录' }}
      </button>
    </div>

    <div v-if="loading" class="sk-grid">
      <div v-for="n in 12" :key="n" class="sk-card">
        <div class="sk-cover shimmer"></div>
        <div class="sk-line shimmer"></div>
        <div class="sk-line short shimmer"></div>
      </div>
    </div>
    <!-- 列表已经有数据时就只在上面报一句错，不要把整页网格顶掉 -->
    <p v-else-if="errorMsg && !items.length" class="state error">{{ errorMsg }}</p>
    <p v-else-if="items.length === 0" class="state empty">
      还没有播放记录，去<a class="link" @click="router.push('/')">首页</a>挑一部看看~
    </p>

    <template v-else>
      <p v-if="errorMsg" class="state error">{{ errorMsg }}</p>
      <div class="his-grid">
        <AnimeCard v-for="(item, idx) in items" :key="item.subjectId" :index="idx"
                   class="his-card" :cover="item.cover" :title="mainTitle(item)"
                   @click="resume(item)">
          <template v-if="item.durationSeconds > 0" #cover>
            <div class="cover-bar"><i :style="{width: progressWidth(item)}"></i></div>
          </template>
          <template #meta>
            <p class="his-meta">
              <span class="meta-ep">{{ item.episodeName || '—' }}</span>
              <span class="dot">·</span>
              <span class="meta-src">{{ item.ruleName || '未知源' }}</span>
            </p>
            <span class="ac-chip">看到 {{ fmtTime(item.positionSeconds) }}</span>
          </template>
          <!-- 单条删除：右下角垃圾桶，@click.stop 掉卡片自己的续播跳转 -->
          <template #actions>
            <button class="del-btn" :disabled="removingId === item.subjectId"
                    aria-label="删除这条记录" title="删除这条记录" @click.stop="removeOne(item)">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"
                   stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M4.2 6.6h15.6"/>
                <path d="M9.4 6.6V4.9a1.3 1.3 0 0 1 1.3-1.3h2.6a1.3 1.3 0 0 1 1.3 1.3v1.7"/>
                <path d="M6.6 6.6l.8 12a2 2 0 0 0 2 1.9h5.2a2 2 0 0 0 2-1.9l.8-12"/>
                <path d="M10.3 10.4v6.4M13.7 10.4v6.4"/>
              </svg>
            </button>
          </template>
        </AnimeCard>
      </div>

      <!-- 分页（通用组件，支持输入页码跳页） -->
      <Pager :page="page" :total-pages="totalPages" @change="goToPage"/>
    </template>
  </div>
</template>

<style scoped>
.play-history {
    position: relative;
    min-height: 60vh;
}

.page-header {
    position: relative;
    z-index: 1;
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 16px;
    margin-bottom: 18px;
}
.page-header h1 {
    margin: 0;
    font-size: 26px;
    font-weight: 800;
    letter-spacing: 1px;
}
.page-header .sub {
    margin: 6px 0 0;
    font-size: 13px;
    color: #8c93b3;
}
.clear-btn {
    flex-shrink: 0;
    padding: 8px 18px;
    border: 1.5px solid #e0e4f0;
    border-radius: 20px;
    background: #fff;
    color: #7f8c8d;
    font-size: 13px;
    cursor: pointer;
    transition: all 0.22s cubic-bezier(.2, .8, .2, 1);
}
.clear-btn:hover:not(:disabled) {
    border-color: #ff5f6d;
    color: #ff5f6d;
    transform: translateY(-2px);
    box-shadow: 0 10px 20px -8px rgba(255, 95, 109, .5);
}
.clear-btn:disabled {
    opacity: 0.6;
    cursor: default;
}

/* ===== 状态 ===== */
.state { color: #7f8c8d; font-size: 14px; position: relative; z-index: 1; }
.state.error { color: #e74c3c; }
.state.empty { color: #b0b7c3; }
.link { color: #667eea; cursor: pointer; text-decoration: underline; margin: 0 4px; }

/* ===== 骨架屏 ===== */
.sk-grid {
    position: relative;
    z-index: 1;
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(172px, 1fr));
    gap: 22px 18px;
}
.sk-card {
    padding: 8px 8px 12px;
    border-radius: 16px;
    background: rgba(255, 255, 255, .5);
}
.sk-cover {
    aspect-ratio: 3 / 4;
    border-radius: 11px;
}
.sk-line {
    height: 12px;
    margin: 12px 4px 0;
    border-radius: 6px;
}
.sk-line.short {
    width: 55%;
    margin-top: 8px;
}
.shimmer {
    background: linear-gradient(90deg, rgba(102, 126, 234, .1) 0%, rgba(255, 255, 255, .75) 45%, rgba(102, 126, 234, .1) 85%);
    background-size: 220% 100%;
    animation: fx-shimmer 1.4s linear infinite;
}

/* ===== 卡片网格（卡片样式见 components/AnimeCard.vue） ===== */
.his-grid {
    position: relative;
    z-index: 1;
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(172px, 1fr));
    gap: 22px 18px;
}
.cover-bar {
    position: absolute;
    left: 0;
    right: 0;
    bottom: 0;
    height: 4px;
    background: rgba(0, 0, 0, 0.4);
}
.cover-bar i {
    display: block;
    height: 100%;
    background: linear-gradient(90deg, #667eea, #c4b5fd);
    box-shadow: 0 0 8px rgba(167, 139, 250, 0.8);
}
.his-meta {
    flex-basis: 100%;
    margin: 0;
    display: flex;
    align-items: center;
    gap: 4px;
    min-width: 0;
    font-size: 12px;
    color: rgba(255, 255, 255, 0.6);
    white-space: nowrap;
    overflow: hidden;
}
.meta-ep {
    flex-shrink: 0;
    max-width: 96px;
    overflow: hidden;
    text-overflow: ellipsis;
}
.dot { color: rgba(255, 255, 255, 0.3); }
.meta-src {
    overflow: hidden;
    text-overflow: ellipsis;
    color: #b9c0ff;
}

/* ===== 单条删除按钮：平时淡一点，鼠标进卡片才完全显形 ===== */
.del-btn {
    position: absolute;
    right: 8px;
    bottom: 8px;
    display: flex;
    align-items: center;
    justify-content: center;
    width: 24px;
    height: 24px;
    padding: 0;
    border: none;
    border-radius: 6px;
    background: transparent;
    color: #ff8a80;
    opacity: 0.55;
    cursor: pointer;
    transition: opacity 0.15s ease, background 0.15s ease, transform 0.15s ease;
}
.del-btn svg {
    width: 16px;
    height: 16px;
}
.his-card:hover .del-btn { opacity: 1; }
.del-btn:hover:not(:disabled) {
    background: rgba(255, 138, 128, 0.16);
    transform: scale(1.08);
}
.del-btn:disabled {
    opacity: 0.3;
    cursor: default;
    transform: none;
}

@media (prefers-reduced-motion: reduce) {
    .shimmer { animation: none; }
}
</style>
