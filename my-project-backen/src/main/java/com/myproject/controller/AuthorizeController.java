package com.myproject.controller;


import com.myproject.entity.RestBean;
import com.myproject.entity.vo.request.ConfirmResetVO;
import com.myproject.entity.vo.request.EmailRegisterVO;
import com.myproject.entity.vo.request.EmailResetVO;
import com.myproject.service.AccountService;
import com.myproject.utils.ControllerUtils;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 认证相关接口（{@code /api/auth}，公开访问，见 {@code SecurityConfiguration} 的白名单）。
 * <p>
 * 包含登录（由 Spring Security 表单认证接管，本类不写实现）、退出登录（JWT 进 Redis 黑名单）、
 * 邮箱验证码申请、注册、重置密码与重置校验。所有 {@code String} 返回值都经
 * {@link ControllerUtils#messageHandle} 转成 {@link RestBean}：null 视为成功，否则是错误提示。
 * <p>
 * 邮箱验证码有 60 秒发送间隔（{@code spring.web.verify.mail-limit}），验证码与冷却 key 都在 Redis。
 * <p>
 * 设计上刻意让 Service 层返回「错误信息字符串」而不是抛异常：null 代表成功、非 null 代表可直接展示给用户的原因，
 * 于是 Controller 里每个接口都只有一行 return，四个接口共用两个私有 messageHandle 重载完成包装，
 * 避免了到处写 try/catch。坑：本类的两个 {@code resetConfirm} 方法名相同、参数类型不同（重载），
 * 靠 {@code @PostMapping} 的路径区分，改签名时要连路径一起看，否则会误以为重复定义。
 */
@Validated
@RestController
@RequestMapping("/api/auth")
//@Tag(name = "登录校验相关", description = "包括用户登录、注册、验证码请求等操作。")
public class AuthorizeController {

    /**
     * 账号业务门面：验证码下发、注册落库、重置密码都在它内部完成并投递 RabbitMQ 发信任务。
     * 这里只负责参数校验与响应包装，业务判断一律不写在本类，便于单测与复用。
     */
    @Resource
    AccountService accountService;

    /**
     * 请求邮件验证码
     * @param email 请求邮件
     * @param type 类型
     * @param request 请求
     * @return 是否请求成功
     */
    @GetMapping("/ask-code")
//    @Operation(summary = "请求邮件验证码")
    public RestBean<Void> askVerifyCode(@RequestParam  @Email String email,
                                        @RequestParam  @Pattern(regexp = "(register|reset|modify)") String type,
                                        HttpServletRequest request) {
//        String message = accountService.registerEmailVerifyCode(type, email, request.getRemoteAddr());

        // 把「类型 + 邮箱 + 调用方 IP」交给 Service：类型只允许注册/重置/改邮箱三种（正则已挡非法值），
        // 60 秒冷却与验证码写入 Redis 都在 Service 里做；getRemoteAddr 取的是直连 IP，
        // 若前面挂了反代需要先确认 FlowUtils 的信任代理配置，否则这里拿到的是反代地址、冷却会按反代聚合
        return this.messageHandle(() -> accountService.registerEmailVerifyCode(type, email, request.getRemoteAddr()));
    }
    @PostMapping("/register")
    public RestBean<Void> register(@RequestBody @Validated EmailRegisterVO vo) {
        // 用带参重载：先由 @Validated 校验 VO（用户名/邮箱格式、密码长度等），
        // 再交给 registerEmailAccount 校验验证码与唯一性，失败原因原样透传给前端 toast
        return this.messageHandle(vo,accountService::registerEmailAccount);
    }

    /**
     * 执行密码重置确认，检查验证码是否正确
     * @param vo 密码重置信息
     * @return 是否操作成功
     */
    @PostMapping("/reset-confirm")
    public RestBean<Void> resetConfirm(@RequestBody @Valid ConfirmResetVO vo){
        // 这一步只校验「邮箱 + 验证码」是否匹配，不落库改密码；
        // 前端校验通过后才让用户输入新密码，避免验证码错还白填一遍表单
        return this.messageHandle(vo,accountService::resetConfirm);
    }

    @PostMapping("/reset-password")
    public RestBean<Void> resetConfirm(@RequestBody @Valid EmailResetVO vo){
        // 真正写新密码：Service 内部会再校验一次验证码，防止跳过上一步直接打这个接口改密码
        return this.messageHandle(vo,accountService::resetEmailAccountPassword);
    }

    /**
     * 带参版本的结果包装重载。
     * <p>把「参数对象 + 处理函数」组装成无参 Supplier 再复用下面那个重载，
     * 这样带参接口的写法也是单行 return，不会重复出现判空与 RestBean 分支。
     *
     * @param vo       已经过 {@code @Validated} 校验的请求体
     * @param function 接收 vo、返回错误信息（null 表示成功）的业务函数
     * @param <T>      请求体类型
     * @return 统一响应体，成功 200、业务失败 400
     */
    private <T>RestBean<Void> messageHandle(T vo, Function<T,String> function) {
        // 用 lambda 把带参函数转成无参 Supplier，实际的 RestBean 分支收敛到下面一个方法里
        return messageHandle(()-> function.apply(vo));
    }

    /**
     * 统一把「错误信息字符串」翻译成 {@link RestBean}。
     * <p>约定：Service 返回 null 表示操作成功；返回非空字符串表示失败原因（直接作为前端提示）。
     * 之所以不用异常，是为了让注册/重置这类可预期失败（验证码错、邮箱已注册）走正常控制流，
     * 不被全局异常处理器改写成 500。状态码固定 400：这些都属于调用方参数/流程问题。
     *
     * @param action 执行业务并返回错误信息（null 为成功）的 Supplier
     * @return 成功 {@code RestBean.success()}，失败 {@code RestBean.failure(400, message)}
     */
    private RestBean<Void> messageHandle(Supplier<String> action) {
        // 执行真正的业务逻辑，可能包含数据库写入与 MQ 投递，异常仍会往上抛由全局处理器兜底
        String message = action.get();
        // 三元表达式覆盖两种情况：null 表示成功（不返回数据体），否则把提示原样放进 message 字段
        return message == null ? RestBean.success() : RestBean.failure(400, message);
    }



}
