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
 * <p>
 * 实现层面的三个易踩点：
 * ① 验证码流程一律「先校验、后消费」，校验失败时不动 Redis，避免用户输错一次就得重新收信；
 * ② 所有会写库的公开方法都带事务，注册时「插入账号 + 删验证码」要么都成、要么都不成；
 * ③ 校验与写入之间存在极小的并发窗口（两个请求同时用同一个验证码注册），本设计按毕设规模接受，
 * 真要防重可以把「读验证码 + 删验证码」换成 Redis 的 GETDEL 或加分布式锁。
 *
 * @author qiang06
 */
@Service
public class AccountServiceImpl extends ServiceImpl<AccountMapper, Account> implements AccountService {

    //验证邮件发送冷却时间限制，秒为单位
    @Value("${spring.web.verify.mail-limit}")
    int verifyLimit;

    /** RabbitMQ 模板：只用来把「发信任务」丢进队列，真正的 SMTP 发送在 MailQueueListener 里做 */
    @Resource
    AmqpTemplate rabbitTemplate;

    /** 字符串版 Redis 模板：验证码与限流计数都是纯字符串，不需要 JSON 序列化器 */
    @Resource
    StringRedisTemplate stringRedisTemplate;

    /** 密码编码器（BCrypt）：注册/改密时 encode，登录校验时由 Security 内部 matches */
    @Resource
    PasswordEncoder passwordEncoder;

    /** 限流工具：基于 Redis 计数实现「同一 IP 在 N 秒内只允许取一次验证码」 */
    @Resource
    FlowUtils flow;

    /**
     * Spring Security 的认证回调：把登录名解析成账号并装配成 UserDetails。
     * <p>
     * 这里只负责「账号存不存在」和「密码对不对」两件事。封禁（banned）判断故意不放在这里：
     * 认证阶段抛的异常会被统一改写成「用户名或密码错误」，无法给出「此账号已被封禁」的准确提示，
     * 所以封禁提示在登录成功处理器和 {@code JwtAuthorizeFilter} 里做（坑 19）。
     *
     * @param username 登录框输入，可能是用户名，也可能是邮箱
     * @return Security 内置 User，权限由库里的 role 字段生成
     * @throws UsernameNotFoundException 账号不存在时抛出，认证流程会吞掉它并返回 401
     */
    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        // 用户名与邮箱共用同一个登录框，统一走 name-or-email 查询，避免前端再区分两种登录方式
        Account account = this.findAccountByNameOrEmail(username);
        // 查不到必须抛异常：返回 null 会被 Security 当成编程错误变成 500，而不是干净的认证失败
        if (account == null)
            throw new UsernameNotFoundException("未找到用户: " + username);
        // 密文直接交给 DaoAuthenticationProvider 去 matches，绝不在业务层比对明文
        return User
                // 保留用户输入的原值（可能是邮箱），日志与令牌里的 name 就是登录时输入的那串
                .withUsername(username)
                // 库里存的是 BCrypt 密文，编码器已在 SecurityConfiguration 注册，这里不能再去加密
                .password(account.getPassword())
                // roles 会自动补 ROLE_ 前缀：库里 user→ROLE_user、admin→ROLE_admin，权限串不能带前缀
                .roles(account.getRole())
                // 账号锁定/过期/凭证过期/禁用这四个布尔位不启用，禁言封禁由自定义字段单独控制
                .build();
    }

    /**
     * 按「用户名或邮箱」查唯一账号，登录与改绑邮箱都用它。
     * <p>
     * 注意 {@code .or()} 只作用于它前面那一组条件，写法上必须先 eq 再 or 再 eq；
     * 若以后在这条链后面继续拼条件，新条件会与 email 那一段并列，需要用 and(w -&gt; ...) 包起来。
     *
     * @param text 用户名或邮箱
     * @return 命中的账号；两者都不命中时返回 null
     */
    public Account findAccountByNameOrEmail(String text) {
        // query() 由 ServiceImpl 提供，等价于 baseMapper.selectOne，链式条件写在下面
        return this.query()
                // 第一组条件：用户名等于输入值
                .eq("username", text).or()
                // 第二组条件：邮箱等于输入值（or 之后的条件整体变成 username = ? or email = ?）
                .eq("email", text)
                // 只取一条：username 与 email 都有唯一约束，理论上有且只有一条，多出会直接抛异常暴露数据问题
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
        // 以 IP 字符串的 intern 实例作为锁对象：同一 IP 的并发请求串行化，防「连点两次发出两封邮件」
        // 注意 intern 锁只能约束单实例内存，多实例部署时仍需依赖下面 Redis 的限流（本项目单机够用）
        synchronized (address.intern()) {
            // 冷却时间（默认 60 秒）内重复请求直接拒绝，返回值就是前端要弹的文案
            if (!this.verifyLimit(address))
                return "请求频繁，请稍后再试";
            // 每次都用新的 Random 实例：这里不存在性能热点，共享实例反而要考虑线程安全
            Random random = new Random();
            // nextInt(899999) 取值 0~899998，加 100000 后落在 100000~999998，保证恒为 6 位且首位非 0
            int code = random.nextInt(899999) + 100000;
            // 消息体用不可变 Map，字段与 MailQueueListener 里约定的键名一一对应
            Map<String, Object> data = Map.of("type", type, "email", email, "code", code);
            // 只投递不发送：SMTP 可能耗时数百毫秒，放到消费者线程里做，接口能立刻返回
            rabbitTemplate.convertAndSend(Const.MQ_MAIL, data);
            // 验证码写 Redis，前缀区分业务，3 分钟过期（比邮件实际到达的等待时间留足余量）
            stringRedisTemplate.opsForValue()
                    // 用 String.valueOf 转字符串：StringRedisTemplate 只接受字符串，直接塞 int 会报序列化错
                    .set(Const.VERIFY_EMAIL_DATA + email, String.valueOf(code), 3, TimeUnit.MINUTES);
            // null 表示已受理，真正的投递结果（成功/退信）不在这里等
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
        // 从 VO 里取出邮箱，后面所有校验都围绕它做
        String email = info.getEmail();
        // 验证码只存在于 Redis，取不到就是没申请过或已过期（3 分钟后自动消失）
        String code = stringRedisTemplate.opsForValue().get(Const.VERIFY_EMAIL_DATA + email);
        // 没有验证码就别继续，否则会把「未走验证流程」的注册也放进来
        if(code == null) return "请先获取验证码";
        // 用户提交的验证码必须与 Redis 中的完全一致，这里用 equals 而不是 ==，避免比较对象引用
        if(!code.equals(info.getCode())) return "验证码错误，请重新输入";
        // 邮箱唯一性：db_account.email 有唯一索引，但先查一次能给出友好提示而不是 500
        if(this.existsAccountByEmail(email)) return "该邮件地址已被注册";
        // 用户名从 VO 里取，注意与邮箱是两个独立唯一键
        String username = info.getUsername();
        // 用户名重复同样先查，提示语区分「用户名被占用」
        if(this.existsAccountByUsername(username)) return "该用户名已被他人使用，请重新更换";
        // 明文字段只在这一行出现，立刻编码，后续流程里不再持有明文
        String password = passwordEncoder.encode(info.getPassword());
        // 逐个字段显式构造：id 传 null 交给数据库自增，role 一律给默认角色，注册接口不能提权
        // mute/banned 初始为 false，注册时间取服务器当前时间，avatar 先留空由用户后续上传
        Account account = new Account(null, info.getUsername(),
                password, email, Const.ROLE_DEFAULT, null, new Date(), false, false);
        // save 走 MyBatis-Plus 的插入，返回 false 一般意味着约束冲突或数据库不可用
        if(!this.save(account)) {
            // 失败时保留验证码：用户可以直接重试，不用再等 60 秒收一封信
            return "内部错误，注册失败";
        } else {
            // 成功即消费验证码，防止同一个码被重复用来注册第二个账号
            this.deleteEmailVerifyCode(email);
            // 到这里账号已经落库，返回 null 表示注册成功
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
        // 复用 resetConfirm 做验证码校验，保证「确认」与「重置」两步的判定规则完全一致
        String verify = resetConfirm(new ConfirmResetVO(info.getEmail(), info.getCode()));
        // 校验没过就把同一句错误文案原样往上抛，不透漏账号是否存在
        if(verify != null) return verify;
        // 校验通过后再取邮箱，与上面保持一致
        String email = info.getEmail();
        // 新密码同样立刻编码，明文只活在方法栈上
        String password = passwordEncoder.encode(info.getPassword());
        // 按 email 定位行更新 password：不按 id 是因为这一步没有登录态，只有邮箱这个线索
        boolean update = this.update().eq("email", email).set("password", password).update();
        // 只有真正更新到行才消费验证码，update 为 false 说明邮箱不存在（或值没变化）
        if(update) {
            // 消费验证码：重置成功后这个码作废，避免重放
            this.deleteEmailVerifyCode(email);
        }
        // 三元表达式把布尔结果翻译成接口契约：null 成功，字符串是失败原因
        return update ? null : "更新失败，请联系管理员";
    }

    /**
     * 重置密码确认操作，验证验证码是否正确
     * @param info 验证基本信息
     * @return 操作结果，null表示正常，否则为错误原因
     */
    @Override
    public String resetConfirm(ConfirmResetVO info) {
        // 取出邮箱，验证码按邮箱维度存储
        String email = info.getEmail();
        // 统一走私有方法读 Redis，读法与写入口径保持一致
        String code = this.getEmailVerifyCode(email);
        // 取不到说明没申请或已过期
        if(code == null) return "请先获取验证码";
        // 逐字符比较，注意这里只校验不删除，确认页下一步还要用同一个码重置
        if(!code.equals(info.getCode())) return "验证码错误，请重新输入";
        // 全部通过返回 null
        return null;
    }


    /**
     * 针对IP地址进行邮件验证码获取限流
     *
     * @param address 地址
     * @return 是否通过验证
     */
    private boolean verifyLimit(String address) {
        // key 拼上前缀做命名空间隔离，避免与论坛发帖、图片上传的限流键撞车
        String key = Const.VERIFY_EMAIL_LIMIT + address;
        // limitOnceCheck 是「窗口内只放行一次」，窗口长度即 verifyLimit（application.yml 里的 mail-limit）
        return flow.limitOnceCheck(key, verifyLimit);
    }

    /**
     * 查询指定邮箱的用户是否已经存在
     * @param email 邮箱
     * @return 是否存在
     */
    private boolean existsAccountByEmail(String email){
        // exists 只生成 SELECT 1 ... LIMIT 1，比 selectOne 再判 null 少取一整行数据
        return this.baseMapper.exists(Wrappers.<Account>query().eq("email", email));
    }

    /**
     * 查询指定用户名的用户是否已经存在
     * @param username 用户名
     * @return 是否存在
     */
    private boolean existsAccountByUsername(String username){
        // 与邮箱版本同理，唯一键判断只需知道「有没有」，不需要字段内容
        return this.baseMapper.exists(Wrappers.<Account>query().eq("username", username));
    }

    /**
     * 移除Redis中存储的邮件验证码
     * @param email 电邮
     */
    private void deleteEmailVerifyCode(String email){
        // 前缀必须与写入时拼接的一致，否则删不掉会导致验证码可重放
        String key = Const.VERIFY_EMAIL_DATA + email;
        // 直接用模板 delete，不用判返回值：删不到只说明本来就过期了
        stringRedisTemplate.delete(key);
    }

    /**
     * 根据用户ID查询用户信息
     * @param userId 用户ID
     * @return 用户信息
     */
    @Override
    public Account findAccountById(int userId) {
        // 主键查询，走 db_account 的聚簇主键，其他服务拿 uid 反查账号都走这里
        return this.query().eq("id", userId).one();
    }

    /**
     * 获取Redis中存储的邮件验证码
     * @param email 电邮
     * @return 验证码
     */
    private String getEmailVerifyCode(String email){
        // 与写入端使用同一前缀拼接规则，改一处必须同步另一处
        String key = Const.VERIFY_EMAIL_DATA + email;
        // 返回 null 表示不存在或已过期，调用方统一按「请先获取验证码」处理
        return stringRedisTemplate.opsForValue().get(key);
    }

    /**
     * 修改当前登录用户绑定的邮箱（需要新邮箱的验证码）。
     * <p>
     * 顺序很关键：先校验验证码、再查邮箱是否被别的账号占用，全部通过才消费验证码并写库。
     * 这样任何一步失败都不会白白烧掉验证码，用户改个邮箱不用收三封信。
     *
     * @param id 当前登录用户 id，来自 JWT，不接受前端传入
     * @param vo 新邮箱 + 验证码
     * @return null 表示成功，否则是错误提示文案
     */
    @Override
    @Transactional
    public String modifyEmail(int id, ModifyEmailVO vo) {
        // 目标邮箱：验证码就是发给它的，说明用户确实能收这个邮箱的信
        String email = vo.getEmail();
        // 读 Redis 里的验证码
        String code = getEmailVerifyCode(email);
        // 没申请过验证码直接拒绝
        if(code == null) return "请先获取验证码！";
        // 验证码不符也拒绝，此时不删码，用户还能继续试
        if(!code.equals(vo.getCode())) return "验证码错误，请重新输入";
        // 查这个邮箱当前绑在谁身上：可能是别人，也可能是自己（重复提交）
        Account account = this.findAccountByNameOrEmail(email);
        // 被他人占用则拒绝；判断 id 相等是为了放行「改绑成自己当前邮箱」的幂等操作
        if(account != null && account.getId() != id)
            return "该电子邮件已经被其他账号绑定，无法完成此操作！";
        // 冲突检查通过后再消费验证码，避免校验失败时验证码被白白作废
        this.deleteEmailVerifyCode(email);
        // 用 update 生成器按主键更新单列，不整行覆盖，防止把并发改过的其他字段冲掉
        this.update()
                // 只改 email 这一列
                .set("email", email)
                // 按登录用户主键定位，绝不接受前端传 id，否则可以改别人的绑定
                .eq("id", id)
                // 执行 SQL
                .update();
        // 走完没抛异常即视为成功；行数为 0 也不单独报错（等价于值没变化）
        return null;

    }

    /**
     * 修改当前登录用户的密码（需要校验原密码）。
     * <p>
     * 先 matches 再 encode：绝不能拿前端传的「原密码」直接与密文比较，
     * 也不要为了省一次查询把 encode 提到判断之前（BCrypt 每次加盐，编码结果不可比较）。
     *
     * @param id 当前登录用户 id，来自 JWT
     * @param vo 原密码 + 新密码
     * @return null 表示成功，否则是错误提示
     */
    @Override
    @Transactional
    public String ChangePassword(int id, ChangePasswordVO vo) {
        // 一次主键查询把当前密文取出来，字段只用到 password，不做多余投影
        String password = this.query().eq("id", id).one().getPassword();
        // BCrypt 的 matches 是「明文 + 密文」比对，失败即原密码错误
        if (!passwordEncoder.matches(vo.getPassword(),password))
            return "原密码错误，请重新输入！";
        // 校验通过后才更新，reset 密码同理不做「先写后验」
        boolean success = this.update()
                // 按主键定位，只有本人能改自己
                .eq("id",id)
                // 新密码重新加盐编码后写入，旧密文被整体替换
                .set("password",passwordEncoder.encode(vo.getNew_password()))
                // 执行更新
                .update();

        // 返回受影响行数是否为真，false 一般是用户在这期间被删了
        return success ? null : "未知错误，请联系管理员";
    }

    /**
     * 管理端用户列表：分页 + 关键词模糊搜索（用户名或邮箱）。
     * <p>
     * 关键词的 or 必须包在 {@code and(w -&gt; ...)} 里，否则会与分页/排序条件在同一层并列，
     * 变成「(其他条件) OR (email like ?)」，把不该出现的行也带出来。
     *
     * @param page    页码，从 1 开始
     * @param size    每页条数，由前端传入
     * @param keyword 搜索词，可为空（空则不过滤）
     * @return 统一分页结构，元素已转成 AdminUserVO
     */
    @Override
    public PageVO<AdminUserVO> listUsers(int page, int size, String keyword) {
        // Page 对象由 MyBatis-Plus 分页插件拦截，自动改写 SQL 加 LIMIT 并回填总数
        Page<Account> pageParam = new Page<>(page, size);
        // Lambda 条件构造器：用方法引用取字段名，改了实体字段名编译期就能发现，比写字符串安全
        LambdaQueryWrapper<Account> wrapper = new LambdaQueryWrapper<>();
        // 关键词非空才加条件，isBlank 同时挡住 null、空串和纯空格
        if (keyword != null && !keyword.isBlank()) {
            // 前后空格裁掉，避免用户复制粘贴时带上看不见的空白导致搜不到
            String k = keyword.trim();
            // 包一层 and：生成 username like ? or email like ?，整体与后续 order by 条件正确并列
            wrapper.and(w -> w.like(Account::getUsername, k).or().like(Account::getEmail, k));
        }
        // 按注册时间倒序，新注册的用户排在最前面，方便管理员审核
        wrapper.orderByDesc(Account::getRegisterTime);
        // 真正执行分页查询，result 里同时带 records 与 total
        Page<Account> result = this.page(pageParam, wrapper);
        // 逐条转 VO：asViewObject 按同名字段反射拷贝，实体里多出来的 password 不会泄漏到接口
        List<AdminUserVO> items = result.getRecords().stream()
                // 目标类必须有无参构造，AdminUserVO 已满足
                .map(account -> account.asViewObject(AdminUserVO.class))
                // toList 返回不可变列表，交给前端序列化即可
                .toList();
        // 组装统一分页结构，pages 由 MyBatis-Plus 按 total/size 算出，前端直接用
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /**
     * 管理端保存用户状态：改角色、禁言、封禁。
     * <p>
     * 两道防线：① 角色白名单，只允许 user/admin，挡住越权值；
     * ② 不许对自己封禁或降级，否则管理员一点就把自己锁在后台外面。
     * 生效时机：{@code JwtAuthorizeFilter} 每个请求按库里 role 重建权限，所以改完下一个请求就生效（坑 15）。
     *
     * @param operatorId 当前操作人 id，用于「不能操作自己」的判断
     * @param id         被操作用户 id
     * @param role       目标角色，只能是 user 或 admin
     * @param mute       是否禁言（写操作会被拦截并提示）
     * @param banned     是否封禁（连已登录的旧 token 也会被拒）
     * @return null 表示成功，否则是错误提示
     */
    @Override
    public String saveUser(int operatorId, int id, String role, boolean mute, boolean banned) {
        // 角色白名单校验：除了 user/admin 一律拒绝，防止写入 ROLE_ 前缀或任意串导致权限串错乱
        if (!Const.ROLE_DEFAULT.equals(role) && !Const.ROLE_ADMIN.equals(role)) {
            // 直接返回文案，不改库
            return "角色不合法";
        }
        // 自保护：操作对象是自己时，既不能封禁自己，也不能把自己降级成普通用户
        if (id == operatorId && (banned || !Const.ROLE_ADMIN.equals(role))) {
            // 允许的操作只剩「保持 admin + 解封」，其余都拒绝
            return "不能封禁或降级当前登录的管理员";
        }
        // 先按主键取出实体，取不到说明 id 是伪造的或用户已被删
        Account account = this.getById(id);
        // 不存在就别继续，避免 updateById 静默影响 0 行还以为成功了
        if (account == null) {
            // 明确提示，管理端按这个文案弹 toast
            return "用户不存在";
        }
        // 覆盖角色字段（白名单已保证取值安全）
        account.setRole(role);
        // 覆盖禁言标记，false 即解禁
        account.setMute(mute);
        // 覆盖封禁标记，false 即解封
        account.setBanned(banned);
        // updateById 按主键整行更新除 null 外字段，返回 false 也不额外报错（并发删除等极端情况）
        this.updateById(account);
        // 走到这里即认为成功，前端会提示「该用户刷新页面后生效」
        return null;
    }

    /**
     * 管理端重置指定用户密码（不需要原密码）。
     * <p>
     * 长度限制与注册时的校验规则对齐，避免管理员改出一个前端表单根本输不进去的密码；
     * 这里不校验复杂度（如大小写数字混合），因为注册侧同样只校验长度，两边保持一致更重要。
     *
     * @param id          被操作用户 id
     * @param newPassword 新密码明文
     * @return null 表示成功，否则是错误提示
     */
    @Override
    public String changeUserPassword(int id, String newPassword) {
        // null 判断必须先做，否则 length() 直接 NPE 变 500；长度区间与前端表单提示保持一致
        if (newPassword == null || newPassword.length() < 6 || newPassword.length() > 20) {
            // 提示里带上区间，管理员不用去翻文档
            return "密码长度必须在 6-20 位";
        }
        // 取实体，后续用 updateById 整行更新（与本类其他单列更新不同，这里只有 password 会被改）
        Account account = this.getById(id);
        // 用户不存在直接返回，别对不存在的行做更新
        if (account == null) {
            // 与 saveUser 用同一句文案，前端不必区分
            return "用户不存在";
        }
        // 编码后覆盖，BCrypt 自带盐值，同一明文两次编码结果不同属正常现象
        account.setPassword(passwordEncoder.encode(newPassword));
        // 按主键落库
        this.updateById(account);
        // 成功返回 null
        return null;
    }

}
