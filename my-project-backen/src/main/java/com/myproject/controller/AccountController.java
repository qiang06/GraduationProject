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
 */
@RestController
@RequestMapping("/api/user")
public class AccountController {

    @Resource
    private AccountService accountService;
    @Resource
    private AccountDetailsService accountDetailsService;
    @Resource
    private ControllerUtils utils;
    @Resource
    private AccountPrivacyService privacyService;

    /**
     * 当前账号的基本信息（用户名、邮箱、角色、头像等）。
     *
     * <p>前端 {@code IndexView} / {@code AdminView} 每次进入都会调它，
     * 用返回的 {@code role} 覆盖本地缓存，实现「后台改角色、刷新即生效」（见坑 15）。
     */
    @GetMapping("/info")
    public RestBean<AccountVO> info(@RequestAttribute(Const.ATTR_USER_ID) int userId) {
        Account account = accountService.findAccountById(userId);
        return RestBean.success(account.asViewObject(AccountVO.class));
    }

    /**
     * 账号详细资料（性别、手机、QQ、微信、简介）。
     *
     * <p>新注册用户还没有 {@code db_account_details} 行，查出来是 {@code null}，
     * 用 {@code Optional + orElseGet(AccountDetails::new)} 兜一个空对象，
     * 让前端拿到全 null 的字段而不是 500。
     */
    @GetMapping("/details")
    public RestBean<AccountDetailsVO> details(@RequestAttribute(Const.ATTR_USER_ID) int userId) {
        AccountDetails details = Optional
                .ofNullable(accountDetailsService.findAccountDetailsById(userId))
                .orElseGet(AccountDetails::new);
        return RestBean.success(details.asViewObject(AccountDetailsVO.class));
    }

    /**
     * 保存资料。
     *
     * <p>{@code saveAccountDetails} 返回 {@code false} 只可能是一件事：**改用户名撞了重名**，
     * 所以失败时统一回 {@link Const#USERNAME_HAS_BEEN_USED}。
     */
    @PostMapping("/save-details")
    public RestBean<Void> saveDetails(@RequestAttribute(Const.ATTR_USER_ID) int userId,
                                      @RequestBody @Valid DetailsSaveVO vo) {

        boolean success = accountDetailsService.saveAccountDetails(userId, vo);
        return success ? RestBean.success() : RestBean.failure(400, Const.USERNAME_HAS_BEEN_USED);
    }

    /**
     * 改邮箱：校验验证码（{@code type=modify}）后同时更新 {@code db_account.email}。
     *
     * <p>Service 返回 {@code null} 表示成功、返回字符串表示失败原因，
     * 由 {@link ControllerUtils#messageHandle} 统一转换成 RestBean。
     */
    @PostMapping("/modify-email")
    public RestBean<Void> modifyEmail(@RequestAttribute(Const.ATTR_USER_ID) int id,
                                      @RequestBody @Valid ModifyEmailVO vo) {


        return utils.messageHandle(() -> accountService.modifyEmail(id, vo));

    }

    /**
     * 改密码：先校验原密码，再用 BCrypt 重新加密存库。
     *
     * <p>成功返回 {@code null}，原密码错误返回「原密码错误」，
     * 注意这里不会让已有 token 失效（要踢下线需把 JTI 加黑名单）。
     */
    @PostMapping("/change-password")
    public RestBean<Void> changePassword(@RequestAttribute(Const.ATTR_USER_ID) int id,
                                         @RequestBody @Valid ChangePasswordVO vo) {

        return utils.messageHandle(() -> accountService.ChangePassword(id, vo));

    }

    /**
     * 修改单个隐私开关，前端一次只提交一项 {@code {type, status}}。
     *
     * <p>{@code status=false} 表示对外隐藏该字段；不支持的 {@code type} 会抛
     * {@code IllegalArgumentException}，由全局异常处理器转成 400。
     */
    @PostMapping("/save-privacy")
    public RestBean<Void> savePrivacy(@RequestAttribute(Const.ATTR_USER_ID) int id,
                                         @RequestBody @Valid PrivacySaveVO vo) {

        privacyService.savePrivacy(id, vo);
        return RestBean.success();

    }

    /**
     * 读取隐私配置。
     *
     * <p>没配置过时 Service 会返回全默认值的对象（不返回 null），
     * 所以这里可以直接 {@code asViewObject}。
     */
    @GetMapping("/privacy")
    public RestBean<AccountPrivacyVO> Privacy(@RequestAttribute(Const.ATTR_USER_ID) int id) {

    return RestBean.success(privacyService.accountPrivacy(id).asViewObject(AccountPrivacyVO.class));

    }

}
