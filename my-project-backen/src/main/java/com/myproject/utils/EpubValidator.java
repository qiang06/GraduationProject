package com.myproject.utils;

import org.w3c.dom.Document;
import org.xml.sax.SAXParseException;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * EPUB 上传校验：zip 结构、根目录 mimetype、内嵌 XML 的良构性。
 *
 * <p>为什么必须校验内嵌 XML：epub.js 对扩展名为 <b>.xhtml</b> 的条目走的是
 * {@code application/xhtml+xml}（Archive.handleResponse → DOMParser），属于严格 XML 解析；
 * 而 .html 条目走宽松的 text/html。所以一个"盗版转换器把广告塞在 </html> 之后"的书，
 * 只要文件叫 titlepage.xhtml，读者点开第一屏就会看到浏览器原生的
 * "Extra content at the end of the document" 报错页（不是 Vue 的异常，前端拦不住）。
 * 在上传时按浏览器的严格程度先拒掉，管理员当场就知道书有问题。
 *
 * <p>刻意不加载外部 DTD / 外部实体：一是防 XXE，二是和浏览器行为一致
 * （浏览器解析 XHTML 时同样不会去拉 DTD，所以 &amp;nbsp; 这类未声明实体在阅读器里本来就会炸）。
 */
public final class EpubValidator {

    private EpubValidator() {
    }

    /** mimetype 条目内容固定值 */
    private static final String EPUB_MIMETYPE = "application/epub+zip";

    /**
     * 校验一个 EPUB 文件流。
     *
     * @param in 文件输入流（不会被关闭，由调用方负责）
     * @return {@code null} 表示通过；否则返回可直接展示给管理员的错误文案
     */
    public static String validate(InputStream in) throws IOException {
        boolean mimetypeOk = false;
        String firstBroken = null;

        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if ("mimetype".equals(name)) {
                    String content = new String(zip.readNBytes(64), StandardCharsets.US_ASCII).trim();
                    mimetypeOk = EPUB_MIMETYPE.equals(content);
                } else if (needsXmlCheck(name)) {
                    String problem = checkXml(zip.readAllBytes(), name);
                    if (problem != null && firstBroken == null) {
                        firstBroken = problem;
                    }
                }
            }
        }

        if (!mimetypeOk) {
            return "文件内容不是有效的 EPUB（缺少 mimetype=application/epub+zip）";
        }
        return firstBroken;
    }

    /**
     * 哪些条目要和阅读器一样按严格 XML 解析。
     * 注意 .html/.htm 不参与：epub.js 对它们用 text/html 解析，</html> 之后的内容会被容忍。
     */
    private static boolean needsXmlCheck(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".xhtml") || lower.endsWith(".opf") || lower.endsWith(".ncx");
    }

    /** 返回 null 表示良构；否则返回带文件名和行号的错误文案 */
    private static String checkXml(byte[] data, String name) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            // 不加载外部 DTD、不解析外部实体（防 XXE，同时贴近浏览器行为）
            safeFeature(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            safeFeature(factory, "http://xml.org/sax/features/external-general-entities", false);
            safeFeature(factory, "http://xml.org/sax/features/external-parameter-entities", false);

            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setEntityResolver((publicId, systemId) ->
                    new org.xml.sax.InputSource(new java.io.StringReader("")));
            builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler() {
                @Override
                public void warning(SAXParseException e) {
                    // 忽略警告
                }
            });

            Document doc = builder.parse(new ByteArrayInputStream(data));
            return doc.getDocumentElement() == null
                    ? "EPUB 内嵌页面为空：" + name
                    : null;
        } catch (SAXParseException e) {
            return "EPUB 内嵌页面不是合法 XML：" + name + " 第 " + e.getLineNumber()
                    + " 行（" + e.getMessage() + "）。阅读器会把整页变成浏览器报错，"
                    + "常见原因是 </html> 之后还有多余内容，删掉后重新上传";
        } catch (Exception e) {
            return "EPUB 内嵌页面无法解析：" + name + "（" + e.getMessage() + "）";
        }
    }

    private static void safeFeature(DocumentBuilderFactory factory, String feature, boolean value) {
        try {
            factory.setFeature(feature, value);
        } catch (Exception ignored) {
            // 个别解析器不认这个 feature，忽略即可
        }
    }
}
