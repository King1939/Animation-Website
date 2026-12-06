<script setup>
import AnimeCard from '../components/AnimeCard.vue'
import HeroCarousel from '../components/HeroCarousel.vue'
import {computed, onMounted, ref} from 'vue'
import {request} from '../api/request'

// 后端 /api/anime/season/weekday 返回按周一~周日分组好的当季番剧
const groups = ref([])
const loading = ref(true)
const errorMsg = ref('')
const activeWeekday = ref(1)   // 当前选中的星期 1-7（或 0=其他）

// 全部当季总数（各分组求和）
const total = computed(() => groups.value.reduce((s, g) => s + (g.items?.length || 0), 0))

// 当前分组下的番剧列表
const currentItems = computed(() => {
    const g = groups.value.find(x => x.weekday === activeWeekday.value)
    return g?.items || []
})

// 今天（日本时区）更新的部数
const todayCount = computed(() => {
    const g = groups.value.find(x => x.weekday === todayJstWeekday())
    return g?.items?.length || 0
})

// 头图轮播用：当季评分最高的 6 部（按 id 去重）
const featured = computed(() => {
    const seen = new Set()
    const all = []
    for (const g of groups.value) {
        for (const it of g.items || []) {
            if (!it?.cover || seen.has(it.id)) continue
            seen.add(it.id)
            all.push(it)
        }
    }
    return all.sort((a, b) => (b.ratingScore || 0) - (a.ratingScore || 0)).slice(0, 6)
})

// 主标题优先简体中文，回退原始标题
function mainTitle(item) {
    return item.nameCn || item.name
}

// 今天（日本时区）是周几：1=周一..7=周日
function todayJstWeekday() {
    const w = new Intl.DateTimeFormat('en-US', {timeZone: 'Asia/Tokyo', weekday: 'short'}).format(new Date())
    return {Sun: 7, Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6}[w] || 1
}

// 选中某星期：Tab 栏已吸顶，无需滚动页面
function selectWeekday(w) {
    activeWeekday.value = w
}

async function loadAnimes() {
    loading.value = true
    errorMsg.value = ''
    try {
        const res = await request('/api/anime/season/weekday')
        if (res.status === 401) {
            return // 续期也失败，request 已经清凭证并跳登录
        }
        const data = await res.json()
        if (data.code === 0) {
            groups.value = data.data || []
            if (total.value === 0) {
                errorMsg.value = '暂时没有找到当季新番数据，稍后刷新即可'
                return
            }
            // 默认选中"今天(JST)"，若今天无番则退到第一个有番的星期
            const today = todayJstWeekday()
            if (groups.value.find(g => g.weekday === today && g.items?.length)) {
                activeWeekday.value = today
            } else {
                const firstHas = groups.value.find(g => g.items?.length)
                activeWeekday.value = firstHas ? firstHas.weekday : today
            }
        } else {
            errorMsg.value = data.msg || '获取新番数据失败'
        }
    } catch (e) {
        errorMsg.value = '获取新番数据失败，请稍后重试'
    } finally {
        loading.value = false
    }
}

onMounted(loadAnimes)
</script>

<template>
  <div class="anime-home">

    <!-- 页头：渐变标题 + 今日/本季数据 -->
    <header class="anime-header fx-rise">
      <div class="ah-main">
        <h1 class="fx-gradient-text">🔥 当季新番</h1>
        <p class="sub">按更新星期分栏的本季在播番剧（数据来源：Bangumi）</p>
      </div>
      <div class="ah-stats">
        <div class="ah-stat" style="--d: 60ms">
          <b>{{ total }}</b><span>本季在播</span>
        </div>
        <div class="ah-stat" style="--d: 140ms">
          <b>{{ todayCount }}</b><span>今日更新</span>
        </div>
      </div>
    </header>

    <!-- 骨架屏 -->
    <div v-if="loading" class="sk-wrap">
      <div class="sk-banner shimmer"></div>
      <div class="sk-grid">
        <div v-for="n in 10" :key="n" class="sk-card">
          <div class="sk-cover shimmer"></div>
          <div class="sk-line shimmer"></div>
          <div class="sk-line short shimmer"></div>
        </div>
      </div>
    </div>

    <p v-else-if="errorMsg" class="state error">{{ errorMsg }}</p>

    <template v-else>
      <!-- 头图轮播：当季评分最高的几部 -->
      <HeroCarousel v-if="featured.length" :items="featured"/>

      <!-- 星期 Tab -->
      <nav class="weekday-tabs">
        <button v-for="g in groups" :key="g.weekday"
                class="wd-tab" :class="{active: g.weekday === activeWeekday, today: g.weekday === todayJstWeekday()}"
                @click="selectWeekday(g.weekday)">
          <span class="wd-label">{{ g.label }}</span>
          <span class="wd-count">{{ g.items?.length || 0 }}</span>
        </button>
      </nav>

      <div class="weekday-panel">
        <div class="panel-head">
          <h2>
            <span class="ph-bar"></span>
            {{ groups.find(g => g.weekday === activeWeekday)?.label || '本周' }}更新
          </h2>
          <span class="panel-sub">共 {{ currentItems.length }} 部</span>
        </div>

        <p v-if="currentItems.length === 0" class="state empty">这一栏暂时没有在播番剧~</p>
        <div v-else class="anime-grid">
          <AnimeCard
              v-for="(item, idx) in currentItems"
              :key="item.id"
              :index="idx"
              :to="{ name: 'anime-detail', params: { id: item.id } }"
              :cover="item.cover"
              :title="mainTitle(item)"
              :subtitle="item.nameCn && item.name !== item.nameCn ? item.name : ''"
              :score="item.ratingScore"
              :rating-total="item.ratingTotal">
            <template v-if="item.airDate" #meta>
              <span class="ac-chip">{{ item.airDate }} 开播</span>
            </template>
          </AnimeCard>
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>

/* ===== 页头 ===== */
.anime-header {
    display: flex;
    align-items: flex-end;
    justify-content: space-between;
    flex-wrap: wrap;
    gap: 16px;
    margin-bottom: 18px;
}
.anime-header h1 {
    margin: 0 0 6px;
    font-size: 26px;
    font-weight: 800;
    letter-spacing: 1px;
}
.anime-header .sub {
    margin: 0;
    color: #8c93b3;
    font-size: 13px;
}
.ah-stats {
    display: flex;
    gap: 10px;
}
.ah-stat {
    display: flex;
    flex-direction: column;
    align-items: center;
    min-width: 78px;
    padding: 8px 14px;
    border-radius: 16px;
    background: rgba(255, 255, 255, .66);
    -webkit-backdrop-filter: blur(14px) saturate(1.4);
    backdrop-filter: blur(14px) saturate(1.4);
    border: 1px solid rgba(255, 255, 255, .9);
    box-shadow: 0 10px 24px -12px rgba(76, 60, 160, .35), inset 0 1px 0 rgba(255, 255, 255, .9);
    animation: fx-pop .5s cubic-bezier(.2, .9, .3, 1.3) both;
    animation-delay: var(--d, 0ms);
    transition: transform .25s cubic-bezier(.2, .8, .2, 1), box-shadow .25s ease;
}
.ah-stat:hover {
    transform: translateY(-3px);
    box-shadow: 0 16px 28px -12px rgba(102, 126, 234, .55), inset 0 1px 0 rgba(255, 255, 255, .9);
}
.ah-stat b {
    font-size: 20px;
    font-weight: 800;
    font-variant-numeric: tabular-nums;
    background: linear-gradient(120deg, #667eea, #ff5f6d);
    -webkit-background-clip: text;
    background-clip: text;
    color: transparent;
}
.ah-stat span {
    margin-top: 2px;
    font-size: 11.5px;
    color: #8c93b3;
}

/* ===== 状态 ===== */
.state {
    color: #7f8c8d;
    font-size: 14px;
}
.state.error {
    color: #e74c3c;
}
.state.empty {
    color: #b0b7c3;
    padding: 30px 0;
    text-align: center;
}

/* ===== 骨架屏 ===== */
.sk-banner {
    height: 360px;
    border-radius: 26px;
    margin-bottom: 22px;
}
.sk-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(172px, 1fr));
    gap: 20px 18px;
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

/* ===== 星期 Tab ===== */
.weekday-tabs {
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
    width: fit-content;
    max-width: 100%;
    box-sizing: border-box;
    margin-bottom: 18px;
    position: sticky;
    top: 66px;
    padding: 5px;
    border: 1px solid rgba(255, 255, 255, 0.85);
    border-radius: 999px;
    background: rgba(255, 255, 255, 0.55);
    -webkit-backdrop-filter: blur(16px) saturate(1.4);
    backdrop-filter: blur(16px) saturate(1.4);
    box-shadow: 0 8px 24px -10px rgba(76, 60, 160, 0.28), inset 0 1px 0 rgba(255, 255, 255, 0.9);
    z-index: 5;
}
.wd-tab {
    position: relative;
    display: flex;
    align-items: center;
    gap: 6px;
    padding: 7px 15px;
    border: none;
    border-radius: 999px;
    background: transparent;
    font-size: 14px;
    cursor: pointer;
    transition: color 0.2s ease, background 0.25s ease, transform 0.25s cubic-bezier(.2, .8, .2, 1), box-shadow 0.25s ease;
    color: #5d6385;
}
.wd-tab:hover {
    background: rgba(102, 126, 234, 0.1);
    color: #667eea;
    transform: translateY(-1px);
}
.wd-tab:active { transform: scale(.96); }
.wd-tab.active {
    background: linear-gradient(135deg, #667eea, #764ba2 55%, #ff5f6d);
    background-size: 200% 100%;
    color: #fff;
    box-shadow: 0 6px 16px rgba(102, 126, 234, 0.45);
    animation: fx-gradient-flow 5s ease-in-out infinite;
}
.wd-count {
    font-size: 12px;
    padding: 0 7px;
    border-radius: 10px;
    background: rgba(102, 126, 234, 0.1);
    transition: background .25s ease;
}
.wd-tab.active .wd-count {
    background: rgba(255, 255, 255, 0.28);
}
.wd-tab.today:not(.active) .wd-label::after {
    content: ' · 今天';
    color: #ff6b81;
    font-size: 11px;
}

/* ===== 面板 ===== */
.weekday-panel {
    position: relative;
}
.panel-head {
    display: flex;
    align-items: center;
    gap: 10px;
    margin-bottom: 14px;
}
.panel-head h2 {
    display: flex;
    align-items: center;
    gap: 8px;
    margin: 0;
    font-size: 18px;
    color: #2c3e50;
}
.ph-bar {
    width: 4px;
    height: 18px;
    border-radius: 2px;
    background: linear-gradient(180deg, #667eea, #ff5f6d);
    box-shadow: 0 0 10px rgba(102, 126, 234, .6);
}
.panel-sub {
    font-size: 13px;
    color: #95a5a6;
}

/* ===== 卡片网格（卡片样式见 components/AnimeCard.vue） ===== */
.anime-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(172px, 1fr));
    gap: 22px 18px;
}

@media (max-width: 760px) {
    .sk-banner { height: 300px; border-radius: 20px; }
    .ah-stats { width: 100%; }
    .ah-stat { flex: 1; }
}

@media (prefers-reduced-motion: reduce) {
    .ah-stat,
    .shimmer,
    .wd-tab.active { animation: none; }
}
</style>
