package com.myproject.filter;

import com.auth0.jwt.interfaces.DecodedJWT;
import com.myproject.entity.RestBean;
import com.myproject.entity.dto.Account;
import com.myproject.mapper.AccountMapper;
import com.myproject.utils.Const;
import com.myproject.utils.JwtUtils;
import jakarta.annotation.Resource;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * JWT 鉴权过滤器（过滤器链最后一个，排在 CorsFilter、FlowLimitingFilter 之后）。
 * <p>
 * 只做一件事：把请求头里的 {@code Authorization: Bearer <token>} 解析成 Spring Security 的认证信息，
 * 并且**每个请求都回库读一次 {@code db_account.role}**，用库里的角色重建 authorities（见坑 15）。
 * 这样后台改角色/封禁立即生效，代价是给每个已登录的请求加一次主键查询。
 * <p>
 * 解析失败不拦截（当成匿名请求继续走链），最终由 Spring Security 的权限规则返回 401/403；
 * 只有「账号已被封禁」在这里直接写 403，因为封禁语义不属于 role 判断。
 */
@Component
public class JwtAuthorizeFilter extends OncePerRequestFilter {


    @Resource
    JwtUtils utils;

    @Resource
    AccountMapper accountMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {

        String token = request.getHeader("Authorization");
        // 校验签名与过期时间；顺便会查 Redis 黑名单（登出后的 JTI），非法 token 返回 null
        DecodedJWT jwt = utils.resolveJwt(token);
        if (jwt != null) {
            Integer id = utils.toId(jwt);
            Account account = id == null ? null : accountMapper.selectById(id);
            if (account != null && account.isBanned()) {
                // 封禁立即生效：原来只在登录时检查，已签发的 token 能一直用到过期
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write(RestBean.forbidden("此账号已被封禁，请联系管理员").asJsonString());
                return;
            }
            // 权限以数据库里的最新角色为准：token 里的 authorities 只代表登录那一刻，
            // 管理员在后台改过角色（升或降）后不必等用户重新登录、也不必等 token 过期
            UserDetails user = utils.toUser(jwt, account == null ? null : account.getRole());
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());

            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);

            // 控制器里统一用 @RequestAttribute(Const.ATTR_USER_ID) 取当前用户，不再从 token 里重复解析
            request.setAttribute(Const.ATTR_USER_ID, id);


        }
        filterChain.doFilter(request, response);
    }
}
