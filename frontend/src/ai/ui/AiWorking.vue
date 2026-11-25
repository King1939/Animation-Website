<script setup>
import {computed} from 'vue'

/**
 * 助手工作时的「铁匠敲砧」动画：锤子落下、火星四溅。
 *
 * 纯 SVG + CSS 关键帧，无第三方依赖；只在流式输出期间挂载，回答结束即卸载，
 * 不会在后台常驻消耗 GPU。所有几何坐标都写在 viewBox 里，缩放不影响观感。
 *
 * mode=work   正在动手改
 * mode=verify 收尾时逐条核对需求（同样是"在干活"，动画不中断，只换文案）
 * mode=answer 只是在回答问题，不需要敲铁砧，换成轻量的「正在回答」
 */
const props = defineProps({
    mode: {type: String, default: 'work'}
})

const verifying = computed(() => props.mode === 'verify')
const answering = computed(() => props.mode === 'answer')

const label = computed(() => {
    if (answering.value) return '正在回答'
    return verifying.value ? '正在逐条核对需求' : '正在动手改'
})
const sub = computed(() => {
    if (answering.value) return '这个问题不用改页面，直接把答案给你'
    return verifying.value
        ? '确认每一条都真的落到了页面上'
        : '改完会自己核对一遍，再告诉你结果'
})
const aria = computed(() => {
    if (answering.value) return '正在回答'
    return verifying.value ? '正在逐条核对需求' : '正在修改页面'
})
</script>

<template>
  <div class="work" data-testid="working-anvil" role="status" aria-live="polite" :aria-label="aria">
    <svg v-if="!answering" class="scene" viewBox="-8 -26 152 132" aria-hidden="true">
      <defs>
        <linearGradient id="aivAnvil" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" stop-color="#d3e0fb"/>
          <stop offset=".4" stop-color="#7285b3"/>
          <stop offset="1" stop-color="#2b3457"/>
        </linearGradient>
        <linearGradient id="aivHammerHead" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" stop-color="#f2f7ff"/>
          <stop offset=".45" stop-color="#a7b9e2"/>
          <stop offset="1" stop-color="#4a567f"/>
        </linearGradient>
        <linearGradient id="aivHandle" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" stop-color="#a999d0"/>
          <stop offset="1" stop-color="#4c3f70"/>
        </linearGradient>
        <radialGradient id="aivSpark">
          <stop offset="0" stop-color="#fff8e2"/>
          <stop offset=".45" stop-color="#ffc46b"/>
          <stop offset="1" stop-color="rgba(255,140,60,0)"/>
        </radialGradient>
        <radialGradient id="aivHit">
          <stop offset="0" stop-color="#fff3cd"/>
          <stop offset=".45" stop-color="rgba(255,190,90,.55)"/>
          <stop offset="1" stop-color="rgba(255,170,60,0)"/>
        </radialGradient>
      </defs>

      <ellipse class="ground" cx="64" cy="92" rx="44" ry="5"/>

      <!-- 铁砧：一条闭合路径，避免出现「叠了几块板」的观感 -->
      <g class="anvil">
        <path d="M18 54 H86 L104 58.5 L86 64 H64 L60 78 H74 L78 90 H30 L34 78 H44 L40 64 H18 Z"
              fill="url(#aivAnvil)" stroke="rgba(5, 9, 22, .5)" stroke-width="1.2" stroke-linejoin="round"/>
        <path d="M19 54.6 H85 L96 58.4" fill="none" stroke="#eaf2ff" stroke-width="2" stroke-linecap="round" opacity=".62"/>
      </g>

      <g class="hammer">
        <rect x="56" y="28.5" width="58" height="7" rx="3.2" fill="url(#aivHandle)"/>
        <rect x="46" y="18" width="20" height="28" rx="3.6" fill="url(#aivHammerHead)"
              stroke="rgba(5, 9, 22, .45)" stroke-width="1"/>
        <rect x="47.2" y="19.2" width="5" height="25.6" rx="2.5" fill="#f6faff" opacity=".6"/>
      </g>

      <!-- 火星画在锤子之后，才不会被锤头挡住 -->
      <g class="impact">
        <circle class="hit" cx="58" cy="55" r="21" fill="url(#aivHit)"/>
        <circle class="ring" cx="58" cy="55" r="11"/>
        <g class="sparks">
          <circle class="spark" cx="58" cy="55" r="2.8" fill="url(#aivSpark)" style="--dx:-38px;--dy:-19px"/>
          <circle class="spark" cx="58" cy="55" r="2.3" fill="url(#aivSpark)" style="--dx:-24px;--dy:-32px"/>
          <circle class="spark" cx="58" cy="55" r="2.5" fill="url(#aivSpark)" style="--dx:-4px;--dy:-40px"/>
          <circle class="spark" cx="58" cy="55" r="2.2" fill="url(#aivSpark)" style="--dx:18px;--dy:-34px"/>
          <circle class="spark" cx="58" cy="55" r="2.7" fill="url(#aivSpark)" style="--dx:36px;--dy:-18px"/>
          <circle class="spark" cx="58" cy="55" r="2" fill="url(#aivSpark)" style="--dx:-44px;--dy:-7px"/>
          <circle class="spark" cx="58" cy="55" r="2.1" fill="url(#aivSpark)" style="--dx:28px;--dy:-42px"/>
          <circle class="spark" cx="58" cy="55" r="1.8" fill="url(#aivSpark)" style="--dx:-12px;--dy:-26px"/>
          <circle class="spark" cx="58" cy="55" r="1.9" fill="url(#aivSpark)" style="--dx:44px;--dy:-32px"/>
        </g>
      </g>
    </svg>

    <div v-if="answering" class="answer-badge" aria-hidden="true">✦</div>

    <div class="work-text">
      <div class="work-label">
        {{ label }}<i class="dot"></i><i class="dot"></i><i class="dot"></i>
      </div>
      <div class="work-sub">{{ sub }}</div>
    </div>
  </div>
</template>

<style scoped>
.work {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 4px 2px 6px;
}

.scene {
    width: 104px;
    height: 90px;
    flex-shrink: 0;
    overflow: visible;
}

/* 提问场景不敲铁砧，用一枚会呼吸的小徽记表示「在回答」 */
.answer-badge {
    width: 34px;
    height: 34px;
    flex-shrink: 0;
    display: grid;
    place-items: center;
    border-radius: 50%;
    font-size: 15px;
    color: #dfe8ff;
    background: radial-gradient(circle at 35% 30%, rgba(140, 170, 255, .35), rgba(60, 80, 160, .16));
    border: 1px solid rgba(140, 170, 255, .3);
    animation: answer-breathe 1.5s ease-in-out infinite;
}

@keyframes answer-breathe {
    0%, 100% { box-shadow: 0 0 0 0 rgba(126, 157, 255, .35); }
    50% { box-shadow: 0 0 0 7px rgba(126, 157, 255, 0); }
}

.ground {
    fill: rgba(120, 160, 255, .1);
}

/* 锤子绕手柄末端旋转：+42° 抬起，-9° 砸到砧面 */
.hammer {
    transform-box: view-box;
    transform-origin: 110px 32px;
    transform: rotate(42deg);
    animation: hammer-swing 1.15s cubic-bezier(.4, .1, .6, .9) infinite;
    filter: drop-shadow(0 3px 6px rgba(0, 0, 0, .45));
}

.hit,
.ring,
.spark {
    transform-box: fill-box;
    transform-origin: center;
}

.hit {
    opacity: 0;
    animation: hit-flash 1.15s ease-out infinite;
}

.ring {
    fill: none;
    stroke: rgba(255, 214, 140, .9);
    stroke-width: 2;
    opacity: 0;
    animation: hit-ring 1.15s ease-out infinite;
}

.spark {
    opacity: 0;
    animation: spark-fly 1.15s ease-out infinite;
}

.spark:nth-child(2) {
    animation-delay: .02s;
}

.spark:nth-child(3) {
    animation-delay: .04s;
}

.spark:nth-child(5) {
    animation-delay: .03s;
}

.spark:nth-child(7) {
    animation-delay: .05s;
}

.work-text {
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 5px;
}

.work-label {
    display: flex;
    align-items: center;
    font-size: var(--aiv-fs-sm);
    font-weight: 600;
    color: #dfe8ff;
    letter-spacing: .3px;
}

.work-sub {
    font-size: 12.5px;
    line-height: 1.5;
    color: var(--aiv-faint);
}

.dot {
    width: 4px;
    height: 4px;
    margin-left: 4px;
    border-radius: 50%;
    background: var(--aiv-cyan);
    box-shadow: 0 0 6px rgba(111, 227, 255, .9);
    opacity: .25;
    animation: dot-pulse 1.2s ease-in-out infinite;
}

.dot:nth-child(2) {
    animation-delay: .18s;
}

.dot:nth-child(3) {
    animation-delay: .36s;
}

@keyframes hammer-swing {
    0%, 4% {
        transform: rotate(42deg);
    }
    8% {
        transform: rotate(34deg);
    }
    12% {
        transform: rotate(18deg);
    }
    15% {
        transform: rotate(-2deg);
    }
    17% {
        transform: rotate(-9deg);
    }
    21% {
        transform: rotate(-3deg);
    }
    28% {
        transform: rotate(8deg);
    }
    38% {
        transform: rotate(22deg);
    }
    50% {
        transform: rotate(34deg);
    }
    62%, 100% {
        transform: rotate(42deg);
    }
}

@keyframes hit-flash {
    0%, 14% {
        opacity: 0;
        transform: scale(.45);
    }
    18% {
        opacity: 1;
        transform: scale(1.1);
    }
    30% {
        opacity: .42;
        transform: scale(1.3);
    }
    44%, 100% {
        opacity: 0;
        transform: scale(1.4);
    }
}

@keyframes hit-ring {
    0%, 15% {
        opacity: 0;
        transform: scale(.4);
    }
    19% {
        opacity: .85;
        transform: scale(.85);
    }
    40%, 100% {
        opacity: 0;
        transform: scale(2.1);
    }
}

@keyframes spark-fly {
    0%, 14% {
        opacity: 0;
        transform: translate(0, 0) scale(.3);
    }
    18% {
        opacity: 1;
        transform: translate(calc(var(--dx) * .3), calc(var(--dy) * .3)) scale(1);
    }
    32% {
        opacity: .9;
        transform: translate(var(--dx), var(--dy)) scale(.8);
    }
    46%, 100% {
        opacity: 0;
        transform: translate(calc(var(--dx) * 1.18), calc(var(--dy) * 1.18)) scale(.35);
    }
}

@keyframes dot-pulse {
    0%, 100% {
        opacity: .22;
        transform: translateY(0);
    }
    50% {
        opacity: 1;
        transform: translateY(-2px);
    }
}

@media (prefers-reduced-motion: reduce) {
    .hammer,
    .hit,
    .ring,
    .spark,
    .dot {
        animation-duration: 3s;
    }
}
</style>
