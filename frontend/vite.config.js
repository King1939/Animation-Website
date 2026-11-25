import {defineConfig} from 'vite'
import vue from '@vitejs/plugin-vue'

// 开发模式：Vite(5173) 把后端接口代理到 Spring Boot(8080)，避免跨域
// /ws 是评论回复通知的 WebSocket 端点，需开启 ws 代理（同端口转发握手）
export default defineConfig({
    plugins: [vue()],
    // @vue/compiler-sfc 的浏览器构建里有 process.env.NODE_ENV 分支，
    // 浏览器没有 process，交给 Vite 在编译期替换掉
    define: {
        'process.env.NODE_ENV': JSON.stringify(process.env.NODE_ENV || 'production')
    },
    server: {
        port: 5173,
        // 固定监听 IPv4：某些环境 localhost 只解析到 ::1，端到端脚本用 127.0.0.1 会连不上
        host: '127.0.0.1',
        proxy: {
            '/user': {target: 'http://localhost:8080', changeOrigin: true},
            '/api': {target: 'http://localhost:8080', changeOrigin: true},
            '/ws': {target: 'ws://localhost:8080', ws: true}
        }
    },
    // 预览生产构建时同样转发后端接口，便于本地验证打包产物
    preview: {
        port: 4173,
        proxy: {
            '/user': {target: 'http://localhost:8080', changeOrigin: true},
            '/api': {target: 'http://localhost:8080', changeOrigin: true},
            '/ws': {target: 'ws://localhost:8080', ws: true}
        }
    }
})
