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
import axios from "axios";
import {ElMessage} from "element-plus";
import router from "@/router";

const authItemName = "authorize"

const accessHeader = () => {
    return {
        'Authorization': `Bearer ${takeAccessToken()}`
    }
}

const defaultError = (error) => {
    console.error(error)
    const status = error.response?.status
    const message = error.response?.data?.message
    if (status === 429) {
        ElMessage.error(message || '请求频率过快，请稍后再试')
    } else if (!error.response) {
        ElMessage.error('无法连接服务器，请检查网络或后端服务')
    } else {
        ElMessage.error(message || '发生了一些错误，请联系管理员')
    }
}

const defaultFailure = (message, status, url) => {
    console.warn(`请求地址: ${url}, 状态码: ${status}, 错误信息: ${message}`)
    ElMessage.warning(message)
}

function takeAccessToken() {
    const str = localStorage.getItem(authItemName) || sessionStorage.getItem(authItemName);
    if(!str) return null
    const authObj = JSON.parse(str)
    if(new Date(authObj.expire) <= new Date()) {
        deleteAccessToken()
        ElMessage.warning("登录状态已过期，请重新登录！")
        return null
    }
    return authObj.token
}

function storeAccessToken(remember, token, expire, role){
    const authObj = {
        token: token,
        expire: expire,
        // 角色先存下来，后续 /admin 路由守卫直接用，不必再请求一次用户信息
        role: role || 'user'
    }
    const str = JSON.stringify(authObj)
    if(remember)
        localStorage.setItem(authItemName, str)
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
function syncRole(role) {
    if (!role) return
    const storage = localStorage.getItem(authItemName) ? localStorage
        : (sessionStorage.getItem(authItemName) ? sessionStorage : null)
    if (!storage) return
    try {
        const authObj = JSON.parse(storage.getItem(authItemName))
        if (authObj && authObj.role !== role) {
            authObj.role = role
            storage.setItem(authItemName, JSON.stringify(authObj))
        }
    } catch (e) {
        // 本地缓存损坏不影响使用，下次登录会重写
    }
}

function deleteAccessToken(redirect = false) {
    localStorage.removeItem(authItemName)
    sessionStorage.removeItem(authItemName)
    if(redirect) {
        router.push({ name: 'welcome-login' })
    }
}

function internalPost(url, data, headers, success, failure, error = defaultError){
    axios.post(url, data, { headers: headers }).then(({data}) => {
        if(data.code === 200) {
            success(data.data)
        } else if(data.code === 401) {
            failure('登录状态已过期，请重新登录！')
            deleteAccessToken(true)
        } else {
            failure(data.message, data.code, url)
        }
    }).catch(err => error(err))
}

function internalGet(url, headers, success, failure, error = defaultError){
    axios.get(url, { headers: headers }).then(({data}) => {
        if(data.code === 200) {
            success(data.data)
        } else if(data.code === 401) {
            failure('登录状态已过期，请重新登录！')
            deleteAccessToken(true)
        } else {
            failure(data.message, data.code, url)
        }
    }).catch(err => error(err))
}

function login(username, password, remember, success, failure = defaultFailure){
    internalPost('/api/auth/login', {
        username: username,
        password: password
    }, {
        'Content-Type': 'application/x-www-form-urlencoded'
    }, (data) => {
        storeAccessToken(remember, data.token, data.expire, data.role)
        ElMessage.success(`登录成功，欢迎 ${data.username} 来到我们的系统`)
        success(data)
    }, failure)
}

function post(url, data, success, failure = defaultFailure) {
    internalPost(url, data, accessHeader() , success, failure)
}

function logout(success, failure = defaultFailure){
    get('/api/auth/logout', () => {
        deleteAccessToken()
        ElMessage.success(`退出登录成功，欢迎您再次使用`)
        success()
    }, failure)
}

function get(url, success, failure = defaultFailure, error = defaultError) {
    internalGet(url, accessHeader(), success, failure, error)
}

function unauthorized() {
    return !takeAccessToken()
}

function isRoleAdmin() {
    const str = localStorage.getItem(authItemName) || sessionStorage.getItem(authItemName)
    if (!str) return false
    try {
        return JSON.parse(str).role === 'admin'
    } catch (e) {
        return false
    }
}

export { post, get, login, logout, unauthorized, isRoleAdmin, syncRole, accessHeader}
