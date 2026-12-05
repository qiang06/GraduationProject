/**
 * 成绩查询服务的专用网络层。
 *
 * 刻意与 @/net 分开：@/net 绑定论坛 JWT，且收到 401 会自动登出论坛。
 * 超星会话过期属于另一个系统的凭据问题，不应该把用户踢出论坛。
 * 所以这里用独立的 axios 实例（baseURL 走 Vite 的 /grade 代理到 :8000）+
 * sessionStorage.gradeSession + 请求头 X-Grade-Session。
 */
/*
 * 模块补充说明：本文件是前端与 FastAPI 成绩服务（grade-service，:8000）之间唯一的通道，
 * 页面 GradeView.vue 只 import 这里的函数，不直接碰 axios。
 * 三处关键设计：
 * 1. 独立 axios 实例 + 独立会话键，与论坛登录态完全隔离，超星侧 401 只清 gradeSession；
 * 2. 所有错误都经 normalize() 转成带 code 的 Error，页面用 isSessionError() 判断「退回登录态」，
 * 用 code === 'TIMEOUT' / 'SERVICE_DOWN' 区分「超星慢」和「本地服务没起」；
 * 3. 会话存 sessionStorage（关标签页即失效）、学号存 localStorage（只记学号绝不记密码）。
 * 已知边界：baseURL 写的是相对路径 /grade/api，只有 Vite dev server 的代理生效；
 * 生产构建必须由 nginx 把 /grade 反代到 8000，否则请求会打到前端静态服务器上 404。
 */
import axios from 'axios'
import { ElMessage } from 'element-plus'

/** 成绩服务会话在 sessionStorage 里的键名，存的是 {token, student, expireAt} 的 JSON 串 */
const SESSION_KEY = 'gradeSession'

/** 专用 axios 实例：与论坛的 axios 全局默认值互不影响（不继承 message.js 里的 baseURL 与拦截器） */
const client = axios.create({
    // 相对路径，交给 Vite 的 server.proxy['/grade'] 转发到 127.0.0.1:8000，同源因而不需要 CORS
    baseURL: '/grade/api',
    // 登录要过滑块并可换图重试，耗时可达数十秒，超时给足
    timeout: 120000
})

/**
 * 取出本地缓存的成绩服务令牌。
 * <p>顺带做过期清理：过期或数据损坏时直接删掉记录并返回 null，
 * 让调用方按「未登录」处理，而不是拿着废 token 去请求、再被服务端拒一次。
 *
 * @returns {string|null} 有效令牌串；无会话/已过期/JSON 损坏都返回 null
 */
function takeToken() {
    // sessionStorage 关闭标签页即清空，适合放这种「一次会话内有效」的凭证
    const raw = sessionStorage.getItem(SESSION_KEY)
    // 没有记录就是没登录过，直接返回 null，连 JSON.parse 都不用试
    if (!raw) return null
    try {
        // 存的是 JSON 串（含 token/student/expireAt），必须先反序列化才能读到字段
        const saved = JSON.parse(raw)
        // 两个失效条件：没有 token 字段，或者带了 expireAt 且已过期（expireAt 为 null 表示服务端没给有效期）
        if (!saved.token || (saved.expireAt && Date.now() > saved.expireAt)) {
            // 清掉废记录，避免下次进来又走一遍同样的判断
            sessionStorage.removeItem(SESSION_KEY)
            // 返回 null 让上层退回登录态，不要拿过期 token 去撞 401
            return null
        }
        // 校验通过，返回真正的令牌串
        return saved.token
    } catch (e) {
        // 数据被手改成非法 JSON（或旧版本格式）时解析会抛，这里当作无会话处理而不是让页面白屏
        sessionStorage.removeItem(SESSION_KEY)
        // 交给调用方按未登录分支走
        return null
    }
}

/**
 * 登录/恢复会话成功后写入本地会话。
 *
 * @param {string} token     服务端签发的会话令牌
 * @param {object} student   学生信息（学号/姓名等），仅用于页面展示
 * @param {number} expiresIn 有效期秒数；缺省/0 时 expireAt 置 null，表示不在前端判过期
 */
function storeSession(token, student, expiresIn) {
    // 三项一起写：token 用于请求头，student 用于顶部展示，expireAt 用于本地过期判断
    sessionStorage.setItem(SESSION_KEY, JSON.stringify({
        // 会话令牌，请求时放进 X-Grade-Session
        token: token,
        // 学生信息快照，刷新页面后不必再请求 /me 也能显示学号姓名
        student: student,
        // 换算成毫秒时间戳；expiresIn 为空时存 null，前端不主动判过期，交给服务端 401
        expireAt: expiresIn ? Date.now() + expiresIn * 1000 : null
    }))
}

/**
 * 只读取会话里缓存的学生信息，不做任何过期/有效性校验。
 *
 * @returns {object|null} 学生信息对象；无会话或 JSON 损坏返回 null
 */
function readStudent() {
    // 与 takeToken 读同一个键，但目的不同：这里只要展示用的学生信息
    const raw = sessionStorage.getItem(SESSION_KEY)
    // 没登录过就没有学生信息可言
    if (!raw) return null
    try {
        // 取 student 字段；老数据可能没有该字段，用 || null 兜底
        return JSON.parse(raw).student || null
    } catch (e) {
        // 解析失败说明缓存已损坏，返回 null 让页面显示占位，而不是抛异常中断渲染
        return null
    }
}

/** 彻底清空成绩服务会话（登出、会话失效、切换学号时调用） */
function clearSession() {
    // 只删自己这个键，绝不触碰论坛的 authorize 键
    sessionStorage.removeItem(SESSION_KEY)
}

/**
 * 组装认证请求头。
 *
 * @returns {object} 有令牌时为 {'X-Grade-Session': token}，无令牌时为空对象（便于直接展开合并）
 */
function authHeader() {
    // 每次请求现取，避免模块级缓存住一个已经过期的 token
    const token = takeToken()
    // 无 token 时返回空对象，让后面的 {...authHeader()} 展开不会带上无意义的头
    return token ? { 'X-Grade-Session': token } : {}
}

/**
 * 统一把服务端错误转成带 code 的 Error，便于页面区分滑块失败等情况。
 */
/*
 * 分三类：
 * 1. 有响应（4xx/5xx）：取后端约定的 {code, message}，保留 HTTP 状态码备查；
 * 2. 超时（axios 的 ECONNABORTED）：超星侧慢，提示「稍后重试」即可，不是用户操作错误；
 * 3. 连响应都没有：本地 :8000 没起，直接告诉用户去启动服务，比「网络错误」有用得多。
 * 注意：这里把原始 error 换成新 Error，axios 的 config/response 细节会丢失，排查时看 code 就够。
 */
function normalize(error) {
    // 有 response 说明服务端收到了请求并明确回了错误码
    if (error.response) {
        // 后端异常分支也会返回 {code, message} 结构，取不到就用空对象兜底防止再抛 TypeError
        const data = error.response.data || {}
        // message 优先用后端文案（如「滑块识别失败」），没有才用泛化提示
        const err = new Error(data.message || '成绩服务返回了异常响应')
        // code 优先用业务码（SESSION_EXPIRED 等），缺失时退化成 HTTP_<状态码>，页面仍能分类
        err.code = data.code || 'HTTP_' + error.response.status
        // 额外保留 HTTP 状态码，方便页面或日志做更细的判断
        err.status = error.response.status
        // 返回包装后的错误，由上层 throw
        return err
    }
    // axios 超时的固定错误码，说明请求发出去了但 120 秒内没回（通常是超星侧卡住）
    if (error.code === 'ECONNABORTED') {
        // 明确告诉用户是「慢」而不是「错」，避免他反复点登录把滑块次数耗光
        const err = new Error('请求超时，超星服务响应过慢，请稍后重试')
        // 独立业务码，页面可据此只提示不跳转
        err.code = 'TIMEOUT'
        // 直接返回，不再落到下面的「服务未启动」分支
        return err
    }
    // 既无响应也不是超时：基本可以断定本地 FastAPI 没启动（或 /grade 代理没配）
    const err = new Error('无法连接成绩服务，请确认本地服务已启动（127.0.0.1:8000）')
    // 专用码，页面可提示启动命令而不是笼统的「网络异常」
    err.code = 'SERVICE_DOWN'
    // 返回包装后的错误
    return err
}

/**
 * 所有 GET/POST 的统一出口：自动补认证头、自动把错误标准化。
 *
 * @param {object} config axios 请求配置（url/method/params 等）
 * @returns {Promise<any>} 服务端返回的响应体（已解包 data）
 * @throws {Error} 标准化后的错误，带 code / status
 */
async function request(config) {
    try {
        // 合并认证头与调用方自带的头：调用方在后，可覆盖同名键（如自定义 Content-Type）
        const { data } = await client.request({ ...config, headers: { ...authHeader(), ...(config.headers || {}) } })
        // 只返回响应体，页面拿到的就是 {ok:...} 这类业务结构，不关心 HTTP 层
        return data
    } catch (error) {
        // 统一转成带 code 的 Error 再抛，保证页面只需要处理一种错误形态
        throw normalize(error)
    }
}

/**
 * 学号 + 密码登录超星（会触发滑块识别，可能重试多次，耗时可达数十秒）。
 *
 * @param {string} studentId 学号
 * @param {string} password  密码（只在内存里过一遍，默认不落盘）
 * @returns {Promise<object>} 含 token / student / expiresIn 的响应体
 * @throws {Error} 滑块失败、账号密码错、服务未启动等，均已 normalize
 */
export async function gradeLogin(studentId, password) {
    try {
        // 直接调 client 而不是 request()：登录时还没有 token，不需要（也不该）带 X-Grade-Session
        const { data } = await client.post('/login', { studentId, password })
        // 登录成功立刻落盘会话，页面随后所有请求才能带上认证头
        storeSession(data.token, data.student, data.expiresIn)
        // 把原始响应交给页面（页面要用 student 展示姓名、用 expiresIn 提示有效期）
        return data
    } catch (error) {
        // 同样标准化：滑块识别失败会带明确的 code，页面据此提示「换张图再试」
        throw normalize(error)
    }
}

/**
 * 仅用已保存的凭据恢复会话，不会触发密码登录与滑块。
 */
/*
 * 用于「用户上次勾了记住凭据」的场景：服务端有 .credentials/<学号>.json 时可直接换新 token，
 * 省掉约 60% 成功率、要重试 8 次的滑块，这是本服务体验上最关键的一条捷径。
 * 服务端没存凭据时会返回错误，页面应回落到 gradeLogin。
 */
export async function gradeResume(studentId) {
    try {
        // 只传学号：密码在服务端 .credentials 目录里，前端拿不到也不需要
        const { data } = await client.post('/resume', { studentId })
        // 恢复成功同样是新 token + 新有效期，必须覆盖旧的缓存
        storeSession(data.token, data.student, data.expiresIn)
        // 返回响应体，页面据此决定直接进成绩页
        return data
    } catch (error) {
        // 失败多为「该学号没有保存凭据」，页面据此显示「请用密码登录」
        throw normalize(error)
    }
}

/** 查询服务端是否已保存该学号的凭据（只返回布尔值） */
// 只回布尔值不回凭据内容，因此无需登录态；页面用它决定是否展示「一键恢复上次登录」按钮
export function checkSaved(studentId) {
    // 用 params 交给 axios 编码 query，学号是纯数字但保持统一写法
    return request({ url: '/saved', method: 'get', params: { studentId } })
}

/**
 * 登出成绩服务：通知服务端销毁内存会话，无论成败都清本地缓存。
 */
export async function gradeLogout() {
    try {
        // 带上认证头让服务端知道要销毁哪个会话；空对象占位保证请求体合法
        await client.post('/logout', {}, { headers: authHeader() })
    } catch (e) {
        // 退出失败也要清掉本地会话，避免卡在半个登录态
    }
    // 无条件清本地：即使服务端不可达，用户点「退出」也必须立刻回到未登录界面
    clearSession()
}

/**
 * 取学期列表。
 *
 * @returns {Promise<object>} 含 terms 数组（如 2025-2026-1）的响应体
 */
export function fetchTerms() {
    // 学期列表是拉成绩前的第一步（服务端先懒加载拿列表，用户点哪个再拉哪个）
    return request({ url: '/terms', method: 'get' })
}

/**
 * 取某学期的成绩明细。
 *
 * @param {string}  term     学期标识
 * @param {boolean} refresh  true 时绕过服务端 10 分钟缓存，强制回源超星
 * @returns {Promise<object>} 含课程列表、加权平均绩点、offline 标记的响应体
 */
export function fetchTerm(term, refresh = false) {
    // 打包成一条 config 交给 request，统一补认证头与错误标准化
    return request({
        // 单学期成绩查询接口
        url: '/term',
        // 查询用 GET，参数走 query（不写进 body，便于 nginx/日志排查）
        method: 'get',
        // 只有显式刷新时才带 refresh=true：默认走缓存，减少对超星的请求与风控风险
        params: refresh ? { term, refresh: true } : { term }
    })
}

/**
 * 探活：判断本地成绩服务是否启动、滑块依赖是否就绪。
 *
 * @returns {Promise<object>} 形如 {ok, ddddocr, ...} 的健康信息
 */
export function fetchHealth() {
    // 页面进来先打这个接口，服务没起就能立刻提示，而不是等用户输完密码才报连不上
    return request({ url: '/health', method: 'get' })
}

/** 会话失效（401）时页面需要退回登录态 */
// 之所以不直接判 HTTP 401：服务端也会用 400 带业务码返回，统一按 code 判断更稳
export function isSessionError(error) {
    // 两种情况都算「需要重新登录」：会话过期、或压根没带会话
    return error && (error.code === 'SESSION_EXPIRED' || error.code === 'SESSION_REQUIRED')
}

/** localStorage 里记住上次学号的键名；只放学号，绝不放密码 */
const LAST_ID_KEY = 'gradeLastStudentId'

/** 只记学号，绝不记密码 */
// 方便下次打开页面自动填好学号，减少一次输入；密码始终要求用户手输（或走服务端 .credentials 恢复）
export function readLastStudentId() {
    try {
        // 取不到时返回空串而非 null，模板里直接绑 v-model 不会出现 "null"
        return localStorage.getItem(LAST_ID_KEY) || ''
    } catch (e) {
        // 隐私模式 / 禁用存储时 localStorage 访问会抛，降级成空学号即可，不要中断页面
        return ''
    }
}

/**
 * 记住本次登录的学号。
 *
 * @param {string} studentId 学号
 */
export function rememberStudentId(studentId) {
    try {
        // 覆盖写：只保留最近一次登录的学号，不做历史列表
        localStorage.setItem(LAST_ID_KEY, studentId)
    } catch (e) {
        // 隐私模式下 localStorage 可能不可用，忽略即可
    }
}

/** 清除记住的学号（用户主动「忘记学号」或改用别的账号时） */
export function forgetStudentId() {
    try {
        // 删键而不是置空串，避免下次读到 '' 又被当成「记住过」
        localStorage.removeItem(LAST_ID_KEY)
    } catch (e) {
        // 存储不可用时本来就没什么可删，静默忽略
    }
}

// 这三个内部函数对外暴露给 GradeView 做更细的控制（例如展示学员信息、手动清会话）
export { takeToken, readStudent, clearSession }
