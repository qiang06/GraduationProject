/**
 * 应用入口（main.js）。
 *
 * 组装顺序：createApp(App) → 注册 Pinia（store 依赖它）→ 注册路由 → mount('#app')。
 * 另外在这里做两件全局的事：
 *   1. 设置 axios.defaults.baseURL（VITE_API_BASE_URL，缺省 http://localhost:8080）——
 *      store/index.js 拼头像地址、net/api/image.js 拼图片地址都依赖这个值；
 *   2. 手动引入 Element Plus 的 el-overlay / el-message / el-message-box 三份样式与暗色变量
 *      （组件样式由 unplugin-vue-components 自动注入，但 ElMessage / ElMessageBox 是 JS 直接调用）。
 */
import { createApp } from 'vue'
import App from './App.vue'
import router from "@/router/index.js";
import axios from "axios";
// Element Plus 组件样式由 unplugin-vue-components 按模板用法自动注入，
// 但 ElMessage / ElMessageBox 是 JS 里直接调用（不经过模板 / 自动导入），
// 必须手动引入它们的样式，否则弹窗会渲染在文档流左上角且没有边框、宽度等样式。
import 'element-plus/theme-chalk/el-overlay.css'
import 'element-plus/theme-chalk/el-message.css'
import 'element-plus/theme-chalk/el-message-box.css'
// 暗色主题变量（配合 App.vue 里给 <html> 加的 .dark）
import  'element-plus/theme-chalk/dark/css-vars.css'
// 在线图书馆「档案册」风格基座：--arc-* 令牌 + .arc-* 基类（见 docs/library-redesign）
import '@/assets/styles/archive.css'
import { createPinia} from "pinia";

// 后端地址：优先读 .env 的 VITE_API_BASE_URL，缺省连本机 8080。
// 注意 store/index.js 拼头像、image.js 拼图片 URL 都依赖这个值，必须在使用前设置。
axios.defaults.baseURL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080'

const app = createApp(App)

// 顺序无关，但 Pinia 必须先于任何 useStore() 调用
app.use(createPinia())
app.use(router)


app.mount('#app')
