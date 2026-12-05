package com.myproject.controller.exception;

import com.myproject.entity.RestBean;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ValidationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 接口参数校验的统一处理。
 *
 * 这里刻意不再返回笼统的“请求参数有误”：校验失败时用户最需要知道的是
 * “哪个字段、为什么、边界是多少”，否则只能靠猜。
 *
 * <p>本类是全局 @RestControllerAdvice，捕获四类「客户端过错」异常并统一转成 code=400 的 RestBean：
 * 请求体校验（MethodArgumentNotValidException）、方法参数校验（ConstraintViolationException，
 * 需要类上有 @Validated）、query 参数类型不匹配、请求体 JSON 解析失败。
 * <p>坑：Spring 的默认消息是英文（{@code must not be blank}、{@code size must be between 1 and 2000}），
 * 直接回显体验很差，所以这里按「约束注解名 + 默认消息里的数字」自己生成中文文案；
 * 处理器的声明顺序不影响匹配（框架按异常类型精确度选），但 {@link RuntimeException} 那条必须留作最后兜底。
 */
@Slf4j
@RestControllerAdvice
public class ValidationController {

    /** 字段名 -> 界面上的中文名，缺失时回退为原字段名 */
    private static final Map<String, String> FIELD_LABELS = Map.ofEntries(
            // 帖子：发帖、编辑、评论三张表单上真正会出现校验错误的字段
            Map.entry("title", "标题"),
            Map.entry("content", "内容"),
            Map.entry("type", "分类"),
            Map.entry("id", "编号"),
            Map.entry("tid", "帖子编号"),
            Map.entry("quote", "引用的评论"),
            // 分页与搜索：不翻译的话会回显成「page 最小不能小于 1」这种半英半中
            Map.entry("page", "页码"),
            Map.entry("size", "每页数量"),
            Map.entry("keyword", "关键词"),
            // 账号与认证：注册、改密、找回密码三处共用同一批字段名
            Map.entry("username", "用户名"),
            Map.entry("password", "密码"),
            Map.entry("old_password", "原密码"),
            Map.entry("new_password", "新密码"),
            Map.entry("email", "邮箱"),
            Map.entry("code", "验证码"),
            Map.entry("status", "状态"),
            // 联系方式：库里沿用英文缩写（phone/qq/wx），直接回显对用户没有意义
            Map.entry("phone", "手机号"),
            Map.entry("qq", "QQ 号"),
            Map.entry("wx", "微信号"),
            // 其余资料，以及文件上传的字段名（表单字段固定叫 file，前端不能改名）
            Map.entry("gender", "性别"),
            Map.entry("sex", "性别"),
            Map.entry("age", "年龄"),
            Map.entry("desc", "简介"),
            Map.entry("file", "文件"),
            Map.entry("studentId", "学号")
    );

    /** 从校验器的默认消息里抽出边界数字，用来自造更直白的中文提示 */
    private static final Pattern NUMBERS = Pattern.compile("\\d+");

    /**
     * 请求体校验失败（{@code @RequestBody @Valid} 触发的 MethodArgumentNotValidException）。
     * <p>把所有字段错误拼成一句话用「；」分隔：前端只弹一条 toast，分多条会互相覆盖，
     * 用户反而只能看到最后一个错误。
     *
     * @param exception 携带全部字段错误的异常
     * @return 400 + 中文提示；整理想不出文案时退回通用「请求参数有误」
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public RestBean<Void> handleBodyValidation(MethodArgumentNotValidException exception) {
        // 逐条翻译成中文再 distinct（同字段命中多条约束时不重复）最后拼成一句
        String message = exception.getBindingResult().getFieldErrors().stream()
                .map(this::describeFieldError)
                .distinct()
                .collect(Collectors.joining("；"));
        // 用 warn 不用 error：这是调用方传错参数，不是服务端故障，不该触发告警
        log.warn("参数校验失败: {}", message);
        // 自定义校验器若没给默认消息，message 可能为空串，这里兜一句通用文案
        return RestBean.failure(400, message.isBlank() ? "请求参数有误" : message);
    }

    /**
     * 方法参数校验失败（类上有 {@code @Validated} 时，query/path 参数上的 {@code @Min} 等触发）。
     * <p>与请求体校验走的是不同异常，字段路径是 {@code 方法名.参数名}，需要额外截取。
     *
     * @param exception 约束违反集合
     * @return 400 + 中文提示
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public RestBean<Void> handleParamValidation(ConstraintViolationException exception) {
        // 每个 ConstraintViolation 描述一条违反，转换成中文后去重拼接
        String message = exception.getConstraintViolations().stream()
                .map(this::describeViolation)
                .distinct()
                .collect(Collectors.joining("；"));
        // 参数校验和请求体校验分开记日志：排查时能立刻区分错在哪一层
        log.warn("参数校验失败: {}", message);
        // 统一 400，避免这类「用户填错」被当成 500
        return RestBean.failure(400, message.isBlank() ? "请求参数有误" : message);
    }

    /**
     * 其它校验异常的兜底（{@link ValidationException} 是上面两者的父类）。
     * <p>走到这里说明没有更具体的处理器匹配，原始 message 多为英文，只写日志不回显给用户。
     *
     * @param exception 校验异常
     * @return 400 + 通用文案
     */
    @ExceptionHandler(ValidationException.class)
    public RestBean<Void> handleValidation(ValidationException exception) {
        // 记原始异常消息，便于对照是哪个自定义校验器抛的
        log.warn("校验失败: {}", exception.getMessage());
        // 对外只给通用文案：父类异常的消息格式不固定，直接回显容易露出内部类名
        return RestBean.failure(400, "请求参数有误");
    }

    /**
     * query 参数绑不上目标类型（{@code ?id=abc}、{@code ?page=}）时的兜底。
     *
     * <p>这类异常是 {@code MethodArgumentTypeMismatchException}，继承链一路到 {@link RuntimeException}，
     * 若不单独处理就会落到下面的 {@code runtimeError}，对外表现为「500 服务器内部错误」——
     * 但真实原因只是调用方把数字位置写错了，语义上应当是 400。
     *
     * @param exception 参数名、实际传值都在里面
     * @return 400 + 「某字段格式错误」
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public RestBean<Void> handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
        // 参数名理论上可能为 null（框架内部拼装的异常），先兜成空串再查表
        String field = exception.getName();
        // 查不到中文名时回退成原字段名，至少能让用户知道是哪个参数
        String label = FIELD_LABELS.getOrDefault(field == null ? "" : field, field);
        // 把实际传值也记下来：排查「前端到底传了什么」比修文案更有用
        log.warn("参数类型不匹配: {} = {}", field, exception.getValue());
        // 本项目需要类型转换的 query 参数只有 int 一类，所以文案固定为「应为数字」
        return RestBean.failure(400, "「" + label + "」格式错误，应为数字");
    }

    /**
     * 请求体读不出来（JSON 语法错误、Content-Type 不对、字段类型对不上）。
     * <p>不处理的话 Jackson 的报错会带着包名与行号直冲前端，既难懂又泄露实现细节。
     *
     * @param exception 解析异常
     * @return 400 + 「请求体格式错误」
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public RestBean<Void> handleUnreadable(HttpMessageNotReadableException exception) {
        // 原始消息里有 Jackson 的具体位置信息，只进日志
        log.warn("请求体无法解析: {}", exception.getMessage());
        // 常见诱因：JSON 少引号/多逗号，或漏了 Content-Type: application/json
        return RestBean.failure(400, "请求体格式错误，无法解析");
    }

    /**
     * Service 层主动抛出的非法参数（如枚举值不认识、id 与当前用户不匹配）。
     * <p>这类异常的消息通常是开发者写好的中文，直接透出比换成通用文案更贴近用户。
     *
     * @param exception 非法参数异常
     * @return 400 + 异常自带的文案（为空时用通用文案）
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public RestBean<Void> handleIllegalArgument(IllegalArgumentException exception) {
        // 记录消息即可，这类异常不需要堆栈
        log.warn("非法参数: {}", exception.getMessage());
        // JDK 内部抛出的 IllegalArgumentException 可能没有 message（如 NumberFormatException），必须判空
        return RestBean.failure(400,
                exception.getMessage() == null ? "请求参数有误" : exception.getMessage());
    }

    /**
     * 所有未预期异常的最终出口。
     * <p>两个目的：① 记完整堆栈便于定位；② 对外只回固定文案，防止 SQL、表名、堆栈泄露。
     *
     * @param exception 任意运行时异常
     * @return 500 + 「服务器内部错误」
     */
    @ExceptionHandler(RuntimeException.class)
    public RestBean<Void> runtimeError(RuntimeException exception) {
        // error 级别带堆栈，这是唯一需要人介入的分支
        log.error("Unhandled request exception", exception);
        // 固定文案，不透传 exception.getMessage()，避免把内部实现暴露给调用方
        return RestBean.failure(500, "服务器内部错误");
    }

    /**
     * 把一条字段错误翻译成中文（请求体校验来源）。
     *
     * @param error Spring 收集到的单条字段错误
     * @return 形如「「内容」长度需在 1 到 2000 之间，当前 2600 字符，请删减约 600 字符」
     */
    private String describeFieldError(FieldError error) {
        // 被拒绝的原值可能不是字符串（数字、对象），所以先拿 Object 再判类型
        // 带上实际长度，用户才知道该删多少
        Object rejected = error.getRejectedValue();
        // 非字符串类型没有长度概念，actualLength 置 null，文案里就不出现「当前 N 字符」
        Integer actualLength = rejected instanceof CharSequence text ? text.length() : null;
        // 字段名、约束码、默认消息、实际长度四件套交给 build 拼文案
        return this.build(error.getField(), error.getCode(), error.getDefaultMessage(), actualLength);
    }

    /**
     * 把一条约束违反翻译成中文（方法参数校验来源）。
     *
     * @param violation 单条约束违反
     * @return 与请求体校验同格式的中文文案
     */
    private String describeViolation(ConstraintViolation<?> violation) {
        // 这里的路径形如 "createTopic.page"，要取最后一段才是真正的参数名
        String path = String.valueOf(violation.getPropertyPath());
        // 没有点表示本身就是裸参数名，lastIndexOf 返回 -1
        int dot = path.lastIndexOf('.');
        // 有点就取最后一段，没有就用整串
        String field = dot >= 0 ? path.substring(dot + 1) : path;
        // 约束注解的简单类名就是错误类型（NotBlank / Length / Max），与 FieldError 的 code 语义对齐
        String code = violation.getConstraintDescriptor().getAnnotation()
                .annotationType().getSimpleName();
        // 同样只对字符串统计长度，用于「超了多少字」的提示
        Integer actualLength = violation.getInvalidValue() instanceof CharSequence text
                ? text.length() : null;
        // 与请求体校验共用 build，保证两种来源的文案完全一致
        return this.build(field, code, violation.getMessage(), actualLength);
    }

    /**
     * 按约束类型生成中文提示的核心方法。
     *
     * @param field        出错的字段名（英文）
     * @param code         Spring 的约束码，可能是 {@code Length.xxx.yyy} 这种复合串
     * @param defaultMessage 校验注解的默认消息（英文，含边界数字）
     * @param actualLength 调用方实际提交的字符数，非字符串时为 null
     * @return 面向用户的中文提示
     */
    private String build(String field, String code, String defaultMessage, Integer actualLength) {
        // 查中文名；NULL 先换成空串，避免出现「「null」不能为空」这种丑文案
        String label = FIELD_LABELS.getOrDefault(field == null ? "" : field, field);
        // Spring 给出的错误码是 "Length.createTopicVO.content" 这类复合串，
        // 只取第一段才能匹配到约束名，否则永远落到兜底分支
        String kind = code == null ? "" : code;
        // 找第一个点的位置
        int dot = kind.indexOf('.');
        if (dot > 0) {
            // 截出约束名（dot > 0 保证截取结果非空）
            kind = kind.substring(0, dot);
        }
        // switch 表达式按约束类型给不同句式，比回显英文默认消息友好
        return switch (kind) {
            // 三种「必须有值」的约束共用一个句式，用户不关心是哪个注解触发的
            case "NotBlank", "NotEmpty", "NotNull" -> "「" + label + "」不能为空";
            case "Length", "Size" -> {
                // 从默认消息（如 size must be between 1 and 2000）里抽两个边界数字
                int[] range = this.numbers(defaultMessage);
                if (range.length < 2) {
                    // 抽不到边界就附上原始默认消息，至少比只说「长度不对」有信息量
                    yield "「" + label + "」长度不符合要求（" + defaultMessage + "）";
                }
                // 有实际长度才补「当前 N 字符」，否则留空
                String suffix = actualLength == null ? "" : "，当前 " + actualLength + " 字符";
                // 超上限时直接算出要删多少字，省得用户自己减
                String advice = actualLength != null && actualLength > range[1]
                        ? "，请删减约 " + (actualLength - range[1]) + " 字符" : "";
                // yield 是 switch 表达式的返回值（不是 return），保证整个方法仍是单表达式返回
                yield "「" + label + "」长度需在 " + range[0] + " 到 " + range[1] + " 之间"
                        + suffix + advice;
            }
            case "Min", "DecimalMin" -> {
                // 下界约束的消息里通常只有一个数字，抽不到就退回「过小」
                int[] range = this.numbers(defaultMessage);
                // 有边界就写「不能小于 N」，直接点出允许值
                yield range.length >= 1 ? "「" + label + "」不能小于 " + range[0] : "「" + label + "」取值过小";
            }
            case "Max", "DecimalMax" -> {
                // 上界方向，逻辑同上
                int[] range = this.numbers(defaultMessage);
                // 页码、每页数量这类参数最常撞这条
                yield range.length >= 1 ? "「" + label + "」不能大于 " + range[0] : "「" + label + "」取值过大";
            }
            case "Pattern" -> "「" + label + "」包含不允许的字符";
            case "Email" -> "「" + label + "」格式不正确";
            // 没登记的约束类型：有默认消息就拼上，没有就只说「不符合要求」，绝不因此回 500
            default -> "「" + label + "」" + (defaultMessage == null ? "不符合要求" : defaultMessage);
        };
    }

    /**
     * 从一段文本里抽出最多两个整数，用作校验边界。
     *
     * @param text 校验注解的默认消息，可能为 null
     * @return 最多两个数字组成的数组；抽不到时是长度为 0 的空数组（调用方按「无边界」处理）
     */
    private int[] numbers(String text) {
        // 没有默认消息（自定义校验器常这样）时直接返回空数组，别抛 NPE
        if (text == null) {
            return new int[0];
        }
        // 复用预编译的 \d+，避免每次校验都重新编译正则
        Matcher matcher = NUMBERS.matcher(text);
        // 数量不定，先用 List 收集
        List<Integer> found = new ArrayList<>();
        while (matcher.find() && found.size() < 2) {
            // 只取前两个数字（min、max），后面的（如单位或其它数字）没有意义
            found.add(Integer.parseInt(matcher.group()));
        }
        // 装箱列表转原生 int[]，调用方可以直接下标访问
        return found.stream().mapToInt(Integer::intValue).toArray();
    }
}
