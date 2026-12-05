/**
 * 认证相关接口：登录/登出由 net/index.js 特殊处理 token 存储。
 *
 * 其余三个都是「邮箱验证码」流程的一环：
 * ask-code 发码 → reset-confirm 只校验码 → reset-password 真正改密。
 *
 * 这一层只是薄封装，不做参数校验也不改写回调：全部把 success/failure/error
 * 原样透传给 net/index.js 的 get/post，由那一层统一处理 401 跳登录与错误提示。
 * 之所以登录/登出不走普通 post：它们要额外写/清 localStorage 与 sessionStorage 里的 token，
 * 逻辑在 net/index.js 的 login/logout 里，这里只转发。
 * 回调参数一律放在最后，所以调用方可以只传 data 不传回调（缺省时静默忽略失败）。
 */
import {get, post, login, logout} from '@/net'

/** 登录：内部会把返回的 token 存进 localStorage（记住我）或 sessionStorage */
export const apiAuthLogin = (username, password, remember, success, failure) =>
    // 用户名 + 密码 + 「记住我」三件一起交给底层 login，由它决定 token 落在哪种 storage
    login(username, password, remember, success, failure)

/** 登出：后端会把当前 token 的 JTI 拉黑 */
export const apiAuthLogout = (success, failure) =>
    // 成功后底层还会顺手清掉本地 token；即使请求失败也要让 UI 能回到未登录态，所以两个回调都透传
    logout(success, failure)

/**
 * 获取邮箱验证码。
 * @param {string} type register | reset | modify，决定邮件模板
 * @param {string} email 收件邮箱（后端按 IP 限流，60 秒一次）
 */
export const apiAuthAskCode = (email, type, success, failure, error) =>
    // email 必须 encodeURIComponent：邮箱里的 '+'（如 163 别名）不编码会被后端当成空格
    // type 不加引号直接拼串是安全的 —— 它的取值被限定在 register/reset/modify 三个字面量
    get(`/api/auth/ask-code?email=${encodeURIComponent(email)}&type=${type}`, success, failure, error)

/** 注册：需要已拿到的验证码 */
export const apiAuthRegister = (data, success, failure) =>
    // data 形如 {username, email, password, code}；验证码由后端一次性消费，重复提交会报「验证码错误」
    post('/api/auth/register', data, success, failure)

/** 找回密码第二步的「校验验证码」，只验证不改数据 */
export const apiAuthResetConfirm = (data, success, failure) =>
    // 只传 {email, code}：这一步通过后前端才展示新密码输入框，避免改密与验证码错误混在一起报
    post('/api/auth/reset-confirm', data, success, failure)

/** 找回密码第三步：带新密码一起提交，成功后验证码被消费 */
export const apiAuthResetPassword = (data, success, failure) =>
    // 后端会再校验一次验证码，不依赖前端「第二步已通过」的状态，防止直接调接口跳过校验
    post('/api/auth/reset-password', data, success, failure)
