/**
 * 业务接口按模块聚合的唯一出口。
 *
 * 页面里统一 `import { apiXxx } from '@/net/api'`，
 * 不要把 `/api/...` 字符串散落进组件，也不要直接 import `net/index.js` 的 get/post。
 *
 * 为什么用 `export *` 而不是逐个具名导出：函数名本身已经带 api 前缀且按模块前缀区分
 * （apiAdminXxx / apiCampusXxx / apiForumXxx），重名风险极低；逐个列举反而容易漏，
 * 新增接口时还得回来改两处。代价是重名时后导出的会静默覆盖前面的，
 * 所以新增模块前先确认导出名没有和已有模块撞车。
 * 注意这里只做聚合，不含任何运行时逻辑 —— 引入它是零副作用，打包时能被摇树裁掉未用到的模块。
 */
export * from './auth'
export * from './user'
export * from './forum'
export * from './notification'
export * from './admin'
export * from './campus'
export * from './image'
