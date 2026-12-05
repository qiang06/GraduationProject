/**
 * 论坛网络层基座（src/net/index.js）。
 *
 * 只放页面和 net/api/* 都要用的东西：
 *   - takeAccessToken / accessHeader：token 存在 localStorage（勾了「记住我」）或 sessionStorage，
 *     每个请求都要手动带 Authorization 头（el-upload 这类不走封装的请求也一样）；
 *   - post / get：薄封装 axios，成功回调拿到的已经是 RestBean.data，失败统一弹 toast；
 *   - login / logout / unauthorized：token 生命周期；
 *   - isRoleAdmin / syncRole：管理端入口判断（role 以 /api/user/info 为准，见 AGENTS.md 坑 15）。
 *
 * 后端约定：所有接口都返回 {code, data, message}，只有 code === 200 才走成功分支；
 * code === 401 时直接清 token 跳登录页，不向页面抛错。
 */
/*
 * 实现上的几个取舍，改这里之前先读：
 * 1. token 双存储：勾「记住我」写 localStorage（关浏览器仍在），不勾写 sessionStorage（关标签页即失效），
 *    读取时先 localStorage 后 sessionStorage —— 顺序不能反，否则「记住我」会被上次的会话态遮住；
 * 2. 401 不抛异常而走 failure + 立即跳登录页：页面上的请求回调不必各自处理「登录过期」，
 *    代价是 failure 里写的提示会被随后的路由跳转盖掉，属于有意为之；
 * 3. 只有 429 / 无响应 / 其它三种 axios 层错误会弹 toast，业务错误（code 非 200）交给页面的 failure，
 *    这样同一次失败不会弹两个提示；
 * 4. role 只是「本地缓存的快照」，真正鉴权在后端（JwtAuthorizeFilter 每次按数据库角色重建权限），
 *    所以缓存过期只会影响入口显不显示，不会造成越权。
 */
import axios from "axios";
import {ElMessage} from "element-plus";
import router from "@/router";

/** 本地存储里保存登录票据（token + expire + role）的键名，两处 storage 共用同一个键 */
const authItemName = "authorize"

/** 生成带 Bearer 前缀的认证头；每次调用现取 token，避免拿到已过期的缓存值 */
const accessHeader = () => {
    // 直接返回 axios 需要的 headers 片段，调用处 { headers: accessHeader() } 即可
    return {
        // 后端 JwtAuthorizeFilter 只认 "Bearer <jwt>" 这一种格式，缺前缀会被当成未认证
        'Authorization': `Bearer ${takeAccessToken()}`
    }
}

/**
 * axios 层的兜底错误处理（网络断、超时、5xx、429）。
 *
 * @param {Error} error axios 抛出的原始错误
 */
const defaultError = (error) => {
    // 先打到控制台：toast 只显示一句，完整堆栈留给开发者在 F12 里查
    console.error(error)
    // 可选链：网络完全断开时 error.response 是 undefined，不能直接取 .status
    const status = error.response?.status
    // 后端 RestBean 的 message 才是给用户看的中文提示，取不到就用下面的兜底文案
    const message = error.response?.data?.message
    // 429 是限流（2 秒 50 次的 FlowLimitingFilter，或发帖/评论的业务频率限制），单独措辞更准确
    if (status === 429) {
        // 优先用后端文案（可能带「还需等待 n 秒」），没有才用通用文案
        ElMessage.error(message || '请求频率过快，请稍后再试')
    } else if (!error.response) {
        // 连响应都没有：后端没起或网络断，这种情况后端 message 一定取不到，只能给固定提示
        ElMessage.error('无法连接服务器，请检查网络或后端服务')
    } else {
        // 其它 4xx/5xx（500、403 等）：能用后端 message 就用，否则给通用提示
        ElMessage.error(message || '发生了一些错误，请联系管理员')
    }
}

/**
 * 业务失败处理：code 非 200（也不等于 401）时由 internalPost/internalGet 调用。
 *
 * @param {string} message 后端返回的提示文案
 * @param {number} status  业务码（即 RestBean.code，不是 HTTP 状态码）
 * @param {string} url     出错的接口地址，便于对照后端日志
 */
const defaultFailure = (message, status, url) => {
    // 用 warn 而不是 error：业务失败是预期内的，不该和真正的 JS 异常混在一起
    console.warn(`请求地址: ${url}, 状态码: ${status}, 错误信息: ${message}`)
    // 用 warning 级别的轻提示，不打断用户当前操作（例如表单还开着可以改）
    ElMessage.warning(message)
}

/**
 * 读取本地保存的 JWT，顺带做前端侧过期判断。
 *
 * @returns {string|null} 有效 token；未登录、已过期、JSON 损坏都返回 null
 */
function takeAccessToken() {
    // 先 localStorage（记住我）再 sessionStorage：两者只会有一个有值，顺序影响不大但保持固定
    const str = localStorage.getItem(authItemName) || sessionStorage.getItem(authItemName);
    // 两处都没有 = 未登录，直接返回，省掉后面的解析
    if(!str) return null
    // 存的是 JSON 串（token/expire/role），解析后才能判断过期
    const authObj = JSON.parse(str)
    // expire 是后端下发的时间戳；没有 expire 字段时 new Date(undefined) 为 Invalid Date，比较恒为 false，即不过期
    if(new Date(authObj.expire) <= new Date()) {
        // 过期就立刻清掉，避免每个请求都拿废 token 去撞一次 401
        deleteAccessToken()
        // 提示一次即可，这里不跳路由，交由后续请求的 401 分支统一处理跳转
        ElMessage.warning("登录状态已过期，请重新登录！")
        // 返回 null，让 accessHeader 拼出 "Bearer null"（后端按未认证处理，等同 401）
        return null
    }
    // 未过期，返回真正的 JWT
    return authObj.token
}

/**
 * 登录成功后写入登录票据。
 *
 * @param {boolean} remember 是否勾选「记住我」：true 存 localStorage，false 存 sessionStorage
 * @param {string}  token    JWT
 * @param {string}  expire   过期时间（后端按「天」为单位换算后下发的时间戳）
 * @param {string}  role     当前角色（admin / user），供 /admin 路由守卫直接读，避免再请求一次
 */
function storeAccessToken(remember, token, expire, role){
    // 三项一起存，读的时候一次 JSON.parse 就能拿全
    const authObj = {
        // JWT 本体，请求时放进 Authorization 头
        token: token,
        // 过期时间，takeAccessToken 用它做本地判断，避免每次都等服务端 401
        expire: expire,
        // 角色先存下来，后续 /admin 路由守卫直接用，不必再请求一次用户信息
        role: role || 'user'
    }
    // 先序列化，两种 storage 都存同一个字符串格式，读取逻辑才能共用
    const str = JSON.stringify(authObj)
    // 勾了记住我用 localStorage：关掉浏览器仍然保持登录
    if(remember)
        localStorage.setItem(authItemName, str)
    // 没勾用 sessionStorage：关标签页即失效，更安全（公用电脑场景）
    else
        sessionStorage.setItem(authItemName, str)
}

/**
 * 用服务端返回的最新角色覆盖本地缓存里的 role。
 *
 * JWT 里的 authorities 是登录那一刻的，前端又只在登录时存 role，
 * 于是管理员在后台把某人改成管理员后，那个人不重新登录就永远看不到「管理后台」入口。
 * 后端已经按数据库里的角色鉴权（JwtAuthorizeFilter），这里只要把本地 role 同步过去，
 * 用户刷新一下页面入口就出来了。
 */
/*
 * 补充：调用点在 IndexView / AdminView 拿到 /api/user/info 之后，
 * 所以它拿到的一定是服务端的真值；被降权的用户下次进主页时入口也会自动消失。
 * 只在 role 真的变化时才写回，减少无意义的 storage 写入（storage 事件会惊动其它标签页）。
 */
function syncRole(role) {
    // 拿不到角色（接口失败/字段缺失）就什么都不做，避免把缓存写成 undefined
    if (!role) return
    // 找出票据实际存在哪：先 localStorage，再 sessionStorage，都没有则为 null
    const storage = localStorage.getItem(authItemName) ? localStorage
        : (sessionStorage.getItem(authItemName) ? sessionStorage : null)
    // 未登录（没票据）时没有 role 可同步，直接返回
    if (!storage) return
    try {
        // 解析现有票据，只改 role 一个字段，token/expire 原样保留
        const authObj = JSON.parse(storage.getItem(authItemName))
        // 只有角色确实变了才写回，避免每次进页面都触发 storage 事件
        if (authObj && authObj.role !== role) {
            // 覆盖 role 字段
            authObj.role = role
            // 序列化后写回同一个 storage，保持原有「记住我」语义不变
            storage.setItem(authItemName, JSON.stringify(authObj))
        }
    } catch (e) {
        // 本地缓存损坏不影响使用，下次登录会重写
    }
}

/**
 * 删除登录票据。
 *
 * @param {boolean} redirect true 时同时跳转到登录页（401 场景）
 */
function deleteAccessToken(redirect = false) {
    // 两处都清：无法确定票据原来存在哪，且登录/登出可能切换过「记住我」
    localStorage.removeItem(authItemName)
    // 同上，sessionStorage 也要清
    sessionStorage.removeItem(authItemName)
    // 需要跳转时用路由名字跳，不写死路径，登录页路径变了也不用改这里
    if(redirect) {
        // 用 push 而非 replace：保留浏览器后退能力（虽然已登出，退回去也会被守卫拦下）
        router.push({ name: 'welcome-login' })
    }
}

/**
 * POST 请求的统一实现。
 *
 * @param {string}   url     接口地址
 * @param {any}      data    请求体
 * @param {object}   headers 请求头（登录时用来指定表单编码）
 * @param {Function} success 成功回调，入参是 RestBean.data
 * @param {Function} failure 业务失败回调（code 非 200）
 * @param {Function} error   传输层失败回调，默认 defaultError
 */
function internalPost(url, data, headers, success, failure, error = defaultError){
    // 用 then 而不是 async/await：这里不需要返回值，链式写法更贴近项目原有风格
    axios.post(url, data, { headers: headers }).then(({data}) => {
        // 只有 200 才是业务成功，把 data 字段（不是整个 RestBean）交给页面
        if(data.code === 200) {
            // 页面拿到的直接是业务数据，不需要再 .data 一层
            success(data.data)
        } else if(data.code === 401) {
            // 401 = token 失效/缺失：先给页面一个提示，再由下面统一清票据跳登录
            failure('登录状态已过期，请重新登录！')
            // 带 redirect=true 立刻回登录页，避免页面继续发一串必然失败的请求
            deleteAccessToken(true)
        } else {
            // 其它业务错误（400/403/429 等）：把后端 message 和业务码交给页面的 failure
            failure(data.message, data.code, url)
        }
    }).catch(err => error(err))
}

/**
 * GET 请求的统一实现，逻辑与 internalPost 完全对称，只是 axios 方法不同。
 *
 * @param {string}   url     接口地址（含 query）
 * @param {object}   headers 请求头
 * @param {Function} success 成功回调，入参是 RestBean.data
 * @param {Function} failure 业务失败回调
 * @param {Function} error   传输层失败回调，默认 defaultError
 */
function internalGet(url, headers, success, failure, error = defaultError){
    // GET 没有请求体，axios 第二个参数是 config，所以 headers 要包在对象里
    axios.get(url, { headers: headers }).then(({data}) => {
        // 业务成功：只把 data 交出去，页面无需再判 code
        if(data.code === 200) {
            // 交付业务数据
            success(data.data)
        } else if(data.code === 401) {
            // 与 POST 一致：提示 + 清票据跳登录，前端不抛异常
            failure('登录状态已过期，请重新登录！')
            // 跳登录页，防止页面在失效状态下继续渲染
            deleteAccessToken(true)
        } else {
            // 其它业务码交给页面自己决定怎么提示
            failure(data.message, data.code, url)
        }
    }).catch(err => error(err))
}

/**
 * 登录：表单提交账号密码，成功后写票据并提示欢迎语。
 *
 * @param {string}   username 用户名或邮箱（后端 loadUserByUsername 两者都认）
 * @param {string}   password 明文密码，由 HTTPS/本地回环传输，后端 BCrypt 比对
 * @param {boolean}  remember 是否「记住我」
 * @param {Function} success  成功回调，入参是 AuthorizeVO（token/expire/username/role）
 * @param {Function} failure  失败回调，默认 defaultFailure
 */
function login(username, password, remember, success, failure = defaultFailure){
    // 登录接口是 Spring Security 处理的表单登录，必须用 x-www-form-urlencoded，不能发 JSON
    internalPost('/api/auth/login', {
        // 表单字段名固定 username，改名字后端收不到
        username: username,
        // 表单字段名固定 password
        password: password
    }, {
        // 覆盖 axios 默认的 application/json，否则 Spring Security 读不到参数、直接认证失败
        'Content-Type': 'application/x-www-form-urlencoded'
    }, (data) => {
        // 登录成功第一件事是落票据，后续所有请求才有 Authorization 头
        storeAccessToken(remember, data.token, data.expire, data.role)
        // 欢迎语用后端返回的 username（可能是邮箱登录，用返回值比用入参准）
        ElMessage.success(`登录成功，欢迎 ${data.username} 来到我们的系统`)
        // 把完整响应交给页面：页面要用 role 决定登录后去 /index 还是 /admin
        success(data)
    }, failure)
}

/**
 * 带认证头的 POST。
 *
 * @param {string}   url     接口地址
 * @param {any}      data    请求体
 * @param {Function} success 成功回调
 * @param {Function} failure 失败回调
 */
function post(url, data, success, failure = defaultFailure) {
    // 认证头在这里现取现拼，页面调用处不必关心 token
    internalPost(url, data, accessHeader() , success, failure)
}

/**
 * 登出：先让后端把 JWT 的 JTI 拉黑，再清本地票据。
 *
 * @param {Function} success 成功回调（无入参）
 * @param {Function} failure 失败回调
 */
function logout(success, failure = defaultFailure){
    // 走 get 而非 post：后端 /api/auth/logout 是 GET（把 JTI 写进 Redis 黑名单）
    get('/api/auth/logout', () => {
        // 后端已拉黑，此时清本地票据才不会出现「清了但服务端还认」的窗口
        deleteAccessToken()
        // 提示语固定，不暴露 token 细节
        ElMessage.success(`退出登录成功，欢迎您再次使用`)
        // 交给页面做后续动作（通常是 router.push 回登录页）
        success()
    }, failure)
}

/**
 * 带认证头的 GET。
 *
 * @param {string}   url     接口地址（含 query）
 * @param {Function} success 成功回调
 * @param {Function} failure 业务失败回调
 * @param {Function} error   传输层失败回调，页面可传入自定义实现
 */
function get(url, success, failure = defaultFailure, error = defaultError) {
    // 与 post 对称：认证头在这里统一注入
    internalGet(url, accessHeader(), success, failure, error)
}

/** 判断当前是否未登录（路由守卫用；只看本地票据，不发请求，保证首屏不卡） */
function unauthorized() {
    // 取不到 token 即视为未登录；注意 takeAccessToken 会顺手清理过期票据
    return !takeAccessToken()
}

/** 判断本地缓存的角色是否为管理员（/admin 守卫用；后端另有 403 兜底） */
function isRoleAdmin() {
    // 与 takeAccessToken 相同的读取顺序：先记住我，再会话态
    const str = localStorage.getItem(authItemName) || sessionStorage.getItem(authItemName)
    // 没票据 = 没登录，不可能是管理员
    if (!str) return false
    try {
        // role 是登录时写进票据的字符串，后端约定管理员就是 'admin'
        return JSON.parse(str).role === 'admin'
    } catch (e) {
        // 票据损坏时按「非管理员」处理，宁可让用户重新登录，也不要放错人进后台
        return false
    }
}

// 对页面暴露的最小 API 集合：业务层只用 post/get，登录登出与角色判断单独导出
export { post, get, login, logout, unauthorized, isRoleAdmin, syncRole, accessHeader}
