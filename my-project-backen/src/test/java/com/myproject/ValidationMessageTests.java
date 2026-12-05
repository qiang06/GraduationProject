package com.myproject;

import com.myproject.controller.exception.ValidationController;
import com.myproject.entity.RestBean;
import com.myproject.entity.vo.request.CreateTopicVO;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 校验失败时必须返回“哪个字段、为什么、边界多少”，
 * 否则用户对着“请求参数有误”无从下手。
 * <p>被测对象是 {@code controller.exception.ValidationController}：它是所有 {@code @Valid} 请求体
 * 校验失败后的统一出口，前端只会把返回的 {@code message} 弹成 toast，所以这段文案就是用户能看到的全部信息。
 * <p>用例不启动 Spring 容器：{@code ValidationController} 是无状态组件（没有注入任何依赖），
 * 直接 new 一个、手工构造 {@code MethodArgumentNotValidException} 就能走完整条链路。
 */
class ValidationMessageTests {

    /** 用标准 Validation 工厂造校验器，与 Spring 注入的默认实现一致，避免两边行为有差异 */
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    /** 被测的异常处理器：直接 new，它不依赖任何 Bean，所以无需启动上下文 */
    private final ValidationController controller = new ValidationController();

    /**
     * 走一遍真实的失败链路：{@code jakarta} 校验 → 手工装成 Spring 的 {@code MethodArgumentNotValidException}
     * → 交给 {@code ValidationController.handleBodyValidation} 生成提示语，返回最终的 {@code message}。
     */
    private String messageFor(Object target, String objectName) {
        // 先按业务参数真实跑一次校验，拿到全部违规项（顺序不保证，所以下面断言都用 contains）
        Set<ConstraintViolation<Object>> violations = validator.validate(target);
        // 用例本身写错（参数其实合法）时立刻失败，否则后面会得到一条空提示，排查方向会被带偏
        assertFalse(violations.isEmpty(), "该用例应当产生校验失败");
        // Spring 存放字段错误的容器，objectName 要与 Controller 里 @Valid 参数的形参名一致
        BeanPropertyBindingResult binding = new BeanPropertyBindingResult(target, objectName);
        // 逐个把 jakarta 的违规项翻译成 Spring 的 FieldError，模拟 MVC 绑定失败后的现场
        for (ConstraintViolation<Object> violation : violations) {
            // 属性路径就是字段名，例如 content；嵌套对象会带点号，本项目没有嵌套场景
            String field = violation.getPropertyPath().toString();
            // 复刻 Spring 的错误码构造方式：首段是 "约束名.对象名.字段"，
            // 传 null 会让 FieldError.getCode() 返回 null，测出来的行为与线上不符
            String name = violation.getConstraintDescriptor().getAnnotation()
                    .annotationType().getSimpleName();
            // 三段错误码按 Spring 的查找顺序排列：越具体越靠前，处理器靠首段判断是长度超限还是缺字段
            String[] codes = {name + "." + objectName + "." + field, name + "." + field, name};
            // rejectedValue 传真实非法值（超长用例里就是那 20001 个字符），处理器要靠它算出「还需删多少」
            binding.addError(new FieldError(objectName, field, violation.getInvalidValue(),
                    false, codes, null, violation.getMessage()));
        }
        // MethodParameter 传 null：处理器只用到 bindingResult
        RestBean<Void> bean = controller.handleBodyValidation(
                new MethodArgumentNotValidException(null, binding));
        // 只取 message：前端 toast 展示的就是它，code 固定 400 不用重复断言
        return bean.message();
    }

    /** 超长正文的提示要给出「上限 / 当前长度 / 还需删多少」，这是 {@code @Size} 默认文案给不出的 */
    @Test
    void oversizedContentReportsFieldLimitAndHowMuchToCut() {
        // 其余字段都合法，确保唯一失败项是正文超长
        CreateTopicVO vo = new CreateTopicVO();
        // 标题正常，不会产生第二条违规干扰断言
        vo.setTitle("正常标题");
        // 分类合法
        vo.setType(1);
        // 比上限（20000）多一个字：多出来的量正好是 1，方便断言「删减约 1」
        vo.setContent("a".repeat(20001));

        // 走完整链路拿提示语
        String message = messageFor(vo, "createTopicVO");
        // 打印提示语，文案改坏时能直接看出改成了什么
        System.out.println("超长内容提示 -> " + message);

        // 要点名是「内容」超长，而不是笼统地说参数有误
        assertTrue(message.contains("内容"), "应点名内容字段: " + message);
        // 给出上限值，用户才知道该删到多少
        assertTrue(message.contains("20000"), "应给出上限: " + message);
        // 给出当前长度，用户能自己核对（前端字数统计与后端计数口径可能不同）
        assertTrue(message.contains("20001"), "应给出当前长度: " + message);
        // 直接告诉用户删多少字，比让他自己减省事；文案是「约」，因为按字符计不等于按字数
        assertTrue(message.contains("删减约 1"), "应告诉用户删多少: " + message);
    }

    /** 提示语要用中文字段名（「标题」），而不是 Java 属性名 {@code title} */
    @Test
    void blankTitleIsReportedByFieldName() {
        // 只让标题非法：三个空格，@NotBlank 会拦
        CreateTopicVO vo = new CreateTopicVO();
        // 纯空格，和前端「清空后又敲了空格」的真实输入一致
        vo.setTitle("   ");
        // 分类合法
        vo.setType(1);
        // 正文合法，用真实富文本结构，避免被当成空白内容
        vo.setContent("<p>正常内容</p>");

        // 拿提示语
        String message = messageFor(vo, "createTopicVO");
        // 打印结果，方便确认中文字段名映射有没有生效
        System.out.println("空标题提示 -> " + message);
        // 断言出现中文「标题」：说明处理器维护了字段名映射表，而不是把 title 原样抛给用户
        assertTrue(message.contains("标题"), message);
    }

    /** 缺必填项时不能退化成全局的「请求参数有误」，否则用户不知道该改哪个框 */
    @Test
    void missingTypeIsReportedNotAsGenericError() {
        // 故意不设 type：@NotNull 拦下，模拟前端没选分类就提交
        CreateTopicVO vo = new CreateTopicVO();
        // 标题合法
        vo.setTitle("正常标题");
        // 正文合法
        vo.setContent("<p>正常内容</p>");

        // 拿提示语
        String message = messageFor(vo, "createTopicVO");
        // 打印结果，确认缺字段走的是「点名字段」分支而不是通用兜底分支
        System.out.println("缺分类提示 -> " + message);
        // 必须点出「分类」，用户才知道是下拉框没选
        assertTrue(message.contains("分类"), message);
        // 反向断言：一旦退化成通用文案，用户就失去所有线索，这条是这次改动的核心诉求
        assertNotEquals("请求参数有误", message, "不应退化成笼统提示");
    }
}
