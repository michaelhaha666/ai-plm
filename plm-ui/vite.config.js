import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 后端地址可通过 PLM_API_TARGET 覆盖（默认本机 18082）。
// 之所以一律走 Vite 代理而不是在前端写死 baseURL：
// 同源请求才不会触发 CORS 预检，本地和生产用同一份前端代码。
//
// ★ 本机注意：18082 常被**生产栈容器**（ai-plm-web-1）占着，而容器库是旧的（V1_64）。
//   不设 PLM_API_TARGET 直接 `npm run dev`，页面打的就是容器 —— 新表相关页面会报
//   "系统内部错误"、列表空，看着像功能坏了（docs/20 坑 161）。开发时固定指开发后端：
//     PLM_API_TARGET=http://127.0.0.1:118082 npm run dev
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    // ★ host 必须显式写。不写时 Vite 可能只绑到 [::1]（IPv6 loopback），
    //   此时 curl http://127.0.0.1:5173 返回 000，而 netstat 里明明有
    //   "TCP [::1]:5173 LISTENING" —— 进程活着、页面打不开。
    //   写死 127.0.0.1 让"能不能访问"这件事不再取决于解析顺序。
    host: '127.0.0.1',
    // 4210：5173 是 Vite 默认端口，本机常被别的前端项目占用（2026-10-16 用户要求改）
    port: 4210,
    // strictPort：端口被占时直接报错退出，而不是悄悄换到下一个端口。
    // 换端口不会报错，只会让"我明明开了 4210"变成一句错话。
    strictPort: true,
    proxy: {
      '/api': {
        target: process.env.PLM_API_TARGET || 'http://127.0.0.1:18082',
        changeOrigin: true
      }
    }
  }
})
