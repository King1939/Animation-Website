<script setup>
import AnimeCard from '../components/AnimeCard.vue'
import {computed, onMounted, ref} from 'vue'
import {useRouter} from 'vue-router'
import {request} from '../api/request'

// 猜你喜欢：按「我的追番 + 播放记录」生成的个性化推荐页
// 候选池由后端一次算好（默认 72 条），「换一批」只切批次，不再重复计算
const router = useRouter()

const BATCH_SIZE = 24
const batch = ref(1)
const totalBatches = ref(1)
const items = ref([])
const loading = ref(true)
const switching = ref(false)
const errorMsg = ref('')
const coldStart = ref(false)
const basis = ref({collected: 0, played: 0, tags: []})

const basisText = computed(() => {
    if (coldStart.value) {
        return '暂未积累足够的偏好，先为你挑选近期高分热门'
    }
    const c = basis.value.collected || 0
    const p = basis.value.played || 0
    const sources = []
    if (c) sources.push(`${c} 部追番`)
    if (p) sources.push(`${p} 部观看记录`)
    if (!sources.length) {
        return `为你准备了 ${totalBatches.value} 批近期高分热门`
    }
    return `根据你的 ${sources.join(' 与 ')}，为你准备了 ${totalBatches.value} 批推荐`
})

async function load(isSwitch = false) {
    if (isSwitch) switching.value = true
    else loading.value = true
    errorMsg.value = ''
    try {
        const res = await request(`/api/recommend/list?batch=${batch.value}&size=${BATCH_SIZE}`)
        if (res.status === 401) {
            return // 续期也失败，request 已经清凭证并跳登录
        }
        const data = await res.json()
        if (data.code === 0 && data.data) {
            const d = data.data
            batch.value = d.batch || 1
            totalBatches.value = d.totalBatches || 1
            coldStart.value = !!d.coldStart
            basis.value = d.basis || {collected: 0, played: 0, tags: []}
            items.value = d.list || []
        } else {
            errorMsg.value = data.msg || '加载失败'
        }
    } catch (e) {
        errorMsg.value = '网络错误，请稍后重试'
    } finally {
        loading.value = false
        switching.value = false
    }
}

async function switchBatch() {
    if (loading.value || switching.value) return
    // 批次回绕由前端先行判断，后端也会兜底取模
    batch.value = batch.value >= totalBatches.value ? 1 : batch.value + 1
    await load(true)
    window.scrollTo({top: 0, behavior: 'smooth'})
}

function mainTitle(item) {
    return item.nameCn || item.name || '未知'
}

function nativeTitle(item) {
    return item.nameCn && item.name && item.name !== item.nameCn ? item.name : ''
}

// 理由角标配色：tag 紫 / cf 粉 / hot 橙
function reasonClass(type) {
    if (type === 'cf') return 'reason-cf'
    if (type === 'hot') return 'reason-hot'
    return 'reason-default'
}

onMounted(() => load())
</script>

<template>
  <div class="recommend-page">

    <div class="page-header fx-rise">
      <h1 class="fx-gradient-text">✨ 猜你喜欢</h1>
      <p class="sub">{{ basisText }}</p>
    </div>

    <!-- 画像胶囊条 + 换一批 -->
    <div class="toolbar">
      <div v-if="basis.tags && basis.tags.length" class="tag-pills">
        <span v-for="tag in basis.tags" :key="tag" class="tag-pill">{{ tag }}</span>
      </div>
      <span v-else class="tag-empty">按评分与热度挑选</span>

      <button class="refresh-btn" :class="{loading: switching}"
              :disabled="loading || switching || totalBatches <= 1" @click="switchBatch">
        <span class="refresh-ico" aria-hidden="true">🔄</span>换一批
      </button>
    </div>

    <div v-if="loading" class="sk-grid">
      <div v-for="n in 12" :key="n" class="sk-card">
        <div class="sk-cover shimmer"></div>
        <div class="sk-line shimmer"></div>
        <div class="sk-line short shimmer"></div>
      </div>
    </div>
    <p v-else-if="errorMsg" class="state error">{{ errorMsg }}</p>
    <p v-else-if="items.length === 0" class="state empty">
      暂时没有可以推荐的番剧，先去<a class="link" @click="router.push('/catalog')">番剧目录</a>逛逛吧~
    </p>

    <template v-else>
      <div class="rec-grid" :class="{switching}">
        <AnimeCard v-for="(item, idx) in items" :key="item.id" :index="idx"
                   :to="{name: 'anime-detail', params: {id: String(item.id)}}"
                   :cover="item.cover" :title="mainTitle(item)" :subtitle="nativeTitle(item)"
                   :score="item.ratingScore" :rating-total="item.ratingTotal">
          <template #badge>
            <span class="reason-tag" :class="reasonClass(item.reasonType)" :title="item.reason">{{ item.reason }}</span>
          </template>
          <template v-if="item.tags && item.tags.length" #meta>
            <span class="ac-chip">{{ item.tags[0] }}</span>
          </template>
        </AnimeCard>
      </div>

      <p class="batch-foot">
        第 {{ batch }} / {{ totalBatches }} 批 · 同一标签不超过 3 部
      </p>
    </template>
  </div>
</template>

<style scoped>
.recommend-page {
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

/* ===== 画像胶囊条 + 换一批 ===== */
.toolbar {
    position: relative;
    z-index: 1;
    display: flex;
    align-items: center;
    justify-content: space-between;
    flex-wrap: wrap;
    gap: 12px;
    margin-bottom: 20px;
}
.tag-pills {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    box-sizing: border-box;
    max-width: 100%;
    padding: 5px;
    border-radius: 999px;
    background: rgba(255, 255, 255, .55);
    -webkit-backdrop-filter: blur(16px) saturate(1.4);
    backdrop-filter: blur(16px) saturate(1.4);
    border: 1px solid rgba(255, 255, 255, .85);
    box-shadow: 0 8px 24px -10px rgba(76, 60, 160, .28), inset 0 1px 0 rgba(255, 255, 255, .9);
}
.tag-pill {
    padding: 6px 14px;
    border-radius: 999px;
    background: rgba(102, 126, 234, .1);
    color: #5d6385;
    font-size: 12.5px;
    white-space: nowrap;
    transition: background .22s ease, color .22s ease, transform .22s cubic-bezier(.2, .8, .2, 1);
}
.tag-pill:hover {
    background: rgba(102, 126, 234, .18);
    color: #667eea;
    transform: translateY(-1px);
}
.tag-pill:first-child {
    background: linear-gradient(135deg, #667eea, #764ba2 55%, #ff5f6d);
    background-size: 200% 100%;
    color: #fff;
    box-shadow: 0 6px 16px rgba(102, 126, 234, .4);
    animation: fx-gradient-flow 5s ease-in-out infinite;
}
.tag-empty {
    padding: 6px 4px;
    color: #8c93b3;
    font-size: 12.5px;
}

.refresh-btn {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    padding: 9px 18px;
    border: none;
    border-radius: 999px;
    background: linear-gradient(135deg, #667eea, #764ba2 55%, #ff5f6d);
    background-size: 200% 100%;
    color: #fff;
    font-size: 13px;
    font-weight: 600;
    cursor: pointer;
    box-shadow: 0 8px 20px -6px rgba(102, 126, 234, .6);
    transition: transform .22s cubic-bezier(.2, .8, .2, 1), box-shadow .22s ease, opacity .22s ease;
    animation: fx-gradient-flow 5s ease-in-out infinite;
}
.refresh-btn:hover:not(:disabled) {
    transform: translateY(-1px);
    box-shadow: 0 12px 24px -8px rgba(102, 126, 234, .7);
}
.refresh-btn:active:not(:disabled) { transform: scale(.96); }
.refresh-btn:disabled {
    opacity: .6;
    cursor: not-allowed;
    animation: none;
}
.refresh-btn.loading .refresh-ico {
    display: inline-block;
    animation: fx-spin .9s linear infinite;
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
.rec-grid {
    position: relative;
    z-index: 1;
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(172px, 1fr));
    gap: 22px 18px;
    transition: opacity .25s ease, transform .25s ease;
}
.rec-grid.switching {
    opacity: .35;
    transform: translateY(6px);
    pointer-events: none;
}

/* 推荐理由角标：tag 紫 / cf 粉 / hot 橙 */
.reason-tag {
    max-width: 132px;
    padding: 3px 8px;
    border-radius: 8px;
    color: #fff;
    font-size: 11px;
    font-weight: 600;
    line-height: 1.3;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    box-shadow: 0 2px 8px rgba(0, 0, 0, .3), inset 0 0 0 1px rgba(255, 255, 255, .18);
}
.reason-tag.reason-default { background: linear-gradient(135deg, #667eea, #8f6fe8); }
.reason-tag.reason-cf { background: linear-gradient(135deg, #ff7aa2, #ff5f6d); }
.reason-tag.reason-hot { background: linear-gradient(135deg, #ffa751, #ff7b54); }

.batch-foot {
    position: relative;
    z-index: 1;
    margin: 22px 0 0;
    text-align: center;
    font-size: 12.5px;
    color: #8c93b3;
}

@media (max-width: 640px) {
    .toolbar { align-items: flex-start; }
    .refresh-btn { margin-left: auto; }
}

@media (prefers-reduced-motion: reduce) {
    .tag-pill:first-child,
    .refresh-btn,
    .refresh-btn.loading .refresh-ico,
    .shimmer { animation: none; }
    .rec-grid { transition: none; }
}
</style>
