package com.myproject.controller;


import com.myproject.entity.RestBean;
import com.myproject.entity.vo.request.ConfirmResetVO;
import com.myproject.entity.vo.request.EmailRegisterVO;
import com.myproject.entity.vo.request.EmailResetVO;
import com.myproject.service.AccountService;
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
 */
@Validated
@RestController
@RequestMapping("/api/auth")
//@Tag(name = "登录校验相关", description = "包括用户登录、注册、验证码请求等操作。")
public class AuthorizeController {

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

        return this.messageHandle(() -> accountService.registerEmailVerifyCode(type, email, request.getRemoteAddr()));
    }
    @PostMapping("/register")
    public RestBean<Void> register(@RequestBody @Validated EmailRegisterVO vo) {
        return this.messageHandle(vo,accountService::registerEmailAccount);
    }

    /**
     * 执行密码重置确认，检查验证码是否正确
     * @param vo 密码重置信息
     * @return 是否操作成功
     */
    @PostMapping("/reset-confirm")
    public RestBean<Void> resetConfirm(@RequestBody @Valid ConfirmResetVO vo){
        return this.messageHandle(vo,accountService::resetConfirm);
    }

    @PostMapping("/reset-password")
    public RestBean<Void> resetConfirm(@RequestBody @Valid EmailResetVO vo){
        return this.messageHandle(vo,accountService::resetEmailAccountPassword);
    }

    private <T>RestBean<Void> messageHandle(T vo, Function<T,String> function) {
        return messageHandle(()-> function.apply(vo));
    }

    private RestBean<Void> messageHandle(Supplier<String> action) {
        String message = action.get();
        return message == null ? RestBean.success() : RestBean.failure(400, message);
    }



}
