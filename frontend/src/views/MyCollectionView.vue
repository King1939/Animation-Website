<script setup>
import AnimeCard from '../components/AnimeCard.vue'
import {computed, onMounted, ref} from 'vue'
import {useRouter} from 'vue-router'
import {request} from '../api/request'
import Pager from '../components/Pager.vue'

const router = useRouter()

const TABS = [
    {key: 'all', label: '全部'},
    {key: 'wish', label: '💛 想看'},
    {key: 'doing', label: '📺 在看'},
    {key: 'collect', label: '✅ 看过'},
    {key: 'hold', label: '📦 搁置'},
    {key: 'dropped', label: '🗑️ 丢弃'}
]
const activeTab = ref('all')
const items = ref([])
const total = ref(0)
const page = ref(1)
const PAGE_SIZE = 20
const loading = ref(true)
const errorMsg = ref('')

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / PAGE_SIZE)))

function mainTitle(item) {
    return item.nameCn || item.name || '未知'
}

const STATUS_LABEL = {wish: '想看', doing: '在看', collect: '看过', hold: '搁置', dropped: '丢弃'}
const STATUS_COLOR = {wish: '#f39c12', doing: '#3498db', collect: '#27ae60', hold: '#9b59b6', dropped: '#e74c3c'}

async function loadList() {
    loading.value = true
    errorMsg.value = ''
    try {
        const status = activeTab.value
        const res = await request(`/api/collection/list?status=${status}&page=${page.value}&size=${PAGE_SIZE}`)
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

function switchTab(key) {
    if (key === activeTab.value) return
    activeTab.value = key
    page.value = 1
    loadList()
}

function goToPage(p) {
    if (p < 1 || p > totalPages.value || p === page.value) return
    page.value = p
    loadList()
}

function goDetail(subjectId) {
    router.push({name: 'anime-detail', params: {id: String(subjectId)}})
}

onMounted(loadList)
</script>

<template>
  <div class="my-collection">

    <div class="page-header fx-rise">
      <h1 class="fx-gradient-text">📚 我的追番</h1>
      <p class="sub">管理你的追番清单，共收藏 {{ total }} 部</p>
    </div>

    <!-- Tab 切换 -->
    <nav class="tab-bar">
      <button v-for="tab in TABS" :key="tab.key"
              class="tab-btn"
              :class="{active: activeTab === tab.key}"
              @click="switchTab(tab.key)">
        {{ tab.label }}
      </button>
    </nav>

    <div v-if="loading" class="sk-grid">
      <div v-for="n in 10" :key="n" class="sk-card">
        <div class="sk-cover shimmer"></div>
        <div class="sk-line shimmer"></div>
        <div class="sk-line short shimmer"></div>
      </div>
    </div>
    <p v-else-if="errorMsg" class="state error">{{ errorMsg }}</p>
    <p v-else-if="items.length === 0" class="state empty">
      还没有追番记录哦，去<a class="link" @click="router.push('/')">首页</a>看看吧~
    </p>

    <template v-else>
      <div class="col-grid">
        <AnimeCard v-for="(item, idx) in items" :key="item.subjectId" :index="idx"
                   :cover="item.cover" :title="mainTitle(item)"
                   :subtitle="item.nameCn && item.name !== item.nameCn ? item.name : ''"
                   :score="item.ratingScore"
                   @click="goDetail(item.subjectId)">
          <template #badge>
            <span class="status-tag" :style="{background: STATUS_COLOR[item.status] || '#999'}">
              {{ STATUS_LABEL[item.status] || item.status }}
            </span>
          </template>
          <template v-if="item.totalEpisodes" #meta>
            <span class="ac-chip">全 {{ item.totalEpisodes }} 话</span>
          </template>
        </AnimeCard>
      </div>

      <!-- 分页（通用组件，支持输入页码跳页） -->
      <Pager :page="page" :total-pages="totalPages" @change="goToPage"/>
    </template>
  </div>
</template>

<style scoped>
.my-collection {
    position: relative;
    min-height: 60vh;
}

.page-header {
    position: relative;
    z-index: 1;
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

/* ===== Tab：毛玻璃胶囊条 ===== */
.tab-bar {
    position: relative;
    z-index: 1;
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
    width: fit-content;
    max-width: 100%;
    box-sizing: border-box;
    padding: 5px;
    margin-bottom: 20px;
    border-radius: 999px;
    background: rgba(255, 255, 255, .55);
    -webkit-backdrop-filter: blur(16px) saturate(1.4);
    backdrop-filter: blur(16px) saturate(1.4);
    border: 1px solid rgba(255, 255, 255, .85);
    box-shadow: 0 8px 24px -10px rgba(76, 60, 160, .28), inset 0 1px 0 rgba(255, 255, 255, .9);
}
.tab-btn {
    padding: 7px 16px;
    border: none;
    border-radius: 999px;
    background: transparent;
    font-size: 13px;
    cursor: pointer;
    transition: all 0.22s cubic-bezier(.2, .8, .2, 1);
    color: #5d6385;
}
.tab-btn:hover {
    color: #667eea;
    background: rgba(102, 126, 234, .1);
    transform: translateY(-1px);
}
.tab-btn:active { transform: scale(.96); }
.tab-btn.active {
    background: linear-gradient(135deg, #667eea, #764ba2 55%, #ff5f6d);
    background-size: 200% 100%;
    color: #fff;
    box-shadow: 0 6px 16px rgba(102, 126, 234, 0.4);
    animation: fx-gradient-flow 5s ease-in-out infinite;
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
.col-grid {
    position: relative;
    z-index: 1;
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(172px, 1fr));
    gap: 22px 18px;
}
.status-tag {
    padding: 3px 9px;
    border-radius: 8px;
    font-size: 11px;
    font-weight: 600;
    color: #fff;
    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.3), inset 0 0 0 1px rgba(255, 255, 255, 0.18);
}

@media (prefers-reduced-motion: reduce) {
    .tab-btn.active,
    .shimmer { animation: none; }
}
</style>
