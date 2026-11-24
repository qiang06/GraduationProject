/**
 * 站内消息接口：列表、未读数、标记已读。
 *
 * 后端只按当前 token 的 uid 过滤，所以不需要传用户参数。
 */
import {get, post} from '@/net'

/** 分页消息列表，时间倒序；size 上限 50（后端 @Max 校验） */
export const apiNotificationList = (page, size, success, failure) =>
    get(`/api/notification/list?page=${page}&size=${size}`, success, failure)

/** 未读数，返回 {"count": n}，用于铃铛红点 */
export const apiNotificationUnread = (success, failure) =>
    get('/api/notification/unread', success, failure)

/** 标记单条已读 */
export const apiNotificationRead = (id, success, failure) =>
    post('/api/notification/read', {id}, success, failure)

/** 一键全部已读（只影响自己的未读） */
export const apiNotificationReadAll = (success, failure) =>
    post('/api/notification/read-all', {}, success, failure)
