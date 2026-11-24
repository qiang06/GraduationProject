package com.myproject.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.Account;
import com.myproject.entity.vo.request.*;
import com.myproject.entity.vo.response.AdminUserVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.mapper.AccountMapper;
import com.myproject.service.AccountService;
import com.myproject.utils.Const;
import com.myproject.utils.FlowUtils;
import jakarta.annotation.Resource;
import org.springframework.amqp.core.AmqpTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * 账号服务实现：登录用户加载、邮箱验证码注册/重置密码、资料与密码修改、管理端用户管理。
 * <p>
 * 几个约定：
 * <ul>
 *   <li>账号可用<b>用户名或邮箱</b>登录，{@code loadUserByUsername} 内部转 {@code findAccountByNameOrEmail}；</li>
 *   <li>返回 {@code String} 的方法都是「null 表示成功，非 null 是给前端的错误提示」；</li>
 *   <li>验证码存 Redis（{@code verify:email:data:}），发信走 RabbitMQ 异步，冷却时间由
 *       {@code spring.web.verify.mail-limit}（{@link #verifyLimit}）控制；</li>
 *   <li>禁言/封禁的即时拦截不在本类：登录时由认证流程拒绝，已登录会话由
 *       {@code JwtAuthorizeFilter} 每个请求按库里 {@code role/banned} 重建权限（AGENTS.md 坑 15、19）。</li>
 * </ul>
 */
@Service
public class AccountServiceImpl extends ServiceImpl<AccountMapper, Account> implements AccountService {

    //验证邮件发送冷却时间限制，秒为单位
    @Value("${spring.web.verify.mail-limit}")
    int verifyLimit;

    @Resource
    AmqpTemplate rabbitTemplate;

    @Resource
    StringRedisTemplate stringRedisTemplate;

    @Resource
    PasswordEncoder passwordEncoder;

    @Resource
    FlowUtils flow;

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        Account account = this.findAccountByNameOrEmail(username);
        if (account == null)
            throw new UsernameNotFoundException("未找到用户: " + username);
        return User
                .withUsername(username)
                .password(account.getPassword())
                .roles(account.getRole())
                .build();
    }

    public Account findAccountByNameOrEmail(String text) {
        return this.query()
                .eq("username", text).or()
                .eq("email", text)
                .one();
    }

    @Override
    /**
     * 生成注册验证码存入Redis中，并将邮件发送请求提交到消息队列等待发送
     * @param type 类型
     * @param email 邮件地址
     * @param address 请求IP地址
     * @return 操作结果，null表示正常，否则为错误原因
     */
    public String registerEmailVerifyCode(String type, String email, String address) {
        synchronized (address.intern()) {
            if (!this.verifyLimit(address))
                return "请求频繁，请稍后再试";
            Random random = new Random();
            int code = random.nextInt(899999) + 100000;
            Map<String, Object> data = Map.of("type", type, "email", email, "code", code);
            rabbitTemplate.convertAndSend(Const.MQ_MAIL, data);
            stringRedisTemplate.opsForValue()
                    .set(Const.VERIFY_EMAIL_DATA + email, String.valueOf(code), 3, TimeUnit.MINUTES);
            return null;
        }

    }

    @Override
    /**
     * 邮件验证码注册账号操作，需要检查验证码是否正确以及邮箱、用户名是否存在重名
     * @param info 注册基本信息
     * @return 操作结果，null表示正常，否则为错误原因
     */
    
    @Transactional
    public String registerEmailAccount(EmailRegisterVO info){
        String email = info.getEmail();
        String code = stringRedisTemplate.opsForValue().get(Const.VERIFY_EMAIL_DATA + email);
        if(code == null) return "请先获取验证码";
        if(!code.equals(info.getCode())) return "验证码错误，请重新输入";
        if(this.existsAccountByEmail(email)) return "该邮件地址已被注册";
        String username = info.getUsername();
        if(this.existsAccountByUsername(username)) return "该用户名已被他人使用，请重新更换";
        String password = passwordEncoder.encode(info.getPassword());
        Account account = new Account(null, info.getUsername(),
                password, email, Const.ROLE_DEFAULT, null, new Date(), false, false);
        if(!this.save(account)) {
            return "内部错误，注册失败";
        } else {
            this.deleteEmailVerifyCode(email);
            return null;
        }
    }

    /**
     * 邮件验证码重置密码操作，需要检查验证码是否正确
     * @param info 重置基本信息
     * @return 操作结果，null表示正常，否则为错误原因
     */
    @Override
    @Transactional
    public String resetEmailAccountPassword(EmailResetVO info) {
        String verify = resetConfirm(new ConfirmResetVO(info.getEmail(), info.getCode()));
        if(verify != null) return verify;
        String email = info.getEmail();
        String password = passwordEncoder.encode(info.getPassword());
        boolean update = this.update().eq("email", email).set("password", password).update();
        if(update) {
            this.deleteEmailVerifyCode(email);
        }
        return update ? null : "更新失败，请联系管理员";
    }

    /**
     * 重置密码确认操作，验证验证码是否正确
     * @param info 验证基本信息
     * @return 操作结果，null表示正常，否则为错误原因
     */
    @Override
    public String resetConfirm(ConfirmResetVO info) {
        String email = info.getEmail();
        String code = this.getEmailVerifyCode(email);
        if(code == null) return "请先获取验证码";
        if(!code.equals(info.getCode())) return "验证码错误，请重新输入";
        return null;
    }


    /**
     * 针对IP地址进行邮件验证码获取限流
     *
     * @param address 地址
     * @return 是否通过验证
     */
    private boolean verifyLimit(String address) {
        String key = Const.VERIFY_EMAIL_LIMIT + address;
        return flow.limitOnceCheck(key, verifyLimit);
    }

    /**
     * 查询指定邮箱的用户是否已经存在
     * @param email 邮箱
     * @return 是否存在
     */
    private boolean existsAccountByEmail(String email){
        return this.baseMapper.exists(Wrappers.<Account>query().eq("email", email));
    }

    /**
     * 查询指定用户名的用户是否已经存在
     * @param username 用户名
     * @return 是否存在
     */
    private boolean existsAccountByUsername(String username){
        return this.baseMapper.exists(Wrappers.<Account>query().eq("username", username));
    }

    /**
     * 移除Redis中存储的邮件验证码
     * @param email 电邮
     */
    private void deleteEmailVerifyCode(String email){
        String key = Const.VERIFY_EMAIL_DATA + email;
        stringRedisTemplate.delete(key);
    }

    /**
     * 根据用户ID查询用户信息
     * @param userId 用户ID
     * @return 用户信息
     */
    @Override
    public Account findAccountById(int userId) {
        return this.query().eq("id", userId).one();
    }

    /**
     * 获取Redis中存储的邮件验证码
     * @param email 电邮
     * @return 验证码
     */
    private String getEmailVerifyCode(String email){
        String key = Const.VERIFY_EMAIL_DATA + email;
        return stringRedisTemplate.opsForValue().get(key);
    }

    @Override
    @Transactional
    public String modifyEmail(int id, ModifyEmailVO vo) {
        String email = vo.getEmail();
        String code = getEmailVerifyCode(email);
        if(code == null) return "请先获取验证码！";
        if(!code.equals(vo.getCode())) return "验证码错误，请重新输入";
        Account account = this.findAccountByNameOrEmail(email);
        if(account != null && account.getId() != id)
            return "该电子邮件已经被其他账号绑定，无法完成此操作！";
        // 冲突检查通过后再消费验证码，避免校验失败时验证码被白白作废
        this.deleteEmailVerifyCode(email);
        this.update()
                .set("email", email)
                .eq("id", id)
                .update();
        return null;

    }

    @Override
    @Transactional
    public String ChangePassword(int id, ChangePasswordVO vo) {
        String password = this.query().eq("id", id).one().getPassword();
        if (!passwordEncoder.matches(vo.getPassword(),password))
            return "原密码错误，请重新输入！";
        boolean success = this.update()
                .eq("id",id)
                .set("password",passwordEncoder.encode(vo.getNew_password()))
                .update();

        return success ? null : "未知错误，请联系管理员";
    }

    @Override
    public PageVO<AdminUserVO> listUsers(int page, int size, String keyword) {
        Page<Account> pageParam = new Page<>(page, size);
        LambdaQueryWrapper<Account> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            wrapper.and(w -> w.like(Account::getUsername, k).or().like(Account::getEmail, k));
        }
        wrapper.orderByDesc(Account::getRegisterTime);
        Page<Account> result = this.page(pageParam, wrapper);
        List<AdminUserVO> items = result.getRecords().stream()
                .map(account -> account.asViewObject(AdminUserVO.class))
                .toList();
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    @Override
    public String saveUser(int operatorId, int id, String role, boolean mute, boolean banned) {
        if (!Const.ROLE_DEFAULT.equals(role) && !Const.ROLE_ADMIN.equals(role)) {
            return "角色不合法";
        }
        if (id == operatorId && (banned || !Const.ROLE_ADMIN.equals(role))) {
            return "不能封禁或降级当前登录的管理员";
        }
        Account account = this.getById(id);
        if (account == null) {
            return "用户不存在";
        }
        account.setRole(role);
        account.setMute(mute);
        account.setBanned(banned);
        this.updateById(account);
        return null;
    }

    @Override
    public String changeUserPassword(int id, String newPassword) {
        if (newPassword == null || newPassword.length() < 6 || newPassword.length() > 20) {
            return "密码长度必须在 6-20 位";
        }
        Account account = this.getById(id);
        if (account == null) {
            return "用户不存在";
        }
        account.setPassword(passwordEncoder.encode(newPassword));
        this.updateById(account);
        return null;
    }

}
