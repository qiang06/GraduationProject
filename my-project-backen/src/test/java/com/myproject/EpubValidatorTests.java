package com.myproject;

import com.myproject.utils.EpubValidator;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * EPUB 上传校验：epub.js 对 .xhtml 走严格 XML 解析，坏书必须在入口被拒。
 * 回归用例来自真实事故——《百年孤独》titlepage.xhtml 第 20 行有一句盗版广告，
 * 阅读器第一屏直接变成浏览器的 "Extra content at the end of the document"。
 */
class EpubValidatorTests {

    private static final String XHTML_HEAD = "<?xml version='1.0' encoding='utf-8'?>\n"
            + "<html xmlns=\"http://www.w3.org/1999/xhtml\">\n"
            + "<head><title>Cover</title></head>\n"
            + "<body><p>正文</p></body>\n"
            + "</html>\n";

    /** 一个 mimetype 正确的 zip */
    /**
     * 造一个最小 EPUB：{@code mimetype} 条目必须在最前面且内容恰好是 {@code application/epub+zip}（真实规范要求未压缩存储，
     * 这里只关心 mimetype 校验逻辑）；{@code entries} 是「文件名, 内容」交替的可变参数列表。
     */
    private byte[] epub(Object... entries) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bos)) {
            zip.putNextEntry(new ZipEntry("mimetype"));
            zip.write("application/epub+zip".getBytes(StandardCharsets.US_ASCII));
            zip.closeEntry();
            for (int i = 0; i < entries.length; i += 2) {
                zip.putNextEntry(new ZipEntry((String) entries[i]));
                zip.write(((String) entries[i + 1]).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    /** 返回 null = 通过；返回字符串 = 给管理员看的拒绝理由（含文件名与行号） */
    private String validate(byte[] epub) throws IOException {
        try (ByteArrayInputStream in = new ByteArrayInputStream(epub)) {
            return EpubValidator.validate(in);
        }
    }

    /** 正常书不能误拒，否则管理员根本传不上电子书 */
    @Test
    void acceptsWellFormedEpub() throws IOException {
        byte[] book = epub(
                "content.opf", "<package xmlns=\"http://www.idpf.org/2007/opf\"><metadata/></package>",
                "titlepage.xhtml", XHTML_HEAD,
                "chapter.xhtml", XHTML_HEAD);
        assertNull(validate(book), "良构 EPUB 被误拒");
    }

    /** 真实事故复现：{@code </html>} 之后多出来的广告文本必须被拦住，并指出扩展名、行号 */
    @Test
    void rejectsJunkAfterRootElementInXhtml() throws IOException {
        String broken = XHTML_HEAD
                + "<p class=\"calibre_3\">【更多得到系列图书……微信：boksharer】</p>\n";
        byte[] book = epub("titlepage.xhtml", broken);

        String problem = validate(book);
        assertNotNull(problem, "坏 XHTML 没被拦住");
        System.out.println("坏书拦截信息 -> " + problem);
        assertTrue(problem.contains("titlepage.xhtml"), "错误信息没带文件名");
        assertTrue(problem.contains("不是合法 XML"), "错误信息不够明确");
        // XHTML_HEAD 到 </html> 共 5 行，多余内容从第 6 行开始
        assertTrue(problem.contains("第 6 行"), "没有给出行号：" + problem);
    }

    /** .html 条目 epub.js 用 text/html 解析，</html> 之后的内容会被容忍，不该误拒 */
    @Test
    void toleratesJunkAfterRootInPlainHtml() throws IOException {
        byte[] book = epub(
                "index_split_003.html", XHTML_HEAD + "<p>同样的广告，但扩展名是 .html</p>");
        assertNull(validate(book), "把 .html 当成严格 XML 校验了，会误拒");
    }

    /** 伪 EPUB：有 zip 结构但缺 mimetype 条目，说明不是电子书，直接拒 */
    @Test
    void rejectsZipWithoutMimetypeEntry() throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bos)) {
            zip.putNextEntry(new ZipEntry("content.opf"));
            zip.write("<package/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        String problem = validate(bos.toByteArray());
        assertNotNull(problem, "缺 mimetype 的 zip 没被拦住");
        assertTrue(problem.contains("mimetype"), "错误信息没提到 mimetype");
    }

    /** {@code content.opf} 是书脊清单，标签不闭合的话 epub.js 连目录都读不出来 */
    @Test
    void rejectsBrokenOpf() throws IOException {
        byte[] book = epub("content.opf", "<package><metadata></package>", "a.xhtml", XHTML_HEAD);
        String problem = validate(book);
        assertNotNull(problem, "坏的 opf 没被拦住");
        assertTrue(problem.contains("content.opf"), "错误信息没带文件名");
    }
}
