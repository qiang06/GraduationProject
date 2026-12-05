/**
 * 在线图书馆「档案册」风格的格式化工具。
 *
 * 编号规则见 docs/library-redesign/01-设计规范.md §2：
 * 资源编号统一按主键补零成 5 位，前面加 WK- 前缀（Wenku 风格的书号），
 * 列表页/详情页/阅读器右上角必须显示同一个编号。
 */

/** 主键 → WK-00014 形式的书号 */
export function archiveFileCode(id) {
    // 先统一转 Number：详情接口回的是数字，但列表接口的 JSON 字段偶尔是字符串，直接补零会得到 'WK-abc'
    const n = Number(id)
    // 非法输入（undefined / 'abc' / 0 / 负数）用长横线占位，避免页面上出现 WK-NaN 这种脏数据
    if (!Number.isFinite(n) || n <= 0) return 'WK-—'
    // trunc 先截掉小数（防有人传 14.9 得 WK-14.9），padStart 补零到 5 位；超过 5 位故意不截断，原样显示
    return 'WK-' + String(Math.trunc(n)).padStart(5, '0')
}

/** 主键 → NO.14（封面编号带用，不补零） */
export function archiveCoverNo(id) {
    // 和 archiveFileCode 一样先做数字归一，封面带空间只有几厘米宽，补零会挤占书名位置
    const n = Number(id)
    // 三元一并兜住非法值；Math.trunc 保证不会出现 NO.14.3 这种带小数的编号
    return Number.isFinite(n) && n > 0 ? 'NO.' + Math.trunc(n) : 'NO.—'
}

/** 字节数 → 468 KB / 2.4 MB；0 或非法值返回空串（调用方据此决定是否显示分隔符） */
export function archiveFileSize(bytes) {
    // file_size 在库里是 BIGINT，JSON 过来可能是字符串，统一转数字再做区间比较
    const n = Number(bytes)
    // 这里必须返回空串而不是「0 B」：archiveFileLine 用 filter(Boolean) 过滤，'0 B' 是真值会被当成有效内容显示
    if (!Number.isFinite(n) || n <= 0) return ''
    // 1KB 以下保留原始字节数，B 单位没有四舍五入的意义
    if (n < 1024) return n + ' B'
    // 1MB 以下取整数 KB，档案册版式里小数位只会让行尾变长
    if (n < 1024 * 1024) return Math.round(n / 1024) + ' KB'
    // 1MB 以上保留 1 位小数，2.4 MB 比 2457 KB 更容易扫读
    return (n / 1024 / 1024).toFixed(1) + ' MB'
}

/** 文件类型 → 展示用大写标签（pdf → PDF） */
export function archiveFileType(type) {
    // type 可能为 null（p6 之前登记的老资源没有 file_type），先兜成空串再大写，否则会抛 TypeError
    return (type || '').toUpperCase()
}

/**
 * 一行式「借阅状态」：EPUB · 466 KB · 已读 37%
 * 无文件时返回「外部链接 ↗」或「暂无可读文件」，和样张 01 的三种行尾一一对应。
 */
export function archiveFileLine(item) {
    // 只要 fileType / fileUrl 任一存在就说明有站内文件，优先展示它（比外链体验好，能直接翻页）
    if (item?.fileType || item?.fileUrl) {
        // 类型与大小各自可能为空，filter(Boolean) 去掉空串，避免拼出「EPUB · 」这种尾随分隔符
        const parts = [archiveFileType(item.fileType), archiveFileSize(item.fileSize)].filter(Boolean)
        // 两者都为空时补一句「站内文件」，保证这一行不会渲染成空白
        return parts.join(' · ') || '站内文件'
    }
    // 没有站内文件但配了外链：标注箭头，提示点击后会跳出本站
    if (item?.url) return '外部链接 ↗'
    // 两个字段都空：管理员只做了书目登记，既没传书也没给链接，阅读按钮应保持禁用
    return '暂无可读文件'
}
