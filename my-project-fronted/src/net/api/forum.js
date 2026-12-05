/**
 * 论坛相关接口（列表、详情、发帖、评论、互动、天气、公告）。
 *
 * 全部是薄封装：参数拼进 query / body，成功失败回调原样透传，
 * 不做任何数据加工（`code=401` 的统一处理在 `net/index.js` 里）。
 *
 * 这一层唯一的「加工」就是 encodeURIComponent：只要参数会进 query 且可能含中文、
 * `&`、`+`、`#`（关键词、城市名、IP 查询不需要但城市检索必须），就必须编码，
 * 否则会被 URLSearchParams 之外的手拼串截断。另外注意这里的分页参数命名不统一：
 * 评论接口是 `page`（size 固定由后端取默认），帖子列表是已拼好的参数字符串，
 * 调用方要按各自签名传，别指望这一层帮你补 size。
 */
import {get, post} from '@/net'

/** 分类列表（含「全部」以外的真实分类，类型 id 用于筛选与发帖） */
export const apiForumTypes = (success, failure) =>
    // 不带参数：分类是全局配置，登录后一次拉全，页面把它缓存进 store.forum.types
    get('/api/forum/types', success, failure)

/** 帖子分页列表，params 是已拼好的查询串（page/size/type/typeCode/keyword） */
export const apiForumList = (params, success, failure) =>
    // 注意这里收的是「已拼好的字符串」而不是对象：页面切换筛选时只改其中一个键，
    // 由调用方用 URLSearchParams 拼好再传，避免这一层丢掉空值判断
    get(`/api/forum/list?${params}`, success, failure)

/** 帖子详情（作者信息已按隐私开关过滤，匿名帖对非作者隐藏 uid） */
export const apiForumDetail = (id, success, failure) =>
    // 用 query 而不是路径参数，和 /list 的 id 风格保持一致；被屏蔽的帖子对非作者返回 400「帖子不存在」
    get(`/api/forum/detail?id=${id}`, success, failure)

/** 发帖：正文经后端 ContentSanitizer 白名单过滤 */
export const apiForumCreate = (data, success, failure) =>
    // data 含 {title, content(HTML), type, extra}；extra 只有失物招领/校园活动会用到，键名受白名单限制
    post('/api/forum/create', data, success, failure)

/** 编辑帖子：仅作者（且帖子未锁定时）可改 */
export const apiForumUpdate = (data, success, failure) =>
    // 与发帖共用一套字段，必须带 id；锁定/屏蔽状态由后端判断，前端按钮置灰只是提示
    post('/api/forum/update', data, success, failure)

/** 删帖：级联清评论与点赞/收藏 */
export const apiForumDelete = (id, success, failure) =>
    // body 用 {id}（帖子叫 topic，但字段名是 id），不要写成 {tid} —— 那是管理端接口的写法
    post('/api/forum/delete', {id}, success, failure)

/** 失物招领的「已找回」状态切换：status ∈ open | resolved */
export const apiForumStatus = (id, status, success, failure) =>
    // 只对失物招领分类有意义，后端会校验分类 code；status 是字符串枚举而不是布尔
    post('/api/forum/status', {id, status}, success, failure)

/** 发表评论/回复：content 是 HTML，quote 是直接父评论 id */
export const apiForumCommentCreate = (data, success, failure) =>
    // data 含 {tid, content, quote}；quote 为 null/0 表示顶层评论，回复层级后端最多 10 层
    post('/api/forum/comment', data, success, failure)

/**
 * 顶层评论分页，返回多级 replies 树。
 * 注意返回的 total 是顶层数（分页用），allTotal 才是含所有回复的总数。
 */
export const apiForumComments = (tid, page, success, failure) =>
    // size 不传：由后端取默认每页条数，前端分页器按 total（顶层数）算总页数即可
    get(`/api/forum/comments?tid=${tid}&page=${page}`, success, failure)

/** 删评论：评论作者或楼主可删，删父评论会删整棵子树 */
export const apiForumCommentDelete = (id, success, failure) =>
    // 删的是整棵子树（不做软删除），前端确认弹窗要把「含 N 条回复」说清楚
    post('/api/forum/comment-delete', {id}, success, failure)

/** 取点赞/收藏计数与当前用户的状态 */
export const apiForumInteraction = (tid, success, failure) =>
    // 详情页一次拿齐 count/liked/collected，避免点赞按钮和数字分两次请求导致闪烁
    get(`/api/forum/interaction?tid=${tid}`, success, failure)

/** 切换点赞（已赞则取消），返回最新状态快照 */
export const apiForumLike = (tid, success, failure) =>
    // 同一个接口做「点赞/取消」，后端按 (tid,uid) 是否存在取反；返回体直接是最新计数，前端无需再查
    post('/api/forum/interaction/like', {id: tid}, success, failure)

/** 切换收藏（已收藏则取消），返回最新状态快照 */
export const apiForumCollect = (tid, success, failure) =>
    // 与点赞同构；新增收藏会给楼主发通知，取消则不发
    post('/api/forum/interaction/collect', {id: tid}, success, failure)

/** 按经纬度取天气（浏览器定位常被墙，所以只作兜底） */
export const apiForumWeather = (longitude, latitude, success, failure, error) =>
    // 经纬度是数字，无需编码；多一个 error 回调是因为天气失败只该静默降级，不该弹全局 toast
    get(`/api/forum/weather?longitude=${longitude}&latitude=${latitude}`, success, failure, error)

/** 按和风城市 id 取天气（手动切换城市时用，id 存在 localStorage） */
export const apiForumWeatherCity = (id, success, failure, error) =>
    // id 仍做编码：和风的城市 id 是纯数字，但这里防的是上游改动（如换成 "101010100,zh" 这类复合值）
    get(`/api/forum/weather/city?id=${encodeURIComponent(id)}`, success, failure, error)

/** 城市检索（中文/拼音都行），最多返回 10 条 */
export const apiForumCitySearch = (keyword, success, failure, error) =>
    // 关键词必编码：中文不编码会变成 %E5%25... 的双重编码问题，后端解码一次后就是乱码
    get(`/api/forum/weather/search?keyword=${encodeURIComponent(keyword)}`, success, failure, error)

/** 取调用方公网 IP（首页展示用） */
export const apiForumIp = (success, failure, error) =>
    // 后端拿 request 里的真实 IP（不信任代理头），纯展示用途，失败就空着
    get('/api/ip', success, failure, error)

/** 我的收藏（按收藏时间倒序） */
export const apiForumCollects = (success, failure) =>
    // 不分页：收藏量按学生使用场景不会很大，一次取回省一个分页器
    get('/api/forum/collects', success, failure)

/** 置顶帖子，最多 10 条 */
export const apiForumTopTopics = (success, failure) =>
    // 上限 10 条写死在后端，前端不要再传 size；屏蔽帖会被排除
    get('/api/forum/top', success, failure)

/** 论坛公告：单行配置，正文是 sanitize 后的 HTML，前端用 v-html 渲染 */
export const apiForumAnnouncement = (success, failure) =>
    // 取不到时（比如后端未执行 p7 脚本）返回空配置，页面显示占位文案而不是报错
    get('/api/forum/announcement', success, failure)
