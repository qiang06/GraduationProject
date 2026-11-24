package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.Account;
import com.myproject.entity.vo.request.*;
import com.myproject.entity.vo.response.AdminUserVO;
import com.myproject.entity.vo.response.PageVO;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;

/**
 * 账号服务：注册、登录、找回密码、资料安全，以及管理端的用户管理。
 *
 * <p>继承 {@link UserDetailsService} 是为了让 Spring Security 的
 * {@code DaoAuthenticationProvider} 能直接用它按「用户名或邮箱」查号并比对 BCrypt 密码；
 * 继承 {@code IService<Account>} 则拿到 MyBatis-Plus 的单表 CRUD。
 *
 * <p><b>返回值约定</b>：除了查询方法，其余写操作统一返回 {@code String} ——
 * {@code null} 表示成功，非 {@code null} 是给用户看的中文失败原因，
 * Controller 用 {@code ControllerUtils.messageHandle} 把它包成 {@code code=400} 的 RestBean。
 */
public interface AccountService extends IService<Account>, UserDetailsService {

        /**
         * 按用户名**或**邮箱查账号（登录时两者都可以当账号用）。
         *
         * @return 找不到返回 {@code null}
         */
        Account findAccountByNameOrEmail(String text);

        /**
         * 生成验证码、投递到 RabbitMQ 异步发信，并把验证码写进 Redis（3 分钟有效）。
         *
         * @param type    邮件模板类型：{@code register} / {@code reset} / {@code modify}
         * @param email   收件邮箱
         * @param address 请求方 IP，用于按 IP 限流（{@code spring.web.verify.mail-limit} 秒一次）
         * @return {@code null} 成功；否则为「请求频繁，请稍后再试」等提示
         */
        String registerEmailVerifyCode(String type, String email, String address);

        /**
         * 用邮箱验证码注册：校验验证码 → 查邮箱/用户名重名 → BCrypt 加密入库，
         * 成功后立刻消费掉验证码。
         */
        String registerEmailAccount(EmailRegisterVO info);

        /**
         * 用邮箱验证码重置密码（先走 {@link #resetConfirm} 校验验证码）。
         */
        String resetEmailAccountPassword(EmailResetVO info);

        /**
         * 只校验验证码是否正确，不改任何数据（找回密码第二步用）。
         */
        String resetConfirm(ConfirmResetVO info);

        /**
         * 按 uid 查账号，找不到返回 {@code null}。
         */
        Account findAccountById(int userId);

        /**
         * 改绑邮箱：验证码校验通过且该邮箱没被别的账号占用时，先消费验证码再更新。
         */
        String modifyEmail(int id, ModifyEmailVO vo);

        /**
         * 修改密码：先比对原密码，再写新的 BCrypt 密文。
         *
         * <p>方法名首字母大写的 {@code ChangePassword} 是历史遗留命名，不影响功能。
         */
        String ChangePassword(int id, ChangePasswordVO vo);

        // ==================== 管理端 ====================

        /**
         * 用户列表：按注册时间倒序，关键字匹配用户名或邮箱。
         */
        PageVO<AdminUserVO> listUsers(int page, int size, String keyword);

        /**
         * 改角色 / 禁言 / 封禁。
         *
         * <p>两道保护：角色只能是 {@code user} 或 {@code admin}；
         * 不能封禁或降级**当前登录的这个管理员自己**，避免把自己锁在门外。
         *
         * <p>因为 {@code JwtAuthorizeFilter} 每次请求都从库里重建权限，
         * 这里的改动对已登录用户立即生效（封禁的下一个请求就 403）。
         */
        String saveUser(int operatorId, int id, String role, boolean mute, boolean banned);

        /**
         * 管理员直接重置某个用户的密码（长度 6–20），不需要原密码。
         */
        String changeUserPassword(int id, String newPassword);
}
