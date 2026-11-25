<script setup>
import {computed, ref} from 'vue'

/**
 * 星级评分组件：支持半星（0.5 步进）。
 * - 只读模式（readonly）：展示分数，半星用半宽金色填充显示。
 * - 交互模式：鼠标悬停预览，点击每颗星的左半/右半分别选 0.5 / 1 星。
 */
const props = defineProps({
    modelValue: {type: Number, default: 0},
    readonly: {type: Boolean, default: false},
    size: {type: Number, default: 22},
    showLabel: {type: Boolean, default: false}
})
const emit = defineEmits(['update:modelValue'])

// 悬停预览分值（0 表示未悬停）
const hover = ref(0)
const shown = computed(() => (hover.value > 0 ? hover.value : Number(props.modelValue) || 0))

// 第 i 颗星（1-5）的填充比例：0%、50% 或 100%
function fillPct(i) {
    return Math.max(0, Math.min(1, shown.value - (i - 1))) * 100
}

function pick(value) {
    if (props.readonly) return
    emit('update:modelValue', value)
}

// 标签展示：整数显示“4 星”，半星显示“4.5 星”
const label = computed(() => {
    const v = Number(props.modelValue) || 0
    return (Number.isInteger(v) ? v : v.toFixed(1)) + ' 星'
})
</script>

<template>
  <span class="star-rating" :class="{ readonly }" @mouseleave="hover = 0">
    <span v-for="i in 5" :key="i" class="star" :style="{ fontSize: size + 'px' }">
      <span class="star-bg">★</span>
      <span class="star-fill" :style="{ width: fillPct(i) + '%' }">★</span>
      <template v-if="!readonly">
        <span class="star-hit left" :aria-label="(i - 0.5) + ' 星'"
              @mouseenter="hover = i - 0.5" @click="pick(i - 0.5)"></span>
        <span class="star-hit right" :aria-label="i + ' 星'"
              @mouseenter="hover = i" @click="pick(i)"></span>
      </template>
    </span>
    <span v-if="showLabel" class="star-label">{{ label }}</span>
  </span>
</template>

<style scoped>
.star-rating {
    display: inline-flex;
    align-items: center;
    gap: 1px;
    line-height: 1;
    vertical-align: middle;
}
.star {
    position: relative;
    display: inline-block;
    user-select: none;
}
.star-bg {
    display: block;
    color: #dfe3ee;
}
.star-fill {
    position: absolute;
    left: 0;
    top: 0;
    bottom: 0;
    overflow: hidden;
    color: #ffb400;
    white-space: nowrap;
    pointer-events: none;
}
.star-hit {
    position: absolute;
    top: 0;
    bottom: 0;
    width: 50%;
    cursor: pointer;
    z-index: 1;
}
.star-hit.left {
    left: 0;
}
.star-hit.right {
    right: 0;
}
.readonly .star-hit {
    display: none;
}
.star-label {
    margin-left: 8px;
    font-size: 13px;
    color: #7f8c8d;
}
</style>
