package com.myproject;

import com.myproject.utils.ContentPreview;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 摘要提取的行为约定。用测试锁定 jsoup 的真实行为，避免凭印象写实现。
 * <p>摘要会进帖子列表卡片与搜索结果，写错的症状是「卡片上露出 HTML 标签或 Delta JSON」，
 * 这类问题在页面上不报错、只是难看，靠人工点页面很难发现，所以把每条边界都落成断言。
 * <p>被测的 {@code ContentPreview} 是无状态工具类，不碰 Spring 容器、数据库和 Redis，
 * 直接 new 出来就能跑，本地没有基础设施时 {@code mvn test} 也是绿的。
 */
class ContentPreviewTest {

    /** 工具类没有可变状态，整个测试类共用一个实例，省掉每个用例重复构造 */
    private final ContentPreview preview = new ContentPreview();

    /**
     * 摘要用 {@code ContentPreview.DEFAULT_MAX_LENGTH}（=100），列表卡片放得下；
     * 无参版本与 {@code preview(html, 100)} 必须等价。
     */
    @Test
    void stripsAllTags() {
        // 两个相邻的块级段落：一条用例同时覆盖「剥标签」与「段落之间留空格」两件事
        String result = preview.preview("<p>第一段</p><p>第二段</p>");
        // 卡片里摘要是纯文本节点，残留任何尖括号都会被用户原样看到
        assertFalse(result.contains("<"), "不应残留任何标签: " + result);
        // 被标签包着的文字必须留下：剥标签最常见的写错方式是连文字一起丢掉
        assertTrue(result.contains("第一段") && result.contains("第二段"), result);
        // 块级标签要折成空格，否则两段会粘成「第一段第二段」，读起来是错的
        assertTrue(result.contains("第一段 第二段"), "块级标签之间应有空格，实际: " + result);
    }

    /** 图片整体去掉（不是换成 alt），摘要里露出 MinIO 地址既难看又会被当成正文 */
    @Test
    void removesImagesEntirely() {
        // 图片同时带 alt 和 MinIO 地址：这两样都不该出现在摘要里
        String result = preview.preview("<p>看这张图<img src=\"http://minio/x.png\" alt=\"风景\"></p>");
        // 用标签名当特征检查，确认 img 标签整体已被清掉
        assertFalse(result.contains("img"), "不应残留 img 标签: " + result);
        // 更关键的是地址：摘要里出现 http 说明图片被当成文字保留了
        assertFalse(result.contains("http"), "不应带出图片地址: " + result);
        // 图片前面的正文必须保留，否则图片与文字混排的帖子会整段变空
        assertTrue(result.contains("看这张图"), result);
    }

    /** {@code <br>} 与块级标签一样折成一个空格，不能把两行粘成一串 */
    @Test
    void replacesLineBreakWithSpace() {
        // 行内换行最容易漏：jsoup 默认把 br 当空文本，两行就会粘成「第一行第二行」
        String result = preview.preview("第一行<br>第二行");
        // 精确断言整串，顺带验证空格只有一个、顺序没被改动
        assertEquals("第一行 第二行", result);
    }

    /** {@code &nbsp;} 会被 Quill 大量写出，不走归一化的话摘要里全是空白符 */
    @Test
    void normalizesNbspAndWhitespace() {
        // Quill 用连续 &nbsp; 做缩进，不归一化就会有两个不间断空格留在摘要里
        String result = preview.preview("<p>甲&nbsp;&nbsp;乙</p>");
        // 归一化后只留一个普通空格，前端的 text-overflow 截断才不会出现怪异的空隙
        assertEquals("甲 乙", result);
    }

    /** 边界：恰好 maxLength 个字符不加省略号，多一个才截断（省略号算 1 个字符） */
    @Test
    void truncatesWithEllipsis() {
        // 150 个字远超 100 的上限，必然走截断分支
        String longText = "字".repeat(150);
        // 显式传 maxLength=100，和默认值区分开，确保测的是带参重载而不是无参版本
        String result = preview.preview(longText, 100);
        // 截断后是 100 个字加 1 个省略号；如果只有 100 说明省略号被后续 trim 掉了
        assertEquals(101, result.length(), "100 个字符加一个省略号");
        // 用单字符的全角省略号「…」而不是三个点，卡片宽度不会被多占两格
        assertTrue(result.endsWith("…"));
    }

    /**
     * 短文本原样返回，不加省略号。
     * <p>与上一条成对：截断判断必须写成「严格大于上限」，写成「大于等于」会让恰好 100 字的帖子也被加上省略号。
     */
    @Test
    void shortTextIsNotTruncated() {
        // 四个字远小于上限，应原样返回，不做任何改写
        assertEquals("短内容", preview.preview("短内容", 100));
        // 单独再断言一次结尾，防止实现把省略号无条件拼在末尾
        assertFalse(preview.preview("短内容", 100).endsWith("…"));
    }

    /** 全空输入统一给空串而不是 null，前端直接渲染不用判空 */
    @Test
    void handlesNullAndBlank() {
        // 库里正文是 NOT NULL，但调用方可能传 null（比如列表缓存里字段被裁掉），此时必须给空串
        assertEquals("", preview.preview(null));
        // 空串直接短路返回，不进入 jsoup 解析，省一次无意义开销
        assertEquals("", preview.preview(""));
        // 纯空白同样视为空，否则卡片的摘要区会显示一行看不见的空行
        assertEquals("", preview.preview("   "));
    }

    /** 只有图片的帖子没有摘要，列表卡片退化成只显示标题 */
    @Test
    void imageOnlyPostYieldsEmptyPreview() {
        // 正文只有一个 img，剥掉图片后没有任何文字可展示
        assertEquals("", preview.preview("<p><img src=\"http://minio/a.png\"></p>"));
    }

    /** 封面取正文里第一张图，多图帖子不要随机挑 */
    @Test
    void coverImageReturnsFirstImage() {
        // 两张图：第一张应当选，第二张只是正文配图
        String html = "<p>正文</p><img src=\"http://localhost:8080/images/a.png\"><img src=\"http://localhost:8080/images/b.png\">";
        // 断言取到 a.png：封面必须是作者插入的第一张，换封面不能让列表样式抖动
        assertEquals("http://localhost:8080/images/a.png", preview.coverImage(html));
    }

    /** 历史数据里有只有相对路径的图片，前端拼 baseURL 后仍能用，不该拒 */
    @Test
    void coverImageAcceptsRelativePath() {
        // jwt-1.0 迁移过来的帖子存的是 /images/xxx 相对路径，前端会统一拼 baseURL，所以要放行
        assertEquals("/images/a.png", preview.coverImage("<img src=\"/images/a.png\">"));
    }

    /** 封面地址会直接进 {@code <img src>}，javascript:/data: 必须拒（返回 null 而不是空串） */
    @Test
    void coverImageRejectsPseudoProtocol() {
        // javascript: 伪协议一旦被解析成脚本地址就有执行风险，必须返回 null
        assertNull(preview.coverImage("<img src=\"javascript:alert(1)\">"));
        // data: 能塞整段内联 SVG 脚本，而且 base64 会把列表接口响应撑大
        assertNull(preview.coverImage("<img src=\"data:image/png;base64,AAAA\">"));
    }

    /** 各种「没有封面」的情况都返回 null，前端用 {@code v-if} 判断即可 */
    @Test
    void coverImageReturnsNullWhenAbsent() {
        // null 正文：缓存里被裁过的记录，或调用方没判空
        assertNull(preview.coverImage(null));
        // 空正文
        assertNull(preview.coverImage(""));
        // 有正文但没图，列表卡片改用纯色占位
        assertNull(preview.coverImage("<p>没有图片的帖子</p>"));
        // img 缺 src 属性：不能把空串当地址交给前端，否则浏览器会去请求当前页面地址
        assertNull(preview.coverImage("<img alt=\"没有src\">"));
    }

    // ---------- Quill Delta JSON（历史遗留格式） ----------
    // jwt-1.0 迁移过来的帖子正文是 {@code {"ops":[...]}} 而不是 HTML，读取时必须能取出纯文字，
    // 否则列表页会把整段 JSON 当摘要显示出来。

    /** Delta 里的 {@code insert} 字符串就是文字，末尾的换行要去掉 */
    @Test
    void previewExtractsTextFromDelta() {
        // 老帖正文：所有文字都在 ops[i].insert 里，行尾固定带一个 \n
        String delta = "{\"ops\":[{\"insert\":\"千万别用了，小心数据库被勒索！\\n\"}]}";
        // 只留纯文字，末尾换行被归一化吃掉，摘要里不应出现换行符
        assertEquals("千万别用了，小心数据库被勒索！", preview.preview(delta));
    }

    /** Delta 的图片是 {@code insert: {image: url}} 对象，跳过它但保留前后文字 */
    @Test
    void previewSkipsEmbeddedImageInDelta() {
        // 三个 op 交替：文字、图片嵌入对象、文字，正好验证「跳过嵌入但不丢上下文」
        String delta = "{\"ops\":[{\"insert\":\"看图\"},{\"insert\":{\"image\":\"http://localhost:8080/images/a.png\"}},{\"insert\":\"结束\"}]}";
        // 跑一遍提取，拿到摘要
        String result = preview.preview(delta);
        // 图片前后的文字都得留下，中间不能混进 JSON 片段
        assertTrue(result.contains("看图") && result.contains("结束"), result);
        // 图片对象要整段跳过，否则摘要里会露出 MinIO 地址
        assertFalse(result.contains("http"), "摘要不应带出图片地址: " + result);
    }

    /** 兜底：解析不出文字时给空串，绝不允许把 JSON 原文漏到页面上 */
    @Test
    void previewDoesNotLeakDeltaJson() {
        // 一份合法的 Delta 正文，理论上能正常提取文字
        String delta = "{\"ops\":[{\"insert\":\"正文内容\"}]}";
        // 取摘要
        String result = preview.preview(delta);
        // ops 是 JSON 结构名，出现就说明走的不是文本提取分支
        assertFalse(result.contains("ops"), "不应把 Delta JSON 原样展示: " + result);
        // 左花括号同理：卡片上出现 JSON 括号是最典型的旧数据泄漏
        assertFalse(result.contains("{"), result);
    }

    /** 老格式的封面图同样从 Delta 的 image 片段里取 */
    @Test
    void coverImageExtractsFromDelta() {
        // 先文字后图片：封面应取图片那一段的 url
        String delta = "{\"ops\":[{\"insert\":\"文字\"},{\"insert\":{\"image\":\"http://localhost:8080/images/a.png\"}}]}";
        // 断言拿到的是 url 本身，而不是把整个 op 对象转成字符串塞进 img src
        assertEquals("http://localhost:8080/images/a.png", preview.coverImage(delta));
    }

    /** JSON 残缺（截断/写坏）不能让整页 500，降级成空摘要即可 */
    @Test
    void malformedDeltaDegradesGracefully() {
        // 括号没闭合的 JSON：解析必然失败，此时应降级成「没有文字」而不是抛异常
        assertEquals("", preview.preview("{\"ops\":[}"));
        // 封面同理返回 null，列表接口照常返回，只是这张卡片没有封面图
        assertNull(preview.coverImage("{\"ops\":[}"));
    }
}


