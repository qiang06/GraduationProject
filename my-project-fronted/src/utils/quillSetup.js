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
    // 返回值直接塞进 Quill 的 modules.uploader 配置：mimetypes 决定文件框 accept，handler 是真正的上传逻辑
    return {
        // 白名单与后端 ImageController 一致，浏览器文件框据此过滤；不在列表里的文件连选都选不中
        mimetypes: IMAGE_MIMETYPES,
        /**
         * Quill 调用它时 this 已绑定为 uploader 模块实例（所以能从 this.quill 取到编辑器）。
         * 粘贴、拖拽、工具栏按钮三条路径最终都落到这里，不要以为只有点按钮才会进来。
         *
         * @param {{index: number, length: number}} range 当前选区，图片最终插到 index 处
         * @param {FileList} files 待上传文件，粘贴场景偶尔为空，下面会兜成空数组
         */
        handler(range, files) {
            // uploader 模块实例上挂着 quill 引用，这是 Quill 2 的内部约定（不是公开 API，升级时要复核）
            const quill = this.quill
            // FileList 没有 map/filter，先转成真数组；files 为 null 时给空数组，避免 Array.from(undefined) 抛错
            const all = Array.from(files || [])
            // 逐个体检：超限的当场提示并剔除，一次粘 3 张时不会因为一张太大导致整批白等
            const accepted = all.filter(file => {
                // 5MB 是后端硬限制，前端先拦能省掉一次必然失败的请求和一轮 loading
                if (file.size > IMAGE_MAX_SIZE) {
                    // 提示里带上文件名，否则用户不知道该删哪一张
                    ElMessage.warning(`图片「${file.name || '未命名'}」超过 5MB，已跳过`)
                    // false 把它从 accepted 里剔除，但其余文件继续上传
                    return false
                }
                // 大小合法，保留
                return true
            })
            // 一张都不剩就直接结束：不触发 onStart，也不会发出空的上传请求
            if (!accepted.length) return
            // 通知调用方开始转圈（三个编辑器把 v-loading 的开关传进来）
            if (onStart) onStart()
            // 并发上传：单张失败在 catch 里吃掉，不让一个 reject 拖垮整个 Promise.all
            Promise.all(accepted.map(file => apiImageCache(file).catch(e => {
                // 单张失败只弹提示，成功的那些照常插入，比整批回滚更符合用户预期
                ElMessage.warning(e.message || '图片上传失败，请稍后重试')
                // 用 null 占位，下一步 filter(Boolean) 统一剔除
                return null
            }))).then(paths => {
                // apiImageCache 返回的是 MinIO 相对路径（/cache/...），要拼成后端可访问的完整地址，
                // 否则 img 的 src 会按当前页面(5173)解析，图片 404
                const images = paths.filter(Boolean)
                    // 逐条拼 baseURL 与 /images 前缀；该前缀由后端从 MinIO 读，并带 30 天 Cache-Control
                    .map(path => axios.defaults.baseURL + '/images' + path)
                // 全部失败时 images 为空，这里直接返回，不往正文插任何东西（避免插入空 img）
                if (!images.length) return
                // 和 Quill 默认实现一致：一次 updateContents 完成「定位 + 删除选中 + 插入」
                // 先 retain 到选区起点，Delta 的坐标都相对当前文档
                const ops = [{retain: range.index}]
                // 有选中内容就先删掉再插图，行为与 Quill 自带的图片插入保持一致
                if (range.length) ops.push({delete: range.length})
                // 每张图片一个 insert op，多图按上传完成顺序接在选区处
                images.forEach(url => ops.push({insert: {image: url}}))
                // 第二个参数 'user' 让这次修改进入撤销栈，用户按 Ctrl+Z 可以撤回图片；不传会被当成程序改动
                quill.updateContents({ops}, 'user')
                // 插图后把光标移到图片之后并收起选区，否则接着打字会把第一张图覆盖掉
                quill.setSelection(range.index + images.length, 0)
            }).finally(() => {
                // 成功失败都要收尾，否则 onStart 开出来的 loading 会一直转
                if (onEnd) onEnd()
            })
        }
    }
}
