<script setup>
import {onBeforeUnmount, onMounted, ref} from 'vue'

/**
 * 助手干活期间的整页锁屏。
 *
 * 目的：改页面这件事必须独占。旧版本里模型在改代码，用户 meanwhile 点导航、
 * 翻页、开下拉，改完之后看到的页面和改的时候不是同一页，改动自然"看起来没生效"。
 *
 * 这里用 Teleport 挂到 body，铺满整个视口，挡住所有指针事件，并把 body 的滚动锁死。
 * 键盘只放行两类：刷新/调试等功能键、Ctrl/Cmd 组合键（复制、开发者工具），
 * 其余按键全部拦下，避免 Tab 把焦点跑到遮罩后面去。Esc 当作"停止这次生成"。
 *
 * 遮罩的层级压在 AI 面板之下，所以助手自己的停止按钮始终可点，不会把用户困死。
 */
const props = defineProps({
    title: {type: String, default: 'AI 助手正在工作中'},
    hint: {type: String, default: '完成后会自动解锁，这期间页面暂时不能操作'},
    stoppable: {type: Boolean, default: true}
})
const emit = defineEmits(['stop'])

const rootEl = ref(null)

/* body 锁用模块级计数：即使短时间内出现多个实例（重复挂载），
   也不会互相把对方保存的原始样式覆盖成 hidden。 */
let lockCount = 0
let savedBody = null

function lockBody() {
    if (lockCount === 0) {
        const body = document.body
        // 滚动条消失会让页面横向抖一下，用等宽的内边距补回来
        const gap = window.innerWidth - document.documentElement.clientWidth
        const basePad = parseFloat(getComputedStyle(body).paddingRight) || 0
        savedBody = {
            overflow: body.style.overflow,
            paddingRight: body.style.paddingRight,
            overscroll: body.style.overscrollBehavior
        }
        body.style.overflow = 'hidden'
        body.style.overscrollBehavior = 'none'
        if (gap > 0) body.style.paddingRight = `${basePad + gap}px`
    }
    lockCount += 1
}

function unlockBody() {
    lockCount = Math.max(0, lockCount - 1)
    if (lockCount > 0 || !savedBody) return
    const body = document.body
    body.style.overflow = savedBody.overflow
    body.style.paddingRight = savedBody.paddingRight
    body.style.overscrollBehavior = savedBody.overscroll
    savedBody = null
}

function onKey(e) {
    // 组合键放行：刷新、复制、开发者工具不该被一起锁死
    if (e.ctrlKey || e.metaKey || e.altKey) return
    // F5 / F11 / F12 之类功能键放行
    if (/^F\d{1,2}$/.test(e.key)) return
    if (e.key === 'Escape') {
        e.preventDefault()
        e.stopPropagation()
        if (props.stoppable) emit('stop')
        return
    }
    // 助手面板浮在遮罩之上，允许在里面继续敲字（下一条需求可以先打好）；
    // 但 Tab 不放行，焦点一旦跑到遮罩后面，键盘就能操作页面了。
    const inPanel = e.target instanceof Element && e.target.closest('.ai-panel')
    if (inPanel) {
        if (e.key === 'Tab') {
            e.preventDefault()
            e.stopPropagation()
        }
        return
    }
    // 其余按键（Tab / Enter / 空格 / 方向键…）一律拦下，焦点出不去遮罩
    e.preventDefault()
    e.stopPropagation()
}

onMounted(() => {
    lockBody()
    document.addEventListener('keydown', onKey, true)
    rootEl.value?.focus({preventScroll: true})
})

onBeforeUnmount(() => {
    document.removeEventListener('keydown', onKey, true)
    unlockBody()
})
</script>

<template>
  <Teleport to="body">
    <div ref="rootEl" class="ai-lock" data-testid="ai-lock" role="dialog" aria-modal="true"
         :aria-label="title" tabindex="-1"
         @pointerdown.stop.prevent @pointerup.stop.prevent @click.stop.prevent
         @dblclick.stop.prevent @contextmenu.stop.prevent @wheel.stop.prevent
         @touchstart.stop.prevent @touchmove.stop.prevent>
      <div class="lock-sky" aria-hidden="true">
        <span class="lock-stars"></span>
        <span class="lock-glow g1"></span>
        <span class="lock-glow g2"></span>
      </div>

      <div class="lock-center">
        <div class="lock-mark" aria-hidden="true">
          <span class="mark-ring"></span>
          <span class="mark-ring r2"></span>
          <span class="mark-core">✦</span>
        </div>

        <div class="lock-line">
          <span class="lock-title" data-testid="ai-lock-title">{{ title }}</span>
          <span class="lock-dots" aria-hidden="true"><i></i><i></i><i></i></span>
        </div>

        <p class="lock-hint" data-testid="ai-lock-hint">{{ hint }}</p>

        <div class="lock-track" aria-hidden="true">
          <span class="lock-run"></span>
        </div>

        <button v-if="stoppable" class="lock-stop" type="button" data-testid="ai-lock-stop"
                @click.stop="emit('stop')">
          停止这次生成
        </button>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
.ai-lock {
    position: fixed;
    inset: 0;
    z-index: 2147483645; /* 略低于 AI 面板：面板上的停止按钮要始终能点 */
    display: grid;
    place-items: center;
    overflow: hidden;
    cursor: progress;
    user-select: none;
    touch-action: none;
    overscroll-behavior: contain;
    font-family: "PingFang SC", "Microsoft YaHei", -apple-system, "Segoe UI", Arial, sans-serif;
    background:
        radial-gradient(ellipse at 50% 38%, rgba(38, 46, 108, .74), rgba(6, 8, 20, .88) 62%),
        rgba(3, 5, 14, .8);
    backdrop-filter: blur(6px) saturate(.86);
    -webkit-backdrop-filter: blur(6px) saturate(.86);
    animation: lock-in .28s ease both;
}

.ai-lock *,
.ai-lock *::before,
.ai-lock *::after {
    box-sizing: border-box;
}

/* 星点与两团星云：让锁屏和助手面板是同一套语言 */
.lock-sky {
    position: absolute;
    inset: 0;
    overflow: hidden;
    pointer-events: none;
}

.lock-stars {
    position: absolute;
    inset: -30%;
    opacity: .55;
    background-image: radial-gradient(2px 2px at 26px 44px, rgba(255, 255, 255, .95), transparent),
    radial-gradient(1.4px 1.4px at 96px 74px, rgba(210, 230, 255, .85), transparent),
    radial-gradient(2.4px 2.4px at 178px 36px, rgba(255, 255, 255, .9), transparent),
    radial-gradient(1.3px 1.3px at 68px 186px, rgba(180, 210, 255, .8), transparent),
    radial-gradient(1.7px 1.7px at 214px 208px, rgba(255, 255, 255, .85), transparent),
    radial-gradient(1.5px 1.5px at 290px 128px, rgba(205, 190, 255, .8), transparent),
    radial-gradient(1.2px 1.2px at 142px 262px, rgba(180, 215, 255, .75), transparent);
    background-size: 340px 320px;
    background-repeat: repeat;
    animation: lock-drift 90s linear infinite;
    will-change: transform;
}

.lock-glow {
    position: absolute;
    border-radius: 50%;
    filter: blur(60px);
    mix-blend-mode: screen;
}

.lock-glow.g1 {
    width: 380px;
    height: 300px;
    top: 12%;
    left: 14%;
    background: radial-gradient(circle, rgba(110, 80, 255, .55), transparent 70%);
    animation: lock-float 15s ease-in-out infinite;
}

.lock-glow.g2 {
    width: 420px;
    height: 320px;
    right: 8%;
    bottom: 10%;
    background: radial-gradient(circle, rgba(0, 150, 255, .42), transparent 70%);
    animation: lock-float 19s ease-in-out infinite reverse;
}

/* 中央内容 */
.lock-center {
    position: relative;
    z-index: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    max-width: min(560px, calc(100vw - 48px));
    padding: 0 8px;
    text-align: center;
    animation: lock-rise .5s cubic-bezier(.22, 1, .36, 1) both;
}

.lock-mark {
    position: relative;
    width: 58px;
    height: 58px;
    margin-bottom: 20px;
    display: grid;
    place-items: center;
}

.mark-ring {
    position: absolute;
    inset: 0;
    border-radius: 50%;
    border: 1px solid rgba(130, 170, 255, .2);
    border-top-color: rgba(111, 227, 255, .95);
    border-right-color: rgba(180, 124, 255, .75);
    box-shadow: 0 0 22px rgba(110, 160, 255, .22);
    animation: lock-spin 1.9s linear infinite;
}

.mark-ring.r2 {
    inset: 9px;
    border-color: rgba(180, 124, 255, .16);
    border-top-color: rgba(180, 124, 255, .9);
    border-right-color: transparent;
    box-shadow: none;
    animation-duration: 2.9s;
    animation-direction: reverse;
}

.mark-core {
    font-size: 20px;
    color: #e8f4ff;
    text-shadow: 0 0 14px rgba(140, 200, 255, .95), 0 0 30px rgba(150, 120, 255, .7);
    animation: lock-breathe 2.2s ease-in-out infinite;
}

.lock-line {
    display: flex;
    align-items: center;
    gap: 5px;
    max-width: 100%;
}

.lock-title {
    font-size: 23px;
    font-weight: 700;
    letter-spacing: .6px;
    line-height: 1.4;
    /* 扫光最暗的一档也要清楚可读，不能扫到一半像灰掉了 */
    background: linear-gradient(100deg, #d3ddf7 0%, #ffffff 22%, #b8e6ff 36%, #dcc4ff 50%, #d3ddf7 76%);
    background-size: 280% 100%;
    -webkit-background-clip: text;
    background-clip: text;
    -webkit-text-fill-color: transparent;
    color: transparent;
    animation: lock-sheen 3.6s linear infinite;
}

.lock-dots {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    padding-top: 7px;
}

.lock-dots i {
    width: 5px;
    height: 5px;
    border-radius: 50%;
    background: #9ad9ff;
    box-shadow: 0 0 8px rgba(111, 227, 255, .9);
    animation: lock-dot 1.25s ease-in-out infinite;
}

.lock-dots i:nth-child(2) {
    animation-delay: .16s;
}

.lock-dots i:nth-child(3) {
    animation-delay: .32s;
}

.lock-hint {
    margin: 13px 0 0;
    font-size: 13.5px;
    line-height: 1.7;
    color: #93a0c9;
}

/* 来回跑的光带：进度不可知，但不能让用户以为卡住了 */
.lock-track {
    position: relative;
    width: 220px;
    height: 2px;
    margin-top: 26px;
    border-radius: 2px;
    background: rgba(140, 170, 255, .14);
    overflow: hidden;
}

.lock-run {
    position: absolute;
    top: 0;
    left: 0;
    width: 42%;
    height: 100%;
    border-radius: 2px;
    background: linear-gradient(90deg, transparent, #6fe3ff, #b47cff, transparent);
    animation: lock-run 1.7s ease-in-out infinite;
}

/* 停止是安全操作，立刻可用：发错指令时不该非等十几秒 */
.lock-stop {
    margin-top: 22px;
    padding: 8px 17px;
    border-radius: 999px;
    border: 1px solid rgba(150, 180, 255, .26);
    background: rgba(255, 255, 255, .05);
    color: #c3cdec;
    font-family: inherit;
    font-size: 13px;
    cursor: pointer;
    transition: background .16s ease, color .16s ease, border-color .16s ease;
    animation: lock-fade .4s ease .3s both;
}

.lock-stop:hover {
    background: rgba(255, 255, 255, .12);
    border-color: rgba(160, 190, 255, .45);
    color: #eaf1ff;
}

@keyframes lock-in {
    from {
        opacity: 0;
    }
    to {
        opacity: 1;
    }
}

@keyframes lock-rise {
    from {
        opacity: 0;
        transform: translateY(10px);
    }
    to {
        opacity: 1;
        transform: none;
    }
}

@keyframes lock-spin {
    to {
        transform: rotate(360deg);
    }
}

@keyframes lock-breathe {
    0%, 100% {
        transform: scale(.9);
        opacity: .78;
    }
    50% {
        transform: scale(1.08);
        opacity: 1;
    }
}

@keyframes lock-sheen {
    from {
        background-position: 165% 0;
    }
    to {
        background-position: -65% 0;
    }
}

@keyframes lock-dot {
    0%, 100% {
        opacity: .25;
        transform: translateY(0);
    }
    40% {
        opacity: 1;
        transform: translateY(-2px);
    }
}

@keyframes lock-run {
    from {
        transform: translateX(-110%);
    }
    to {
        transform: translateX(340%);
    }
}

@keyframes lock-drift {
    to {
        transform: translate3d(-120px, -90px, 0);
    }
}

@keyframes lock-float {
    0%, 100% {
        transform: translate3d(0, 0, 0) scale(1);
        opacity: .5;
    }
    50% {
        transform: translate3d(38px, -26px, 0) scale(1.16);
        opacity: .72;
    }
}

@keyframes lock-fade {
    from {
        opacity: 0;
    }
    to {
        opacity: 1;
    }
}

/* 系统开了"减少动态效果"：不转、不扫光，文字保持可读 */
@media (prefers-reduced-motion: reduce) {
    .ai-lock,
    .lock-center,
    .lock-stars,
    .lock-glow,
    .mark-ring,
    .mark-core,
    .lock-title,
    .lock-dots i,
    .lock-run {
        animation: none !important;
    }

    .lock-title {
        -webkit-text-fill-color: #e6eeff;
        color: #e6eeff;
    }

    .lock-stop {
        animation: none !important;
    }
}

@media (max-width: 520px) {
    .lock-title {
        font-size: 19px;
    }

    .lock-track {
        width: 170px;
    }

    .lock-mark {
        width: 50px;
        height: 50px;
        margin-bottom: 16px;
    }
}
</style>
