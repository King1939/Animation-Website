<script setup>
import AiAssistantWidget from './ai/ui/AiAssistantWidget.vue'
</script>

<template>
  <router-view/>
  <!-- AI 助手独立挂在最顶层：页面被缓存代码改坏时，依然点得开、回滚得掉 -->
  <AiAssistantWidget/>
</template>
