<script setup>
import {computed, ref, watch} from 'vue'
import {RouterLink} from 'vue-router'

// 通用番剧卡片：首页 / 番剧目录 / 我的追番 / 播放历史共用
// 插槽：badge=封面右上角标签，cover=封面叠加层，meta=底部信息，actions=卡片级操作按钮
const props = defineProps({
    to: {type: [String, Object], default: null},
    cover: {type: String, default: ''},
    title: {type: String, default: ''},
    subtitle: {type: String, default: ''},
    score: {type: Number, default: null},
    ratingTotal: {type: Number, default: null},
    index: {type: Number, default: 0}
})

const broken = ref(false)
watch(() => props.cover, () => { broken.value = false })

const showCover = computed(() => !!props.cover && !broken.value)

const scoreText = computed(() => Number(props.score).toFixed(1))

const scoreTier = computed(() => {
    if (props.score >= 8) return 'tier-high'
    if (props.score >= 7) return 'tier-good'
    return 'tier-mid'
})

const countText = computed(() => {
    const n = props.ratingTotal
    return n >= 1000 ? (n / 1000).toFixed(1) + 'k' : String(n)
})
</script>

<template>
  <component :is="to ? RouterLink : 'div'" :to="to || undefined" class="anime-card" :style="{ '--i': index }">
    <img v-if="showCover" class="ambient" :src="cover" alt="" aria-hidden="true" loading="lazy" referrerpolicy="no-referrer">
    <div class="cover-box">
      <img v-if="showCover" class="cover-img" :src="cover" :alt="title" loading="lazy" referrerpolicy="no-referrer" @error="broken = true">
      <span v-else class="cover-fallback">{{ (title || '?').slice(0, 1) }}</span>
      <div class="cover-shade"></div>
      <span v-if="score > 0" class="score-badge" :class="scoreTier"><b>{{ scoreText }}</b><i>分</i></span>
      <span v-if="$slots.badge" class="corner-badge"><slot name="badge"/></span>
      <span v-if="ratingTotal" class="pop-chip">{{ countText }} 人评分</span>
      <span class="play-hint" aria-hidden="true">▶</span>
      <slot name="cover"/>
    </div>
    <div class="info">
      <p class="title" :title="title">{{ title }}</p>
      <p v-if="subtitle" class="native" :title="subtitle">{{ subtitle }}</p>
      <div v-if="$slots.meta" class="meta"><slot name="meta"/></div>
    </div>
    <slot name="actions"/>
  </component>
</template>

<style scoped>
.anime-card {
    position: relative;
    isolation: isolate;
    display: flex;
    flex-direction: column;
    background: linear-gradient(160deg, #2c2752, #1a1830);
    border: 1px solid rgba(255, 255, 255, 0.08);
    border-radius: 16px;
    overflow: hidden;
    cursor: pointer;
    text-decoration: none;
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.1), 0 10px 24px -8px rgba(31, 27, 70, 0.45);
    transition: transform 0.25s cubic-bezier(0.2, 0.8, 0.2, 1), box-shadow 0.25s ease, border-color 0.25s ease;
    animation: card-in 0.45s cubic-bezier(0.2, 0.8, 0.2, 1) backwards;
    animation-delay: calc(min(var(--i, 0), 12) * 35ms);
}
.anime-card:hover {
    transform: translateY(-6px);
    border-color: rgba(255, 255, 255, 0.22);
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.16), 0 20px 36px -12px rgba(76, 60, 160, 0.6);
}
.anime-card:focus-visible {
    outline: 2px solid #667eea;
    outline-offset: 3px;
}

/* 氛围底：封面模糊放大铺满卡片 + 暗色渐变 + 颗粒纹理 */
.ambient {
    position: absolute;
    top: -25%;
    left: -25%;
    width: 150%;
    height: 150%;
    object-fit: cover;
    filter: blur(26px) saturate(1.5) brightness(0.8);
    z-index: -2;
    pointer-events: none;
}
.anime-card::after {
    content: '';
    position: absolute;
    inset: 0;
    z-index: -1;
    pointer-events: none;
    background:
        url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='120' height='120'%3E%3Cfilter id='n'%3E%3CfeTurbulence type='fractalNoise' baseFrequency='0.9' numOctaves='2' stitchTiles='stitch'/%3E%3CfeColorMatrix values='0 0 0 0 1 0 0 0 0 1 0 0 0 0 1 0 0 0 0.07 0'/%3E%3C/filter%3E%3Crect width='100%25' height='100%25' filter='url(%23n)'/%3E%3C/svg%3E"),
        linear-gradient(180deg, rgba(16, 14, 34, 0.15) 0%, rgba(16, 14, 34, 0.5) 55%, rgba(16, 14, 34, 0.72) 100%);
}

/* 封面：像海报一样嵌在卡片里 */
.cover-box {
    position: relative;
    aspect-ratio: 3 / 4;
    margin: 8px 8px 0;
    border-radius: 11px;
    overflow: hidden;
    display: grid;
    place-items: center;
    background: linear-gradient(135deg, #4b4380, #2a2550);
    box-shadow: 0 8px 18px -6px rgba(0, 0, 0, 0.5), 0 0 0 1px rgba(255, 255, 255, 0.06);
}
.cover-img {
    position: absolute;
    inset: 0;
    width: 100%;
    height: 100%;
    object-fit: cover;
    display: block;
    transition: transform 0.5s cubic-bezier(0.2, 0.8, 0.2, 1);
}
.anime-card:hover .cover-img {
    transform: scale(1.06);
}
.cover-fallback {
    font-size: 44px;
    font-weight: 700;
    color: rgba(255, 255, 255, 0.35);
}
.cover-shade {
    position: absolute;
    inset: 0;
    background: linear-gradient(180deg, rgba(20, 16, 40, 0) 58%, rgba(20, 16, 40, 0.72) 100%);
    pointer-events: none;
}

/* 评分徽章：毛玻璃 + 分档配色 */
.score-badge {
    position: absolute;
    left: 8px;
    top: 8px;
    display: flex;
    align-items: baseline;
    padding: 3px 8px;
    border-radius: 8px;
    background: rgba(18, 16, 36, 0.55);
    -webkit-backdrop-filter: blur(6px);
    backdrop-filter: blur(6px);
    box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.12);
    color: #fff;
    font-size: 11px;
    line-height: 1.2;
}
.score-badge b {
    font-size: 15px;
    font-weight: 700;
    font-variant-numeric: tabular-nums;
}
.score-badge i {
    margin-left: 1px;
    font-style: normal;
    opacity: 0.75;
}
.score-badge.tier-high b { color: #ffcf5c; }
.score-badge.tier-good b { color: #7ee2b8; }
.score-badge.tier-mid b { color: #e6e8f2; }

.corner-badge {
    position: absolute;
    right: 8px;
    top: 8px;
    display: flex;
}
.pop-chip {
    position: absolute;
    left: 10px;
    bottom: 9px;
    color: rgba(255, 255, 255, 0.92);
    font-size: 11px;
    text-shadow: 0 1px 2px rgba(0, 0, 0, 0.4);
}
.play-hint {
    position: absolute;
    right: 10px;
    bottom: 10px;
    width: 34px;
    height: 34px;
    padding-left: 2px;
    border-radius: 50%;
    display: grid;
    place-items: center;
    background: linear-gradient(135deg, #667eea, #764ba2);
    color: #fff;
    font-size: 12px;
    box-shadow: 0 6px 14px rgba(118, 75, 162, 0.45);
    opacity: 0;
    transform: translateY(8px) scale(0.85);
    transition: opacity 0.25s ease, transform 0.25s cubic-bezier(0.2, 0.8, 0.2, 1);
}
.anime-card:hover .play-hint {
    opacity: 1;
    transform: none;
}

/* 文字区 */
.info {
    flex: 1;
    display: flex;
    flex-direction: column;
    padding: 10px 12px 12px;
}
.title {
    margin: 0;
    color: #fff;
    font-size: 14px;
    font-weight: 600;
    line-height: 1.4;
    min-height: 2.8em;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
    transition: color 0.2s ease;
}
.anime-card:hover .title {
    color: #cdd2ff;
}
.native {
    margin: 3px 0 0;
    color: rgba(255, 255, 255, 0.58);
    font-size: 12px;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
}
.meta {
    margin: auto 0 0;
    padding-top: 8px;
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 6px;
    min-width: 0;
}

/* 页面传进 meta 插槽的通用小标签：<span class="ac-chip"> */
:slotted(.ac-chip) {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    padding: 2px 9px;
    border-radius: 999px;
    background: rgba(255, 255, 255, 0.12);
    box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.1);
    color: #e2e5ff;
    font-size: 11.5px;
    font-variant-numeric: tabular-nums;
    white-space: nowrap;
}
:slotted(.ac-chip)::before {
    content: '';
    width: 5px;
    height: 5px;
    border-radius: 50%;
    background: currentColor;
}

@keyframes card-in {
    from { opacity: 0; transform: translateY(12px); }
    to { opacity: 1; transform: none; }
}
@media (prefers-reduced-motion: reduce) {
    .anime-card,
    .cover-img,
    .play-hint {
        animation: none;
        transition: none;
    }
}
</style>
