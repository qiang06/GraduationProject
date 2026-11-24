/**
 * 论坛相关接口（列表、详情、发帖、评论、互动、天气、公告）。
 *
 * 全部是薄封装：参数拼进 query / body，成功失败回调原样透传，
 * 不做任何数据加工（`code=401` 的统一处理在 `net/index.js` 里）。
 */
import {get, post} from '@/net'

/** 分类列表（含「全部」以外的真实分类，类型 id 用于筛选与发帖） */
export const apiForumTypes = (success, failure) =>
    get('/api/forum/types', success, failure)

/** 帖子分页列表，params 是已拼好的查询串（page/size/type/typeCode/keyword） */
export const apiForumList = (params, success, failure) =>
    get(`/api/forum/list?${params}`, success, failure)

/** 帖子详情（作者信息已按隐私开关过滤，匿名帖对非作者隐藏 uid） */
export const apiForumDetail = (id, success, failure) =>
    get(`/api/forum/detail?id=${id}`, success, failure)

/** 发帖：正文经后端 ContentSanitizer 白名单过滤 */
export const apiForumCreate = (data, success, failure) =>
    post('/api/forum/create', data, success, failure)

/** 编辑帖子：仅作者（且帖子未锁定时）可改 */
export const apiForumUpdate = (data, success, failure) =>
    post('/api/forum/update', data, success, failure)

/** 删帖：级联清评论与点赞/收藏 */
export const apiForumDelete = (id, success, failure) =>
    post('/api/forum/delete', {id}, success, failure)

/** 失物招领的「已找回」状态切换：status ∈ open | resolved */
export const apiForumStatus = (id, status, success, failure) =>
    post('/api/forum/status', {id, status}, success, failure)

/** 发表评论/回复：content 是 HTML，quote 是直接父评论 id */
export const apiForumCommentCreate = (data, success, failure) =>
    post('/api/forum/comment', data, success, failure)

/**
 * 顶层评论分页，返回多级 replies 树。
 * 注意返回的 total 是顶层数（分页用），allTotal 才是含所有回复的总数。
 */
export const apiForumComments = (tid, page, success, failure) =>
    get(`/api/forum/comments?tid=${tid}&page=${page}`, success, failure)

/** 删评论：评论作者或楼主可删，删父评论会删整棵子树 */
export const apiForumCommentDelete = (id, success, failure) =>
    post('/api/forum/comment-delete', {id}, success, failure)

/** 取点赞/收藏计数与当前用户的状态 */
export const apiForumInteraction = (tid, success, failure) =>
    get(`/api/forum/interaction?tid=${tid}`, success, failure)

/** 切换点赞（已赞则取消），返回最新状态快照 */
export const apiForumLike = (tid, success, failure) =>
    post('/api/forum/interaction/like', {id: tid}, success, failure)

/** 切换收藏（已收藏则取消），返回最新状态快照 */
export const apiForumCollect = (tid, success, failure) =>
    post('/api/forum/interaction/collect', {id: tid}, success, failure)

/** 按经纬度取天气（浏览器定位常被墙，所以只作兜底） */
export const apiForumWeather = (longitude, latitude, success, failure, error) =>
    get(`/api/forum/weather?longitude=${longitude}&latitude=${latitude}`, success, failure, error)

/** 按和风城市 id 取天气（手动切换城市时用，id 存在 localStorage） */
export const apiForumWeatherCity = (id, success, failure, error) =>
    get(`/api/forum/weather/city?id=${encodeURIComponent(id)}`, success, failure, error)

/** 城市检索（中文/拼音都行），最多返回 10 条 */
export const apiForumCitySearch = (keyword, success, failure, error) =>
    get(`/api/forum/weather/search?keyword=${encodeURIComponent(keyword)}`, success, failure, error)

/** 取调用方公网 IP（首页展示用） */
export const apiForumIp = (success, failure, error) =>
    get('/api/ip', success, failure, error)

/** 我的收藏（按收藏时间倒序） */
export const apiForumCollects = (success, failure) =>
    get('/api/forum/collects', success, failure)

/** 置顶帖子，最多 10 条 */
export const apiForumTopTopics = (success, failure) =>
    get('/api/forum/top', success, failure)

/** 论坛公告：单行配置，正文是 sanitize 后的 HTML，前端用 v-html 渲染 */
export const apiForumAnnouncement = (success, failure) =>
    get('/api/forum/announcement', success, failure)
