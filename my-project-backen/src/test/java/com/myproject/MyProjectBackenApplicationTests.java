package com.myproject;

import com.myproject.entity.vo.request.CreateCommentVO;
import com.myproject.entity.vo.request.CreateTopicVO;
import com.myproject.entity.vo.request.PrivacySaveVO;
import com.myproject.entity.vo.response.PageVO;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 后端基础单元测试。
 * <p>
 * 故意不加 {@code @SpringBootTest}：这些用例只调用 POJO 与 {@code jakarta.validation}，
 * 不需要 Spring 容器，也不连 MySQL/Redis/MinIO，所以本地无基础设施时也能跑通（{@code mvn test}）。
 * 覆盖三块：分页对象 {@code PageVO} 的 {@code hasNext}、发帖/评论的空内容拦截、隐私开关的 {@code email} 兼容别名。
 * <p>这三块出错的症状都很隐蔽：分页错一页前端「加载更多」会死循环、空内容能入库会让详情页只剩一片空白、
 * 隐私别名失效会让「邮箱」开关点了没反应，所以用最便宜的纯单元测试把它们钉死。
 */
class MyProjectBackenApplicationTests {

    /** 校验器直接由 Validation 工厂创建，等价于 Spring 里注进来的那个默认 {@code Validator} */
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    /** 第 2 页（size=10）在 total=21 时还有下一页；第 3 页是最后一页，不应再显示「加载更多」 */
    @Test
    void pageResponseCalculatesHasNext() {
        // 三页数据（21 条 / 每页 10 条），当前第 2 页：后面还有第 3 页
        PageVO<String> page = PageVO.of(List.of("topic"), 21, 2, 10, 3);
        // 总数原样透出：前端底部的「共 x 篇」用的就是它，类型是 long，别被截成 int
        assertEquals(21, page.total());
        // 2 < 3，所以 hasNext 必须为 true，否则无限滚动会在第一页就停住
        assertTrue(page.hasNext());
        // 第 3 页是最后一页，反过来必须为 false；边界写成 page <= pages 会让前端一直请求空页
        assertFalse(PageVO.of(List.of(), 21, 3, 10, 3).hasNext());
    }

    /** 纯空格也算空：{@code @NotBlank} 而非 {@code @NotNull}，前端清空后只剩空格提交也得被拦 */
    @Test
    void blankTopicAndCommentAreRejected() {
        // 发帖参数：标题和正文都塞三个空格，模拟前端「全选删除」后残留空白
        CreateTopicVO topic = new CreateTopicVO();
        // 标题只有空格：@NotBlank 会判空，@NotNull 不会，这条断言正是在锁这个区别
        topic.setTitle("   ");
        // 分类随便给个合法值，避免校验失败原因混进「分类不能为空」，让断言失去指向性
        topic.setType(1);
        // 正文同样只有空格
        topic.setContent("   ");
        // 至少有若干条违规；只断言非空而不数条数，将来加字段校验不会把这条用例弄红
        assertFalse(validator.validate(topic).isEmpty());

        // 评论参数：只需 tid 与 content 两个必填项
        CreateCommentVO comment = new CreateCommentVO();
        // 帖子 id 合法，确保失败原因只会来自内容
        comment.setTid(1);
        // 评论内容只有空格，同样必须被 @Length/@NotBlank 拦下
        comment.setContent("   ");
        // 评论这条路径和发帖是两套 VO，得单独验证一遍，别只测发帖就以为覆盖了
        assertFalse(validator.validate(comment).isEmpty());
    }

    /** 前端历史上把 email 拼成 emial，两个都要能过校验（见 {@code AccountPrivacyServiceImpl} 的 switch 分支） */
    @Test
    void emailPrivacyKeyIsAcceptedWithLegacyAlias() {
        // 现在的前端传的是正确拼写 email
        PrivacySaveVO current = new PrivacySaveVO();
        // 正确拼写必须过校验，否则邮箱隐私开关整体失效
        current.setType("email");
        // 只在拼写正确时放行是不够的，这里先确认没有多出来的违规
        assertTrue(validator.validate(current).isEmpty());

        // jwt-1.0 时期的旧前端把 email 拼成了 emial，历史请求与旧缓存里仍可能是这个值
        PrivacySaveVO legacy = new PrivacySaveVO();
        // 兼容别名同样要放行：拒了会出现「老用户点邮箱开关报 400」，而用户完全看不懂
        legacy.setType("emial");
        // 两条都为空才说明正则里确实写了 (email|emial) 这个别名分支
        assertTrue(validator.validate(legacy).isEmpty());
    }
}
