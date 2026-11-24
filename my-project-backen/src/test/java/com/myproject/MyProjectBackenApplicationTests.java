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
 */
class MyProjectBackenApplicationTests {

    /** 校验器直接由 Validation 工厂创建，等价于 Spring 里注进来的那个默认 {@code Validator} */
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    /** 第 2 页（size=10）在 total=21 时还有下一页；第 3 页是最后一页，不应再显示「加载更多」 */
    @Test
    void pageResponseCalculatesHasNext() {
        PageVO<String> page = PageVO.of(List.of("topic"), 21, 2, 10, 3);
        assertEquals(21, page.total());
        assertTrue(page.hasNext());
        assertFalse(PageVO.of(List.of(), 21, 3, 10, 3).hasNext());
    }

    /** 纯空格也算空：{@code @NotBlank} 而非 {@code @NotNull}，前端清空后只剩空格提交也得被拦 */
    @Test
    void blankTopicAndCommentAreRejected() {
        CreateTopicVO topic = new CreateTopicVO();
        topic.setTitle("   ");
        topic.setType(1);
        topic.setContent("   ");
        assertFalse(validator.validate(topic).isEmpty());

        CreateCommentVO comment = new CreateCommentVO();
        comment.setTid(1);
        comment.setContent("   ");
        assertFalse(validator.validate(comment).isEmpty());
    }

    /** 前端历史上把 email 拼成 emial，两个都要能过校验（见 {@code AccountPrivacyServiceImpl} 的 switch 分支） */
    @Test
    void emailPrivacyKeyIsAcceptedWithLegacyAlias() {
        PrivacySaveVO current = new PrivacySaveVO();
        current.setType("email");
        assertTrue(validator.validate(current).isEmpty());

        PrivacySaveVO legacy = new PrivacySaveVO();
        legacy.setType("emial");
        assertTrue(validator.validate(legacy).isEmpty());
    }
}
