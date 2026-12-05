/**
 * 用户中心接口：资料、邮箱、密码、隐私开关。
 *
 * 后端从 token 里取 uid，所以这些接口都**不需要传用户 id**，
 * 也就不可能越权操作别人的资料。
 */
/*
 * 模块补充说明：本文件是 src/net/api 分层里「用户中心」的薄封装，供
 * UserSetting.vue（资料 + 邮箱 + 密码）与 PrivacySetting.vue（隐私开关）两个页面共用。
 * 全部接口都需要登录，底层 @/net 会自动加 Authorization 头并在 401 时清 token 回登录页。
 * 设计要点：一律「当前用户」语义 —— 前端拿不到、也不该拿到别人的 uid 参数，
 * 想在页面层做越权几乎不可能；代价是管理员也走同一套接口，改别人的资料要另开 /api/admin 接口。
 * 坑：save-details 是整体覆盖式保存（不是局部更新），页面必须先把 GET 回来的字段填满再提交，
 * 漏填的字段会被后端当作「要改成空/默认值」处理（详情字段可空，但 username 缺失会触犯非空校验）。
 */
import {get, post} from '@/net'

/** 基本信息（用户名/邮箱/角色/头像）；IndexView、AdminView 用它同步最新 role */
// 唯一会返回 role 的接口，因此前端把「角色以服务端为准」这件事压在它身上（见 net/index.js 的 syncRole）
export const apiUserInfo = (success, failure) =>
    // 无参数查询：后端直接从 token 里的 id 取记录，顺便把 db_account.role 也带回来
    get('/api/user/info', success, failure)

/** 详细资料（性别/手机/QQ/微信/简介）；新用户没有记录时后端返回全 null 的对象 */
// 返回的是「对象」而不是 null，页面可以直接展开赋值，不必先判空建对象
export const apiUserDetails = (success, failure) =>
    // 同样是当前用户语义，注册时若未写明细，这里各字段都是 null 而不是缺字段
    get('/api/user/details', success, failure)

/** 保存资料（含改用户名，重名会返回 400「该用户名已被使用」） */
// data 为整体对象（username/gender/phone/qq/wx/intro 等），后端按 VO 校验后整条更新
export const apiUserSaveDetails = (data, success, failure) =>
    // 走 post 而非 put：项目后端统一用 POST + 语义化路径，保持与其它模块一致
    post('/api/user/save-details', data, success, failure)

/** 改绑邮箱：需要 type=modify 的验证码 */
// data 需含新邮箱与验证码；验证码由 /api/auth/ask-code?type=modify 单独发送，两者间隔有 60 秒限流
export const apiUserModifyEmail = (data, success, failure) =>
    // 失败分支（验证码错、邮箱已被占用）由后端返回 400 + message，页面只负责弹提示
    post('/api/user/modify-email', data, success, failure)

/** 改密码：需原密码 + 新密码，两项都是必填 */
// 两项都是 @NotBlank，缺任一项后端返回 400，不会出现「原密码为 null 直接 500」的情况
export const apiUserChangePassword = (data, success, failure) =>
    // 成功后不返回 token，旧 token 仍可使用（项目没做改密踢下线），页面自行决定是否提示重新登录
    post('/api/user/change-password', data, success, failure)

/** 读取隐私开关（false = 对外隐藏该字段） */
// 一次返回全部开关（phone/email/gender/wx/qq），页面不必逐项请求
export const apiUserPrivacy = (success, failure) =>
    // 注意语义方向：true 表示「对他人可见」，false 才是隐藏，别反过来理解
    get('/api/user/privacy', success, failure)

/** 修改单个隐私开关：body 是 {type, status}，type ∈ phone|email|gender|wx|qq */
// 逐项提交而不是整表提交：开关是 el-switch 即时触发的，一次只变一个字段，避免并发覆盖
export const apiUserSavePrivacy = (data, success, failure) =>
    // type 传错或为空时后端返回 400「不支持的隐私项」，不会静默成功
    post('/api/user/save-privacy', data, success, failure)
