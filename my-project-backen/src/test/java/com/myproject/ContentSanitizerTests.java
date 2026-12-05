package com.myproject;

import com.myproject.utils.ContentSanitizer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 正文白名单过滤：既要不放过攻击载荷，也不能误伤正常格式。
 * <p>过滤发生在入库前（发帖、评论、公告、教务通知都要过一遍），所以这里每个用例都对应
 * 一类真实风险：断言过松是 XSS 被存进库，断言过紧是全站帖子的图片、对齐、颜色全部失效。
 * <p>紧的那一侧更难排查（用户只会说「图没了」），所以专门留了 {@code keepsRealQuillOutputIntact}
 * 用编辑器真实产出的结构做防回归。
 * <p>被测的 {@code ContentSanitizer} 基于 jsoup 白名单，没有 Spring 依赖，可以直接 new。
 */
class ContentSanitizerTests {

    /** 过滤器本身无状态（白名单是类级常量），整个测试类共用一个实例 */
    private final ContentSanitizer sanitizer = new ContentSanitizer();

    /** 白名单直接丢弃 script/iframe/svg 整段，并剥掉 img 上的 onerror 事件属性 */
    @Test
    void removesScriptAndEventHandlers() {
        // 一份综合攻击载荷：脚本标签、事件属性、外部 iframe、内联 svg，四种载体各走不同分支
        String attack = "<p>正常文字</p><script>alert(1)</script>"
                + "<img src=\"http://localhost:8080/images/cache/a.png\" onerror=\"alert(2)\">"
                + "<iframe src=\"http://evil.com\"></iframe>"
                + "<svg onload=\"alert(3)\"></svg>";
        // 走一遍白名单：非白名单标签整段丢弃，白名单标签上的非白名单属性被剥掉
        String clean = sanitizer.sanitize(attack);
        // 打到控制台，失败时能直接看到「到底漏了什么」，比只看断言消息省事
        System.out.println("攻击载荷过滤后 -> " + clean);

        // script 整段必须消失：只剥标签而保留内容，会把 alert(1) 当正文显示出来
        assertFalse(clean.contains("<script"), "script 未被移除");
        // onerror 是图片加载失败时的执行点，属性必须被剥
        assertFalse(clean.contains("onerror"), "onerror 未被移除");
        // iframe 能整页嵌套外部站点，钓鱼与点击劫持都靠它
        assertFalse(clean.contains("<iframe"), "iframe 未被移除");
        // svg 里的 onload、animate 同样可以执行脚本，整段丢弃最省心
        assertFalse(clean.contains("<svg"), "svg 未被移除");
        // 兜底断言：即使标签被剥，任何 alert( 都不该残留（塞在样式或属性里也算）
        assertFalse(clean.contains("alert("), "残留了可执行代码");
        // 反向验证：正常文字必须留下，说明过滤没有狠到把正文一起清空
        assertTrue(clean.contains("正常文字"), "误删了正常文字");
    }

    /** 只剥 href，链接文字要保留，否则正文会缺字 */
    @Test
    void stripsJavascriptUrls() {
        // a 标签本身是白名单（正文需要外链），危险的是 href 里的 javascript: 伪协议
        String clean = sanitizer.sanitize("<a href=\"javascript:alert(1)\">点我</a>");
        // 打印过滤结果，便于确认最终 a 标签长什么样（是只剩文字还是留了空 href）
        System.out.println("javascript 链接过滤后 -> " + clean);
        // 协议前缀不能残留，否则浏览器仍会把它当可点击的脚本地址
        assertFalse(clean.contains("javascript:"), "javascript: 协议未被移除");
        // 链接文字属于正文，剥属性时不能连文字一起删
        assertTrue(clean.contains("点我"), "误删了链接文字");
    }

    /** style 是放行的，所以必须自己挡掉 {@code url()}（可指向 javascript:）；颜色是 Quill 的常用功能，不能一起删 */
    @Test
    void stripsDangerousInlineStylesButKeepsColors() {
        // 两段对照：一段在 style 里塞 url(javascript:)，一段是 Quill 生成的正常 color
        String dirty = "<span style=\"background:url(javascript:alert(1))\">x</span>"
                + "<span style=\"color: rgb(230, 0, 0);\">红字</span>";
        // 走一遍白名单过滤，重点看 style 是被改写而不是被整段丢弃
        String clean = sanitizer.sanitize(dirty);
        // 打印结果，确认危险样式被清掉后 style 属性本身还在不在
        System.out.println("样式过滤后 -> " + clean);

        // url(...) 能在 background 里加载外部资源甚至触发脚本，必须从 style 里清掉
        assertFalse(clean.contains("url("), "危险 url() 未被移除");
        // 第二段红字的文字不能被误删
        assertTrue(clean.contains("红字"), "误删了正文");
        // color 是编辑器调色功能的基础，一并删掉用户就没法给文字上色了
        assertTrue(clean.contains("color"), "误删了正常的颜色样式（Quill 会用到）");
    }

    /** 防回归：过滤过狠会让所有帖子图片、对齐、列表失效，比放过一个 XSS 更难排查 */
    @Test
    void keepsRealQuillOutputIntact() {
        // 取自本项目编辑器真实会产出的结构，含绝对图片地址
        String quill = "<p class=\"ql-align-center\"><strong>标题</strong>"
                + "<span style=\"color: rgb(230, 0, 0);\">红色</span></p>"
                + "<p><img src=\"http://localhost:8080/images/cache/20260918/abc.png\" "
                + "style=\"max-width:100%\"></p>"
                + "<ol><li>第一项</li></ol>";
        // 对真实正文跑过滤：这一步的输出就是最终入库的内容
        String clean = sanitizer.sanitize(quill);
        // 打印过滤后的 HTML，方便比对白名单到底漏了哪个标签或属性
        System.out.println("正常内容过滤后 -> " + clean);

        // 图片绝对地址是帖子视觉的核心，被删就是全站图片空白
        assertTrue(clean.contains("http://localhost:8080/images/cache/20260918/abc.png"),
                "把正常图片地址删掉了，这会导致所有帖子图片失效");
        // Quill 的对齐靠 class 实现，丢了 class 段落会全部回到左对齐
        assertTrue(clean.contains("ql-align-center"), "丢失了对齐 class");
        // 加粗是最基础的格式，白名单漏了 strong 会让所有帖子变素
        assertTrue(clean.contains("<strong>"), "丢失了加粗");
        // 有序列表同理，编号会退化成纯文本
        assertTrue(clean.contains("<ol>"), "丢失了有序列表");
        // 颜色与上一条用例呼应，这里是从真实用法角度再护一次
        assertTrue(clean.contains("color"), "丢失了颜色");
    }

    /** {@code data:} 里塞 SVG 可以执行脚本，且会把 base64 撑进库，一律拒绝（图片必须先存 MinIO） */
    @Test
    void blocksDataUriImages() {
        // data:image/svg+xml 是经典 XSS 载体：浏览器会把内联 SVG 当文档渲染
        String clean = sanitizer.sanitize(
                "<img src=\"data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=\">");
        // 用方括号包住结果，空串时也能在日志里看出「过滤成了空」，否则只打印一行空白
        System.out.println("data: 图片过滤后 -> [" + clean + "]");
        // 只断言协议前缀：src 被剥或整张 img 被丢，两种实现都算通过
        assertFalse(clean.contains("data:"), "data: 协议应被拒绝（可承载 script）");
    }

    /** null 原样返回（调用方自己判空），纯空白不解析直接返回，避免把 {@code <p> </p>} 判成有内容 */
    @Test
    void blankInputPassesThrough() {
        // null 不被替换成空串：调用方可能要区分「没传正文」与「传了空正文」
        assertNull(sanitizer.sanitize(null));
        // 纯空白原样返回而不是 trim 成空串，否则上层判空逻辑的语义会被悄悄改掉
        assertEquals("   ", sanitizer.sanitize("   "));
    }
}
