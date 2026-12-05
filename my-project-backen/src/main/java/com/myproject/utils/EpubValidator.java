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
 *
 * <p>在架构里的位置：纯静态工具类，唯一的调用方是管理员上传电子书的接口
 * （{@code /api/admin/campus/library/file}）在把文件写进 MinIO 之前先调 {@link #validate}，
 * 拿到非 null 文案就直接返回 400，坏书永远进不了对象存储。
 * 之所以做成无状态静态方法而不是 Spring Bean：它不依赖任何配置或外部资源，
 * 单测（{@code EpubValidatorTests}）可以直接 new 字节流打桩验证，不必起容器。
 */
public final class EpubValidator {

    /**
     * 私有构造：工具类不允许实例化。
     * <p>声明成 private 之后，外部只能通过类名调静态方法，也顺带阻止了被继承覆写。
     */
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
        // mimetype 是否存在且内容正确；EPUB 规范要求它是 zip 中第一个且不压缩的条目
        boolean mimetypeOk = false;
        // 只保留第一个出错的 XML 条目：一次报一个，管理员修完再传，避免刷一屏错误
        String firstBroken = null;

        // try-with-resources 只关 ZipInputStream（包在外层的解压视图），不关传入的原始流，交给调用方
        try (ZipInputStream zip = new ZipInputStream(in)) {
            // 逐个条目遍历：getNextEntry 返回 null 表示 zip 读完了
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                // 用条目原始名做判断，稍后只在小写副本上比扩展名，避免误改报错文案里的文件名
                String name = entry.getName();
                if ("mimetype".equals(name)) {
                    // mimetype 正常只有 20 字节，读 64 字节足够且防止恶意构造的超大条目撑爆内存
                    String content = new String(zip.readNBytes(64), StandardCharsets.US_ASCII).trim();
                    // 用 trim 容忍部分打包工具在末尾多写的换行/空格，内容本身仍是规范要求的字面值
                    mimetypeOk = EPUB_MIMETYPE.equals(content);
                } else if (needsXmlCheck(name)) {
                    // 这类条目会被浏览器严格解析：整体读进内存（单章通常几十 KB）后交给 XML 解析器
                    String problem = checkXml(zip.readAllBytes(), name);
                    // 记录最先发现的问题，后面的错误不再覆盖，保证报错顺序与 zip 顺序一致
                    if (problem != null && firstBroken == null) {
                        firstBroken = problem;
                    }
                }
            }
        }

        // mimetype 不对直接判死：这种文件 epub.js 连书都打不开，比 XML 错误更根本，所以优先报它
        if (!mimetypeOk) {
            return "文件内容不是有效的 EPUB（缺少 mimetype=application/epub+zip）";
        }
        // mimetype 正常时返回第一个 XML 问题；全都没问题就是 null（校验通过）
        return firstBroken;
    }

    /**
     * 哪些条目要和阅读器一样按严格 XML 解析。
     * 注意 .html/.htm 不参与：epub.js 对它们用 text/html 解析，</html> 之后的内容会被容忍。
     */
    private static boolean needsXmlCheck(String name) {
        // 用 Locale.ROOT 转小写：避免土耳其语等区域把 I 转成无点的 ı，导致扩展名匹配失败
        String lower = name.toLowerCase(Locale.ROOT);
        // xhtml 是书页，opf 是包清单，ncx 是 EPUB2 目录，三者都是 XML，任一坏掉阅读器都会白屏
        return lower.endsWith(".xhtml") || lower.endsWith(".opf") || lower.endsWith(".ncx");
    }

    /** 返回 null 表示良构；否则返回带文件名和行号的错误文案 */
    private static String checkXml(byte[] data, String name) {
        try {
            // 每次新建工厂：DocumentBuilderFactory 不是线程安全的，共享实例会被并发上传互相污染配置
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            // 开启命名空间：XHTML 的 xmlns 才能被正确识别，否则会误判为未定义前缀
            factory.setNamespaceAware(true);
            // 关闭 XInclude：不允许文档引用并展开其他文件，否则等于给上传者一个读服务器文件的入口
            factory.setXIncludeAware(false);
            // 不展开实体引用：既防 XXE 反弹，也让「未声明实体」像浏览器一样直接报错而不是被悄悄替换
            factory.setExpandEntityReferences(false);
            // 不加载外部 DTD、不解析外部实体（防 XXE，同时贴近浏览器行为）
            safeFeature(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            safeFeature(factory, "http://xml.org/sax/features/external-general-entities", false);
            safeFeature(factory, "http://xml.org/sax/features/external-parameter-entities", false);

            // 工厂配置完再取 builder，builder 会继承此刻的工厂设置
            DocumentBuilder builder = factory.newDocumentBuilder();
            // 实体解析器返回空串：任何 DOCTYPE 里的外部 DTD 都解析成空文档，彻底断掉外网/本地文件读取
            builder.setEntityResolver((publicId, systemId) ->
                    new org.xml.sax.InputSource(new java.io.StringReader("")));
            // 自定义错误处理器，只为了把 warning 吞掉；error/fatalError 仍走异常，由下面 catch 转成文案
            builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler() {
                @Override
                public void warning(SAXParseException e) {
                    // 忽略警告
                }
            });

            // 从这里开始真正解析；不合法会抛 SAXParseException（带行号），其余异常归到下面的兜底分支
            Document doc = builder.parse(new ByteArrayInputStream(data));
            // 解析成功但没有任何根元素 = 内容是空白/只有注释，浏览器同样渲染不出东西，按错误处理
            return doc.getDocumentElement() == null
                    ? "EPUB 内嵌页面为空：" + name
                    : null;
        } catch (SAXParseException e) {
            // 最常见的情况：</html> 之后还有广告文本，浏览器会报 "Extra content at the end of the document"
            // 这里把行号和原始 message 一并回给管理员，方便直接定位到书里第几行
            return "EPUB 内嵌页面不是合法 XML：" + name + " 第 " + e.getLineNumber()
                    + " 行（" + e.getMessage() + "）。阅读器会把整页变成浏览器报错，"
                    + "常见原因是 </html> 之后还有多余内容，删掉后重新上传";
        } catch (Exception e) {
            // 非语法类失败（编码错误、IO、解析器配置不认等）：不中断上传流程，返回可读文案即可
            return "EPUB 内嵌页面无法解析：" + name + "（" + e.getMessage() + "）";
        }
    }

    /**
     * 尽力开启某个解析器特性。
     * <p>不同 JAXP 实现（Xerces / Android / GraalVM 内置）支持的特性名不一致，
     * 不认识的会抛 ParserConfigurationException；单个特性失败不应让整次校验崩掉，
     * 所以这里吞掉异常，把「关不掉某个特性」降级为「少一层防护」而不是上传失败。
     */
    private static void safeFeature(DocumentBuilderFactory factory, String feature, boolean value) {
        try {
            // 逐个特性单独设置，失败只影响自己这一行
            factory.setFeature(feature, value);
        } catch (Exception ignored) {
            // 个别解析器不认这个 feature，忽略即可
        }
    }
}
