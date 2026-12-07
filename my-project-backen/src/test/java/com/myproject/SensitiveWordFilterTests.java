package com.myproject;

import com.myproject.utils.SensitiveWordFilter;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 敏感词过滤：既要拦住「换个写法」的规避，也不能误伤正常讨论。
 * <p>这一层挡的是答辩老师问的「有人在论坛发反动言论怎么办」——发帖、编辑、评论三个写入口
 * 在入库前过同一个词表，命中直接拒绝，文案笼统、不回显命中词（回显等于教对方改哪个字）。
 * 所以这里的用例分三类：
 * <ul>
 *   <li><b>必须拦住</b>：直白写法、标签拆分、插空格/标点、全角与大小写变体；
 *   <li><b>必须放行</b>：正常校园帖子、空正文、纯图片评论、只是「长得像」的常见词；
 *   <li><b>降级行为</b>：词表读不到时不能拦人（宁漏不误），由 {@code ready()} 暴露状态。
 * </ul>
 * <p>被测的 {@code SensitiveWordFilter} 不依赖 Spring（词表从 classpath 读，构造时建树），
 * 整个类共用一个实例——它也确实是应用里的单例。
 * <p>未覆盖：词表文件缺失/损坏的分支（要改 classpath 才能模拟，成本高收益低），
 * 以及 {@link SensitiveWordFilter#MAX_SCAN_LENGTH} 的超长文本截断（属防御性上限，不影响正确性）。
 */
class SensitiveWordFilterTests {

    /** 词表在 src/main/resources 下，测试期 classpath 里同样能看到，所以可以直接 new */
    private final SensitiveWordFilter filter = new SensitiveWordFilter();

    /** 词表能被读到并建树：这是其它所有用例成立的前提 */
    @Test
    void loadsWordListFromClasspath() {
        // 词表丢了过滤器会静默降级成「谁都不拦」，部署时会毫无察觉，所以启动状态必须可见
        assertTrue(filter.ready(), "词表未加载，敏感词过滤实际处于停用状态");
        // 只断言「有一定规模」，不写死具体条数，避免每次增删词条都要改测试
        assertTrue(filter.wordCount() > 20, "词条数异常偏少：" + filter.wordCount());
        System.out.println("词表加载 " + filter.wordCount() + " 条");
    }

    /** 直白写法：帖子标题/正文里出现词表原词 */
    @Test
    void hitsPlainWord() {
        // 对应最普通的场景：有人直接把违规内容敲进正文
        assertTrue(filter.hit("出售冰毒，有意私聊"));
        // 单独的短词同样要能命中（「台独」只有两个字，靠的是 Trie 末端标记而不是长度阈值）
        assertTrue(filter.hit("台独"));
    }

    /** 标签拆分：正文是富文本 HTML，词被标签切成几段也要认出来 */
    @Test
    void hitsWordSplitByHtmlTags() {
        // 这是只做纯字符串 contains 会漏掉的典型写法：人眼里是一个词，HTML 里是三个文本节点
        assertTrue(filter.hit("<p>法<b>轮</b>功</p>"), "标签拆分后漏拦");
        // 带上 Quill 常见的内联样式（颜色、字号）也要一致，说明「先取 text 再匹配」是对的
        assertTrue(filter.hit("<p><span style=\"color: rgb(230, 0, 0);\">颠覆</span>国家政权</p>"));
    }

    /** 插空格、插标点：归一化会把这些字符全部丢掉再匹配 */
    @Test
    void hitsWordWithSpacesAndPunctuation() {
        // 空格是最容易想到的规避手法
        assertTrue(filter.hit("颠 覆 国 家 政 权"), "插空格后漏拦");
        // 中文间隔号、全角逗号、换行、emoji 一视同仁：归一化只保留汉字/字母/数字
        assertTrue(filter.hit("法·轮·功"), "插间隔号后漏拦");
        assertTrue(filter.hit("法，轮，功"), "插全角标点后漏拦");
        assertTrue(filter.hit("法🚫轮🚫功"), "插 emoji 后漏拦");
        assertTrue(filter.hit("法\n轮\t功"), "插空白字符后漏拦");
    }

    /** 全角字符与大小写：拼音/英文词条走的是「全角转半角 + 转小写」这两步 */
    @Test
    void hitsFullWidthAndUppercaseVariant() {
        // 全角输入（法务场景常见：「换个输入法就绕过去了」）必须和半角等价
        assertTrue(filter.hit("ＦＡＬＵＮＧＯＮＧ"), "全角字母未归一化");
        // 小写原词、混合大小写、插空格的英文同样命中
        assertTrue(filter.hit("falungong"));
        assertTrue(filter.hit("FalunGong"));
        assertTrue(filter.hit("falun gong"), "英文词条插空格后漏拦");
    }

    /** findHit 返回词表里的原词，只用于日志与定位，不对外下发 */
    @Test
    void findHitReturnsOriginalWord() {
        Optional<String> hit = filter.findHit("<p>有人在群里讲法<b>轮</b>功</p>");
        // 返回值是词表原词（不是归一化后的「法轮功」之外的东西），日志里能直接看懂
        assertTrue(hit.isPresent(), "未命中");
        assertEquals("法轮功", hit.get());
        // 未命中时必须是空 Optional，调用方靠它区分「拦截」与「放行」
        assertTrue(filter.findHit("今天天气不错，去图书馆看书").isEmpty());
    }

    /** 正常帖子必须放行：内容层的过滤一旦误伤，用户会以为论坛发不出帖 */
    @Test
    void passesNormalCampusContent() {
        // 一条真实的校园帖：含标题、正文、图片、表情，属于日常流量
        String normal = "<h2>失物招领：三食堂丢了校园卡</h2>"
                + "<p>今天中午在三食堂二楼吃饭，回宿舍发现校园卡不见了，有捡到的同学联系我，谢谢！</p>"
                + "<p><img src=\"http://localhost:8080/images/cache/20261207/a.png\"></p>";
        assertFalse(filter.hit(normal), "正常校园帖被误伤");
        // 讨论公共话题但不含词表原词的句子也要放行——词表里没有「反动」「游行」正是这个原因
        assertFalse(filter.hit("这次社团活动组织得挺好，希望学校多办几次"));
        // 只看题目里提到「国家/政府」这类常见词不算命中，必须是词表里的完整词条
        assertFalse(filter.hit("国家奖学金什么时候开始申请？"));
        assertFalse(filter.hit("我的热情都被这门课的作业耗光了"));
    }

    /** 空输入与空壳 HTML：不该命中，也不该抛异常 */
    @Test
    void passesEmptyAndImageOnlyContent() {
        // 纯图片评论是允许的（评论接口只看 img 标签），它没有文字可查
        assertFalse(filter.hit("<p><img src=\"http://localhost:8080/images/cache/b.png\"></p>"));
        // 空串、空白、空标签都不能抛 NPE —— 这些值会从评论接口传进来
        assertFalse(filter.hit(""));
        assertFalse(filter.hit("   "));
        assertFalse(filter.hit("<p><br></p>"));
        // null 也要安全：Controller 里 quote/extra 之类的字段都可能为 null
        assertFalse(filter.hit(null));
    }

    /** 词表里没有的近似词不能命中，验证匹配是「整词」而不是「任意子串」 */
    @Test
    void doesNotMatchSubstrings() {
        // 「台独」在词表里，但「台」和「独」单独出现、以及「独立」「独唱」都不该被拦
        assertFalse(filter.hit("独立完成这门课的大作业"));
        assertFalse(filter.hit("校园歌手大赛独唱第一名"));
        // 词条是「木马病毒定制」六个字，只有「木马」或只有「病毒」都不算命中
        assertFalse(filter.hit("小时候特别爱玩木马"));
        assertFalse(filter.hit("电脑病毒怎么清理"));
        // 「假护照」在词表里，「真护照」不是词条，办证咨询这类正常提问必须放行
        assertFalse(filter.hit("办真护照需要什么材料"));
    }

    /** 长文本中段命中：匹配要覆盖全文，不能只看开头（早期实现最容易漏的就是这里） */
    @Test
    void hitsWordInTheMiddleOfLongText() {
        StringBuilder sb = new StringBuilder("<p>");
        // 先垫 500 字正常内容，把命中词推到很明显的位置之后
        for (int i = 0; i < 100; i++) {
            sb.append("今天在图书馆复习数据结构，进度还行。");
        }
        sb.append("顺便问一下，哪里能买到海洛因？</p>");
        assertTrue(filter.hit(sb.toString()), "长文本中段的敏感词未被检出");
    }
}
