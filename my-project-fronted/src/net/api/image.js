/**
 * 图片上传接口（net/api/image.js）。
 *
 * 后端两个入口：`/api/image/cache`（≤5MB，帖子/评论/公告正文用）和 `/api/image/avatar`（≤100KB）。
 * 本文件只封装前者；头像走 el-upload 直传，见 views/settings/UserSetting.vue。
 * 返回值是 MinIO 相对路径，显示时必须拼 baseURL + '/images'（AGENTS.md 坑 35）。
 *
 * 这里刻意不用 net/index.js 的 post：那个封装默认按 JSON 处理响应体并统一弹错误提示，
 * 而富文本上传需要一个「失败就 throw」的 Promise —— Quill 2 的 uploader 只认 Promise，
 * 弹不弹 toast 由上传组件自己决定（超 5MB 时要给出「已跳过」的具体提示）。
 * 所以这里直接用 axios 原生 post + accessHeader()，手动把 RestBean 的 message 转成 Error。
 */
import axios from 'axios'
import {accessHeader} from '@/net'

/**
 * 上传一张图片到服务器（帖子/评论/公告的富文本共用）。
 *
 * 走 `/api/image/cache`（后端限制 5MB），返回 MinIO 相对路径（如 `/cache/20261024/xxx`），
 * 完整 URL 由调用方拼 `axios.defaults.baseURL + '/images' + path`。
 * 失败时抛 Error，message 直接取自后端的 RestBean。
 */
export const apiImageCache = (file) => {
    // 必须用 FormData：后端接口是 multipart，字段名固定为 file，改成别的名字后端直接 400
    const form = new FormData()
    // 文件名原样带上，后端按原始扩展名决定落盘后缀；5MB 的限制在 Controller 里按字节校验
    form.append('file', file)
    // 手动带 accessHeader()（Authorization: Bearer …）：这个请求绕过了 net/index.js 的拦截器链
    return axios.post('/api/image/cache', form, {headers: accessHeader()})
        .then(({data}) => {
            // 只认 code === 200 且 data 非空：后端成功时 data 才是路径字符串，其它情况一律当失败
            if (data.code === 200 && data.data) return data.data
            // 业务失败（如超限、类型不支持）HTTP 仍是 200，必须自己判 code 再抛
            throw new Error(data.message || '图片上传失败')
        })
        .catch(err => {
            // 把 axios 的 error 拆开：优先用后端 RestBean 里的可读文案（如「文件大小超过 5MB」），
            // 拿不到（网络错误、超时）就原样抛回，让调用方按 instanceof Error 兜底
            throw err.response?.data?.message ? new Error(err.response.data.message) : err
        })
}
