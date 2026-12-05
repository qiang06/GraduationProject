package com.myproject.utils;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 帖子正文 → 列表页所需的摘要与封面。
 *
 * <p>正文存在两种历史格式，都要兼容：
 * <ul>
 *   <li><b>HTML</b>：当前 {@code TopicEditor} 提交的格式（{@code quill.root.innerHTML}）</li>
 *   <li><b>Quill Delta JSON</b>：早期版本遗留，形如 {@code {"ops":[{"insert":"..."}]}}。
 *       详情页已在前端用 deltaToHtml 兼容，列表页同样不能把整段 JSON 当正文展示出来。</li>
 * </ul>
 *
 * <p>列表页只展示摘要与一张封面，不整段下发正文：正文是富文本，
 * 一页 10 条帖子若全部渲染会连带加载几十张图片，首屏明显变慢且排版难以对齐。
 *
 * <p>本类是无状态单例（只被 Spring 注入后调用，没有成员变量），
 * 被 {@code TopicPostServiceImpl} 在拼列表 VO 时逐条调用，
 * 它只做「纯文本化 + 截断」这类无副作用的转换，不读写数据库、不抛业务异常。
 */
@Component
public class ContentPreview {

    /** 默认摘要长度，超出截断并追加省略号 */
    public static final int DEFAULT_MAX_LENGTH = 100;

    /** Delta 格式的起始特征，用于区分两种正文格式 */
    private static final String DELTA_PREFIX = "{\"ops\":";

    /**
     * 用默认长度（{@link #DEFAULT_MAX_LENGTH}）生成摘要的便捷重载。
     *
     * @param html 帖子正文，允许为 null 或空白
     * @return 纯文本摘要，最长 100 字 + 省略号；输入为空时返回空串
     */
    public String preview(String html) {
        // 直接委托给带长度参数的版本，避免两处维护不同的截断逻辑
        return preview(html, DEFAULT_MAX_LENGTH);
    }

    /**
     * 把正文压成一行纯文本摘要。
     *
     * @param html      帖子正文，允许为 null 或空白
     * @param maxLength 最大字符数，需为正数
     * @return 纯文本摘要；输入为空时返回空串（调用方无需再做 null 判断）
     */
    public String preview(String html, int maxLength) {
        // 空正文直接给空串：调用方（列表 VO）可以无脑拼到模板里，不用到处判空
        if (html == null || html.isBlank()) {
            return "";
        }
        // 按格式分流：Delta 要遍历 ops 取 insert 文本，HTML 交给 jsoup 解析，两条路不能混用
        String text = isDelta(html) ? deltaPlainText(html) : htmlPlainText(html);
        // 收尾统一压缩空白 + 截断，两种格式共用同一套输出规范
        return truncate(text, maxLength);
    }

    /**
     * 取出正文中的第一张图片地址，用作列表页封面缩略图。
     *
     * <p>只取第一张：每张卡片配一张缩略图即可。若把正文里的图片全部渲染到列表，
     * 一页 10 条帖子会触发几十个图片请求。
     *
     * @param html 帖子正文，允许为 null 或空白
     * @return 图片地址；正文无图、或地址协议不安全时返回 null
     */
    public String coverImage(String html) {
        // 空正文没有图可取，返回 null 让前端回退到纯文字卡片
        if (html == null || html.isBlank()) {
            return null;
        }
        // 老数据是 Delta：图片藏在 {"insert":{"image":"..."}} 里，要单独解析
        if (isDelta(html)) {
            return deltaCoverImage(html);
        }
        // HTML 分支：先按片段解析再找第一个带 src 的 img，比正则可靠（不会误伤注释和属性里的 img 字样）
        Element img = Jsoup.parseBodyFragment(html).selectFirst("img[src]");
        // 正文里没有图片（纯文字帖）时给 null，这是最常见的情况
        if (img == null) {
            return null;
        }
        // trim 掉属性里可能带的空白，避免浏览器把 url 解析成相对当前页的错误地址
        String src = img.attr("src").trim();
        // 只放行 http/https/站内相对路径：历史数据可能残留 javascript: 或 data: 伪协议
        return isSafeImageUrl(src) ? src : null;
    }

    // ------------------------------------------------------------------
    // HTML 分支
    // ------------------------------------------------------------------

    /**
     * HTML 正文 → 纯文本。
     *
     * <p>三条取舍：图片整个删掉（保留 alt 会把「图片说明」混进摘要）、
     * {@code <br>} 换成空格（否则两行文字会粘成一串）、
     * 最后用 jsoup 的 {@code text()} 拿「浏览器眼里可见的文字」，
     * 这样 {@code <p>} 之间的换行、实体转义都已经被处理掉了。
     *
     * @param html 已确认非空的 HTML 片段
     * @return 纯文本，可能仍含连续空白（由 truncate 统一压缩）
     */
    private String htmlPlainText(String html) {
        // 按 body 片段解析：正文不是完整文档，没有 html/head，用 parseBodyFragment 才不会凭空造出结构
        Document doc = Jsoup.parseBodyFragment(html);
        // 摘要不展示图片：去掉元素本身，避免把 alt 文本混进摘要
        doc.select("img").remove();
        // <br> 本身不产生文本，换成空格，避免 "第一行第二行" 粘连
        doc.select("br").after(" ");
        // text() 取所有可见文字并按块级元素自动分词，副作用的空白留给 truncate 统一压缩
        return doc.body().text();
    }

    // ------------------------------------------------------------------
    // Quill Delta JSON 分支
    // ------------------------------------------------------------------

    /**
     * 判断正文是不是早期遗留的 Quill Delta JSON。
     *
     * <p>只看开头是否为 {@code {"ops":}：Delta 的规范写死了 ops 在最外层，
     * 而当前 HTML 正文必然以 {@code <} 开头，所以这个判断不会误伤。
     * 用 {@code stripLeading()} 是因为历史数据有可能带前导换行。
     *
     * @param content 正文，调用方保证非空
     * @return true 表示按 Delta 解析
     */
    private boolean isDelta(String content) {
        // 去掉前导空白再比前缀，避免带换行的旧数据被误判成 HTML
        return content.stripLeading().startsWith(DELTA_PREFIX);
    }

    /**
     * 从 Delta JSON 里取出 ops 数组。
     *
     * @param deltaJson Delta 原文
     * @return ops 数组；解析失败或结构不符时返回 null（调用方按「无内容」处理）
     */
    private JSONArray deltaOps(String deltaJson) {
        try {
            // 先解析成对象再取 ops：直接 parseArray 会因最外层是对象而抛异常
            JSONObject root = JSON.parseObject(deltaJson);
            // root 可能为 null（空串、"null" 这类脏数据），此时也没有 ops 可取
            return root == null ? null : root.getJSONArray("ops");
        } catch (Exception e) {
            // 历史脏数据解析失败时降级为空，不让列表页整体报错
            return null;
        }
    }

    /**
     * Delta → 纯文本。
     *
     * <p>只拼 {@code insert} 为字符串的 op：为对象时是嵌入内容（图片、公式等），
     * 摘要里直接跳过，否则摘要会出现一串 JSON 花括号。
     *
     * @param deltaJson Delta 原文
     * @return 纯文本（未压缩空白）；解析失败返回空串
     */
    private String deltaPlainText(String deltaJson) {
        // 先取 ops；失败时返回空串而不是 null，这样上层的 truncate 不用再判空
        JSONArray ops = deltaOps(deltaJson);
        // 拿不到 ops 说明不是合法 Delta，摘要留空即可
        if (ops == null) {
            return "";
        }
        // 用 StringBuilder 顺序拼接：一次发帖可能有几十个 op，避免字符串加号反复复制
        StringBuilder text = new StringBuilder();
        // 按下标遍历：JSONArray 是 List，getJSONObject 比 for-each 取值更直接
        for (int i = 0; i < ops.size(); i++) {
            // 取第 i 个 op，个别脏数据元素不是对象，getJSONObject 会返回 null
            JSONObject op = ops.getJSONObject(i);
            // op 为 null 时用 null 占位，避免空指针
            Object insert = op == null ? null : op.get("insert");
            // insert 为字符串才是文本；为对象时是嵌入内容（图片等），摘要里跳过
            if (insert instanceof String value) {
                // 追加纯文本片段，不改动其中的换行（压缩空白在 truncate 里做）
                text.append(value);
            }
        }
        // 转成普通字符串交还上层
        return text.toString();
    }

    /**
     * Delta 分支的封面提取：找出第一个安全的图片地址。
     *
     * @param deltaJson Delta 原文
     * @return 图片地址；没有图片或地址不安全时返回 null
     */
    private String deltaCoverImage(String deltaJson) {
        // 同文本分支：解析失败就没有图可取
        JSONArray ops = deltaOps(deltaJson);
        // 无 ops 直接返回 null
        if (ops == null) {
            return null;
        }
        // 顺序遍历，一旦找到第一张合法图片就立即返回（顺序即正文中出现的先后）
        for (int i = 0; i < ops.size(); i++) {
            // 取第 i 个 op，脏数据可能为 null
            JSONObject op = ops.getJSONObject(i);
            // op 为 null 时占位，下面 instanceof 自然不成立
            Object insert = op == null ? null : op.get("insert");
            // Delta 的图片形如 {"insert":{"image":"http://..."}}
            if (insert instanceof JSONObject embed) {
                // 取图片地址，非图片嵌入（公式等）这里是 null
                String url = embed.getString("image");
                // 只放行 http/https/站内相对路径，挡掉 javascript:、data: 之类的伪协议
                if (isSafeImageUrl(url)) {
                    // trim 后返回，避免属性里残留空白导致地址失效
                    return url.trim();
                }
            }
        }
        // 遍历完都没有合法图片
        return null;
    }

    // ------------------------------------------------------------------
    // 公共处理
    // ------------------------------------------------------------------

    /**
     * 历史数据可能绕过入库过滤，这里再挡一次 javascript:、data: 等伪协议。
     */
    private boolean isSafeImageUrl(String url) {
        // null 与空白串都视为无效：调用方不必各自判空
        if (url == null || url.isBlank()) {
            return false;
        }
        // 转小写比较，避免 HtTpS: 这种大小写混写绕过判断
        String lower = url.trim().toLowerCase(Locale.ROOT);
        // 前两种是外链（MinIO 拼出来的完整地址），第三种是站内相对路径 /cache/xxx、/images/xxx
        return lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("/");
    }

    /**
     * 压缩空白并截断到指定长度。
     *
     * @param text      待处理文本（可能含大量换行与 &nbsp;）
     * @param maxLength 最大字符数，超过则截断并补省略号
     * @return 单行摘要
     */
    private String truncate(String text, int maxLength) {
        // 先归一化空白，再判长度：否则「只剩空白」的正文会算出很长的长度
        String normalized = normalize(text);
        // 没超长就整段返回，不加省略号（避免 100 字的帖子末尾多一个「…」）
        if (normalized.length() <= maxLength) {
            return normalized;
        }
        // 超长才截断：substring 按 UTF-16 计，表情符号可能被切开，但摘要里不会出现成对 emoji 的破坏性影响
        return normalized.substring(0, maxLength) + "…";
    }

    /** 富文本常见 &nbsp;（U+00A0）与连续空白，统一压成单个空格 */
    private String normalize(String text) {
        // 先把 U+00A0 换成普通空格，再正则把连续空白（含换行、制表符）压成一个空格，最后去首尾
        return text.replace('\u00a0', ' ').replaceAll("\\s+", " ").trim();
    }
}
