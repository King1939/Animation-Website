<script setup>
import {useRoute} from 'vue-router'

const route = useRoute()
const props = defineProps({
    active: {type: String, default: 'home'}
})

const items = [
    {key: 'home', icon: '🏠', label: '首页', routeName: 'home', link: null},
    {key: 'anime', icon: '📺', label: '番剧目录', routeName: 'catalog', link: null},
    {key: 'recommend', icon: '✨', label: '猜你喜欢', routeName: 'recommend', link: null},
    {key: 'collection', icon: '⭐', label: '我的追番', routeName: 'collection', link: null},
    {key: 'history', icon: '🕘', label: '播放记录', routeName: 'history', link: null}
]

// 动态高亮：根据当前路由名确定 active key
function isActive(key) {
    if (key === 'home') return route.name === 'home'
    if (key === 'recommend') return route.name === 'recommend'
    if (key === 'collection') return route.name === 'collection'
    if (key === 'history') return route.name === 'history'
    if (key === 'anime') return route.name === 'catalog' || route.name === 'anime-detail'
    return key === props.active
}
</script>

<template>
  <aside class="side-bar">
    <ul>
      <li v-for="(item, i) in items" :key="item.key" :class="{active: isActive(item.key)}">
        <router-link v-if="item.routeName" :to="{name: item.routeName}"
                     :style="{ '--d': (i * 60) + 'ms' }" class="nav-item">
          <span class="nav-ico">{{ item.icon }}</span>{{ item.label }}
        </router-link>
        <a v-else :href="item.link" :style="{ '--d': (i * 60) + 'ms' }" class="nav-item">
          <span class="nav-ico">{{ item.icon }}</span>{{ item.label }}
        </a>
      </li>
    </ul>

    <div class="side-foot">
      <b>✦ 二次元基地 ✦</b>
      追番 · 补番 · 吐槽
    </div>
  </aside>
</template>

<style scoped>
/* 菜单项依次滑入 */
.nav-item {
    animation: fx-rise .5s cubic-bezier(.2, .8, .2, 1) both;
    animation-delay: var(--d, 0ms);
}
.side-foot {
    animation: fx-rise .6s cubic-bezier(.2, .8, .2, 1) both;
    animation-delay: 280ms;
}
@media (prefers-reduced-motion: reduce) {
    .nav-item,
    .side-foot { animation: none; }
}
</style>
