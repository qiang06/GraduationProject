/**
 * 在线图书馆「档案册」风格的格式化工具。
 *
 * 编号规则见 docs/library-redesign/01-设计规范.md §2：
 * 资源编号统一按主键补零成 5 位，前面加 WK- 前缀（Wenku 风格的书号），
 * 列表页/详情页/阅读器右上角必须显示同一个编号。
 */

/** 主键 → WK-00014 形式的书号 */
export function archiveFileCode(id) {
    const n = Number(id)
    if (!Number.isFinite(n) || n <= 0) return 'WK-—'
    return 'WK-' + String(Math.trunc(n)).padStart(5, '0')
}

/** 主键 → NO.14（封面编号带用，不补零） */
export function archiveCoverNo(id) {
    const n = Number(id)
    return Number.isFinite(n) && n > 0 ? 'NO.' + Math.trunc(n) : 'NO.—'
}

/** 字节数 → 468 KB / 2.4 MB；0 或非法值返回空串（调用方据此决定是否显示分隔符） */
export function archiveFileSize(bytes) {
    const n = Number(bytes)
    if (!Number.isFinite(n) || n <= 0) return ''
    if (n < 1024) return n + ' B'
    if (n < 1024 * 1024) return Math.round(n / 1024) + ' KB'
    return (n / 1024 / 1024).toFixed(1) + ' MB'
}

/** 文件类型 → 展示用大写标签（pdf → PDF） */
export function archiveFileType(type) {
    return (type || '').toUpperCase()
}

/**
 * 一行式「借阅状态」：EPUB · 466 KB · 已读 37%
 * 无文件时返回「外部链接 ↗」或「暂无可读文件」，和样张 01 的三种行尾一一对应。
 */
export function archiveFileLine(item) {
    if (item?.fileType || item?.fileUrl) {
        const parts = [archiveFileType(item.fileType), archiveFileSize(item.fileSize)].filter(Boolean)
        return parts.join(' · ') || '站内文件'
    }
    if (item?.url) return '外部链接 ↗'
    return '暂无可读文件'
}
