package com.myproject.controller.admin;

// 统一响应壳 + 两个出参 VO：PageVO 是通用分页结构，AdminUserVO 带 role/mute/banned，前端据此渲染三个开关。
import com.myproject.entity.RestBean;
import com.myproject.entity.vo.response.AdminUserVO;
import com.myproject.entity.vo.response.PageVO;
// 两个业务层：AccountService 负责列表/角色/封禁/改密的落库，NotificationService 只用来给被处理的人写站内信。
import com.myproject.service.AccountService;
import com.myproject.service.NotificationService;
// 工具：Const 提供 request attribute 的键名（ATTR_USER_ID），ControllerUtils 把「null=成功 / 字符串=失败」转成 RestBean。
import com.myproject.utils.Const;
import com.myproject.utils.ControllerUtils;
// jakarta 注解：@Resource 是注入（javax 改名后的包名），@Valid 让 @RequestBody 的对象真正走一遍校验。
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
// 校验约束：Min/Max 兜页码与每页条数，NotBlank/NotNull 防漏传，Pattern 给角色做白名单（角色字符串直接变权限）。
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
// @Length 来自 Hibernate Validator：jakarta 标准包里没有等价的长度注解，所以这里单独混用这一个来源。
import org.hibernate.validator.constraints.Length;
// @Validated 让参数上的约束在进方法体之前生效（异常由全局异常处理转 400），其后是三个 Web 映射注解。
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
// 绑定与声明：@RequestBody 收 JSON 表单，@RequestMapping/@RestController 定路径与 JSON 序列化，三者属于同一组 Web 注解。
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端用户管理（前缀 {@code /api/admin/user}，需要 {@code ROLE_admin}）。
 *
 * <p>能做三件事：查用户、改角色/禁言/封禁、重置密码。
 * 这里**不校验权限**，权限由 {@code SecurityConfiguration} 的
 * {@code requestMatchers("/api/admin/**").hasRole("admin")} 统一把关。
 *
 * <p>与前端的分工：{@code AdminUser.vue} 提交 {@code {id, role, mute, banned}}，
 * 后端只做「写库 + 发系统通知」，不做任何缓存刷新 ——
 * 因为 {@code JwtAuthorizeFilter} 每个请求都会用 {@code db_account.role} 重建权限，
 * 所以改完角色/封禁在用户的下一个请求就生效，不需要他重新登录（见坑 15）。
 *
 * <p>已知坑：实体里 {@code isRead} 字段不能叫 {@code read}（MyBatis-Plus 会生成
 * {@code is_read AS read}，与 MySQL 保留字冲突），这条与用户列表无关但常在同一块代码里被改坏。
 */
@Validated
@RestController
@RequestMapping("/api/admin/user")
public class AccountAdminController {

    /** 账号业务层：用户列表查询、角色/禁言/封禁落库、密码重置都在这里 */
    @Resource
    AccountService service;

    /** 通用工具：把 Service 的「null=成功 / 字符串=失败原因」转成 RestBean，避免每个方法都写 if */
    @Resource
    ControllerUtils utils;

    /** 通知业务层：禁言/封禁后给被处理的用户写一条 type=system 的站内消息 */
    @Resource
    NotificationService notificationService;

    /**
     * 用户列表：按注册时间倒序，关键字匹配用户名或邮箱。
     */
    @GetMapping("/list")
    public RestBean<PageVO<AdminUserVO>> list(@RequestParam(defaultValue = "1") @Min(1) int page,
                                               @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
                                               @RequestParam(required = false) String keyword) {
        // 直接返回分页结果，VO 里带 role/mute/banned，前端据此渲染开关；keyword 为空时 Service 不加条件
        return RestBean.success(service.listUsers(page, size, keyword));
    }

    /**
     * 改角色 / 禁言 / 封禁。
     *
     * <p>{@code operatorId} 是当前管理员自己，传给 Service 用于拦「封禁/降级自己」。
     * 成功后会往 {@code db_notification} 写一条 {@code system} 消息，用户在消息列表里能看到；
     * 真正生效不需要用户重新登录（下一个请求就按新角色/封禁状态判定）。
     */
    @PostMapping("/save")
    public RestBean<Void> save(@RequestBody @Valid SaveRequest body,
                               @RequestAttribute(Const.ATTR_USER_ID) int operatorId) {
        // 一次性提交三个状态：Service 负责「不能封禁/降级当前管理员」等业务校验，返回 null 表示成功
        String error = service.saveUser(operatorId, body.id(), body.role(),
                // 请求体里 mute/banned 是包装类型，可能为 null，用 Boolean.TRUE.equals 兜成 false，避免拆箱 NPE
                Boolean.TRUE.equals(body.mute()), Boolean.TRUE.equals(body.banned()));
        // 业务校验失败（比如把自己降成 user）直接 400，不去写通知，保证「失败不留痕」
        if (error != null) {
            // 把 Service 给的中文原因原样回给前端，defaultFailure 会 toast 出来
            return RestBean.failure(400, error);
        }
        // 给被处理的用户留一条站内消息，他打开消息列表就能看到
        // 注意只在「本次提交里 mute=true」时发，取消禁言不发；重复禁言会重复发消息（当前可接受）
        if (Boolean.TRUE.equals(body.mute())) {
            // 参数依次是：接收者 uid、标题、正文、类型 system、关联帖子 id（系统消息没有关联帖，给 null）
            notificationService.create(body.id(), "账号被禁言",
                    "您已被管理员禁言，暂时不能发帖和评论", "system", null);
        }
        // 封禁同理：封禁后 JwtAuthorizeFilter 会在下一个请求直接返回 403，这条消息是给用户看的解释
        if (Boolean.TRUE.equals(body.banned())) {
            // 正文里留了「联系管理员」的指引，避免用户以为账号被盗
            notificationService.create(body.id(), "账号被封禁",
                    "您已被管理员封禁，请联系管理员", "system", null);
        }
        // 两个通知都写完后才返回成功；此时库里状态已生效，前端可以立刻刷新列表
        return RestBean.success();
    }

    /**
     * 管理员重置某个用户的密码（6–20 位），不需要原密码。
     */
    @PostMapping("/change-password")
    public RestBean<Void> changePassword(@RequestBody @Valid PasswordRequest body) {
        // 用 messageHandle 包一层：Service 返回 null 就是成功，返回字符串就是 400 + 该原因（如「用户不存在」）
        return utils.messageHandle(() -> service.changeUserPassword(body.id(), body.newPassword()));
    }

    /** {@code /save} 的请求体：{@code role} 只能是 {@code user} 或 {@code admin} */
    // 四个字段全部 @NotNull：这里刻意不用基本类型，就是为了让「漏传 mute」变成 400 校验失败，
    // 而不是被默认成 false 悄悄把用户的禁言状态解掉
    // @Pattern(regexp = "(user|admin)") 是白名单，防止前端塞个 adminx 之类的脏角色进库 ——
    // 角色字符串会直接决定 Spring Security 的权限，所以只能枚举，不能用自由字符串
    public record SaveRequest(@NotNull @Min(1) Integer id,
                              @NotNull @Pattern(regexp = "(user|admin)") String role,
                              @NotNull Boolean mute,
                              @NotNull Boolean banned) {
    }

    /** {@code /change-password} 的请求体：新密码 6–20 位 */
    // 长度约束必须与用户端改密一致，否则管理员能设出一个用户自己改不回去的密码
    // Service 里会用 BCrypt 重新加密再落库，这里收到的一直是明文
    public record PasswordRequest(@NotNull @Min(1) Integer id,
                                  @NotBlank @Length(min = 6, max = 20) String newPassword) {
    }
}
