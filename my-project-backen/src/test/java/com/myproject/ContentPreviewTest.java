package com.myproject;

import com.myproject.utils.ContentPreview;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 摘要提取的行为约定。用测试锁定 jsoup 的真实行为，避免凭印象写实现。
 */
class ContentPreviewTest {

    private final ContentPreview preview = new ContentPreview();

    /**
     * 摘要用 {@code ContentPreview.DEFAULT_MAX_LENGTH}（=100），列表卡片放得下；
     * 无参版本与 {@code preview(html, 100)} 必须等价。
     */
    @Test
    void stripsAllTags() {
        String result = preview.preview("<p>第一段</p><p>第二段</p>");
        assertFalse(result.contains("<"), "不应残留任何标签: " + result);
        assertTrue(result.contains("第一段") && result.contains("第二段"), result);
        assertTrue(result.contains("第一段 第二段"), "块级标签之间应有空格，实际: " + result);
    }

    /** 图片整体去掉（不是换成 alt），摘要里露出 MinIO 地址既难看又会被当成正文 */
    @Test
    void removesImagesEntirely() {
        String result = preview.preview("<p>看这张图<img src=\"http://minio/x.png\" alt=\"风景\"></p>");
        assertFalse(result.contains("img"), "不应残留 img 标签: " + result);
        assertFalse(result.contains("http"), "不应带出图片地址: " + result);
        assertTrue(result.contains("看这张图"), result);
    }

    /** {@code <br>} 与块级标签一样折成一个空格，不能把两行粘成一串 */
    @Test
    void replacesLineBreakWithSpace() {
        String result = preview.preview("第一行<br>第二行");
        assertEquals("第一行 第二行", result);
    }

    /** {@code &nbsp;} 会被 Quill 大量写出，不走归一化的话摘要里全是空白符 */
    @Test
    void normalizesNbspAndWhitespace() {
        String result = preview.preview("<p>甲&nbsp;&nbsp;乙</p>");
        assertEquals("甲 乙", result);
    }

    /** 边界：恰好 maxLength 个字符不加省略号，多一个才截断（省略号算 1 个字符） */
    @Test
    void truncatesWithEllipsis() {
        String longText = "字".repeat(150);
        String result = preview.preview(longText, 100);
        assertEquals(101, result.length(), "100 个字符加一个省略号");
        assertTrue(result.endsWith("…"));
    }

    @Test
    void shortTextIsNotTruncated() {
        assertEquals("短内容", preview.preview("短内容", 100));
        assertFalse(preview.preview("短内容", 100).endsWith("…"));
    }

    /** 全空输入统一给空串而不是 null，前端直接渲染不用判空 */
    @Test
    void handlesNullAndBlank() {
        assertEquals("", preview.preview(null));
        assertEquals("", preview.preview(""));
        assertEquals("", preview.preview("   "));
    }

    /** 只有图片的帖子没有摘要，列表卡片退化成只显示标题 */
    @Test
    void imageOnlyPostYieldsEmptyPreview() {
        assertEquals("", preview.preview("<p><img src=\"http://minio/a.png\"></p>"));
    }

    /** 封面取正文里第一张图，多图帖子不要随机挑 */
    @Test
    void coverImageReturnsFirstImage() {
        String html = "<p>正文</p><img src=\"http://localhost:8080/images/a.png\"><img src=\"http://localhost:8080/images/b.png\">";
        assertEquals("http://localhost:8080/images/a.png", preview.coverImage(html));
    }

    /** 历史数据里有只有相对路径的图片，前端拼 baseURL 后仍能用，不该拒 */
    @Test
    void coverImageAcceptsRelativePath() {
        assertEquals("/images/a.png", preview.coverImage("<img src=\"/images/a.png\">"));
    }

    /** 封面地址会直接进 {@code <img src>}，javascript:/data: 必须拒（返回 null 而不是空串） */
    @Test
    void coverImageRejectsPseudoProtocol() {
        assertNull(preview.coverImage("<img src=\"javascript:alert(1)\">"));
        assertNull(preview.coverImage("<img src=\"data:image/png;base64,AAAA\">"));
    }

    /** 各种「没有封面」的情况都返回 null，前端用 {@code v-if} 判断即可 */
    @Test
    void coverImageReturnsNullWhenAbsent() {
        assertNull(preview.coverImage(null));
        assertNull(preview.coverImage(""));
        assertNull(preview.coverImage("<p>没有图片的帖子</p>"));
        assertNull(preview.coverImage("<img alt=\"没有src\">"));
    }

    // ---------- Quill Delta JSON（历史遗留格式） ----------
    // jwt-1.0 迁移过来的帖子正文是 {@code {"ops":[...]}} 而不是 HTML，读取时必须能取出纯文字，
    // 否则列表页会把整段 JSON 当摘要显示出来。

    /** Delta 里的 {@code insert} 字符串就是文字，末尾的换行要去掉 */
    @Test
    void previewExtractsTextFromDelta() {
        String delta = "{\"ops\":[{\"insert\":\"千万别用了，小心数据库被勒索！\\n\"}]}";
        assertEquals("千万别用了，小心数据库被勒索！", preview.preview(delta));
    }

    /** Delta 的图片是 {@code insert: {image: url}} 对象，跳过它但保留前后文字 */
    @Test
    void previewSkipsEmbeddedImageInDelta() {
        String delta = "{\"ops\":[{\"insert\":\"看图\"},{\"insert\":{\"image\":\"http://localhost:8080/images/a.png\"}},{\"insert\":\"结束\"}]}";
        String result = preview.preview(delta);
        assertTrue(result.contains("看图") && result.contains("结束"), result);
        assertFalse(result.contains("http"), "摘要不应带出图片地址: " + result);
    }

    /** 兜底：解析不出文字时给空串，绝不允许把 JSON 原文漏到页面上 */
    @Test
    void previewDoesNotLeakDeltaJson() {
        String delta = "{\"ops\":[{\"insert\":\"正文内容\"}]}";
        String result = preview.preview(delta);
        assertFalse(result.contains("ops"), "不应把 Delta JSON 原样展示: " + result);
        assertFalse(result.contains("{"), result);
    }

    /** 老格式的封面图同样从 Delta 的 image 片段里取 */
    @Test
    void coverImageExtractsFromDelta() {
        String delta = "{\"ops\":[{\"insert\":\"文字\"},{\"insert\":{\"image\":\"http://localhost:8080/images/a.png\"}}]}";
        assertEquals("http://localhost:8080/images/a.png", preview.coverImage(delta));
    }

    /** JSON 残缺（截断/写坏）不能让整页 500，降级成空摘要即可 */
    @Test
    void malformedDeltaDegradesGracefully() {
        assertEquals("", preview.preview("{\"ops\":[}"));
        assertNull(preview.coverImage("{\"ops\":[}"));
    }
}


