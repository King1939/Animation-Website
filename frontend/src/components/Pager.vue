<script setup>
import {computed, ref} from 'vue'

/**
 * 通用分页组件：首页 / 上一页 / 页码(带省略号) / 下一页 / 末页 + 输入数字跳页。
 * 用法：<Pager :page="page" :total-pages="totalPages" @change="goToPage"/>
 * 组件只负责交互与跳页钳制，不关心每页条数；页码变化通过 change 事件回传目标页。
 */
const props = defineProps({
    page: {type: Number, required: true},
    totalPages: {type: Number, required: true}
})
const emit = defineEmits(['change'])

const jump = ref('')

// 页码列表：最多显示 7 个，当前页居中并补首尾 + 省略号
const pageList = computed(() => {
    const tp = props.totalPages
    const cur = props.page
    const arr = []
    if (tp <= 7) {
        for (let i = 1; i <= tp; i++) arr.push(i)
        return arr
    }
    arr.push(1)
    if (cur > 3) arr.push('...')
    const start = Math.max(2, cur - 1)
    const end = Math.min(tp - 1, cur + 1)
    for (let i = start; i <= end; i++) arr.push(i)
    if (cur < tp - 2) arr.push('...')
    arr.push(tp)
    return arr
})

// 跳页：非法/空忽略，越界钳到 [1,totalPages]，与当前页相同则清空输入不触发
function go(p) {
    const tp = props.totalPages
    const n = Math.floor(Number(p))
    if (!Number.isFinite(n)) {
        jump.value = ''
        return
    }
    const target = Math.min(Math.max(1, n), tp)
    jump.value = ''
    if (target === props.page) return
    emit('change', target)
}
</script>

<template>
  <nav v-if="totalPages > 1" class="pager">
    <button class="pg-btn" :disabled="page === 1" @click="go(1)">首页</button>
    <button class="pg-btn" :disabled="page === 1" @click="go(page - 1)">上一页</button>
    <template v-for="(p, i) in pageList" :key="i">
      <span v-if="p === '...'" class="pg-ellipsis">…</span>
      <button v-else class="pg-num" :class="{active: p === page}" @click="go(p)">{{ p }}</button>
    </template>
    <button class="pg-btn" :disabled="page === totalPages" @click="go(page + 1)">下一页</button>
    <button class="pg-btn" :disabled="page === totalPages" @click="go(totalPages)">末页</button>
    <span class="pg-info">第 {{ page }} / {{ totalPages }} 页</span>
    <span class="pg-jump">
      跳至
      <input
          v-model="jump"
          class="pg-jump-input"
          type="number"
          min="1"
          :max="totalPages"
          placeholder="#"
          @keyup.enter="go(jump)"/>
      页
      <button class="pg-jump-btn" @click="go(jump)">GO</button>
    </span>
  </nav>
</template>

<style scoped>
.pager {
    position: relative;
    z-index: 1;
    margin-top: 26px;
    display: flex;
    align-items: center;
    justify-content: center;
    flex-wrap: wrap;
    gap: 8px;
}
.pg-btn,
.pg-num {
    min-width: 38px;
    height: 36px;
    padding: 0 12px;
    border: 1px solid rgba(255, 255, 255, .9);
    border-radius: 10px;
    background: rgba(255, 255, 255, .72);
    -webkit-backdrop-filter: blur(10px);
    backdrop-filter: blur(10px);
    box-shadow: 0 6px 16px -10px rgba(76, 60, 160, .45);
    color: #2c3e50;
    font-size: 14px;
    cursor: pointer;
    transition: all 0.22s cubic-bezier(.2, .8, .2, 1);
}
.pg-btn:hover:not(:disabled),
.pg-num:hover {
    border-color: #667eea;
    color: #667eea;
    transform: translateY(-2px);
    box-shadow: 0 10px 20px -8px rgba(102, 126, 234, .6);
}
.pg-btn:active:not(:disabled),
.pg-num:active { transform: scale(.94); }
.pg-btn:disabled {
    opacity: 0.45;
    cursor: not-allowed;
}
.pg-num.active {
    background: linear-gradient(135deg, #667eea, #764ba2 55%, #ff5f6d);
    background-size: 200% 100%;
    border-color: transparent;
    color: #fff;
    font-weight: bold;
    box-shadow: 0 8px 20px -6px rgba(102, 126, 234, .6);
    animation: fx-gradient-flow 5s ease-in-out infinite;
}
.pg-ellipsis {
    color: #95a5a6;
    padding: 0 2px;
}
.pg-info {
    margin-left: 6px;
    color: #95a5a6;
    font-size: 13px;
}
.pg-jump {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    margin-left: 8px;
    color: #7f8c8d;
    font-size: 13px;
}
.pg-jump-input {
    width: 60px;
    height: 32px;
    padding: 0 8px;
    border: 1px solid #d7dcf0;
    border-radius: 8px;
    font-size: 14px;
    outline: none;
    transition: border-color 0.2s ease;
}
.pg-jump-input:focus {
    border-color: #667eea;
}
/* 去掉 number 输入框的上下箭头，界面更干净 */
.pg-jump-input::-webkit-outer-spin-button,
.pg-jump-input::-webkit-inner-spin-button {
    -webkit-appearance: none;
    margin: 0;
}
.pg-jump-input {
    -moz-appearance: textfield;
    appearance: textfield;
}
.pg-jump-btn {
    height: 32px;
    padding: 0 14px;
    border: none;
    border-radius: 8px;
    background: linear-gradient(135deg, #667eea, #764ba2 55%, #ff5f6d);
    color: #fff;
    font-size: 13px;
    cursor: pointer;
    box-shadow: 0 6px 14px -6px rgba(102, 126, 234, .6);
    transition: filter 0.15s ease, transform 0.2s cubic-bezier(.2, .8, .2, 1);
}
.pg-jump-btn:hover {
    filter: brightness(1.08);
    transform: translateY(-1px);
}

@media (prefers-reduced-motion: reduce) {
    .pg-num.active { animation: none; }
}
</style>
