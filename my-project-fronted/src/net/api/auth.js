/**
 * 认证相关接口：登录/登出由 net/index.js 特殊处理 token 存储。
 *
 * 其余三个都是「邮箱验证码」流程的一环：
 * ask-code 发码 → reset-confirm 只校验码 → reset-password 真正改密。
 */
import {get, post, login, logout} from '@/net'

/** 登录：内部会把返回的 token 存进 localStorage（记住我）或 sessionStorage */
export const apiAuthLogin = (username, password, remember, success, failure) =>
    login(username, password, remember, success, failure)

/** 登出：后端会把当前 token 的 JTI 拉黑 */
export const apiAuthLogout = (success, failure) =>
    logout(success, failure)

/**
 * 获取邮箱验证码。
 * @param {string} type register | reset | modify，决定邮件模板
 * @param {string} email 收件邮箱（后端按 IP 限流，60 秒一次）
 */
export const apiAuthAskCode = (email, type, success, failure, error) =>
    get(`/api/auth/ask-code?email=${encodeURIComponent(email)}&type=${type}`, success, failure, error)

/** 注册：需要已拿到的验证码 */
export const apiAuthRegister = (data, success, failure) =>
    post('/api/auth/register', data, success, failure)

/** 找回密码第二步的「校验验证码」，只验证不改数据 */
export const apiAuthResetConfirm = (data, success, failure) =>
    post('/api/auth/reset-confirm', data, success, failure)

/** 找回密码第三步：带新密码一起提交，成功后验证码被消费 */
export const apiAuthResetPassword = (data, success, failure) =>
    post('/api/auth/reset-password', data, success, failure)
