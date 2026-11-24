import {get, post} from '@/net'

/** 把参数对象拼成 query string（自动跳过 undefined，比手拼安全） */
const query = (params) => new URLSearchParams(params).toString()

// 用户端

/** 教务通知列表（置顶优先，返回摘要而非全文） */
export const apiCampusNotices = (params, success, failure) =>
    get(`/api/campus/notices?${query(params)}`, success, failure)

/** 通知详情，正文是 sanitize 后的 HTML */
export const apiCampusNoticeDetail = (id, success, failure) =>
    get(`/api/campus/notices/${id}`, success, failure)

/** 我的课程表（个人数据，只有本人能增删改） */
export const apiCampusCourses = (success, failure) =>
    get('/api/campus/courses', success, failure)

/** 新增/修改自己的课程：id 为空是新增 */
export const apiCampusCourseSave = (data, success, failure) =>
    post('/api/campus/courses/save', data, success, failure)

/** 删除自己的课程（后端校验归属） */
export const apiCampusCourseDelete = (id, success, failure) =>
    post('/api/campus/courses/delete', {id}, success, failure)

/** 图书馆资源列表 */
export const apiCampusLibrary = (params, success, failure) =>
    get(`/api/campus/library?${query(params)}`, success, failure)

/** 资源详情，带当前用户的阅读进度（page/totalPages/percent） */
export const apiCampusLibraryDetail = (id, success, failure) =>
    get(`/api/campus/library/${id}`, success, failure)

// 最近一次阅读（列表页「继续阅读」），没有记录时 data 为 null
export const apiCampusLibraryContinue = (success, failure) =>
    get('/api/campus/library/continue-reading', success, failure)

/** 上报阅读进度：{rid, page, totalPages}，percent 由服务端算，(uid,rid) upsert */
export const apiCampusLibraryProgress = (data, success, failure) =>
    post('/api/campus/library/progress', data, success, failure)

// 管理端

/** 管理端通知列表（带全文，用于编辑回填） */
export const apiAdminCampusNotices = (params, success, failure) =>
    get(`/api/admin/campus/notices?${query(params)}`, success, failure)

/** 新增/编辑通知：id 为空是新增 */
export const apiAdminCampusNoticeSave = (data, success, failure) =>
    post('/api/admin/campus/notices/save', data, success, failure)

/** 删除通知 */
export const apiAdminCampusNoticeDelete = (id, success, failure) =>
    post('/api/admin/campus/notices/delete', {id}, success, failure)

/** 通知置顶/取消置顶 */
export const apiAdminCampusNoticeTop = (id, top, success, failure) =>
    post('/api/admin/campus/notices/top', {id, top}, success, failure)

/** 全部用户的课程（只读），支持 keyword / uid 过滤 */
export const apiAdminCampusCourses = (params, success, failure) =>
    get(`/api/admin/campus/courses?${query(params)}`, success, failure)

/** 管理员删除课程（不做归属校验） */
export const apiAdminCampusCourseDelete = (id, success, failure) =>
    post('/api/admin/campus/courses/delete', {id}, success, failure)

/** 管理端图书馆资源列表 */
export const apiAdminCampusLibrary = (params, success, failure) =>
    get(`/api/admin/campus/library?${query(params)}`, success, failure)

/** 保存资源：fileUrl/fileSize/fileType 来自上传接口的返回 */
export const apiAdminCampusLibrarySave = (data, success, failure) =>
    post('/api/admin/campus/library/save', data, success, failure)

/** 删除资源：同时删 MinIO 文件与所有用户的阅读进度 */
export const apiAdminCampusLibraryDelete = (id, success, failure) =>
    post('/api/admin/campus/library/delete', {id}, success, failure)
