/**
 * 业务接口按模块聚合的唯一出口。
 *
 * 页面里统一 `import { apiXxx } from '@/net/api'`，
 * 不要把 `/api/...` 字符串散落进组件，也不要直接 import `net/index.js` 的 get/post。
 */
export * from './auth'
export * from './user'
export * from './forum'
export * from './notification'
export * from './admin'
export * from './campus'
export * from './image'
