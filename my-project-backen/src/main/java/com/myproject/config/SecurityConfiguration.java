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
 */
@Configuration
public class SecurityConfiguration {


    @Resource
    JwtUtils utils;

    @Resource
    JwtAuthorizeFilter jwtAuthorizeFilter;

    @Resource
    AccountService service;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(conf -> conf
                        .requestMatchers("/api/auth/**","/error").permitAll()
                        .requestMatchers("/images/**").permitAll()
                        .requestMatchers("/swagger-ui/**", "/v3/api-docs/**").permitAll()
                        .requestMatchers("/api/admin/**").hasRole(Const.ROLE_ADMIN)
                        // 管理员也能使用普通用户功能
                        .anyRequest().hasAnyRole(Const.ROLE_DEFAULT, Const.ROLE_ADMIN)

                )
                .formLogin(login -> login
                        .loginProcessingUrl("/api/auth/login")
                        .successHandler(this::onAuthenticationSuccess)
                        .failureHandler(this::onAuthenticationFailure)
                )
                .exceptionHandling(conf -> conf
                        .authenticationEntryPoint(this::onUnauthorized)
                        .accessDeniedHandler(this::onAccessDeny)
                )
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler(this::onLogoutSuccess)
                )
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 放在用户名密码过滤器之前：本项目的 token 校验先于表单登录
                .addFilterBefore(jwtAuthorizeFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    /** 403：已登录但角色不够（或已被 JwtAuthorizeFilter 标为封禁），输出 {@code RestBean.forbidden} */
    public void onAccessDeny(HttpServletRequest request,
                             HttpServletResponse response, AccessDeniedException accessDeniedException) throws IOException, ServletException {
                    response.setContentType("application/json;charset=UTF-8");
                    response.getWriter().write(RestBean.forbidden(accessDeniedException.getMessage()).asJsonString());
    }
    /** 401：没带 token / token 无效或过期 */
    public void onUnauthorized(HttpServletRequest request,
                               HttpServletResponse response, AuthenticationException exception) throws IOException, ServletException {
        response.setContentType("application/json;charset=UTF-8");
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
     */
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response, Authentication authentication) throws IOException, ServletException {
        User user = (User) authentication.getPrincipal();
        Account account = service.findAccountByNameOrEmail(user.getUsername());
        if (account.isBanned()) {
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write(RestBean.forbidden("此账号已被封禁，请联系管理员").asJsonString());
            return;
        }
        String token = utils.creatJwt(user, account.getId(),  account.getUsername());
        AuthorizeVO vo = account.asViewObject(AuthorizeVO.class, v -> {
           v.setToken(token);
           v.setExpire(JWT.decode(token).getExpiresAt().toString());
        });
        response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write(RestBean.success(vo).asJsonString());

    }

    /** 登录失败（用户名不存在 / 密码错误），同样按 401 JSON 返回 */
    public void onAuthenticationFailure(HttpServletRequest request,
                                        HttpServletResponse response, AuthenticationException exception) throws IOException, ServletException {
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(RestBean.onUnauthorized(exception.getMessage()).asJsonString());
    }

    /**
     * 登出：把当前 token 的 JTI 按剩余有效期写进 Redis 黑名单
     * （{@code jwt:blacklist:<uuid>}），不等自然过期。
     */
    public void onLogoutSuccess(HttpServletRequest request,
                                HttpServletResponse response, Authentication authentication) throws IOException, ServletException {
        response.setContentType("application/json;charset=UTF-8");
        PrintWriter writer = response.getWriter();
        String authorization = request.getHeader("Authorization");
        if (utils.invalidateJwt(authorization)) {
            writer.write(RestBean.success().asJsonString());
        }else {
            writer.write(RestBean.failure(400,"退出登录失败").asJsonString());
        }
    }


}
