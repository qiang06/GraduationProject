package com.myproject.utils;

import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 敏感词过滤（内容合规的第一道闸）。
 *
 * 答辩时被问到「有人发反动言论怎么办」，本类就是那个答案的前半段：发帖、编辑、评论三个写入口
 * 在入库前先过一次词表，命中直接拒绝，不进库、不发通知、不占缓存。后半段仍是管理端的
 * 锁定/屏蔽/删帖 + 系统通知（见坑 19 的处置链），两者是「事前拦一道、事后能处置」的关系。
 *
 * <p>为什么不用正则：正则只能一个个词 {@code Pattern.compile} 拼成大 alternation，
 * 词表上千条时编译与匹配都会退化，而且没法处理「颠 覆 国 家」这种插空格的写法。
 * 这里用 <b>Trie（前缀树）</b>：词表只在启动时建一次树，匹配时从每个位置沿树走，
 * 复杂度是 O(文本长度 × 最长词长)，与词表大小无关。
 *
 * <p>归一化是关键，三步缺一不可：
 * <ul>
 *   <li>先 {@link Jsoup#parse} 取纯文本 —— 正文是富文本 HTML，直接匹配会漏掉「法<b>轮</b>功」
 *       这种把词拆进标签里的写法；</li>
 *   <li>全角转半角、去掉空格与标点 —— 否则「法 轮 功」「法·轮·功」全部绕过；</li>
 *   <li>转小写 —— 英文/拼音词条不区分大小写。</li>
 * </ul>
 *
 * <p>词表在 {@code classpath:sensitive-words.txt}，一行一个词，{@code #} 开头是注释。
 * 文件缺失时只打 warn、不放行也不拦（{@link #ready()} 为 false），
 * 绝不因为词表丢了就让整站发不了帖。
 *
 * <p>架构位置：本类不依赖任何其它 Bean，是无状态单例，构造时把词表读进内存；
 * 词表改动需要重启后端才生效（毕业设计规模下不值得做热更新）。
 */
@Slf4j
@Component
public class SensitiveWordFilter {

    /** 词表文件名：放在 resources 根下，随 jar 一起打包 */
    private static final String WORD_FILE = "sensitive-words.txt";

    /** 单次匹配的最大字符数：正文上限 20000，这里留足余量，同时挡掉异常超长文本拖慢匹配 */
    private static final int MAX_SCAN_LENGTH = 40000;

    /** 前缀树根节点，构造时建好，之后只读 —— 多线程并发调用安全 */
    private final Node root = new Node();

    /** 成功加载的词条数，仅用于启动日志与排查 */
    private int wordCount;

    /** 词表是否加载成功；false 时 {@link #hit} 恒为 false（宁可漏拦，不可误伤全站） */
    private boolean ready;

    public SensitiveWordFilter() {
        load();
    }

    /**
     * 判断文本是否命中敏感词。
     *
     * @param raw 原始输入，可以是纯文本，也可以是含标签的 HTML（帖子正文、评论正文都是 HTML）
     * @return true 表示命中，调用方应拒绝这次写入
     */
    public boolean hit(String raw) {
        return findHit(raw).isPresent();
    }

    /**
     * 找出第一个命中的词。
     *
     * <p>返回值只用于日志与单元测试，<b>不能回给前端</b>：告诉对方「你哪个词踩线」等于
     * 给出改一个字的绕过方法。所以三个写入口的失败文案都是笼统的「内容含有违规信息」。
     *
     * @param raw 原始输入（纯文本或 HTML）
     * @return 命中的词表原词（不是归一化后的形式），未命中返回空
     */
    public Optional<String> findHit(String raw) {
        // 词表没加载成功时直接放行，避免配置问题导致全站无法发帖
        if (!ready || raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        // 先剥掉标签：正文里的 <b>、<span style> 会把一个词拆成多段，纯文本匹配才可靠
        String plain = Jsoup.parse(raw).text();
        if (plain.isBlank()) {
            return Optional.empty();
        }
        // 归一化后再匹配，抵消全角、空格、标点、大小写的花样写法
        String text = normalize(plain);
        if (text.length() > MAX_SCAN_LENGTH) {
            text = text.substring(0, MAX_SCAN_LENGTH);
        }
        String matched = scan(text);
        if (matched == null) {
            return Optional.empty();
        }
        // 只记词，不记正文：正文属于用户内容，落日志反而扩大泄露面
        log.warn("命中敏感词「{}」，已拒绝本次写入", matched);
        return Optional.of(matched);
    }

    /** 词表是否可用，供启动自检/管理端展示用 */
    public boolean ready() {
        return ready;
    }

    /** 已加载的词条数 */
    public int wordCount() {
        return wordCount;
    }

    /**
     * 从每个位置沿前缀树走，走到带词标记的节点就算命中。
     * <p>返回最先命中的那个词（不区分「最长匹配」还是「最短匹配」—— 命中即拒绝，无需知道是哪一个）。
     */
    private String scan(String text) {
        int length = text.length();
        for (int start = 0; start < length; start++) {
            Node node = root;
            for (int i = start; i < length; i++) {
                node = node.next.get(text.charAt(i));
                if (node == null) {
                    break;  // 这条前缀断了，换下一个起点
                }
                if (node.word != null) {
                    return node.word;
                }
            }
        }
        return null;
    }

    /**
     * 归一化：全角转半角 → 丢弃所有非字母数字字符 → 转小写。
     * <p>丢弃标点与空白是刻意的，「法 轮 功」和「法轮功」在人眼里是同一个词，在这里也必须一样。
     * 代价是「A 股」这类会被连成「a股」—— 词表里不放这种短英文词条，就不会误伤。
     */
    private static String normalize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // 全角 ！到 ～ 平移到半角区间，全角空格单独处理
            if (c >= '\uFF01' && c <= '\uFF5E') {
                c = (char) (c - 0xFEE0);
            }
            // 汉字、字母、数字保留；空白、标点、emoji 全部丢掉
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    /** 读取 classpath 下的词表并建树；任何 IO 异常都降级为「不拦」，只记日志 */
    private void load() {
        ClassPathResource resource = new ClassPathResource(WORD_FILE);
        if (!resource.exists()) {
            log.warn("未找到敏感词词表 {}，敏感词过滤已停用", WORD_FILE);
            return;
        }
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String word = line.strip();
                // 跳过空行与注释，方便在词表里写分类说明
                if (word.isEmpty() || word.startsWith("#")) {
                    continue;
                }
                String key = normalize(word);
                if (key.isEmpty()) {
                    continue;  // 全是标点的行没有匹配意义
                }
                insert(key, word);
                wordCount++;
            }
            ready = wordCount > 0;
            log.info("敏感词词表已加载：{} 个词条（{}）", wordCount, WORD_FILE);
        } catch (IOException e) {
            log.error("读取敏感词词表 {} 失败，敏感词过滤已停用", WORD_FILE, e);
        }
    }

    /** 把一个归一化后的词插进前缀树，末端节点记下词表里的原词（日志/测试要看原词） */
    private void insert(String key, String word) {
        Node node = root;
        for (int i = 0; i < key.length(); i++) {
            node = node.next.computeIfAbsent(key.charAt(i), k -> new Node());
        }
        node.word = word;
    }

    /** 前缀树节点：字符 → 子节点，末端节点带词标记 */
    private static class Node {
        private final Map<Character, Node> next = new HashMap<>(4);
        private String word;
    }
}
