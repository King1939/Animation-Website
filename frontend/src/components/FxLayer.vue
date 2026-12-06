<script setup>
/**
 * 全站粒子层：飘落的樱花瓣 + 闪烁的星芒，画在一张 canvas 上。
 * 纯装饰（pointer-events:none），挂在背景容器里，位于所有内容之下。
 * - 页面不可见时暂停，省电；
 * - 用户开启「减少动效」时只画一帧静态画面。
 */
import {onBeforeUnmount, onMounted, ref} from 'vue'

const props = defineProps({
  petals: {type: Number, default: 22},
  sparkles: {type: Number, default: 26}
})

const canvasRef = ref(null)
let raf = 0
let width = 0
let height = 0
let dpr = 1
let ctx = null
let petalList = []
let sparkleList = []
let startAt = 0
let onResize = null
let onVisibility = null
let reduced = false

const rand = (min, max) => min + Math.random() * (max - min)

function makePetal(initial) {
  return {
    x: rand(-40, width + 40),
    y: initial ? rand(-height * 0.2, height) : -30,
    size: rand(5, 11),
    vx: rand(-0.35, -0.05),
    vy: rand(0.28, 0.75),
    rot: rand(0, Math.PI * 2),
    vRot: rand(-0.012, 0.012),
    flip: rand(0, Math.PI * 2),
    vFlip: rand(0.008, 0.022),
    sway: rand(0.4, 1.2),
    phase: rand(0, Math.PI * 2),
    alpha: rand(0.35, 0.7)
  }
}

function makeSparkle() {
  return {
    x: rand(0, width),
    y: rand(0, height),
    size: rand(3, 8),
    speed: rand(0.6, 1.8),
    phase: rand(0, Math.PI * 2),
    tint: Math.random() > 0.5 ? '255, 214, 120' : '176, 196, 255'
  }
}

function resize() {
  const el = canvasRef.value
  if (!el) return
  dpr = Math.min(window.devicePixelRatio || 1, 2)
  width = el.clientWidth || window.innerWidth
  height = el.clientHeight || window.innerHeight
  el.width = Math.floor(width * dpr)
  el.height = Math.floor(height * dpr)
  if (ctx) ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
}

/* 花瓣：一枚被压扁的贝塞尔水滴，渐变填充，模拟翻转时的高光变化 */
function drawPetal(p, t) {
  const s = p.size
  const squash = 0.55 + 0.4 * Math.sin(p.flip)
  ctx.save()
  ctx.translate(p.x + Math.sin(t * 0.0008 + p.phase) * 14 * p.sway, p.y)
  ctx.rotate(p.rot)
  ctx.scale(1, squash)
  ctx.beginPath()
  ctx.moveTo(0, -s)
  ctx.bezierCurveTo(s * 0.95, -s * 0.45, s * 0.75, s * 0.85, 0, s)
  ctx.bezierCurveTo(-s * 0.75, s * 0.85, -s * 0.95, -s * 0.45, 0, -s)
  const g = ctx.createLinearGradient(0, -s, 0, s)
  g.addColorStop(0, `rgba(255, 214, 228, ${p.alpha})`)
  g.addColorStop(1, `rgba(255, 143, 171, ${p.alpha * 0.8})`)
  ctx.fillStyle = g
  ctx.fill()
  ctx.restore()
}

/* 星芒：两枚交叉的细长菱形，随时间呼吸 */
function drawSparkle(sp, t) {
  const wave = 0.5 + 0.5 * Math.sin(t * 0.001 * sp.speed + sp.phase)
  const s = sp.size * (0.55 + 0.6 * wave)
  ctx.save()
  ctx.translate(sp.x, sp.y)
  ctx.globalAlpha = 0.12 + 0.6 * wave
  ctx.fillStyle = `rgb(${sp.tint})`
  ctx.beginPath()
  ctx.moveTo(0, -s * 1.6)
  ctx.quadraticCurveTo(0, 0, s * 1.6, 0)
  ctx.quadraticCurveTo(0, 0, 0, s * 1.6)
  ctx.quadraticCurveTo(0, 0, -s * 1.6, 0)
  ctx.quadraticCurveTo(0, 0, 0, -s * 1.6)
  ctx.fill()
  ctx.restore()
}

function step(t) {
  if (!ctx) return
  ctx.clearRect(0, 0, width, height)
  for (const sp of sparkleList) drawSparkle(sp, t)
  for (let i = 0; i < petalList.length; i++) {
    const p = petalList[i]
    p.x += p.vx
    p.y += p.vy
    p.rot += p.vRot
    p.flip += p.vFlip
    if (p.y > height + 30 || p.x < -60) {
      petalList[i] = makePetal(false)
    }
    drawPetal(p, t)
  }
}

function loop(now) {
  raf = requestAnimationFrame(loop)
  step(now - startAt)
}

function start() {
  if (reduced) {
    step(0)
    return
  }
  cancelAnimationFrame(raf)
  startAt = performance.now()
  raf = requestAnimationFrame(loop)
}

onMounted(() => {
  const el = canvasRef.value
  if (!el) return
  ctx = el.getContext('2d')
  reduced = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches || false
  resize()
  petalList = Array.from({length: props.petals}, () => makePetal(true))
  sparkleList = Array.from({length: props.sparkles}, () => makeSparkle())

  onResize = () => {
    resize()
    if (reduced) step(0)
  }
  onVisibility = () => {
    if (document.hidden) cancelAnimationFrame(raf)
    else start()
  }
  window.addEventListener('resize', onResize)
  document.addEventListener('visibilitychange', onVisibility)
  start()
})

onBeforeUnmount(() => {
  cancelAnimationFrame(raf)
  if (onResize) window.removeEventListener('resize', onResize)
  if (onVisibility) document.removeEventListener('visibilitychange', onVisibility)
})
</script>

<template>
  <canvas ref="canvasRef" class="fx-canvas" aria-hidden="true"></canvas>
</template>

<style scoped>
.fx-canvas {
    position: absolute;
    inset: 0;
    width: 100%;
    height: 100%;
    display: block;
    pointer-events: none;
}
</style>
