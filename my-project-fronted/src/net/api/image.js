/**
 * 图片上传接口（net/api/image.js）。
 *
 * 后端两个入口：`/api/image/cache`（≤5MB，帖子/评论/公告正文用）和 `/api/image/avatar`（≤100KB）。
 * 本文件只封装前者；头像走 el-upload 直传，见 views/settings/UserSetting.vue。
 * 返回值是 MinIO 相对路径，显示时必须拼 baseURL + '/images'（AGENTS.md 坑 35）。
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
    const form = new FormData()
    form.append('file', file)
    return axios.post('/api/image/cache', form, {headers: accessHeader()})
        .then(({data}) => {
            if (data.code === 200 && data.data) return data.data
            throw new Error(data.message || '图片上传失败')
        })
        .catch(err => {
            throw err.response?.data?.message ? new Error(err.response.data.message) : err
        })
}
