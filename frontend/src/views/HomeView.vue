<script setup>
import AnimeCard from '../components/AnimeCard.vue'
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

    <div class="anime-header">
      <h1>🔥 当季新番</h1>
      <p class="sub">按更新星期分栏的本季在播番剧（数据来源：Bangumi，共 {{ total }} 部）</p>
    </div>

    <p v-if="loading" class="state">正在加载新番数据...</p>
    <p v-else-if="errorMsg" class="state error">{{ errorMsg }}</p>

    <template v-else>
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
          <h2>{{ groups.find(g => g.weekday === activeWeekday)?.label || '本周' }}更新</h2>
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

.anime-header h1 {
    margin: 0 0 4px;
    color: #2c3e50;
    font-size: 22px;
}
.anime-header .sub {
    margin: 0 0 18px;
    color: #95a5a6;
    font-size: 13px;
}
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
    background: rgba(255, 255, 255, 0.5);
    -webkit-backdrop-filter: blur(16px) saturate(1.4);
    backdrop-filter: blur(16px) saturate(1.4);
    box-shadow: 0 8px 24px -10px rgba(76, 60, 160, 0.28), inset 0 1px 0 rgba(255, 255, 255, 0.9);
    z-index: 2;
}
.wd-tab {
    display: flex;
    align-items: center;
    gap: 6px;
    padding: 7px 15px;
    border: none;
    border-radius: 999px;
    background: transparent;
    font-size: 14px;
    cursor: pointer;
    transition: all 0.2s ease;
    color: #5d6385;
}
.wd-tab:hover {
    background: rgba(102, 126, 234, 0.1);
    color: #667eea;
}
.wd-tab.active {
    background: linear-gradient(135deg, #667eea, #764ba2);
    color: #fff;
    box-shadow: 0 4px 12px rgba(102, 126, 234, 0.4);
}
.wd-count {
    font-size: 12px;
    padding: 0 7px;
    border-radius: 10px;
    background: rgba(102, 126, 234, 0.1);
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
    align-items: baseline;
    gap: 10px;
    margin-bottom: 14px;
}
.panel-head h2 {
    margin: 0;
    font-size: 17px;
    color: #2c3e50;
}
.panel-sub {
    font-size: 13px;
    color: #95a5a6;
}

/* ===== 卡片网格（卡片样式见 components/AnimeCard.vue） ===== */
.anime-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(172px, 1fr));
    gap: 20px 18px;
}

</style>
