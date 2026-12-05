/**
 * 站内消息接口：列表、未读数、标记已读。
 *
 * 后端只按当前 token 的 uid 过滤，所以不需要传用户参数。
 */
/*
 * 模块补充说明：本文件是 src/net/api 分层里「通知」这一块的薄封装，
 * 只负责把 HTTP 细节（路径、query 拼串、body 结构）固定下来；
 * 业务语义（红点何时刷新、已读后要不要重新拉列表）留在 NotificationView 里。
 * 统一走 @/net 的 get / post，token 注入、code 不等于 200 的 toast、401 自动登出都由基座处理，
 * 组件里只写 success / failure 两个回调，避免各页面各写一遍 axios。
 * 已知边界：这几个接口都只能看自己的消息，后端不接受 uid 参数；
 * 若将来要做「管理员查看他人消息」，必须另开受 ROLE_admin 保护的接口，不能在这里加可选 uid。
 */
import {get, post} from '@/net'

/** 分页消息列表，时间倒序；size 上限 50（后端 @Max 校验） */
// page 从 1 开始（与后端 MyBatis-Plus 的 Page 一致）；size 超 50 会被后端参数校验直接 400，这里不钳制
export const apiNotificationList = (page, size, success, failure) =>
    // 模板串直接拼 query：只有两个数字入参，没有需要 encodeURIComponent 的用户输入
    get(`/api/notification/list?page=${page}&size=${size}`, success, failure)

/** 未读数，返回 {"count": n}，用于铃铛红点 */
// 只返回一个聚合计数、不带消息明细，所以允许进页面就调、必要时高频轮询，开销极小
export const apiNotificationUnread = (success, failure) =>
    // 路径里不带任何参数：后端用 token 解出的 uid 作为唯一条件，天然不可能统计到别人的未读
    get('/api/notification/unread', success, failure)

/** 标记单条已读 */
// 语义幂等：重复标记同一条已读不会报错，前端不必先判断当前状态再决定是否发请求
export const apiNotificationRead = (id, success, failure) =>
    // body 用对象包一层 {id}：后端用 VO 接收，直接传裸数字会在反序列化阶段失败
    post('/api/notification/read', {id}, success, failure)

/** 一键全部已读（只影响自己的未读） */
// 把所有未读一次性置为已读；后端 WHERE 条件带 uid，不会波及他人消息
export const apiNotificationReadAll = (success, failure) =>
    // 该接口虽为 POST 但无业务参数，仍要传空对象占位，否则 axios 不会带请求体与 Content-Type
    post('/api/notification/read-all', {}, success, failure)
