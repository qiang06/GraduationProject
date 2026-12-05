/**
 * 校园服务接口（net/api/campus.js）：教务通知 / 我的课程表 / 在线图书馆，外加它们的管理端版本。
 *
 * 全部数据由管理员在 /admin/campus 本地维护，学校没有开放教务/图书馆接口，
 * 所以这里没有「同步学校」之类的调用，论文里必须写清「非实时对接」（AGENTS.md 坑 23）。
 *
 * 命名约定：`apiCampusXxx` 是用户端（都要求登录，只能动自己的数据），
 * `apiAdminXxx` 是管理端（后端 /api/admin/** 校验 ROLE_admin）。
 * 两类函数签名统一是 (参数…, success, failure)，回调由 net/index.js 的 get/post 调用，
 * 这一层只负责拼 URL 与 body，不做任何业务校验。
 */
import {get, post} from '@/net'

/** 把参数对象拼成 query string（自动跳过 undefined，比手拼安全） */
const query = (params) => new URLSearchParams(params).toString()

// 用户端

/** 教务通知列表（置顶优先，返回摘要而非全文） */
export const apiCampusNotices = (params, success, failure) =>
    // params 支持 page / size / category / keyword；undefined 的键会被 URLSearchParams 丢掉，
    // 所以「不筛选」直接传空对象即可，不需要调用方自己判断哪些键该省
    get(`/api/campus/notices?${query(params)}`, success, failure)

/** 通知详情，正文是 sanitize 后的 HTML */
export const apiCampusNoticeDetail = (id, success, failure) =>
    // id 直接拼进路径（来自路由参数，后端按主键查，查不到返回 400「通知不存在」）
    get(`/api/campus/notices/${id}`, success, failure)

/** 我的课程表（个人数据，只有本人能增删改） */
export const apiCampusCourses = (success, failure) =>
    // 不带任何参数：用户身份由 JWT 决定，前端无法也不能查别人的课表
    get('/api/campus/courses', success, failure)

/** 新增/修改自己的课程：id 为空是新增 */
export const apiCampusCourseSave = (data, success, failure) =>
    // 同一个接口兼顾新增与编辑：data.id 有没有值决定后端走 INSERT 还是 UPDATE
    post('/api/campus/courses/save', data, success, failure)

/** 删除自己的课程（后端校验归属） */
export const apiCampusCourseDelete = (id, success, failure) =>
    // body 用 {id} 而不是路径参数：和上面 save 的信封风格保持一致，也便于以后支持批量删
    post('/api/campus/courses/delete', {id}, success, failure)

/** 图书馆资源列表 */
export const apiCampusLibrary = (params, success, failure) =>
    // 与通知列表同构：page/size/category/keyword，返回的是书目摘要（不含 fileUrl）
    get(`/api/campus/library?${query(params)}`, success, failure)

/** 资源详情，带当前用户的阅读进度（page/totalPages/percent） */
export const apiCampusLibraryDetail = (id, success, failure) =>
    // progress 因人而异，所以详情必须登录后取；未登录拿不到 code 也不能复用缓存
    get(`/api/campus/library/${id}`, success, failure)

// 最近一次阅读（列表页「继续阅读」），没有记录时 data 为 null
export const apiCampusLibraryContinue = (success, failure) =>
    // 这个接口的空结果是正常态（新用户没读过书），调用方要按 data === null 处理，不能当错误
    get('/api/campus/library/continue-reading', success, failure)

/** 上报阅读进度：{rid, page, totalPages}，percent 由服务端算，(uid,rid) upsert */
export const apiCampusLibraryProgress = (data, success, failure) =>
    // 前端只报原始页码，百分比交给后端算 —— 避免两处算法不一致导致进度条和文案打架
    post('/api/campus/library/progress', data, success, failure)

// 管理端

/** 管理端通知列表（带全文，用于编辑回填） */
export const apiAdminCampusNotices = (params, success, failure) =>
    // 与用户端列表的分页参数相同，区别是返回正文全文，供管理端弹出编辑框直接回填
    get(`/api/admin/campus/notices?${query(params)}`, success, failure)

/** 新增/编辑通知：id 为空是新增 */
export const apiAdminCampusNoticeSave = (data, success, failure) =>
    // data 含 {id?, title, category, content, top, publisher}；content 是富文本 HTML，后端再 sanitize
    post('/api/admin/campus/notices/save', data, success, failure)

/** 删除通知 */
export const apiAdminCampusNoticeDelete = (id, success, failure) =>
    // 物理删除，没有回收站；确认弹窗在前端做，接口本身不再二次确认
    post('/api/admin/campus/notices/delete', {id}, success, failure)

/** 通知置顶/取消置顶 */
export const apiAdminCampusNoticeTop = (id, top, success, failure) =>
    // top 用 1/0（不是布尔）：和 MyBatis-Plus 映射的 tinyint 字段保持一致，省一次隐式转换
    post('/api/admin/campus/notices/top', {id, top}, success, failure)

/** 全部用户的课程（只读），支持 keyword / uid 过滤 */
export const apiAdminCampusCourses = (params, success, failure) =>
    // 管理端只「看」和「删」，没有编辑入口：课程是个人数据，改内容属于用户自己的事
    get(`/api/admin/campus/courses?${query(params)}`, success, failure)

/** 管理员删除课程（不做归属校验） */
export const apiAdminCampusCourseDelete = (id, success, failure) =>
    // 与用户端删除是两条路径：这里后端不校验归属，所以要确保只有 /admin 页面能调到
    post('/api/admin/campus/courses/delete', {id}, success, failure)

/** 管理端图书馆资源列表 */
export const apiAdminCampusLibrary = (params, success, failure) =>
    // 返回全部书目（含 fileUrl / fileSize / fileType），用户端列表是看不到这些字段的
    get(`/api/admin/campus/library?${query(params)}`, success, failure)

/** 保存资源：fileUrl/fileSize/fileType 来自上传接口的返回 */
export const apiAdminCampusLibrarySave = (data, success, failure) =>
    // fileUrl 必须原样带回上传接口给的 {path,size,type}，不要在前端拼 /images 前缀 —— 阅读走的是文件流接口
    post('/api/admin/campus/library/save', data, success, failure)

/** 删除资源：同时删 MinIO 文件与所有用户的阅读进度 */
export const apiAdminCampusLibraryDelete = (id, success, failure) =>
    // 后端会连带清理 file_url 指向的对象和 db_library_progress，所以这个操作不可撤销
    post('/api/admin/campus/library/delete', {id}, success, failure)
