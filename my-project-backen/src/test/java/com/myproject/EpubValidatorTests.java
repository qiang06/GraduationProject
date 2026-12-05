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
 * <p>为什么必须在上传时拦：前端阅读器用的是 {@code XMLHttpRequest} + epub.js 的
 * {@code application/xhtml+xml} 解析，解析失败由浏览器自己接管渲染，既不抛 JS 异常也不进控制台，
 * 所以只能在「管理员上传」这一步做校验，把 fileName + 行号直接回给管理员。
 * <p>测试不落磁盘、不连 MinIO：全部在内存里拼 zip 再喂给 {@code EpubValidator}。
 */
class EpubValidatorTests {

    /** 一份良构的最小 XHTML 模板；{@code </html>} 落在第 5 行，所以「多余内容从第 6 行开始」是下面断言行号的依据 */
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
        // 内存里的字节数组，不生成临时文件，避免测试跑完留下垃圾
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        // try-with-resources 保证 ZipOutputStream 正常关闭并写出中央目录，否则生成的 zip 是残缺的
        try (ZipOutputStream zip = new ZipOutputStream(bos)) {
            // 先写 mimetype：EPUB 规范要求它是第一个条目，校验器也按此假设走
            zip.putNextEntry(new ZipEntry("mimetype"));
            // 内容必须是固定的 application/epub+zip；用 US_ASCII 编码，避免任何非 ASCII 字节混进去
            zip.write("application/epub+zip".getBytes(StandardCharsets.US_ASCII));
            // 收尾当前条目，不调用会抛「no current ZIP entry」
            zip.closeEntry();
            // 两两一组消费可变参数：下标 i 是文件名，i+1 是条目内容
            for (int i = 0; i < entries.length; i += 2) {
                // 建条目；文件名里的路径分隔符由 ZipEntry 原样保留，校验器按扩展名分派
                zip.putNextEntry(new ZipEntry((String) entries[i]));
                // 书内容用 UTF-8 写，含中文广告文本时不至于在字节层面就写坏
                zip.write(((String) entries[i + 1]).getBytes(StandardCharsets.UTF_8));
                // 每个条目写完都要 closeEntry，否则下一个 putNextEntry 会报错
                zip.closeEntry();
            }
        }
        // 到这里流已关闭，字节内容完整，可以直接喂给校验器
        return bos.toByteArray();
    }

    /** 返回 null = 通过；返回字符串 = 给管理员看的拒绝理由（含文件名与行号） */
    private String validate(byte[] epub) throws IOException {
        // 校验器签名收的是 InputStream，用内存流包一层
        try (ByteArrayInputStream in = new ByteArrayInputStream(epub)) {
            // 直接把校验器的返回值透传出去：null 表示良构，非 null 是给管理员看的中文原因
            return EpubValidator.validate(in);
        }
    }

    /** 正常书不能误拒，否则管理员根本传不上电子书 */
    @Test
    void acceptsWellFormedEpub() throws IOException {
        // 一份最简的书：opf 书脊清单 + 封面页 + 一章正文，三者都是良构 XML
        byte[] book = epub(
                "content.opf", "<package xmlns=\"http://www.idpf.org/2007/opf\"><metadata/></package>",
                "titlepage.xhtml", XHTML_HEAD,
                "chapter.xhtml", XHTML_HEAD);
        // 误拒的代价比放过一本坏书更大：管理员会以为上传功能坏了，所以这条用例守的是「不误伤」
        assertNull(validate(book), "良构 EPUB 被误拒");
    }

    /** 真实事故复现：{@code </html>} 之后多出来的广告文本必须被拦住，并指出扩展名、行号 */
    @Test
    void rejectsJunkAfterRootElementInXhtml() throws IOException {
        // 在良构模板后面再拼一段 <p>：根元素已闭合，这属于 XML 的 "Extra content at the end of the document"
        String broken = XHTML_HEAD
                + "<p class=\"calibre_3\">【更多得到系列图书……微信：boksharer】</p>\n";
        // 只用这一个坏条目组书，确保被拒的原因只能来自它
        byte[] book = epub("titlepage.xhtml", broken);

        // 拿校验结论
        String problem = validate(book);
        // 必须先确认真的被拦住了，否则后面三条 contains 断言会在 null 上抛 NPE，掩盖真实失败原因
        assertNotNull(problem, "坏 XHTML 没被拦住");
        // 打印完整原因，行号/文件名不对时能一眼看出是校验器的问题还是断言写错
        System.out.println("坏书拦截信息 -> " + problem);
        // 管理员要能定位到具体文件，多章节的书不能只报「有文件不合法」
        assertTrue(problem.contains("titlepage.xhtml"), "错误信息没带文件名");
        // 措辞要落到「不是合法 XML」，让管理员知道该修文件而不是重试上传
        assertTrue(problem.contains("不是合法 XML"), "错误信息不够明确");
        // XHTML_HEAD 到 </html> 共 5 行，多余内容从第 6 行开始
        assertTrue(problem.contains("第 6 行"), "没有给出行号：" + problem);
    }

    /** .html 条目 epub.js 用 text/html 解析，</html> 之后的内容会被容忍，不该误拒 */
    @Test
    void toleratesJunkAfterRootInPlainHtml() throws IOException {
        // 同样的垃圾内容，但扩展名是 .html：浏览器按宽松模式解析，不会报错
        byte[] book = epub(
                "index_split_003.html", XHTML_HEAD + "<p>同样的广告，但扩展名是 .html</p>");
        // 如果这里也拒了，大量正常公版书（章节多为 .html）就全传不上来
        assertNull(validate(book), "把 .html 当成严格 XML 校验了，会误拒");
    }

    /** 伪 EPUB：有 zip 结构但缺 mimetype 条目，说明不是电子书，直接拒 */
    @Test
    void rejectsZipWithoutMimetypeEntry() throws IOException {
        // 手工拼一个只有 content.opf 的普通 zip，故意不写 mimetype 条目
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bos)) {
            // 唯一一个条目：书脊清单，看起来像书但缺了「我是 EPUB」的声明
            zip.putNextEntry(new ZipEntry("content.opf"));
            // 内容本身合法，把被拒原因限制在「缺 mimetype」这一点上
            zip.write("<package/>".getBytes(StandardCharsets.UTF_8));
            // 关闭条目，保证 zip 结构完整
            zip.closeEntry();
        }
        // 直接送原始字节，不经过 epub() 帮手（它一定会写 mimetype）
        String problem = validate(bos.toByteArray());
        // 必须先确认被拒，后面的 contains 才有意义
        assertNotNull(problem, "缺 mimetype 的 zip 没被拦住");
        // 原因里要点出 mimetype，管理员才知道「这不是 EPUB」，而不是去查文件是否损坏
        assertTrue(problem.contains("mimetype"), "错误信息没提到 mimetype");
    }

    /** {@code content.opf} 是书脊清单，标签不闭合的话 epub.js 连目录都读不出来 */
    @Test
    void rejectsBrokenOpf() throws IOException {
        // metadata 没闭合：XML 解析器会直接报标签不匹配
        byte[] book = epub("content.opf", "<package><metadata></package>", "a.xhtml", XHTML_HEAD);
        // 取校验结论
        String problem = validate(book);
        // opf 坏掉时 EPUB 打开就是白屏，不做兜底，直接拒
        assertNotNull(problem, "坏的 opf 没被拦住");
        // 同一本书里还有良构的 a.xhtml，错误信息必须指向真正出问题的那个文件
        assertTrue(problem.contains("content.opf"), "错误信息没带文件名");
    }
}
