import {get, post} from '@/net'

/**
 * 管理端接口：帖子、分类、用户、论坛公告。
 *
 * 全部前缀 `/api/admin/**`，由后端 SecurityConfiguration 校验 ROLE_admin；
 * 前端路由守卫只是「把入口藏起来」，不是安全边界。
 */

// ==================== 帖子管理 ====================

/** 全部帖子（含被屏蔽的，作者不匿名）；keyword 匹配标题 */
export const apiAdminTopicList = (page, size, keyword, success, failure) => {
    const query = keyword ? `&keyword=${encodeURIComponent(keyword)}` : ''
    return get(`/api/admin/forum/list?page=${page}&size=${size}${query}`, success, failure)
}

/** 删帖（彻底删，级联评论与互动） */
export const apiAdminTopicDelete = (tid, success, failure) =>
    post('/api/admin/forum/delete', {id: tid}, success, failure)

/** 置顶：body 是 {tid, status: true|false}（注意和通知接口的 {id, top} 不一样） */
export const apiAdminTopicTop = (tid, status, success, failure) =>
    post('/api/admin/forum/top', {tid, status}, success, failure)

/** 锁定：锁定后作者也不能编辑、任何人不许评论 */
export const apiAdminTopicLocked = (tid, status, success, failure) =>
    post('/api/admin/forum/locked', {tid, status}, success, failure)

/** 屏蔽：普通列表/收藏/置顶都排除它，详情对非作者返回「帖子不存在」 */
export const apiAdminTopicInvisible = (tid, status, success, failure) =>
    post('/api/admin/forum/invisible', {tid, status}, success, failure)

/** 改分类（会清 topic:preview: 缓存） */
export const apiAdminTopicChangeType = (tid, type, success, failure) =>
    post('/api/admin/forum/change-type', {tid, type}, success, failure)

// ==================== 分类管理 ====================

/** 新建分类：code 创建后不可改，anonymous 决定该分类下帖子是否匿名 */
export const apiAdminTypeCreate = (data, success, failure) =>
    post('/api/admin/forum/type/create', data, success, failure)

/** 修改分类（code 不可改；颜色/名称/匿名开关可改） */
export const apiAdminTypeUpdate = (data, success, failure) =>
    post('/api/admin/forum/type/update', data, success, failure)

/** 删除分类：分类下还有帖子时后端会拒绝 */
export const apiAdminTypeDelete = (id, success, failure) =>
    post('/api/admin/forum/type/delete', {id}, success, failure)

// ==================== 用户管理 ====================

/** 用户列表：keyword 匹配用户名或邮箱 */
export const apiAdminUserList = (page, size, keyword, success, failure) => {
    const query = keyword ? `&keyword=${encodeURIComponent(keyword)}` : ''
    return get(`/api/admin/user/list?page=${page}&size=${size}${query}`, success, failure)
}

/** 改角色/禁言/封禁；不能封禁或降级当前登录的管理员自己 */
export const apiAdminUserSave = (data, success, failure) =>
    post('/api/admin/user/save', data, success, failure)

/** 管理员直接重置密码（6–20 位），不需要原密码 */
export const apiAdminUserPassword = (id, newPassword, success, failure) =>
    post('/api/admin/user/change-password', {id, newPassword}, success, failure)

// ==================== 论坛公告 ====================

/** 读公告（单行配置 id=1） */
export const apiAdminAnnouncement = (success, failure) =>
    get('/api/admin/forum/announcement', success, failure)

/** 存公告：{title(≤50), content(HTML)}；content 判空按纯文本，空标签会被拒 */
export const apiAdminAnnouncementSave = (data, success, failure) =>
    post('/api/admin/forum/announcement', data, success, failure)
