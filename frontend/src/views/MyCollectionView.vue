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

    <div class="page-header">
      <h1>📚 我的追番</h1>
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

    <p v-if="loading" class="state">加载中...</p>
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
    font-size: 24px;
    color: #2c3e50;
}
.page-header .sub {
    margin: 4px 0 0;
    font-size: 13px;
    color: #95a5a6;
}

/* ===== Tab ===== */
.tab-bar {
    position: relative;
    z-index: 1;
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    margin-bottom: 20px;
}
.tab-btn {
    padding: 7px 16px;
    border: 1.5px solid #e0e4f0;
    border-radius: 20px;
    background: #fff;
    font-size: 13px;
    cursor: pointer;
    transition: all 0.2s ease;
    color: #666;
}
.tab-btn:hover {
    border-color: #667eea;
    color: #667eea;
}
.tab-btn.active {
    background: linear-gradient(135deg, #667eea, #764ba2);
    color: #fff;
    border-color: transparent;
    box-shadow: 0 3px 10px rgba(102, 126, 234, 0.3);
}

/* ===== 状态 ===== */
.state { color: #7f8c8d; font-size: 14px; position: relative; z-index: 1; }
.state.error { color: #e74c3c; }
.state.empty { color: #b0b7c3; }
.link { color: #667eea; cursor: pointer; text-decoration: underline; margin: 0 4px; }

/* ===== 卡片网格（卡片样式见 components/AnimeCard.vue） ===== */
.col-grid {
    position: relative;
    z-index: 1;
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(172px, 1fr));
    gap: 20px 18px;
}
.status-tag {
    padding: 3px 9px;
    border-radius: 8px;
    font-size: 11px;
    font-weight: 600;
    color: #fff;
    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.3), inset 0 0 0 1px rgba(255, 255, 255, 0.18);
}
</style>
