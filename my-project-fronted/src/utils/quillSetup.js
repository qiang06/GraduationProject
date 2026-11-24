/**
 * 三个富文本（发帖 TopicEditor、评论 CommentEditor、管理端公告 RichTextEditor）共用的 Quill 配置。
 *
 * 统一在这里做三件事，页面里不要各自再配一遍：
 *   1. 注册 imageResize 模块（点击图片出现拖拽手柄改尺寸）；
 *   2. 提供 createImageUploader()：Quill 2 内置 uploader 模块的实现，工具栏「图片」按钮、
 *      粘贴、拖拽三条路径都走它，上传后用服务器返回的地址替换默认的 base64；
 *   3. 暴露 IMAGE_MIMETYPES / IMAGE_MAX_SIZE 供模板判断 accept 与提示文案。
 *
 * 历史包袱见 createImageUploader() 的注释与 AGENTS.md 坑 35：不要再引入 ImageExtend。
 */
import {Quill} from '@vueup/vue-quill'
import ImageResize from 'quill-image-resize-vue'
import axios from 'axios'
import {ElMessage} from 'element-plus'
import {apiImageCache} from '@/net/api'

// 图片缩放模块（点击图片出现拖拽手柄）。overwrite=true 避免多个编辑器重复注册时告警
Quill.register('modules/imageResize', ImageResize, true)

/** 允许上传的图片类型，同时决定工具栏文件选择框的 accept 过滤 */
export const IMAGE_MIMETYPES = ['image/png', 'image/jpeg', 'image/gif', 'image/webp']

/** 与后端 ImageController 的 5MB 上限保持一致 */
export const IMAGE_MAX_SIZE = 5 * 1024 * 1024

/**
 * 图片上传处理器：交给 Quill 2 自带的 uploader 模块统一调度。
 *
 * 为什么不再用 quill-image-super-solution-module 的 ImageExtend：
 * 那是给 Quill 1 写的，它会自己挂一个 paste 监听，而 `@vueup/vue-quill` 1.5 用的是 quill 2.0，
 * Quill 2 的 Clipboard 模块本身就会处理粘贴 —— 于是粘贴一次会插入两遍：
 *   · 粘贴文字：Quill 2 插一次 + ImageExtend 用 insertText 再插一次（它的判断写的是
 *     `["text/plain","text/html"].indexOf(item.types)`，而 DataTransferItem 根本没有 types 属性，
 *     indexOf(undefined) 返回 -1，-1 在 if 里是真值，所以永远会走进去）；
 *   · 粘贴图片：Quill 2 走内置 uploader（默认转 base64 直接塞进正文）+ ImageExtend 再传一次服务器。
 * 现在只保留 Quill 2 的 uploader 一条路径，粘贴、拖拽、工具栏「图片」按钮都走这里。
 *
 * @param {{onStart?: Function, onEnd?: Function}} hooks 上传开始/结束（用于 v-loading）
 */
export function createImageUploader({onStart, onEnd} = {}) {
    return {
        mimetypes: IMAGE_MIMETYPES,
        handler(range, files) {
            const quill = this.quill
            const all = Array.from(files || [])
            const accepted = all.filter(file => {
                if (file.size > IMAGE_MAX_SIZE) {
                    ElMessage.warning(`图片「${file.name || '未命名'}」超过 5MB，已跳过`)
                    return false
                }
                return true
            })
            if (!accepted.length) return
            if (onStart) onStart()
            Promise.all(accepted.map(file => apiImageCache(file).catch(e => {
                ElMessage.warning(e.message || '图片上传失败，请稍后重试')
                return null
            }))).then(paths => {
                // apiImageCache 返回的是 MinIO 相对路径（/cache/...），要拼成后端可访问的完整地址，
                // 否则 img 的 src 会按当前页面(5173)解析，图片 404
                const images = paths.filter(Boolean)
                    .map(path => axios.defaults.baseURL + '/images' + path)
                if (!images.length) return
                // 和 Quill 默认实现一致：一次 updateContents 完成「定位 + 删除选中 + 插入」
                const ops = [{retain: range.index}]
                if (range.length) ops.push({delete: range.length})
                images.forEach(url => ops.push({insert: {image: url}}))
                quill.updateContents({ops}, 'user')
                quill.setSelection(range.index + images.length, 0)
            }).finally(() => {
                if (onEnd) onEnd()
            })
        }
    }
}
