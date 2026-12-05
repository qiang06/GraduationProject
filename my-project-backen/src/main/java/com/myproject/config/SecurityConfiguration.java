package com.myproject.config;

import com.auth0.jwt.JWT;
import com.myproject.entity.RestBean;
import com.myproject.entity.dto.Account;
import com.myproject.entity.vo.response.AuthorizeVO;
import com.myproject.filter.JwtAuthorizeFilter;
import com.myproject.service.AccountService;
import com.myproject.utils.Const;
import com.myproject.utils.JwtUtils;
import jakarta.annotation.Resource;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;
import java.io.PrintWriter;

/**
 * Spring Security 主配置：无状态 JWT 认证 + 基于角色的路径授权。
 *
 * <p>几个关键取舍：
 * <ul>
 *   <li><b>STATELESS</b>：不建 session，每个请求都靠 {@link JwtAuthorizeFilter} 解析 token；
 *       也因此关掉 CSRF（没有 cookie 会话，无从被 CSRF）。</li>
 *   <li><b>表单登录只用来出 token</b>：{@code POST /api/auth/login} 交给 Spring Security 处理，
 *       成功后由 {@link #onAuthenticationSuccess} 签 JWT 并直接写 JSON，不跳转页面。</li>
 *   <li><b>错误也用 RestBean</b>：401/403 都通过自定义 handler 输出 JSON，
 *       前端 {@code net/index.js} 才能按 {@code code} 统一处理。</li>
 * </ul>
 *
 * <p>授权规则见 {@link #securityFilterChain}：{@code /api/auth/**}、{@code /error}、
 * {@code /images/**}、Swagger 路径放行；{@code /api/admin/**} 要求 {@code ROLE_admin}；
 * 其余一律 {@code user} 或 {@code admin} —— 即管理员也能用普通用户功能。
 *
 * <p>坑一：Swagger 路径放行的是 springdoc 的默认路径（{@code /swagger-ui/**}、{@code /v3/api-docs/**}），
 * 文档标题和 JWT 认证方案在 {@link OpenApiConfig} 里配。放行必须写在这里而不是只靠默认规则，
 * 因为 {@code .anyRequest()} 要求登录，文档页自己不会带 token，漏放就整页 401。
 * <p>坑二：这里的 401/403 都是「把 JSON 直接写进 response 后 return」，没有 throw，
 * 所以前端拿到的 HTTP 状态码仍是 200，业务码在 body 的 {@code code} 字段里，这是全站统一约定。
 * <p>坑三：登录态真正的权限来源是数据库的 {@code role}，不是 token 里的 authorities
 * （{@link JwtAuthorizeFilter} 每个请求会用库里的角色重建），所以后台改角色能立刻生效。
 */
@Configuration
public class SecurityConfiguration {


    /** JWT 工具：签发 token、解析 token、把 token 的 JTI 加入 Redis 黑名单 */
    @Resource
    JwtUtils utils;

    /** 自定义 JWT 过滤器：从 {@code Authorization} 头取 token，重建 SecurityContext，并顺带拦截被封禁账号 */
    @Resource
    JwtAuthorizeFilter jwtAuthorizeFilter;

    /** 账号服务：登录成功回调里要用它按用户名或邮箱再查一次库，拿 id、role、banned */
    @Resource
    AccountService service;

    /**
     * 安全过滤器链总装配：授权规则、表单登录、异常处理、登出、CSRF、会话策略、自定义过滤器位置。
     *
     * <p>顺序很重要：{@code authorizeHttpRequests} 在最前面写，后面几个配置器都作用在同一条链上；
     * 最后的 {@code build()} 才真正生成 {@link SecurityFilterChain}。
     *
     * @param http Spring 注入的链式构建器
     * @return 完整的过滤器链，Spring Security 只认这一个 Bean，出现第二个会启动报错
     * @throws Exception 构建过程中配置冲突时抛出
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        // 链式构建：先声明授权规则，再挂各类处理器，最后 build
        return http.authorizeHttpRequests(conf -> conf
                        // 登录／登出／注册／验证码／找回密码这些接口不可能带 token，必须放行；/error 放行否则异常会被二次拦成 403
                        .requestMatchers("/api/auth/**","/error").permitAll()
                        // 图片读接口放行：img 标签发请求不会带 Authorization 头，拦了全站图片都会裂
                        .requestMatchers("/images/**").permitAll()
                        // 接口文档路径放行：/swagger-ui/index.html 是页面、/v3/api-docs 是 JSON；
                        // /swagger-ui.html 只是 springdoc 给的一个跳转入口，一并放行省得用户记长地址
                        .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll()
                        // 管理端前缀要求管理员角色；hasRole 会自动补 ROLE_ 前缀，所以 Const.ROLE_ADMIN 是 admin 而不是 ROLE_admin
                        .requestMatchers("/api/admin/**").hasRole(Const.ROLE_ADMIN)
                        // 管理员也能使用普通用户功能
                        .anyRequest().hasAnyRole(Const.ROLE_DEFAULT, Const.ROLE_ADMIN)

                )
                // 表单登录：本项目没有登录页，只用它接管 POST /api/auth/login 的用户名密码校验与回调
                .formLogin(login -> login
                        // 指定处理路径，前端 post 到这里即触发认证，不会返回 HTML 登录页
                        .loginProcessingUrl("/api/auth/login")
                        // 成功后自己写 JSON（签 token），不走默认的页面跳转
                        .successHandler(this::onAuthenticationSuccess)
                        // 失败也自己写 JSON，否则前端会收到重定向或 HTML
                        .failureHandler(this::onAuthenticationFailure)
                )
                // 异常处理：把「未认证」和「无权限」两类异常都转成统一 JSON，前端才不用区分场景
                .exceptionHandling(conf -> conf
                        // 未带 token 或 token 无效时触发，对应 401 语义
                        .authenticationEntryPoint(this::onUnauthorized)
                        // 已登录但角色不足时触发，对应 403 语义
                        .accessDeniedHandler(this::onAccessDeny)
                )
                // 登出：用 GET /api/auth/logout，成功后把 token 的 JTI 拉黑
                .logout(logout -> logout
                        // 登出路径与前端 net/index.js 的约定保持一致
                        .logoutUrl("/api/auth/logout")
                        // 自定义成功处理，需要读请求头里的原始 token 才能算剩余有效期
                        .logoutSuccessHandler(this::onLogoutSuccess)
                )
                // 关掉 CSRF：无状态 JWT + 不使用 cookie 会话，CSRF 攻击没有可借用的凭据
                .csrf(AbstractHttpConfigurer::disable)
                // 会话策略设为 STATELESS：不创建 HttpSession，每次请求都重新从 token 里取身份
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 放在用户名密码过滤器之前：本项目的 token 校验先于表单登录
                .addFilterBefore(jwtAuthorizeFilter, UsernamePasswordAuthenticationFilter.class)
                // 真正生成过滤器链并交给 Spring Security
                .build();
    }

    /** 403：已登录但角色不够（或已被 JwtAuthorizeFilter 标为封禁），输出 {@code RestBean.forbidden} */
    public void onAccessDeny(HttpServletRequest request,
                             HttpServletResponse response, AccessDeniedException accessDeniedException) throws IOException, ServletException {
                    // 先声明响应体是 UTF-8 的 JSON，否则中文错误信息会乱码
                    response.setContentType("application/json;charset=UTF-8");
                    // 直接写业务失败体；注意 HTTP 状态码仍是 200，前端只读 body 里的 code（见类注释坑二）
                    response.getWriter().write(RestBean.forbidden(accessDeniedException.getMessage()).asJsonString());
    }
    /** 401：没带 token / token 无效或过期 */
    public void onUnauthorized(HttpServletRequest request,
                               HttpServletResponse response, AuthenticationException exception) throws IOException, ServletException {
        // 统一 UTF-8 JSON，前端 net/index.js 收到 code=401 会清 token 并跳回登录页
        response.setContentType("application/json;charset=UTF-8");
        // 把 Spring Security 给的异常消息透出，方便排查是「未登录」还是「token 过期」
        response.getWriter().write(RestBean.onUnauthorized(exception.getMessage()).asJsonString());
    }

    /**
     * 登录成功：签 JWT 并回写 {@code AuthorizeVO}。
     *
     * <p>这里再查一次账号是为了拦**已封禁**的账号：Spring Security 认证阶段
     * 只看用户名密码，封禁状态在库里的 {@code banned} 字段，所以放行前补一道检查。
     *
     * <p>{@code expire} 直接取 JWT 的 {@code expiresAt} 字符串（单位是天，见坑 3），
     * 前端只用它做展示，真正的有效期由 token 自身决定。
     *
     * @param authentication 认证成功后的对象，principal 是 Spring Security 的 {@link User}
     */
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response, Authentication authentication) throws IOException, ServletException {
        // 取出 principal 并强转成 Spring Security 的 User：这里只用到用户名，密码与权限都在库里重查
        User user = (User) authentication.getPrincipal();
        // 按用户名或邮箱回查账号：登录允许两种方式（AccountService.findAccountByNameOrEmail 内部做了 OR 查询）
        Account account = service.findAccountByNameOrEmail(user.getUsername());
        // 封禁账号即使密码正确也不发 token，直接在登录响应里返回 403 业务码
        if (account.isBanned()) {
            // 同上，先定内容类型再写体，避免中文乱码
            response.setContentType("application/json;charset=UTF-8");
            // 提示语要能指导用户行为，所以写清「联系管理员」而不是笼统的「登录失败」
            response.getWriter().write(RestBean.forbidden("此账号已被封禁，请联系管理员").asJsonString());
            // 必须 return：下面还要写成功响应，不返回会导致一次请求写两个 JSON 体
            return;
        }
        // 签发 JWT：入参是 User（提供 authorities 快照）、账号 id、用户名，claims 里带 id/name/authorities + UUID 作 JTI
        String token = utils.creatJwt(user, account.getId(),  account.getUsername());
        // 用 BaseData 的反射拷贝组装出参对象，再补两个无法直接拷贝的字段（token 与过期时间）
        AuthorizeVO vo = account.asViewObject(AuthorizeVO.class, v -> {
           // 把新签的 token 塞进出参，前端存 localStorage（记住我）或 sessionStorage
           v.setToken(token);
           // 自己解码 token 取过期时间：比再算一遍 Calendar 更准，避免配置里的 expire 与签名时用的值不同步
           v.setExpire(JWT.decode(token).getExpiresAt().toString());
        });
        // 声明 JSON 响应类型
        response.setContentType("application/json;charset=UTF-8");
        // 输出成功体，前端据此拿到 token 并写入存储
            response.getWriter().write(RestBean.success(vo).asJsonString());

    }

    /** 登录失败（用户名不存在 / 密码错误），同样按 401 JSON 返回 */
    public void onAuthenticationFailure(HttpServletRequest request,
                                        HttpServletResponse response, AuthenticationException exception) throws IOException, ServletException {
        // 统一 JSON + UTF-8，前端能直接弹提示
        response.setContentType("application/json;charset=UTF-8");
        // 写成 401 业务码；消息里区分「用户名或密码错误」与「账号锁定」等由 Spring Security 抛出
        response.getWriter().write(RestBean.onUnauthorized(exception.getMessage()).asJsonString());
    }

    /**
     * 登出：把当前 token 的 JTI 按剩余有效期写进 Redis 黑名单
     * （{@code jwt:blacklist:<uuid>}），不等自然过期。
     *
     * <p>这里读的是原始请求头而不是 {@code Authentication}：登出时 token 可能已经过期，
     * 但只要能解出 JTI 就仍然要拉黑，避免「过期前一秒登出」留下空窗。
     */
    public void onLogoutSuccess(HttpServletRequest request,
                                HttpServletResponse response, Authentication authentication) throws IOException, ServletException {
        // 先定响应类型
        response.setContentType("application/json;charset=UTF-8");
        // 拿一次 writer 复用：下面两个分支都要写体，避免重复获取
        PrintWriter writer = response.getWriter();
        // 取原始的 Authorization 头（Bearer xxx），invalidateJwt 内部再剥前缀
        String authorization = request.getHeader("Authorization");
        // 拉黑成功返回成功体；token 缺失或已失效时返回 400，前端提示「退出登录失败」但仍会清本地存储
        if (utils.invalidateJwt(authorization)) {
            // 正常登出：前端收到 code=200 后清 token 并回登录页
            writer.write(RestBean.success().asJsonString());
        }else {
            // 失败分支：多见于 token 已被黑名单命中或格式不对，属于幂等场景，不算系统故障
            writer.write(RestBean.failure(400,"退出登录失败").asJsonString());
        }
    }


}
