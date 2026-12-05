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
 * 所以调用方判断成功的正确写法是 {@code if (msg == null)}，而不是看返回值真假。
 *
 * <p>几个容易踩的点：验证码存在 Redis 的 {@code verify:email:data:} 前缀下、TTL 3 分钟，
 * 校验通过后必须显式删除（否则同一串码能用两次）；发信走 RabbitMQ 异步，
 * 冷却由 {@code spring.web.verify.mail-limit} 控制，按 IP 计；密码一律 BCrypt，
 * 库里任何地方都不该出现明文。实现见 {@link com.myproject.service.impl.AccountServiceImpl}。
 */
public interface AccountService extends IService<Account>, UserDetailsService {

        /**
         * 按用户名**或**邮箱查账号（登录时两者都可以当账号用）。
         *
         * <p>SQL 上是 {@code username = ? OR email = ?}，所以两个字段都要有索引；
         * 这也是「用户名不要和别人的邮箱撞」的原因 —— 撞了会查出两行。
         *
         * @param text 用户输入的用户名或邮箱
         * @return 找不到返回 {@code null}（不是抛异常，登录失败由 Security 统一处理）
         */
        Account findAccountByNameOrEmail(String text);

        /**
         * 生成验证码、投递到 RabbitMQ 异步发信，并把验证码写进 Redis（3 分钟有效）。
         *
         * <p>先限流后发码：被限流时不会生成新验证码，Redis 里旧的仍然有效，
         * 避免用户狂点导致「最后收到的那封邮件里的码才是对的」这种体验。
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
         *
         * <p>三张表要一起写：{@code db_account}、{@code db_account_details}（空资料行）、
         * 以及可选的隐私行；只插入账号会让个人设置页读不到资料。
         *
         * @param info 用户名、邮箱、密码、验证码
         * @return {@code null} 成功，否则是重名/验证码错误等提示
         */
        String registerEmailAccount(EmailRegisterVO info);

        /**
         * 用邮箱验证码重置密码（先走 {@link #resetConfirm} 校验验证码）。
         *
         * <p>这里会再校验一次验证码而不是信任前端：验证码是一次性凭据，
         * 不能因为「上一步已经验过」就跳过。
         *
         * @param info 邮箱、新密码、验证码
         * @return {@code null} 成功，否则为验证码错误等提示
         */
        String resetEmailAccountPassword(EmailResetVO info);

        /**
         * 只校验验证码是否正确，不改任何数据（找回密码第二步用）。
         *
         * <p>故意不消费验证码：真正改密码的那一步还要用它，
         * 所以这里只读不删，只有改密成功时才删。
         *
         * @param info 邮箱与验证码
         * @return {@code null} 校验通过，否则为错误提示
         */
        String resetConfirm(ConfirmResetVO info);

        /**
         * 按 uid 查账号，找不到返回 {@code null}。
         *
         * @param userId 账号 id
         * @return 账号对象或 {@code null}
         */
        Account findAccountById(int userId);

        /**
         * 改绑邮箱：验证码校验通过且该邮箱没被别的账号占用时，先消费验证码再更新。
         *
         * <p>顺序很关键 —— 先判断占用再删验证码，否则邮箱被占用时验证码已经被吃掉了，
         * 用户得重新等 60 秒冷却再发一封。
         *
         * @param id 账号 uid
         * @param vo 新邮箱与验证码
         * @return {@code null} 成功，否则为占用/验证码错误等提示
         */
        String modifyEmail(int id, ModifyEmailVO vo);

        /**
         * 修改密码：先比对原密码，再写新的 BCrypt 密文。
         *
         * <p>方法名首字母大写的 {@code ChangePassword} 是历史遗留命名，不影响功能。
         * 注意这里<b>不会</b>让已有 token 失效（JWT 是无状态的），
         * 想强制下线只能把 jti 写进 Redis 黑名单。
         *
         * @param id  账号 uid
         * @param vo  原密码与新密码（长度 6–20，两个字段都有 {@code @NotBlank}）
         * @return {@code null} 成功，否则为「原密码错误」等提示
         */
        String ChangePassword(int id, ChangePasswordVO vo);

        // ==================== 管理端 ====================

        /**
         * 用户列表：按注册时间倒序，关键字匹配用户名或邮箱。
         *
         * @param page    页码，从 1 开始
         * @param size    每页条数
         * @param keyword 关键字，空字符串表示不筛选
         * @return 分页结果，元素里带 role / mute / banned，供管理端直接渲染开关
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
         *
         * @param operatorId 操作者 uid（用于「不能动自己」的判断）
         * @param id         被操作用户 uid
         * @param role       目标角色 {@code user}/{@code admin}，传 null 表示不改
         * @param mute       是否禁言（禁言后能登录、能浏览，但发帖/评论/删改会被拒）
         * @param banned     是否封禁（封禁后连登录都 403）
         * @return {@code null} 成功，否则为参数非法/不能操作自己等提示
         */
        String saveUser(int operatorId, int id, String role, boolean mute, boolean banned);

        /**
         * 管理员直接重置某个用户的密码（长度 6–20），不需要原密码。
         *
         * <p>用于「用户忘了密码又收不到邮件」的兜底；重置后必须提醒对方用新密码重新登录，
         * 旧 token 在过期前仍然有效。
         *
         * @param id          被重置的用户 uid
         * @param newPassword 新密码明文，内部会做 BCrypt
         * @return {@code null} 成功，否则为长度不合规等提示
         */
        String changeUserPassword(int id, String newPassword);
}
