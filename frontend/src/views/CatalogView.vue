<script setup>
import AnimeCard from '../components/AnimeCard.vue'
import {computed, onBeforeUnmount, onMounted, ref} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import {request} from '../api/request'
import Pager from '../components/Pager.vue'

const router = useRouter()
const route = useRoute()

const items = ref([])
const total = ref(0)
const page = ref(1)
const PAGE_SIZE = 25
const loading = ref(true)
const errorMsg = ref('')
const keyword = ref('')       // 输入框实时值
const appliedKw = ref('')     // 已提交搜索的词
const tags = ref([])          // 分类栏：全表出现次数 Top20 的标签
const activeTag = ref('')     // 当前选中分类（'' = 全部）
const tagBarRef = ref(null)

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / PAGE_SIZE)))

function mainTitle(item) {
    return item.nameCn || item.name || '未知'
}

function yearOf(item) {
    return item.airDate ? String(item.airDate).slice(0, 4) : ''
}

async function loadList() {
    loading.value = true
    errorMsg.value = ''
    try {
        const params = new URLSearchParams({page: String(page.value), size: String(PAGE_SIZE)})
        if (appliedKw.value) params.set('keyword', appliedKw.value)
        if (activeTag.value) params.set('tag', activeTag.value)
        const res = await request(`/api/anime/catalog?${params.toString()}`)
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

function doSearch() {
    appliedKw.value = keyword.value.trim()
    page.value = 1
    loadList()
}

function clearSearch() {
    keyword.value = ''
    if (appliedKw.value !== '') {
        appliedKw.value = ''
        page.value = 1
        loadList()
    }
}

function goToPage(p) {
    if (p < 1 || p > totalPages.value || p === page.value) return
    page.value = p
    loadList()
    window.scrollTo({top: 0, behavior: 'smooth'})
}

/* ===== 分类栏 ===== */
async function loadTags() {
    try {
        const res = await request('/api/anime/catalog/tags?limit=20')
        if (res.status === 401) {
            return // 续期也失败，request 已经处理跳转
        }
        const data = await res.json()
        if (data.code === 0) tags.value = data.data || []
    } catch (e) { /* 分类栏加载失败不影响列表 */ }
}

function selectTag(tag) {
    // 刚拖拽结束时的 click 不算选择，避免滑动误触
    if (Date.now() - lastTagDragEndAt < 200) return
    // 再次点击已选中的分类 = 取消筛选
    activeTag.value = activeTag.value === tag ? '' : tag
    page.value = 1
    router.replace({query: activeTag.value ? {tag: activeTag.value} : {}})
    loadList()
    window.scrollTo({top: 0, behavior: 'smooth'})
}

function scrollTags(dir) {
    tagBarRef.value?.scrollBy({left: dir * 260, behavior: 'smooth'})
}

/* 鼠标拖拽横向滑动（触摸屏走原生滚动，不接管） */
let tagDrag = null
let lastTagDragEndAt = 0

function onTagDown(e) {
    if (e.button !== 0) return
    const el = tagBarRef.value
    if (!el) return
    tagDrag = {x: e.clientX, left: el.scrollLeft, el, moved: false, behavior: el.style.scrollBehavior}
    el.style.scrollBehavior = 'auto' // 拖拽时禁用平滑滚动，保证跟手
    window.addEventListener('mousemove', onTagMove)
    window.addEventListener('mouseup', onTagUp)
}

function onTagMove(e) {
    if (!tagDrag) return
    const dx = e.clientX - tagDrag.x
    if (Math.abs(dx) < 4) return
    tagDrag.moved = true
    tagDrag.el.scrollLeft = tagDrag.left - dx
    e.preventDefault()
}

function onTagUp() {
    if (!tagDrag) return
    if (tagDrag.moved) lastTagDragEndAt = Date.now()
    tagDrag.el.style.scrollBehavior = tagDrag.behavior
    tagDrag = null
    window.removeEventListener('mousemove', onTagMove)
    window.removeEventListener('mouseup', onTagUp)
}

/* 滚轮纵向 → 横向滚动（鼠标悬停在分类栏上时） */
function onTagWheel(e) {
    const el = tagBarRef.value
    if (!el || Math.abs(e.deltaX) >= Math.abs(e.deltaY)) return
    el.scrollLeft += e.deltaY
    e.preventDefault()
}

function goDetail(id) {
    router.push({name: 'anime-detail', params: {id: String(id)}})
}

onMounted(() => {
    // 从详情页点击标签跳转过来时，URL 上带着 ?tag=xxx
    const q = route.query.tag
    if (typeof q === 'string' && q) activeTag.value = q
    loadTags()
    loadList()
})

onBeforeUnmount(() => {
    window.removeEventListener('mousemove', onTagMove)
    window.removeEventListener('mouseup', onTagUp)
})
</script>

<template>
  <div class="catalog">

    <div class="page-header fx-rise">
      <h1 class="fx-gradient-text">📺 番剧目录</h1>
      <p class="sub">
        <template v-if="activeTag">「{{ activeTag }}」分类<template v-if="appliedKw"> + “{{ appliedKw }}”</template>，共 {{ total }} 部</template>
        <template v-else-if="appliedKw">“{{ appliedKw }}” 的搜索结果，共 {{ total }} 部</template>
        <template v-else>收录 Bangumi 全部番剧，共 {{ total }} 部</template>
      </p>
    </div>

    <!-- 分类栏（横向可滑动，Top20 高频标签） -->
    <div class="tag-bar-wrap">
      <button class="tag-arrow" aria-label="向左滑动" @click="scrollTags(-1)">‹</button>
      <div ref="tagBarRef" class="tag-bar"
           @mousedown="onTagDown" @wheel="onTagWheel">
        <button class="tag-chip" :class="{active: activeTag === ''}" @click="selectTag('')">全部</button>
        <button v-for="t in tags" :key="t.tag" class="tag-chip"
                :class="{active: activeTag === t.tag}" @click="selectTag(t.tag)">
          {{ t.tag }}<span class="tag-cnt">{{ t.count }}</span>
        </button>
      </div>
      <button class="tag-arrow" aria-label="向右滑动" @click="scrollTags(1)">›</button>
    </div>

    <!-- 搜索栏 -->
    <div class="search-bar">
      <span class="search-ico" aria-hidden="true">🔍</span>
      <input v-model="keyword" class="search-input" type="text"
             placeholder="搜索番剧名（支持日文 / 中文名）..."
             @keyup.enter="doSearch"/>
      <button class="search-btn fx-shine" @click="doSearch">搜索</button>
      <button v-if="appliedKw" class="clear-btn" @click="clearSearch">清除</button>
    </div>

    <!-- 骨架屏 -->
    <div v-if="loading" class="sk-grid">
      <div v-for="n in 12" :key="n" class="sk-card">
        <div class="sk-cover shimmer"></div>
        <div class="sk-line shimmer"></div>
        <div class="sk-line short shimmer"></div>
      </div>
    </div>
    <p v-else-if="errorMsg" class="state error">{{ errorMsg }}</p>
    <p v-else-if="items.length === 0" class="state empty">
      没有找到相关番剧{{ activeTag ? '，换个分类试试~' : appliedKw ? '，换个关键词试试~' : '，可能全量数据仍在同步中' }}
    </p>

    <template v-else>
      <div class="cat-grid">
        <AnimeCard v-for="(item, idx) in items" :key="item.id" :index="idx"
                   :cover="item.cover" :title="mainTitle(item)"
                   :subtitle="item.nameCn && item.name !== item.nameCn ? item.name : ''"
                   :score="item.ratingScore" :rating-total="item.ratingTotal"
                   @click="goDetail(item.id)">
          <template v-if="yearOf(item)" #meta>
            <span class="ac-chip">{{ yearOf(item) }} 年</span>
          </template>
        </AnimeCard>
      </div>

      <!-- 分页（通用组件，支持输入页码跳页） -->
      <Pager :page="page" :total-pages="totalPages" @change="goToPage"/>
    </template>
  </div>
</template>

<style scoped>
.catalog {
    position: relative;
    min-height: 60vh;
}

.page-header {
    position: relative;
    z-index: 1;
    margin-bottom: 16px;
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

/* ===== 搜索栏：毛玻璃胶囊 + 聚焦光环 ===== */
.search-bar {
    position: relative;
    z-index: 1;
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 20px;
    padding: 6px 6px 6px 14px;
    width: fit-content;
    max-width: 100%;
    box-sizing: border-box;
    border-radius: 999px;
    background: rgba(255, 255, 255, .62);
    -webkit-backdrop-filter: blur(16px) saturate(1.4);
    backdrop-filter: blur(16px) saturate(1.4);
    border: 1px solid rgba(255, 255, 255, .9);
    box-shadow: 0 10px 26px -14px rgba(76, 60, 160, .4), inset 0 1px 0 rgba(255, 255, 255, .9);
    transition: box-shadow .25s ease, border-color .25s ease, transform .25s cubic-bezier(.2, .8, .2, 1);
}
.search-bar:focus-within {
    border-color: rgba(102, 126, 234, .55);
    box-shadow: 0 0 0 4px rgba(102, 126, 234, .14), 0 14px 30px -14px rgba(102, 126, 234, .6);
    transform: translateY(-1px);
}
.search-ico {
    font-size: 15px;
    opacity: .7;
    transition: transform .35s cubic-bezier(.2, .9, .3, 1.5), opacity .25s ease;
}
.search-bar:focus-within .search-ico {
    opacity: 1;
    transform: scale(1.15) rotate(-8deg);
}
.search-input {
    flex: 1;
    min-width: 0;
    width: 320px;
    max-width: 46vw;
    padding: 8px 6px;
    border: none;
    background: transparent;
    font-size: 14px;
    outline: none;
    color: #2c3e50;
}
.search-input::placeholder { color: #a6adc8; }
.search-btn, .clear-btn {
    padding: 9px 20px;
    border: none;
    border-radius: 999px;
    font-size: 13px;
    font-weight: 600;
    cursor: pointer;
    transition: all 0.22s ease;
}
.search-btn {
    background: linear-gradient(135deg, #667eea, #764ba2 55%, #ff5f6d);
    background-size: 200% 100%;
    color: #fff;
    box-shadow: 0 6px 16px rgba(102, 126, 234, 0.35);
}
.search-btn:hover {
    transform: translateY(-1px);
    box-shadow: 0 10px 22px rgba(255, 95, 109, .4);
    animation: fx-gradient-flow 4s ease-in-out infinite;
}
.clear-btn {
    background: #eef1fa;
    color: #667eea;
}
.clear-btn:hover { background: #e2e7fb; }

/* ===== 分类栏（横向滑动） ===== */
.tag-bar-wrap {
    position: relative;
    z-index: 1;
    display: flex;
    align-items: center;
    gap: 6px;
    margin-bottom: 14px;
}
.tag-arrow {
    flex-shrink: 0;
    width: 30px;
    height: 30px;
    padding: 0 0 2px;
    border: 1px solid rgba(255, 255, 255, .9);
    border-radius: 50%;
    background: rgba(255, 255, 255, .7);
    -webkit-backdrop-filter: blur(10px);
    backdrop-filter: blur(10px);
    color: #667eea;
    font-size: 18px;
    line-height: 1;
    cursor: pointer;
    box-shadow: 0 6px 16px -8px rgba(76, 60, 160, .4);
    transition: all 0.22s ease;
}
.tag-arrow:hover {
    background: linear-gradient(135deg, #667eea, #ff5f6d);
    color: #fff;
    border-color: transparent;
    transform: scale(1.1);
    box-shadow: 0 8px 20px -6px rgba(255, 95, 109, .55);
}
.tag-bar {
    flex: 1;
    min-width: 0; /* 关键：允许在 flex 布局中收缩，否则会被内容撑宽，overflow-x 永不触发 */
    display: flex;
    gap: 8px;
    overflow-x: auto;
    padding: 4px 2px;
    scroll-behavior: smooth;
    user-select: none;
    cursor: grab;
    scrollbar-width: none;
    -ms-overflow-style: none;
}
.tag-bar:active { cursor: grabbing; }
.tag-bar::-webkit-scrollbar { display: none; }
.tag-chip {
    flex-shrink: 0;
    display: inline-flex;
    align-items: center;
    gap: 5px;
    padding: 6px 14px;
    border: 1.5px solid #e0e4f0;
    border-radius: 18px;
    background: #fff;
    color: #555;
    font-size: 13px;
    white-space: nowrap;
    cursor: pointer;
    transition: all 0.22s cubic-bezier(.2, .8, .2, 1);
}
.tag-chip:hover {
    border-color: #667eea;
    color: #667eea;
    background: #f4f6ff;
    transform: translateY(-2px);
    box-shadow: 0 8px 18px -8px rgba(102, 126, 234, .55);
}
.tag-chip:active { transform: scale(.95); }
.tag-chip.active {
    border-color: transparent;
    background: linear-gradient(135deg, #667eea, #764ba2 55%, #ff5f6d);
    background-size: 200% 100%;
    color: #fff;
    box-shadow: 0 6px 16px rgba(102, 126, 234, 0.38);
    animation: fx-gradient-flow 5s ease-in-out infinite;
}
.tag-cnt {
    font-size: 11px;
    opacity: 0.65;
}
.tag-chip.active .tag-cnt { opacity: 0.85; }

@media (max-width: 640px) {
    .tag-arrow { display: none; }
}

/* ===== 状态 ===== */
.state { color: #7f8c8d; font-size: 14px; position: relative; z-index: 1; }
.state.error { color: #e74c3c; }
.state.empty { color: #b0b7c3; }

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
.cat-grid {
    position: relative;
    z-index: 1;
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(172px, 1fr));
    gap: 22px 18px;
}

@media (prefers-reduced-motion: reduce) {
    .search-btn:hover,
    .tag-chip.active,
    .shimmer { animation: none; }
}
</style>
