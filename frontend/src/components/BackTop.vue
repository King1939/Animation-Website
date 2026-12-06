<script setup>
/**
 * 回到顶部按钮：滚过一段距离后浮现，外圈是阅读进度环。
 * 只在带侧边栏的布局页里挂载（登录 / 观看页不需要）。
 */
import {computed, onBeforeUnmount, onMounted, ref} from 'vue'

const y = ref(0)
const docHeight = ref(1)
const R = 20
const C = 2 * Math.PI * R

const visible = computed(() => y.value > 320)
const progress = computed(() => {
  const max = docHeight.value - window.innerHeight
  if (max <= 0) return 0
  return Math.min(1, Math.max(0, y.value / max))
})
const dashOffset = computed(() => C * (1 - progress.value))

function onScroll() {
  y.value = window.scrollY || document.documentElement.scrollTop || 0
  docHeight.value = document.documentElement.scrollHeight || 1
}

function toTop() {
  window.scrollTo({top: 0, behavior: 'smooth'})
}

onMounted(() => {
  onScroll()
  window.addEventListener('scroll', onScroll, {passive: true})
  window.addEventListener('resize', onScroll)
})

onBeforeUnmount(() => {
  window.removeEventListener('scroll', onScroll)
  window.removeEventListener('resize', onScroll)
})
</script>

<template>
  <button class="back-top" :class="{show: visible}" aria-label="回到顶部" title="回到顶部" @click="toTop">
    <svg viewBox="0 0 48 48" aria-hidden="true">
      <circle class="bt-track" cx="24" cy="24" :r="R"/>
      <circle class="bt-bar" cx="24" cy="24" :r="R" :stroke-dasharray="C" :stroke-dashoffset="dashOffset"/>
      <path class="bt-arrow" d="M24 30V17M17.5 23.5 24 17l6.5 6.5" fill="none" stroke="currentColor"
            stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>
    </svg>
  </button>
</template>

<style scoped>
.back-top {
    position: fixed;
    right: 26px;
    bottom: 30px;
    z-index: 90;
    width: 48px;
    height: 48px;
    padding: 0;
    border: none;
    border-radius: 50%;
    background: rgba(255, 255, 255, .78);
    -webkit-backdrop-filter: blur(14px) saturate(1.4);
    backdrop-filter: blur(14px) saturate(1.4);
    color: #667eea;
    cursor: pointer;
    box-shadow: 0 10px 28px -8px rgba(76, 60, 160, .45), inset 0 0 0 1px rgba(255, 255, 255, .9);
    opacity: 0;
    visibility: hidden;
    transform: translateY(16px) scale(.86);
    transition: opacity .28s ease, transform .38s cubic-bezier(.2, .9, .3, 1.3), visibility .28s;
}
.back-top.show {
    opacity: 1;
    visibility: visible;
    transform: none;
}
.back-top:hover {
    color: #ff5f6d;
    transform: translateY(-3px) scale(1.06);
    box-shadow: 0 16px 34px -8px rgba(255, 95, 109, .5), inset 0 0 0 1px rgba(255, 255, 255, .9);
}
.back-top:active { transform: scale(.94); }
.back-top svg {
    width: 100%;
    height: 100%;
    display: block;
    transform: rotate(0deg);
}
.bt-track {
    fill: none;
    stroke: rgba(102, 126, 234, .16);
    stroke-width: 3;
}
.bt-bar {
    fill: none;
    stroke: #667eea;
    stroke-width: 3;
    stroke-linecap: round;
    transform: rotate(-90deg);
    transform-origin: 24px 24px;
    transition: stroke-dashoffset .15s linear;
}
.back-top:hover .bt-bar { stroke: #ff5f6d; }
.bt-arrow {
    transition: transform .25s ease;
    transform-origin: 24px 24px;
}
.back-top:hover .bt-arrow { transform: translateY(-2px); }
</style>
