package com.myproject.controller;

import com.myproject.entity.RestBean;
import com.myproject.entity.dto.Account;
import com.myproject.entity.dto.AccountDetails;
import com.myproject.entity.vo.request.ChangePasswordVO;
import com.myproject.entity.vo.request.DetailsSaveVO;
import com.myproject.entity.vo.request.ModifyEmailVO;
import com.myproject.entity.vo.request.PrivacySaveVO;
import com.myproject.entity.vo.response.AccountDetailsVO;
import com.myproject.entity.vo.response.AccountPrivacyVO;
import com.myproject.entity.vo.response.AccountVO;
import com.myproject.service.AccountDetailsService;
import com.myproject.service.AccountPrivacyService;
import com.myproject.service.AccountService;
import com.myproject.utils.Const;
import com.myproject.utils.ControllerUtils;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.Optional;

/**
 * 当前登录用户的资料与安全设置接口（前缀 {@code /api/user}，需要登录）。
 *
 * <p>{@code userId} 不是前端传的，而是 {@code JwtAuthorizeFilter} 解析 token 后
 * 写进 request attribute（键为 {@link Const#ATTR_USER_ID}）的，所以这里不可能越权操作别人。
 *
 * <p>返回统一是 {@link RestBean}：写操作成功返回 {@code code=200}，
 * 失败返回 {@code code=400} 加中文提示，前端 {@code defaultFailure} 直接弹 toast。
 *
 * <p>关键设计：所有方法都是「Controller 只做参数接收与结果包装，业务判断全在 Service」。
 * 因此这里的代码量很小，出问题通常不该先怀疑这里，而要去看对应的 Service 实现。
 * <p>坑：{@code @RequestAttribute} 的 userId 取不到时会直接 500，而不是返回「未登录」，
 * 这说明请求根本没经过 {@code JwtAuthorizeFilter}（例如把路径写进了放行名单），
 * 排查时先看 SecurityConfiguration 的放行规则，而不是怀疑本类的参数注解。
 */
@RestController
@RequestMapping("/api/user")
public class AccountController {

    /** 账号主表服务：登录、注册、改邮箱改密码、按 id 或用户名查账号 */
    @Resource
    private AccountService accountService;
    /** 账号资料服务：db_account_details 的读写，改用户名也走它（因为要判重名） */
    @Resource
    private AccountDetailsService accountDetailsService;
    /** 控制器通用工具：把「null 成功 / 字符串失败」的 Service 返回值统一转成 RestBean */
    @Resource
    private ControllerUtils utils;
    /** 隐私开关服务：db_account_privacy 的读写，决定别人看详情页时哪些字段为 null */
    @Resource
    private AccountPrivacyService privacyService;

    /**
     * 当前账号的基本信息（用户名、邮箱、角色、头像等）。
     *
     * <p>前端 {@code IndexView} / {@code AdminView} 每次进入都会调它，
     * 用返回的 {@code role} 覆盖本地缓存，实现「后台改角色、刷新即生效」（见坑 15）。
     *
     * @param userId 由过滤器写入的当前登录用户 id，前端无法伪造
     * @return 只含对外可见字段的 {@link AccountVO}，不含密码
     */
    @GetMapping("/info")
    public RestBean<AccountVO> info(@RequestAttribute(Const.ATTR_USER_ID) int userId) {
        // 按主键查账号：这里是每个页面进入时的必经调用，和登录一样依赖主键索引，不能改成按用户名查
        Account account = accountService.findAccountById(userId);
        // 转成 VO 再返回：反射只拷同名字段，所以 password 这类 DTO 独有字段不会随响应漏出去
        return RestBean.success(account.asViewObject(AccountVO.class));
    }

    /**
     * 账号详细资料（性别、手机、QQ、微信、简介）。
     *
     * <p>新注册用户还没有 {@code db_account_details} 行，查出来是 {@code null}，
     * 用 {@code Optional + orElseGet(AccountDetails::new)} 兜一个空对象，
     * 让前端拿到全 null 的字段而不是 500。
     *
     * @param userId 当前登录用户 id
     * @return 资料 VO；从未填过时字段全空而非报错
     */
    @GetMapping("/details")
    public RestBean<AccountDetailsVO> details(@RequestAttribute(Const.ATTR_USER_ID) int userId) {
        // 先查资料行，查不到就现场造一个空对象；这样可以省掉前端「有没有资料」的分支判断
        AccountDetails details = Optional
                // 包住可能为 null 的查询结果，null 也不会抛空指针
                .ofNullable(accountDetailsService.findAccountDetailsById(userId))
                // 空行时的兜底：new 一个全空字段的实体，字段类型与原表一致，拷贝到 VO 不会出错
                .orElseGet(AccountDetails::new);
        // 拷贝成 VO 返回，避免把实体里将来新增的内部字段直接暴露出去
        return RestBean.success(details.asViewObject(AccountDetailsVO.class));
    }

    /**
     * 保存资料。
     *
     * <p>{@code saveAccountDetails} 返回 {@code false} 只可能是一件事：**改用户名撞了重名**，
     * 所以失败时统一回 {@link Const#USERNAME_HAS_BEEN_USED}。
     *
     * <p>注意这份 VO 同时承载「改用户名」和「改资料」两件事：用户名被写进 {@code db_account}，
     * 其余字段写进 {@code db_account_details}，在同一个 Service 方法里保证要么都成要么都不成。
     *
     * @param userId 当前登录用户 id
     * @param vo     表单内容，{@code @Valid} 会先跑一遍非空等约束，不合法直接 400
     * @return 成功空体，或带「用户名已被使用」提示的 400
     */
    @PostMapping("/save-details")
    public RestBean<Void> saveDetails(@RequestAttribute(Const.ATTR_USER_ID) int userId,
                                      @RequestBody @Valid DetailsSaveVO vo) {

        // 真正落库交给 Service：它内部先查重名，再更新账号表与资料表两处
        boolean success = accountDetailsService.saveAccountDetails(userId, vo);
        // 布尔结果用三元表达式直接映射成两种响应，避免写 if 分支后忘记 return
        return success ? RestBean.success() : RestBean.failure(400, Const.USERNAME_HAS_BEEN_USED);
    }

    /**
     * 改邮箱：校验验证码（{@code type=modify}）后同时更新 {@code db_account.email}。
     *
     * <p>Service 返回 {@code null} 表示成功、返回字符串表示失败原因，
     * 由 {@link ControllerUtils#messageHandle} 统一转换成 RestBean。
     *
     * @param id 当前登录用户 id
     * @param vo 新邮箱 + 验证码
     * @return 由 messageHandle 决定成功或 400 提示
     */
    @PostMapping("/modify-email")
    public RestBean<Void> modifyEmail(@RequestAttribute(Const.ATTR_USER_ID) int id,
                                      @RequestBody @Valid ModifyEmailVO vo) {


        // 用 lambda 把调用包起来交给工具方法：它只关心「返回 null 还是错误文案」，省掉每个接口都写一遍判空
        return utils.messageHandle(() -> accountService.modifyEmail(id, vo));

    }

    /**
     * 改密码：先校验原密码，再用 BCrypt 重新加密存库。
     *
     * <p>成功返回 {@code null}，原密码错误返回「原密码错误」，
     * 注意这里不会让已有 token 失效（要踢下线需把 JTI 加黑名单）。
     *
     * @param id 当前登录用户 id
     * @param vo 原密码 + 新密码，两个字段在 VO 上都是 {@code @NotBlank}
     * @return 由 messageHandle 转成的成功体或 400 提示
     */
    @PostMapping("/change-password")
    public RestBean<Void> changePassword(@RequestAttribute(Const.ATTR_USER_ID) int id,
                                         @RequestBody @Valid ChangePasswordVO vo) {

        // 同样是「null 即成功」的约定；方法名首字母大写是历史遗留，调用时按原样写
        return utils.messageHandle(() -> accountService.ChangePassword(id, vo));

    }

    /**
     * 修改单个隐私开关，前端一次只提交一项 {@code {type, status}}。
     *
     * <p>{@code status=false} 表示对外隐藏该字段；不支持的 {@code type} 会抛
     * {@code IllegalArgumentException}，由全局异常处理器转成 400。
     *
     * @param id 当前登录用户 id
     * @param vo 隐私项名 + 是否公开
     * @return 成功空体；异常由全局处理器接管
     */
    @PostMapping("/save-privacy")
    public RestBean<Void> savePrivacy(@RequestAttribute(Const.ATTR_USER_ID) int id,
                                         @RequestBody @Valid PrivacySaveVO vo) {

        // 逐项保存：Service 内部按 type 做 switch，命中未知 type 时抛参数异常，交给全局处理器变 400
        privacyService.savePrivacy(id, vo);
        // 没有失败返回值，走到这里就是成功
        return RestBean.success();

    }

    /**
     * 读取隐私配置。
     *
     * <p>没配置过时 Service 会返回全默认值的对象（不返回 null），
     * 所以这里可以直接 {@code asViewObject}。
     *
     * @param id 当前登录用户 id
     * @return 各隐私开关的当前状态
     */
    @GetMapping("/privacy")
    public RestBean<AccountPrivacyVO> Privacy(@RequestAttribute(Const.ATTR_USER_ID) int id) {

    // 一步完成「查配置 + 拷 VO + 包响应」：Service 保证了不返回 null，所以这里不需要判空兜底
    return RestBean.success(privacyService.accountPrivacy(id).asViewObject(AccountPrivacyVO.class));

    }

}
