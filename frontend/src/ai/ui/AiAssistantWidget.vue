<script setup>
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue'
import {useRoute} from 'vue-router'
import {effectiveOverrideCount, loadOrbPosition, saveOrbPosition, vfsState, vfsVersion} from '../vfs'
import AiChatPanel from './AiChatPanel.vue'
import AiSettingsPanel from './AiSettingsPanel.vue'
import AiComponentsPanel from './AiComponentsPanel.vue'
import './ai-ui.css'

/**
 * 全站右下角的 AI 改页面助手。
 *
 * 只有登录用户可见：未登录（或退出登录）时整个助手直接卸载，缓存也随之清空，
 * 不留任何 guest 空间。面板只有两页：对话改码 / 模型配置，不向用户暴露源码。
 */

const route = useRoute()

const PANEL_KEY = 'ai_panel_pos_v1'

const open = ref(false)
const view = ref('chat')
const dragging = ref(false)
const pos = ref(loadOrbPosition())
const orbEl = ref(null)
const toastText = ref('')

/** 面板位置：null 表示默认停靠右下角；有值时用固定坐标，可拖到任意位置 */
const panelPos = ref(loadPanelPos())
const panelEl = ref(null)
const panelDragging = ref(false)
const narrow = ref(false)
let toastTimer = null

function loadPanelPos() {
    try {
        const p = JSON.parse(localStorage.getItem(PANEL_KEY) || 'null')
        if (!p || !Number.isFinite(p.left) || !Number.isFinite(p.top)) return null
        return {left: p.left, top: p.top}
    } catch (e) {
        return null
    }
}

/** 登录身份 + 受保护页面，两个条件都满足才挂载助手 */
const available = computed(() => !!vfsState.scope && !!route.meta?.requiresAuth)

const savedCount = computed(() => {
    vfsVersion.value
    return effectiveOverrideCount()
})

const stagedCount = computed(() => {
    vfsVersion.value
    return Object.keys(vfsState.staged).length
})

const orbStyle = computed(() => {
    if (!pos.value) return {}
    return {left: `${pos.value.left}px`, top: `${pos.value.top}px`, right: 'auto', bottom: 'auto'}
})

const panelStyle = computed(() => {
    if (narrow.value || !panelPos.value) return {}
    return {
        left: `${panelPos.value.left}px`,
        top: `${panelPos.value.top}px`,
        right: 'auto',
        bottom: 'auto'
    }
})

/** 面板右侧探出窗口时，把头部按钮翻到左边，保证关闭按钮始终可点 */
const flipped = computed(() => {
    if (narrow.value || !panelPos.value) return false
    const w = panelEl.value?.offsetWidth || 468
    return panelPos.value.left + w > window.innerWidth - 4
})

const headTitle = computed(() => {
    if (view.value === 'settings') return '模型配置'
    if (view.value === 'components') return '组件存档与开关'
    return 'AI 改页面'
})

/** 拖出窗口后至少要留这么多在视口内，否则就再也抓不回来了 */
const KEEP_X = 132
const KEEP_Y = 48

function clampPanel(left, top, rect) {
    const w = rect?.width || 468
    const vw = window.innerWidth
    const vh = window.innerHeight
    // 左右允许探出窗口（页面元素最多只能叠到窗口边缘，探出去的部分会被浏览器裁掉），
    // 但始终保留一条可抓取的宽度。
    const minLeft = Math.min(6, KEEP_X - w)
    const maxLeft = Math.max(minLeft, vw - KEEP_X)
    const maxTop = Math.max(6, vh - KEEP_Y)
    return {
        left: Math.round(Math.min(Math.max(minLeft, left), maxLeft)),
        top: Math.round(Math.min(Math.max(6, top), maxTop))
    }
}

/** 按住头部任意空白处拖动整块面板；按钮、输入框等交互元素不触发 */
function onPanelDown(e) {
    if (e.button !== 0 || narrow.value) return
    const el = panelEl.value
    if (!el) return
    const t = e.target
    if (t && t.closest && t.closest('button, a, input, textarea, select, label, [data-no-drag]')) return
    e.preventDefault()
    const rect = el.getBoundingClientRect()
    const start = {x: e.clientX, y: e.clientY, left: rect.left, top: rect.top}
    let moved = false
    panelDragging.value = true

    const move = (ev) => {
        const dx = ev.clientX - start.x
        const dy = ev.clientY - start.y
        if (!moved && Math.hypot(dx, dy) < 4) return
        moved = true
        panelPos.value = clampPanel(start.left + dx, start.top + dy, rect)
    }
    const up = () => {
        window.removeEventListener('pointermove', move)
        window.removeEventListener('pointerup', up)
        panelDragging.value = false
        if (moved && panelPos.value) {
            try {
                localStorage.setItem(PANEL_KEY, JSON.stringify(panelPos.value))
            } catch (err) {
                /* 忽略配额错误 */
            }
        }
    }
    window.addEventListener('pointermove', move)
    window.addEventListener('pointerup', up)
}

/** 双击头部：回到默认的右下角停靠位 */
function resetPanelPos(e) {
    if (e && e.target && e.target.closest && e.target.closest('button')) return
    panelPos.value = null
    try {
        localStorage.removeItem(PANEL_KEY)
    } catch (e) {
        /* 忽略 */
    }
    showToast('面板已回到右下角')
}

function syncNarrow() {
    narrow.value = window.innerWidth < 560
}

watch(available, (ok) => {
    if (!ok) {
        open.value = false
        view.value = 'chat'
    }
})

// 打开时按当前视口再夹一次：避免上次把面板拖到很偏的位置后，换小窗打开就找不到了
watch(open, async (v) => {
    if (!v) return
    await nextTick()
    if (panelPos.value && panelEl.value) {
        panelPos.value = clampPanel(
            panelPos.value.left,
            panelPos.value.top,
            panelEl.value.getBoundingClientRect()
        )
    }
})

function showToast(message) {
    if (!message || !available.value) return
    toastText.value = message
    if (toastTimer) clearTimeout(toastTimer)
    toastTimer = setTimeout(() => {
        toastText.value = ''
        toastTimer = null
    }, 2800)
}

function onDown(e) {
    if (e.button !== 0) return
    const el = orbEl.value
    if (!el) return
    e.preventDefault()
    const rect = el.getBoundingClientRect()
    const start = {x: e.clientX, y: e.clientY, left: rect.left, top: rect.top}
    let moved = false
    dragging.value = true

    const move = (ev) => {
        const dx = ev.clientX - start.x
        const dy = ev.clientY - start.y
        if (!moved && Math.hypot(dx, dy) < 5) return
        moved = true
        const maxLeft = Math.max(4, window.innerWidth - rect.width - 4)
        const maxTop = Math.max(4, window.innerHeight - rect.height - 4)
        pos.value = {
            left: Math.min(Math.max(4, start.left + dx), maxLeft),
            top: Math.min(Math.max(4, start.top + dy), maxTop)
        }
    }
    const up = () => {
        window.removeEventListener('pointermove', move)
        window.removeEventListener('pointerup', up)
        dragging.value = false
        if (moved) {
            saveOrbPosition(pos.value)
        } else {
            open.value = !open.value
        }
    }
    window.addEventListener('pointermove', move)
    window.addEventListener('pointerup', up)
}

function onToast(e) {
    showToast(e.detail)
}

function clampPos() {
    syncNarrow()
    if (pos.value) {
        const size = 60
        pos.value = {
            left: Math.min(Math.max(4, pos.value.left), Math.max(4, window.innerWidth - size - 4)),
            top: Math.min(Math.max(4, pos.value.top), Math.max(4, window.innerHeight - size - 4))
        }
    }
    if (panelPos.value && panelEl.value) {
        panelPos.value = clampPanel(
            panelPos.value.left,
            panelPos.value.top,
            panelEl.value.getBoundingClientRect()
        )
    }
}

function onKey(e) {
    if (e.key === 'Escape' && open.value) open.value = false
}

function onGoChat(payload) {
    view.value = 'chat'
    if (payload && payload.prompt) {
        window.dispatchEvent(new CustomEvent('ai-chat-prefill', {detail: payload.prompt}))
    }
}

onMounted(() => {
    syncNarrow()
    window.addEventListener('ai-vfs-toast', onToast)
    window.addEventListener('resize', clampPos)
    window.addEventListener('keydown', onKey)
})

onBeforeUnmount(() => {
    window.removeEventListener('ai-vfs-toast', onToast)
    window.removeEventListener('resize', clampPos)
    window.removeEventListener('keydown', onKey)
    if (toastTimer) clearTimeout(toastTimer)
})
</script>

<template>
  <div v-if="available" class="ai-root">
    <button v-show="!open" ref="orbEl" class="ai-orb" data-testid="ai-orb" :class="{dragging}" :style="orbStyle"
            title="AI 改页面（可拖动）" aria-label="打开 AI 改页面助手" @pointerdown="onDown">
      <span class="orb-ring"></span>
      <span class="orb-core">✦</span>
      <span v-if="savedCount" class="orb-badge">{{ savedCount }}</span>
      <span v-if="stagedCount" class="orb-pending"></span>
    </button>

    <transition name="aiv-pop">
      <section v-if="open" ref="panelEl" class="ai-panel" data-testid="ai-panel" role="dialog"
               aria-label="AI 改页面助手" :class="{dragging: panelDragging, flipped}" :style="panelStyle">
        <div class="panel-sky" aria-hidden="true">
          <span class="stars s1"></span>
          <span class="stars s2"></span>
          <span class="aurora a1"></span>
          <span class="aurora a2"></span>
          <span class="meteor m1"></span>
          <span class="meteor m2"></span>
        </div>

        <header class="ai-head" title="按住这里可以拖动面板（双击回到右下角）"
                @pointerdown="onPanelDown" @dblclick="resetPanelPos">
          <span class="head-grip" aria-hidden="true">⠿</span>
          <button v-if="view !== 'chat'" class="head-back" title="返回对话" @click="view = 'chat'">←</button>
          <div class="head-title">
            <span class="head-logo">✦</span>
            <div class="head-text">
              <div class="head-name">{{ headTitle }}</div>
              <div class="head-sub">
                <span class="scope-dot"></span>
                <b>{{ vfsState.scope }}</b> 的专属空间
                <span v-if="savedCount" class="head-count">{{ savedCount }} 处已生效</span>
              </div>
            </div>
          </div>
          <div class="head-tools">
            <button v-if="view === 'chat'" class="head-icon" title="组件存档与开关" aria-label="组件存档与开关"
                    @click="view = 'components'">🧩
            </button>
            <button v-if="view === 'chat'" class="head-icon" title="模型配置" aria-label="模型配置"
                    @click="view = 'settings'">⚙
            </button>
            <button class="head-close" title="收起（Esc）" aria-label="收起" @click="open = false">✕</button>
          </div>
        </header>

        <div class="ai-body">
          <AiChatPanel v-show="view === 'chat'" @go-settings="view = 'settings'" @go-components="view = 'components'"/>
          <AiComponentsPanel v-if="view === 'components'" @go-chat="onGoChat"/>
          <AiSettingsPanel v-else-if="view === 'settings'"/>
        </div>

        <footer class="ai-foot">
          <span class="foot-dot"></span>
          改动只保存在当前账号的本机浏览器里，不会上传到服务器
        </footer>
      </section>
    </transition>

    <transition name="aiv-toast">
      <div v-if="toastText" class="ai-toast">{{ toastText }}</div>
    </transition>
  </div>
</template>

<style scoped>
/* ---------------- 悬浮球 ---------------- */
.ai-orb {
    position: fixed;
    right: 28px;
    bottom: 28px;
    width: 60px;
    height: 60px;
    padding: 0;
    border: 1px solid rgba(140, 180, 255, .3);
    border-radius: 50%;
    cursor: grab;
    z-index: 2147483646;
    background: radial-gradient(circle at 34% 28%, #26356e, #0a0e22 62%, #05060f 100%);
    box-shadow: 0 14px 36px rgba(30, 60, 180, .45), inset 0 0 20px rgba(110, 160, 255, .22);
    animation: orb-breathe 3.6s ease-in-out infinite;
    touch-action: none;
    transition: transform .18s ease;
    overflow: visible;
}

.ai-orb:hover {
    transform: scale(1.06);
}

.ai-orb.dragging {
    cursor: grabbing;
    animation: none;
    transform: scale(1.04);
}

/* 环上的一段流光，绕球旋转 */
.orb-ring {
    position: absolute;
    inset: -7px;
    border-radius: 50%;
    background: conic-gradient(from 0deg, transparent 0 58%, rgba(111, 227, 255, .95) 74%, rgba(180, 124, 255, .95) 86%, transparent 93%);
    -webkit-mask: radial-gradient(farthest-side, transparent calc(100% - 1.6px), #000 calc(100% - 1.6px));
    mask: radial-gradient(farthest-side, transparent calc(100% - 1.6px), #000 calc(100% - 1.6px));
    animation: orb-rotate 4.6s linear infinite;
    pointer-events: none;
}

.orb-core {
    position: absolute;
    inset: 2px;
    border-radius: 50%;
    display: grid;
    place-items: center;
    font-size: 25px;
    color: #d8e8ff;
    background: radial-gradient(circle at 36% 28%, rgba(90, 120, 220, .55), rgba(10, 14, 34, .95) 68%);
    text-shadow: 0 0 10px rgba(140, 200, 255, .95), 0 0 26px rgba(140, 120, 255, .6);
}

.orb-badge {
    position: absolute;
    top: -5px;
    right: -5px;
    min-width: 21px;
    height: 21px;
    padding: 0 5px;
    border-radius: 11px;
    background: linear-gradient(120deg, #17c98e, #45e0a4);
    color: #04130d;
    font-size: 11px;
    font-weight: 800;
    line-height: 21px;
    text-align: center;
    box-shadow: 0 3px 10px rgba(23, 201, 142, .5);
    border: 2px solid #05060f;
}

.orb-pending {
    position: absolute;
    left: -2px;
    top: 2px;
    width: 11px;
    height: 11px;
    border-radius: 50%;
    background: #ffc46b;
    border: 2px solid #05060f;
    box-shadow: 0 0 0 0 rgba(255, 196, 107, .55);
    animation: orb-pulse 1.6s ease-out infinite;
}

/* ---------------- 面板 ---------------- */
.ai-panel {
    position: fixed;
    right: 24px;
    bottom: 24px;
    width: 468px;
    height: min(758px, calc(100vh - 36px));
    display: flex;
    flex-direction: column;
    border-radius: 22px;
    overflow: hidden;
    isolation: isolate;
    background: linear-gradient(168deg, #090d20 0%, #060814 58%, #04050e 100%);
    border: 1px solid rgba(130, 165, 255, .22);
    box-shadow: 0 34px 90px rgba(0, 0, 0, .66), 0 0 0 1px rgba(110, 150, 255, .06), 0 0 70px rgba(70, 50, 170, .22);
    z-index: 2147483647;
}

/* 星空层：两层星点反向漂移，加两团星云与偶发流星 */
.panel-sky {
    position: absolute;
    inset: 0;
    overflow: hidden;
    pointer-events: none;
    z-index: 0;
}

.stars {
    position: absolute;
    inset: -35%;
    background-image: radial-gradient(2.2px 2.2px at 24px 38px, rgba(255, 255, 255, 1), transparent),
    radial-gradient(1.6px 1.6px at 88px 64px, rgba(210, 230, 255, .95), transparent),
    radial-gradient(1.4px 1.4px at 128px 92px, rgba(198, 222, 255, .9), transparent),
    radial-gradient(2.6px 2.6px at 214px 32px, rgba(255, 255, 255, 1), transparent),
    radial-gradient(1.3px 1.3px at 62px 168px, rgba(170, 200, 255, .9), transparent),
    radial-gradient(1.9px 1.9px at 186px 214px, rgba(255, 255, 255, .95), transparent),
    radial-gradient(1.5px 1.5px at 292px 148px, rgba(212, 196, 255, .9), transparent),
    radial-gradient(1.2px 1.2px at 40px 250px, rgba(255, 255, 255, .8), transparent),
    radial-gradient(2.2px 2.2px at 252px 268px, rgba(190, 230, 255, .9), transparent),
    radial-gradient(1.4px 1.4px at 310px 220px, rgba(255, 255, 255, .85), transparent),
    radial-gradient(1.1px 1.1px at 160px 286px, rgba(180, 215, 255, .8), transparent),
    radial-gradient(1.8px 1.8px at 96px 214px, rgba(255, 255, 255, .85), transparent);
    background-size: 320px 300px;
    background-repeat: repeat;
    opacity: .95;
    animation: star-drift 70s linear infinite;
    will-change: transform;
}

.stars.s2 {
    background-size: 520px 470px;
    opacity: .6;
    animation-duration: 120s;
    animation-direction: reverse;
}

.aurora {
    position: absolute;
    border-radius: 50%;
    filter: blur(46px);
    mix-blend-mode: screen;
    opacity: .55;
}

.aurora.a1 {
    width: 250px;
    height: 250px;
    top: -90px;
    left: -70px;
    background: radial-gradient(circle, rgba(120, 80, 255, .8), transparent 70%);
    animation: aurora-a 19s ease-in-out infinite;
}

.aurora.a2 {
    width: 270px;
    height: 210px;
    bottom: -100px;
    right: -80px;
    background: radial-gradient(circle, rgba(0, 170, 255, .62), transparent 70%);
    animation: aurora-b 24s ease-in-out infinite;
}

.meteor {
    position: absolute;
    width: 130px;
    height: 1.5px;
    background: linear-gradient(90deg, rgba(160, 210, 255, 0), rgba(225, 242, 255, .95), rgba(160, 210, 255, 0));
    box-shadow: 0 0 10px rgba(150, 200, 255, .85);
    opacity: 0;
    transform: rotate(18deg);
    transform-origin: left center;
}

.meteor.m1 {
    top: 16%;
    left: -28%;
    animation: meteor 9s linear infinite;
}

.meteor.m2 {
    top: 56%;
    left: -36%;
    width: 88px;
    animation: meteor 13s linear infinite 5s;
}

/* ---------------- 头部 ---------------- */
.ai-head {
    position: relative;
    z-index: 1;
    overflow: hidden;
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 16px 16px 14px;
    background: linear-gradient(120deg, rgba(64, 52, 140, .52), rgba(22, 28, 64, .34) 62%, rgba(24, 82, 122, .3));
    backdrop-filter: blur(18px);
    cursor: grab;
    touch-action: none;
    user-select: none;
}

.ai-panel.dragging .ai-head {
    cursor: grabbing;
}

.head-grip {
    flex-shrink: 0;
    margin-right: -5px;
    font-size: 15px;
    line-height: 1;
    color: rgba(200, 214, 255, .45);
    letter-spacing: -1px;
    pointer-events: none;
}

/* 面板探出窗口右侧时，工具按钮移到左边，避免关不掉 */
.ai-panel.flipped .head-grip {
    order: -2;
}

.ai-panel.flipped .head-tools {
    order: -1;
    margin-right: 2px;
}

.ai-head::before {
    content: "";
    position: absolute;
    inset: 0;
    background: linear-gradient(105deg, transparent 28%, rgba(160, 210, 255, .18) 45%, rgba(205, 160, 255, .14) 53%, transparent 70%);
    background-size: 220% 100%;
    animation: head-sheen 7.5s ease-in-out infinite;
    pointer-events: none;
}

.ai-head > * {
    position: relative;
    z-index: 1;
}

.ai-head::after {
    content: "";
    position: absolute;
    left: 0;
    right: 0;
    bottom: 0;
    height: 1px;
    background: linear-gradient(90deg, transparent, rgba(111, 227, 255, .9), rgba(180, 124, 255, .9), transparent);
    background-size: 220% 100%;
    animation: flow-line 5s linear infinite;
}

.head-back {
    flex-shrink: 0;
    width: 32px;
    height: 32px;
    border-radius: 10px;
    border: 1px solid rgba(150, 180, 255, .24);
    background: rgba(255, 255, 255, .07);
    color: #dfe8ff;
    font-size: 15px;
    line-height: 1;
    cursor: pointer;
    transition: background .16s ease;
}

.head-back:hover {
    background: rgba(255, 255, 255, .16);
}

.head-title {
    display: flex;
    gap: 11px;
    align-items: center;
    min-width: 0;
    flex: 1;
}

.head-logo {
    width: 36px;
    height: 36px;
    flex-shrink: 0;
    border-radius: 12px;
    display: grid;
    place-items: center;
    font-size: 17px;
    color: #e6f2ff;
    background: radial-gradient(circle at 32% 26%, rgba(110, 150, 255, .55), rgba(60, 40, 140, .45));
    border: 1px solid rgba(160, 190, 255, .3);
    box-shadow: inset 0 0 16px rgba(130, 170, 255, .3), 0 0 18px rgba(120, 100, 255, .28);
    text-shadow: 0 0 9px rgba(150, 210, 255, .9);
}

.head-text {
    min-width: 0;
}

.head-name {
    font-size: var(--aiv-fs-lg);
    font-weight: 700;
    letter-spacing: .3px;
    line-height: 1.3;
    color: #f0f4ff;
}

.head-sub {
    display: flex;
    align-items: center;
    gap: 6px;
    margin-top: 4px;
    font-size: var(--aiv-fs-xs);
    color: #b9c4e8;
    flex-wrap: wrap;
}

.head-sub b {
    font-weight: 600;
    color: #dfe8ff;
}

.scope-dot {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: #45e0a4;
    box-shadow: 0 0 8px rgba(69, 224, 164, .95);
}

.head-count {
    padding: 2px 8px;
    border-radius: 999px;
    background: rgba(126, 157, 255, .18);
    border: 1px solid rgba(140, 170, 255, .28);
    font-size: 12px;
    color: #cfe0ff;
}

.head-tools {
    display: flex;
    align-items: center;
    gap: 7px;
    flex-shrink: 0;
}

.head-icon,
.head-close {
    border: 1px solid rgba(150, 180, 255, .2);
    background: rgba(255, 255, 255, .06);
    color: #dfe8ff;
    width: 32px;
    height: 32px;
    border-radius: 10px;
    cursor: pointer;
    font-size: 14px;
    line-height: 1;
    transition: background .16s ease, transform .16s ease;
}

.head-icon:hover,
.head-close:hover {
    background: rgba(255, 255, 255, .16);
    transform: translateY(-1px);
}

/* ---------------- 主体与底部 ---------------- */
.ai-body {
    position: relative;
    z-index: 1;
    flex: 1;
    min-height: 0;
    background: linear-gradient(180deg, rgba(7, 10, 24, .3), rgba(4, 6, 16, .52));
}

.ai-foot {
    position: relative;
    z-index: 1;
    display: flex;
    align-items: center;
    gap: 7px;
    padding: 8px 16px 9px;
    font-size: 12px;
    color: #7d88b0;
    background: rgba(5, 7, 18, .72);
    border-top: 1px solid rgba(126, 152, 255, .1);
}

.foot-dot {
    width: 5px;
    height: 5px;
    border-radius: 50%;
    background: #45e0a4;
    box-shadow: 0 0 6px rgba(69, 224, 164, .8);
}

/* ---------------- 提示 ---------------- */
.ai-toast {
    position: fixed;
    left: 50%;
    bottom: 42px;
    transform: translateX(-50%);
    max-width: 440px;
    padding: 11px 18px;
    border-radius: 12px;
    background: rgba(14, 20, 44, .95);
    border: 1px solid rgba(140, 170, 255, .26);
    color: #e6eeff;
    font-size: var(--aiv-fs-sm);
    line-height: 1.55;
    z-index: 2147483647;
    box-shadow: 0 16px 40px rgba(0, 0, 0, .5), 0 0 24px rgba(90, 120, 255, .18);
    backdrop-filter: blur(10px);
    white-space: pre-wrap;
    text-align: center;
}

/* ---------------- 动画 ---------------- */
.aiv-pop-enter-active,
.aiv-pop-leave-active {
    transition: opacity .2s ease, transform .24s cubic-bezier(.22, 1, .36, 1);
}

.aiv-pop-enter-from,
.aiv-pop-leave-to {
    opacity: 0;
    transform: translateY(16px) scale(.97);
}

.aiv-toast-enter-active,
.aiv-toast-leave-active {
    transition: opacity .2s ease, transform .2s ease;
}

.aiv-toast-enter-from,
.aiv-toast-leave-to {
    opacity: 0;
    transform: translate(-50%, 8px);
}

@keyframes orb-breathe {
    0%, 100% {
        box-shadow: 0 14px 36px rgba(30, 60, 180, .45), inset 0 0 20px rgba(110, 160, 255, .22);
    }
    50% {
        box-shadow: 0 16px 44px rgba(70, 90, 255, .55), inset 0 0 26px rgba(140, 190, 255, .34);
    }
}

@keyframes orb-rotate {
    to {
        transform: rotate(360deg);
    }
}

@keyframes orb-pulse {
    0% {
        box-shadow: 0 0 0 0 rgba(255, 196, 107, .55);
    }
    100% {
        box-shadow: 0 0 0 10px rgba(255, 196, 107, 0);
    }
}

@keyframes star-drift {
    from {
        transform: translate3d(0, 0, 0);
    }
    to {
        transform: translate3d(-140px, -110px, 0);
    }
}

@keyframes aurora-a {
    0%, 100% {
        transform: translate3d(0, 0, 0) scale(1);
        opacity: .48;
    }
    50% {
        transform: translate3d(42px, 26px, 0) scale(1.18);
        opacity: .68;
    }
}

@keyframes aurora-b {
    0%, 100% {
        transform: translate3d(0, 0, 0) scale(1.06);
        opacity: .42;
    }
    50% {
        transform: translate3d(-36px, -30px, 0) scale(1.24);
        opacity: .62;
    }
}

@keyframes meteor {
    0% {
        opacity: 0;
        transform: translate3d(0, 0, 0) rotate(18deg);
    }
    5% {
        opacity: .9;
    }
    17% {
        opacity: 0;
        transform: translate3d(620px, 200px, 0) rotate(18deg);
    }
    100% {
        opacity: 0;
        transform: translate3d(620px, 200px, 0) rotate(18deg);
    }
}

@keyframes head-sheen {
    0% {
        background-position: 170% 0;
    }
    60%, 100% {
        background-position: -90% 0;
    }
}

@keyframes flow-line {
    0% {
        background-position: 200% 0;
    }
    100% {
        background-position: -200% 0;
    }
}

@media (max-width: 540px) {
    .ai-panel {
        right: 8px;
        left: 8px;
        bottom: 8px;
        width: auto;
        height: min(660px, calc(100vh - 16px));
        border-radius: 18px;
    }
}
</style>
