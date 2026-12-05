import { fileURLToPath, URL } from 'node:url'

import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'

/**
 * Vite 构建 / 开发服务器配置。
 * <p>三块职责：① 让 Element Plus 的组件与 API 在用到时自动按需引入（不用手写一堆 import）；
 * ② 定义路径别名；③ 开发期把成绩服务的请求代理到 FastAPI，避免浏览器跨域。
 * 坑：proxy 只在 dev server 生效，打包后的静态产物需要由网关（或同源部署）来转发 /grade。
 */
// https://vitejs.dev/config/
export default defineConfig({
  // 插件列表：vue 单文件组件支持 + Element Plus 的自动引入（两个插件分工不同，都不可省）
  plugins: [
    // 编译 .vue 文件；关掉它则所有 SFC 都无法解析
    vue(),
    // 自动 import 组合式 API 与 Element Plus 的 ElMessage 等：省手写 import，但仅限已注册的解析器
    AutoImport({
      // 只挂 Element Plus 的解析器：让它认识 ElMessage/ElMessageBox 这类函数式 API
      resolvers: [ElementPlusResolver()],
    }),
    // 自动注册模板里用到的组件（如 <el-button>）：省去 components 全局注册，也利于按需打包
    Components({
      // 与上面同源；两者分开配置是官方推荐写法，缺一个就会出现「模板里能用但 JS 里未定义」的怪象
      resolvers: [ElementPlusResolver()],
    }),
  ],
  // 模块解析配置：主要是给 '@/xxx' 这种写法落地到 src 目录
  resolve: {
    // 别名表：'@' → 项目内 src 的绝对路径
    alias: {
      // import.meta.url 是当前配置文件自身的 URL，用它拼出 ./src 才能得到绝对路径（相对路径在打包时会错）
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  // 开发服务器：只在 pnpm dev 时生效，不影响生产构建
  server: {
    // 代理表：把匹配前缀的请求转发给后端，浏览器视角仍是同源，因此不会有 CORS 预检
    proxy: {
      // 成绩查询是独立的 FastAPI 服务，走代理避免跨域，也不污染论坛的 axios baseURL
      '/grade': {
        // 目标服务地址：FastAPI 默认监听 8000，路径前缀 /grade 会原样保留着转发过去
        target: 'http://127.0.0.1:8000',
        // 改写 Host 头为目标地址：某些后端按 Host 做校验或路由，不改容易 403
        changeOrigin: true
      }
    }
  },
  // 生产构建配置：这里只做手工分包，控制首屏体积
  build: {
    // 透传给 Rollup 的选项
    rollupOptions: {
      // 输出产物相关
      output: {
        // 手工分包：把体量最大、更新最不频繁的两个依赖单独拆出，利用浏览器长缓存
        manualChunks: {
          // 框架三件套同属一类，版本一起变，放同一个 chunk 才不会互相失效
          vue: ['vue', 'vue-router', 'pinia'],
          // UI 库单独一包：它比业务代码稳定，单独缓存能显著降低发版后的下载量
          element: ['element-plus', '@element-plus/icons-vue']
        }
      }
    }
  }
})
