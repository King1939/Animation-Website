import {createApp} from 'vue'
import App from './App.vue'
import router from './router'
import './styles/layout.css'
import './styles/fx.css'
import {initVfsStyles} from './ai/runtimeLoader'
import {syncScope} from './ai/vfs'
import {loadModelConfig} from './ai/llmClient'

/**
 * 启动顺序有讲究：
 * 1. 先把浏览器缓存里的全局 CSS 覆盖挂到 head，避免首屏闪一下默认样式；
 * 2. 载入模型配置（只读 localStorage）；
 * 3. 建路由 —— 路由组件被 withVfsComponent 包过，有缓存覆盖时会自动走浏览器端编译；
 * 4. 每次路由切换后同步「缓存命名空间」：不同登录账号各用各的源码缓存。
 */
initVfsStyles()
loadModelConfig()

const app = createApp(App).use(router)

router.afterEach(() => {
    syncScope()
})

app.mount('#app')
