<script setup>
import {useRoute} from 'vue-router'

const route = useRoute()
const props = defineProps({
    active: {type: String, default: 'home'}
})

const items = [
    {key: 'home', icon: '🏠', label: '首页', routeName: 'home', link: null},
    {key: 'anime', icon: '📺', label: '番剧目录', routeName: 'catalog', link: null},
    {key: 'collection', icon: '⭐', label: '我的追番', routeName: 'collection', link: null},
    {key: 'history', icon: '🕘', label: '播放记录', routeName: 'history', link: null}
]

// 动态高亮：根据当前路由名确定 active key
function isActive(key) {
    if (key === 'home') return route.name === 'home'
    if (key === 'collection') return route.name === 'collection'
    if (key === 'history') return route.name === 'history'
    if (key === 'anime') return route.name === 'catalog' || route.name === 'anime-detail'
    return key === props.active
}
</script>

<template>
  <aside class="side-bar">
    <ul>
      <li v-for="item in items" :key="item.key" :class="{active: isActive(item.key)}">
        <router-link v-if="item.routeName" :to="{name: item.routeName}">{{ item.icon }} {{ item.label }}</router-link>
        <a v-else :href="item.link">{{ item.icon }} {{ item.label }}</a>
      </li>
    </ul>
  </aside>
</template>
