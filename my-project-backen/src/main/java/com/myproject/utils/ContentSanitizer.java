package com.myproject.utils;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 富文本内容白名单过滤。
 *
 * 帖子正文以 HTML 存储，前端直接用 v-html 渲染，因此必须在入库前过滤：
 * 否则任何登录用户只要绕过编辑器直接调接口，就能发一篇带 script 或 img onerror 的帖子，
 * 其他用户一打开就中招（存储型 XSS）。
 *
 * 注意：这是“入库前过滤”，只能挡住新内容，历史脏数据不会被自动修复。
 *
 * <p>实现方式：jsoup 的 {@link Cleaner} 走白名单（默认「全禁再逐项放行」），
 * 而不是自己写正则去删标签 —— 正则处理嵌套 HTML 一定会漏，而 Cleaner 是真解析后重建 DOM。
 *
 * <p>两个容易踩的点：
 * <ul>
 *   <li>白名单必须放行 {@code style} 属性，否则 Quill 的字体颜色、对齐、缩进会被静默丢掉，
 *       用户会以为「编辑器坏了」；而 {@code style} 内容 jsoup 不校验，所以额外用
 *       {@link #stripDangerousStyles} 剔除 {@code url()} / {@code expression()} 这类可执行写法；</li>
 *   <li>必须关掉 prettyPrint，否则 jsoup 会往输出里插换行与缩进，
 *       正文被反复编辑后空白会越积越多。</li>
 * </ul>
 *
 * <p>架构位置：{@code TopicPostServiceImpl} / {@code CommentServiceImpl} 在写库前调用
 * {@link #sanitize(String)}，本类不依赖任何其它 Bean，是无状态单例。
 */
@Component
public class ContentSanitizer {

    /** 白名单实例：启动时构建一次即可复用，Cleaner 每次调用新建（它内部会持有中间状态） */
    private final Safelist safelist;

    /**
     * 构建白名单。
     *
     * <p>策略是「先 {@code Safelist.none()} 全禁，再逐项放行」，比用 {@code basic()} 再删减更安全：
     * basic 允许的标签集合随 jsoup 版本变化，一旦升级就可能悄悄放开新标签。
     */
    public ContentSanitizer() {
        // 从「什么都不允许」起步，后续每一项放行都是显式决策，便于审计
        this.safelist = Safelist.none()
                // Quill 编辑器实际会产出的标签
                .addTags("p", "br", "span", "div", "hr",
                        "strong", "b", "em", "i", "u", "s", "strike", "sub", "sup",
                        "blockquote", "pre", "code",
                        "h1", "h2", "h3", "h4", "h5", "h6",
                        "ol", "ul", "li", "a", "img")
                // 对齐、字号、缩进靠 class（ql-align-*、ql-size-*、ql-indent-*）；
                // style 必须放行，否则 Quill 的字体颜色与背景色会被静默丢弃，
                // 危险写法由 stripDangerousStyles 兜底剔除
                // 用 ":all" 一次性给所有已放行标签加属性，省得逐个标签重复声明
                .addAttributes(":all", "class", "style")
                // 链接额外需要 href/title/target/rel；rel=nofollow noopener 是前端插入外链时的防钓鱼写法
                .addAttributes("a", "href", "title", "target", "rel")
                // 图片只认这四个属性：宽高用于保持原比例，alt 用于无障碍与加载失败提示
                .addAttributes("img", "src", "alt", "width", "height")
                // 有序列表的 start 属性（从第几项开始编号），Quill 的续编号依赖它
                .addAttributes("ol", "start")
                // 协议白名单：链接只允许 http/https/mailto，挡掉 javascript: 与 data: 伪协议
                .addProtocols("a", "href", "http", "https", "mailto")
                // 图片来源只允许 http/https（MinIO 拼接出的完整地址），挡掉 data:image/svg 这类可带脚本的载荷
                .addProtocols("img", "src", "http", "https");
    }

    /**
     * 过滤正文 HTML。null 与空白原样返回，交给上层校验处理。
     *
     * <p>之所以不在这里把空串也拦成异常，是因为「正文能不能为空」属于业务规则
     * （发帖要求非空、编辑时允许清空），由 Controller/Service 按场景决定更合适。
     *
     * @param html 用户提交的富文本片段
     * @return 过滤后的 HTML；输入为 null 或空白时原样返回
     */
    public String sanitize(String html) {
        // 空值原样返回：让上层按业务规则报错，工具类不替它做判断
        if (html == null || html.isBlank()) {
            return html;
        }
        // 解析成 body 片段（正文不是完整文档），此时得到的 DOM 已经是浏览器语义，脏标签都在
        Document dirty = Jsoup.parseBodyFragment(html);
        // 关闭美化输出，否则后面 clean 出来的结果会带缩进换行，与前端编辑器的空行叠加
        dirty.outputSettings().prettyPrint(false);

        // 白名单清洗：所有不在白名单里的标签被拆掉（保留其文本），属性被删，伪协议链接被清空
        Document clean = new Cleaner(safelist).clean(dirty);
        // clean 会带回自己的 outputSettings，这里再关一次，确保最终输出没有多余空白
        clean.outputSettings().prettyPrint(false);

        // 逐元素剔除可执行的 style 内容（jsoup 只校验标签和协议，不校验 CSS 值）
        this.stripDangerousStyles(clean);
        // 去掉被白名单剥掉 src/非法协议后剩下的空 img，避免评论里出现破图
        // 注意属性选择器写的是 :not([src])，只挑「没有 src」的；src 为空的（src=""）也要单独处理
        for (Element img : clean.select("img:not([src])")) {
            // 直接删元素而不是留空壳：空 img 在部分浏览器里会渲染成 20×20 的破图标
            img.remove();
        }
        // 只返回 body 内部 HTML：外层 <html><body> 是 parseBodyFragment 造的，不能存进库
        return clean.body().html();
    }

    /**
     * jsoup 的白名单不检查 style 内容，这里额外剔除可执行、可外链的写法。
     * 保留 style 是为了不破坏 Quill 的颜色与对齐，但绝不放行 url()、expression()、@import。
     *
     * <p>判断方式是最朴素的「小写后子串匹配」：CSS 里这些关键字没有合法别名，
     * 而写 CSS 解析器只为过滤六个关键字，成本与收益不成比例。
     * 宁可误杀一条带 url() 的背景图，也不能放过一个能外发请求或执行脚本的入口。
     *
     * @param document 已清洗过的文档，就地修改（移除危险元素上的整个 style 属性）
     */
    private void stripDangerousStyles(Document document) {
        // 只遍历带 style 的元素：绝大多数标签没有内联样式，这样能省掉大量 attr 取值
        for (Element element : document.select("[style]")) {
            // 统一转小写再比对，绕过 URL()、Expression() 这类大小写变形
            String style = element.attr("style").toLowerCase(Locale.ROOT);
            // 任一关键字命中即判危险：六条覆盖 IE 表达式、@import 外链、绑定与伪协议
            boolean dangerous = style.contains("url(")
                    || style.contains("expression")
                    || style.contains("@import")
                    || style.contains("javascript:")
                    || style.contains("behavior:")
                    || style.contains("-moz-binding");
            // 命中就整条 style 删掉，而不是试图正则修补 —— 修补容易被嵌套引号绕过
            if (dangerous) {
                element.removeAttr("style");
            }
        }
    }
}
