import {get, post} from '@/net'

/**
 * 管理端接口：帖子、分类、用户、论坛公告。
 *
 * 全部前缀 `/api/admin/**`，由后端 SecurityConfiguration 校验 ROLE_admin；
 * 前端路由守卫只是「把入口藏起来」，不是安全边界。
 *
 * 这四项共用一段约定：URL 里的 `tid` 是帖子 id，但 body 字段名各家不同 ——
 * 删帖是 `{id}`、置顶/锁定/屏蔽是 `{tid, status}`、改分类是 `{tid, type}`，
 * 容易写错又不会报语法错（后端只会说参数缺失），改动时对着 AGENTS.md 第 5 节的表核一遍。
 * 另外这里的 status 一律是 boolean（true/false），和校园服务通知接口的 `top` 用 1/0 不一样。
 */

// ==================== 帖子管理 ====================

/** 全部帖子（含被屏蔽的，作者不匿名）；keyword 匹配标题 */
export const apiAdminTopicList = (page, size, keyword, success, failure) => {
    // keyword 为空时整段不拼：后端会把空串当成「搜空串」而导致结果为空，所以要在前端就省掉这个键
    const query = keyword ? `&keyword=${encodeURIComponent(keyword)}` : ''
    // page/size 是数字，直接模板拼接；编码只作用在用户输入的 keyword 上
    return get(`/api/admin/forum/list?page=${page}&size=${size}${query}`, success, failure)
}

/** 删帖（彻底删，级联评论与互动） */
export const apiAdminTopicDelete = (tid, success, failure) =>
    // 注意字段名是 id 而不是 tid：这是唯一一个用 {id} 的帖子管理接口
    post('/api/admin/forum/delete', {id: tid}, success, failure)

/** 置顶：body 是 {tid, status: true|false}（注意和通知接口的 {id, top} 不一样） */
export const apiAdminTopicTop = (tid, status, success, failure) =>
    // 置顶/取消共用一条接口，前端必须传明确布尔值（传 undefined 会被 JSON 序列化丢掉 → 后端报参数缺失）
    post('/api/admin/forum/top', {tid, status}, success, failure)

/** 锁定：锁定后作者也不能编辑、任何人不许评论 */
export const apiAdminTopicLocked = (tid, status, success, failure) =>
    // 锁定不影响列表可见性，只是禁止编辑与评论；解锁也用同一条接口传 false
    post('/api/admin/forum/locked', {tid, status}, success, failure)

/** 屏蔽：普通列表/收藏/置顶都排除它，详情对非作者返回「帖子不存在」 */
export const apiAdminTopicInvisible = (tid, status, success, failure) =>
    // 屏蔽是「软隐藏」而不是删除：数据仍在，管理员列表里照旧看得到，可随时取消
    post('/api/admin/forum/invisible', {tid, status}, success, failure)

/** 改分类（会清 topic:preview: 缓存） */
export const apiAdminTopicChangeType = (tid, type, success, failure) =>
    // 缓存清理在后端做；前端改完要重新拉列表，不能只改本地那条数据的 type
    post('/api/admin/forum/change-type', {tid, type}, success, failure)

// ==================== 分类管理 ====================

/** 新建分类：code 创建后不可改，anonymous 决定该分类下帖子是否匿名 */
export const apiAdminTypeCreate = (data, success, failure) =>
    // data 含 {code, name, desc, color, anonymous}；code 是给前端做路由筛选用的稳定标识
    post('/api/admin/forum/type/create', data, success, failure)

/** 修改分类（code 不可改；颜色/名称/匿名开关可改） */
export const apiAdminTypeUpdate = (data, success, failure) =>
    // 必须带 id；即使传了 code 后端也会忽略（改 code 会让历史 URL 与 meta 配置全部失效）
    post('/api/admin/forum/type/update', data, success, failure)

/** 删除分类：分类下还有帖子时后端会拒绝 */
export const apiAdminTypeDelete = (id, success, failure) =>
    // 拒绝是业务校验（返回 400 带原因），不是数据库外键报错，前端把 message 弹出来即可
    post('/api/admin/forum/type/delete', {id}, success, failure)

// ==================== 用户管理 ====================

/** 用户列表：keyword 匹配用户名或邮箱 */
export const apiAdminUserList = (page, size, keyword, success, failure) => {
    // 与帖子列表同样处理：空 keyword 不拼进 URL，避免「搜空串」把结果筛没
    const query = keyword ? `&keyword=${encodeURIComponent(keyword)}` : ''
    // 返回含 mute / banned / role，前端三个开关直接绑这几个字段
    return get(`/api/admin/user/list?page=${page}&size=${size}${query}`, success, failure)
}

/** 改角色/禁言/封禁；不能封禁或降级当前登录的管理员自己 */
export const apiAdminUserSave = (data, success, failure) =>
    // data 是 {id, role, mute, banned} 的完整快照（不是增量）：漏传的字段会被当成 false/null 写库
    post('/api/admin/user/save', data, success, failure)

/** 管理员直接重置密码（6–20 位），不需要原密码 */
export const apiAdminUserPassword = (id, newPassword, success, failure) =>
    // 明文密码只在这一次请求体里出现，前端不缓存；长度校验由后端做，前端只做提示
    post('/api/admin/user/change-password', {id, newPassword}, success, failure)

// ==================== 论坛公告 ====================

/** 读公告（单行配置 id=1） */
export const apiAdminAnnouncement = (success, failure) =>
    // 管理端读接口比用户端多返回 updateTime 之外的原始字段，用于编辑回填
    get('/api/admin/forum/announcement', success, failure)

/** 存公告：{title(≤50), content(HTML)}；content 判空按纯文本，空标签会被拒 */
export const apiAdminAnnouncementSave = (data, success, failure) =>
    // 后端 saveOrUpdate 固定写 id=1，所以这里不需要传 id；判空按纯文本（<p> </p> 算空）
    post('/api/admin/forum/announcement', data, success, failure)
