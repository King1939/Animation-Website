import {createRouter, createWebHistory} from 'vue-router'
import {currentRefreshToken, currentToken} from '../store/user'
import {withVfsComponent} from '../ai/runtimeLoader'
import MainLayout from '../layout/MainLayout.vue'
import LoginView from '../views/LoginView.vue'
import RegisterView from '../views/RegisterView.vue'
import HomeView from '../views/HomeView.vue'
import DetailView from '../views/DetailView.vue'
import MyCollectionView from '../views/MyCollectionView.vue'
import PlayHistoryView from '../views/PlayHistoryView.vue'
import RecommendView from '../views/RecommendView.vue'
import CatalogView from '../views/CatalogView.vue'
import ProfileView from '../views/ProfileView.vue'
import ChatView from '../views/ChatView.vue'
import WatchView from '../views/WatchView.vue'

/**
 * 路由组件统一用 withVfsComponent 包装：
 *   - 该组件（或它的子组件）在浏览器缓存里没有定制 → 直接渲染 Vite 预编译组件，零编译开销；
 *   - 有定制 → 浏览器端编译缓存源码并渲染，Save / 撤销 / 回滚后自动热替换。
 * meta.vfsView 让 AI 助手知道「当前页面」对应哪个源文件。
 */
const vfs = (path, component) => withVfsComponent(path, component)

const router = createRouter({
    history: createWebHistory(),
    routes: [
        {
            path: '/login',
            name: 'login',
            component: vfs('/src/views/LoginView.vue', LoginView),
            meta: {title: '登录', vfsView: '/src/views/LoginView.vue'}
        },
        {
            path: '/register',
            name: 'register',
            component: vfs('/src/views/RegisterView.vue', RegisterView),
            meta: {title: '注册', vfsView: '/src/views/RegisterView.vue'}
        },
        // 观看页：全屏单页（不带侧边栏），由详情页「立即观看」在新标签页打开
        {
            path: '/watch/:id',
            name: 'watch',
            component: vfs('/src/views/WatchView.vue', WatchView),
            props: true,
            meta: {requiresAuth: true, title: '观看', vfsView: '/src/views/WatchView.vue'}
        },
        {
            path: '/',
            component: vfs('/src/layout/MainLayout.vue', MainLayout),
            meta: {requiresAuth: true, title: '首页'},
            children: [
                {
                    path: '',
                    name: 'home',
                    component: vfs('/src/views/HomeView.vue', HomeView),
                    meta: {title: '首页', vfsView: '/src/views/HomeView.vue'}
                },
                {
                    path: 'catalog',
                    name: 'catalog',
                    component: vfs('/src/views/CatalogView.vue', CatalogView),
                    meta: {title: '番剧库', vfsView: '/src/views/CatalogView.vue'}
                },
                {
                    path: 'anime/:id',
                    name: 'anime-detail',
                    component: vfs('/src/views/DetailView.vue', DetailView),
                    props: true,
                    meta: {title: '番剧详情', vfsView: '/src/views/DetailView.vue'}
                },
                {
                    path: 'collection',
                    name: 'collection',
                    component: vfs('/src/views/MyCollectionView.vue', MyCollectionView),
                    meta: {title: '我的收藏', vfsView: '/src/views/MyCollectionView.vue'}
                },
                // 猜你喜欢：侧边栏入口，按追番/播放历史实时推荐
                {
                    path: 'recommend',
                    name: 'recommend',
                    component: vfs('/src/views/RecommendView.vue', RecommendView),
                    meta: {title: '猜你喜欢', vfsView: '/src/views/RecommendView.vue'}
                },
                // 播放记录：侧边栏入口，点条目在新标签页续播
                {
                    path: 'history',
                    name: 'history',
                    component: vfs('/src/views/PlayHistoryView.vue', PlayHistoryView),
                    meta: {title: '播放记录', vfsView: '/src/views/PlayHistoryView.vue'}
                },
                {
                    path: 'profile',
                    name: 'profile',
                    component: vfs('/src/views/ProfileView.vue', ProfileView),
                    meta: {title: '个人中心', vfsView: '/src/views/ProfileView.vue'}
                },
                // 私信聊天页：铃铛里点「私信」/点会话条目时在浏览器新标签页打开
                {
                    path: 'chat/:peer',
                    name: 'chat',
                    component: vfs('/src/views/ChatView.vue', ChatView),
                    props: true,
                    meta: {title: '私信', vfsView: '/src/views/ChatView.vue'}
                }
            ]
        }
    ]
})

// 全局守卫：本地连凭证都没有时直接回登录页
// access 过期但 refresh 还在的，放行——request() 拿到 401 会自动续期再重放
router.beforeEach((to) => {
    if (to.matched.some(r => r.meta.requiresAuth) && !currentToken() && !currentRefreshToken()) {
        return '/login'
    }
})

export default router
