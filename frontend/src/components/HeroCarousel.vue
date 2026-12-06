<script setup>
/**
 * 首页头图轮播：取当季评分最高的几部番做大幅 Banner。
 * - 自动播放（5.2s），鼠标悬停 / 键盘聚焦时暂停；
 * - 背景是封面虚化 + 缓慢推近（Ken Burns），前景是标题、评分与操作按钮；
 * - 底部圆点 + 右侧缩略图都可切页；「查看详情」走站内路由，「立即观看」开新标签。
 */
import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue'
import {RouterLink} from 'vue-router'

const props = defineProps({
  items: {type: Array, default: () => []}
})

const DURATION = 5200
const active = ref(0)
const paused = ref(false)
let timer = null

const slides = computed(() => props.items.filter(x => x && x.cover).slice(0, 6))

const current = computed(() => slides.value[active.value] || null)

function titleOf(item) {
  return item?.nameCn || item?.name || '未知番剧'
}

function scoreText(item) {
  return item?.ratingScore ? Number(item.ratingScore).toFixed(1) : null
}

function countText(n) {
  if (!n) return ''
  return n >= 1000 ? (n / 1000).toFixed(1) + 'k' : String(n)
}

function go(i) {
  const n = slides.value.length
  if (!n) return
  active.value = ((i % n) + n) % n
}

function next() { go(active.value + 1) }
function prev() { go(active.value - 1) }

function start() {
  stop()
  if (slides.value.length < 2) return
  timer = setInterval(() => {
    if (!paused.value) next()
  }, DURATION)
}

function stop() {
  if (timer) { clearInterval(timer); timer = null }
}

function openWatch(item) {
  const title = encodeURIComponent(titleOf(item))
  window.open(`/watch/${Number(item.id)}?title=${title}`, '_blank', 'noopener')
}

watch(() => slides.value.length, () => {
  active.value = 0
  start()
})

onMounted(start)
onBeforeUnmount(stop)
</script>

<template>
  <section v-if="slides.length" class="hero-carousel"
           aria-label="当季热播推荐"
           @mouseenter="paused = true" @mouseleave="paused = false"
           @focusin="paused = true" @focusout="paused = false">

    <!-- 幻灯片：全部叠放，靠透明度切换 -->
    <div v-for="(item, i) in slides" :key="item.id"
         class="hc-slide" :class="{on: i === active}" :aria-hidden="i !== active">
      <div class="hc-bg" :style="{ backgroundImage: `url(${item.cover})` }"></div>
      <div class="hc-mask"></div>
      <div class="hc-glow"></div>
      <div class="hc-inner">
        <div class="hc-text">
          <p class="hc-kicker">
            <span class="fx-live-dot"></span>
            当季热播 · TOP {{ i + 1 }}
          </p>
          <h2 class="hc-title">{{ titleOf(item) }}</h2>
          <p v-if="item.nameCn && item.name !== item.nameCn" class="hc-romaji">{{ item.name }}</p>
          <div class="hc-meta">
            <span v-if="scoreText(item)" class="hc-score"><b>{{ scoreText(item) }}</b><i>分</i></span>
            <span v-if="item.ratingTotal" class="hc-chip">{{ countText(item.ratingTotal) }} 人评分</span>
            <span v-if="item.airDate" class="hc-chip">{{ item.airDate }} 开播</span>
          </div>
          <div class="hc-actions">
            <RouterLink class="hc-btn primary" :to="{ name: 'anime-detail', params: { id: item.id } }">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M5 12h14" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"/></svg>
              查看详情
            </RouterLink>
            <button class="hc-btn ghost" type="button" @click="openWatch(item)">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 5.5 19 12 8 18.5z" fill="currentColor"/></svg>
              立即观看
            </button>
          </div>
        </div>
        <div class="hc-poster">
          <img :src="item.cover" :alt="titleOf(item)" referrerpolicy="no-referrer" loading="lazy">
        </div>
      </div>
    </div>

    <!-- 左右切换 -->
    <button class="hc-arrow left" type="button" aria-label="上一部" @click="prev">‹</button>
    <button class="hc-arrow right" type="button" aria-label="下一部" @click="next">›</button>

    <!-- 圆点 + 自动播放进度 -->
    <div class="hc-dots">
      <button v-for="(item, i) in slides" :key="item.id" type="button"
              class="hc-dot" :class="{on: i === active}"
              :aria-label="'切换到 ' + titleOf(item)" @click="go(i)">
        <i :class="{run: i === active, pause: paused}"></i>
      </button>
    </div>

    <!-- 缩略图条 -->
    <div class="hc-thumbs">
      <button v-for="(item, i) in slides" :key="item.id" type="button"
              class="hc-thumb" :class="{on: i === active}"
              :aria-label="titleOf(item)" @click="go(i)">
        <img :src="item.cover" alt="" referrerpolicy="no-referrer" loading="lazy">
      </button>
    </div>
  </section>
</template>

<style scoped>
.hero-carousel {
    position: relative;
    height: 360px;
    margin-bottom: 22px;
    border-radius: 26px;
    overflow: hidden;
    isolation: isolate;
    background: #17152e;
    box-shadow: 0 24px 60px -18px rgba(46, 34, 120, .55), 0 0 0 1px rgba(255, 255, 255, .5);
}

.hc-slide {
    position: absolute;
    inset: 0;
    opacity: 0;
    visibility: hidden;
    transition: opacity .7s ease, visibility .7s;
}
.hc-slide.on {
    opacity: 1;
    visibility: visible;
}

/* 背景：封面虚化放大，激活时缓慢推近 */
.hc-bg {
    position: absolute;
    inset: -60px;
    background-size: cover;
    background-position: center 22%;
    filter: blur(34px) saturate(1.6) brightness(.62);
    transform: scale(1.05);
    transition: transform 7s cubic-bezier(.2, .7, .3, 1);
}
.hc-slide.on .hc-bg { transform: scale(1.22); }

.hc-mask {
    position: absolute;
    inset: 0;
    background:
        linear-gradient(100deg, rgba(14, 12, 34, .93) 0%, rgba(22, 18, 52, .74) 46%, rgba(40, 26, 92, .32) 100%),
        linear-gradient(0deg, rgba(10, 8, 26, .72), transparent 55%);
}
.hc-glow {
    position: absolute;
    right: 8%;
    top: -40%;
    width: 460px;
    height: 460px;
    border-radius: 50%;
    background: radial-gradient(circle, rgba(255, 95, 109, .38), rgba(118, 75, 162, .22) 45%, transparent 68%);
    filter: blur(10px);
    animation: hc-glow 9s ease-in-out infinite alternate;
    pointer-events: none;
}
@keyframes hc-glow {
    from { transform: translate3d(-30px, 0, 0) scale(1); }
    to { transform: translate3d(40px, 26px, 0) scale(1.15); }
}

.hc-inner {
    position: relative;
    height: 100%;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 28px;
    padding: 30px 38px 46px;
    box-sizing: border-box;
}
.hc-text {
    flex: 1;
    min-width: 0;
    color: #fff;
}
.hc-kicker {
    display: inline-flex;
    align-items: center;
    gap: 8px;
    margin: 0 0 12px;
    padding: 4px 12px;
    border-radius: 999px;
    background: rgba(255, 255, 255, .12);
    box-shadow: inset 0 0 0 1px rgba(255, 255, 255, .2);
    font-size: 12px;
    letter-spacing: 1px;
    color: rgba(255, 255, 255, .9);
}
.hc-title {
    margin: 0;
    font-size: 34px;
    font-weight: 800;
    line-height: 1.22;
    letter-spacing: .5px;
    text-shadow: 0 4px 24px rgba(0, 0, 0, .45);
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
}
.hc-romaji {
    margin: 8px 0 0;
    font-size: 13px;
    color: rgba(255, 255, 255, .62);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
}
.hc-meta {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 10px;
    margin: 16px 0 20px;
}
.hc-score {
    display: inline-flex;
    align-items: baseline;
    padding: 3px 11px;
    border-radius: 10px;
    background: linear-gradient(135deg, rgba(255, 207, 92, .22), rgba(255, 138, 61, .22));
    box-shadow: inset 0 0 0 1px rgba(255, 207, 92, .45);
    color: #ffd166;
}
.hc-score b { font-size: 19px; font-weight: 800; font-variant-numeric: tabular-nums; }
.hc-score i { margin-left: 2px; font-style: normal; font-size: 11px; opacity: .8; }
.hc-chip {
    padding: 3px 11px;
    border-radius: 999px;
    background: rgba(255, 255, 255, .1);
    box-shadow: inset 0 0 0 1px rgba(255, 255, 255, .16);
    font-size: 12px;
    color: rgba(255, 255, 255, .82);
}
.hc-actions {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
}
.hc-btn {
    position: relative;
    display: inline-flex;
    align-items: center;
    gap: 8px;
    height: 42px;
    padding: 0 22px;
    border: none;
    border-radius: 22px;
    font-size: 14px;
    font-weight: 700;
    letter-spacing: .5px;
    text-decoration: none;
    cursor: pointer;
    overflow: hidden;
    transition: transform .22s cubic-bezier(.2, .8, .2, 1), box-shadow .22s ease, background .22s ease;
}
.hc-btn svg { width: 16px; height: 16px; }
.hc-btn.primary {
    background: linear-gradient(135deg, #ff7a59 0%, #ff4d6d 55%, #e0368a 100%);
    color: #fff;
    box-shadow: 0 10px 26px rgba(255, 77, 109, .45);
}
.hc-btn.primary::after {
    content: '';
    position: absolute;
    top: 0;
    left: -70%;
    width: 45%;
    height: 100%;
    background: linear-gradient(100deg, transparent, rgba(255, 255, 255, .5), transparent);
    transform: skewX(-22deg);
    animation: hc-sheen 3.4s ease-in-out infinite;
}
@keyframes hc-sheen {
    0%, 60% { left: -70%; }
    100% { left: 140%; }
}
.hc-btn.primary:hover { transform: translateY(-2px) scale(1.03); box-shadow: 0 14px 32px rgba(255, 77, 109, .6); }
.hc-btn.ghost {
    background: rgba(255, 255, 255, .12);
    color: #fff;
    box-shadow: inset 0 0 0 1px rgba(255, 255, 255, .28);
    -webkit-backdrop-filter: blur(8px);
    backdrop-filter: blur(8px);
}
.hc-btn.ghost:hover { background: rgba(255, 255, 255, .24); transform: translateY(-2px); }

/* 海报：轻微倾斜 + 悬浮 */
.hc-poster {
    position: relative;
    flex-shrink: 0;
    width: 170px;
    align-self: flex-start;
    transform: rotate(3deg);
    animation: hc-float 5.5s ease-in-out infinite;
}
.hc-poster::before {
    content: '';
    position: absolute;
    inset: -18px;
    border-radius: 26px;
    background: linear-gradient(135deg, rgba(255, 95, 109, .55), rgba(102, 126, 234, .55));
    filter: blur(22px);
    opacity: .75;
    z-index: -1;
}
.hc-poster img {
    width: 100%;
    aspect-ratio: 3 / 4.1;
    object-fit: cover;
    display: block;
    border-radius: 16px;
    box-shadow: 0 20px 44px rgba(0, 0, 0, .55), 0 0 0 1px rgba(255, 255, 255, .16);
}
@keyframes hc-float {
    0%, 100% { transform: rotate(3deg) translateY(0); }
    50% { transform: rotate(1.2deg) translateY(-9px); }
}

/* 箭头 */
.hc-arrow {
    position: absolute;
    top: 50%;
    z-index: 4;
    width: 38px;
    height: 38px;
    margin-top: -26px;
    padding: 0 0 3px;
    border: none;
    border-radius: 50%;
    background: rgba(255, 255, 255, .14);
    -webkit-backdrop-filter: blur(8px);
    backdrop-filter: blur(8px);
    box-shadow: inset 0 0 0 1px rgba(255, 255, 255, .26);
    color: #fff;
    font-size: 24px;
    line-height: 1;
    cursor: pointer;
    opacity: 0;
    transition: opacity .25s ease, transform .25s ease, background .25s ease;
}
.hero-carousel:hover .hc-arrow,
.hero-carousel:focus-within .hc-arrow { opacity: 1; }
.hc-arrow.left { left: 14px; transform: translateX(-6px); }
.hc-arrow.right { right: 14px; transform: translateX(6px); }
.hero-carousel:hover .hc-arrow.left,
.hero-carousel:focus-within .hc-arrow.left { transform: none; }
.hero-carousel:hover .hc-arrow.right,
.hero-carousel:focus-within .hc-arrow.right { transform: none; }
.hc-arrow:hover { background: rgba(255, 95, 109, .78); }

/* 圆点：激活的一颗拉长并跑进度条 */
.hc-dots {
    position: absolute;
    left: 38px;
    bottom: 18px;
    z-index: 4;
    display: flex;
    align-items: center;
    gap: 8px;
}
.hc-dot {
    width: 9px;
    height: 9px;
    padding: 0;
    border: none;
    border-radius: 999px;
    background: rgba(255, 255, 255, .3);
    cursor: pointer;
    overflow: hidden;
    transition: width .3s cubic-bezier(.2, .8, .2, 1), background .3s ease;
}
.hc-dot.on { width: 44px; background: rgba(255, 255, 255, .24); }
.hc-dot i {
    display: block;
    width: 100%;
    height: 100%;
    border-radius: inherit;
    background: linear-gradient(90deg, #ffd166, #ff5f6d);
    transform: scaleX(0);
    transform-origin: left center;
}
.hc-dot i.run { animation: hc-progress 5.2s linear forwards; }
.hc-dot i.run.pause { animation-play-state: paused; }
@keyframes hc-progress {
    from { transform: scaleX(0); }
    to { transform: scaleX(1); }
}

/* 缩略图条 */
.hc-thumbs {
    position: absolute;
    right: 26px;
    bottom: 18px;
    z-index: 4;
    display: flex;
    gap: 8px;
}
.hc-thumb {
    width: 40px;
    height: 54px;
    padding: 0;
    border: none;
    border-radius: 9px;
    overflow: hidden;
    background: rgba(255, 255, 255, .1);
    cursor: pointer;
    opacity: .55;
    transform: translateY(4px) scale(.94);
    transition: opacity .25s ease, transform .3s cubic-bezier(.2, .9, .3, 1.3), box-shadow .25s ease;
}
.hc-thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
.hc-thumb:hover { opacity: .9; transform: translateY(0) scale(1); }
.hc-thumb.on {
    opacity: 1;
    transform: translateY(-4px) scale(1.04);
    box-shadow: 0 0 0 2px #ff5f6d, 0 10px 20px rgba(0, 0, 0, .45);
}

/* ===== 响应式 ===== */
@media (max-width: 1100px) {
    .hc-poster { width: 150px; }
    .hc-thumbs { display: none; }
}
@media (max-width: 760px) {
    .hero-carousel { height: 300px; border-radius: 20px; }
    .hc-inner { padding: 22px 22px 44px; }
    .hc-title { font-size: 24px; }
    .hc-poster { display: none; }
    .hc-dots { left: 22px; }
}

@media (prefers-reduced-motion: reduce) {
    .hc-bg,
    .hc-glow,
    .hc-poster,
    .hc-btn.primary::after,
    .hc-dot i.run { animation: none; }
    .hc-dot i.run { transform: scaleX(1); }
}
</style>
