/**
 * 用户中心接口：资料、邮箱、密码、隐私开关。
 *
 * 后端从 token 里取 uid，所以这些接口都**不需要传用户 id**，
 * 也就不可能越权操作别人的资料。
 */
import {get, post} from '@/net'

/** 基本信息（用户名/邮箱/角色/头像）；IndexView、AdminView 用它同步最新 role */
export const apiUserInfo = (success, failure) =>
    get('/api/user/info', success, failure)

/** 详细资料（性别/手机/QQ/微信/简介）；新用户没有记录时后端返回全 null 的对象 */
export const apiUserDetails = (success, failure) =>
    get('/api/user/details', success, failure)

/** 保存资料（含改用户名，重名会返回 400「该用户名已被使用」） */
export const apiUserSaveDetails = (data, success, failure) =>
    post('/api/user/save-details', data, success, failure)

/** 改绑邮箱：需要 type=modify 的验证码 */
export const apiUserModifyEmail = (data, success, failure) =>
    post('/api/user/modify-email', data, success, failure)

/** 改密码：需原密码 + 新密码，两项都是必填 */
export const apiUserChangePassword = (data, success, failure) =>
    post('/api/user/change-password', data, success, failure)

/** 读取隐私开关（false = 对外隐藏该字段） */
export const apiUserPrivacy = (success, failure) =>
    get('/api/user/privacy', success, failure)

/** 修改单个隐私开关：body 是 {type, status}，type ∈ phone|email|gender|wx|qq */
export const apiUserSavePrivacy = (data, success, failure) =>
    post('/api/user/save-privacy', data, success, failure)
