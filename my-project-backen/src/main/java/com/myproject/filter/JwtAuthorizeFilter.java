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
 * <p>
 * 排位理由：限流（FlowLimitingFilter）必须在鉴权之前，否则匿名请求可以靠伪造 token 绕过计数；
 * 而 CORS 必须最早，保证 401/403 响应也带上跨域头，否则浏览器只报 CORS 错误、看不到真正的状态码。
 * <p>
 * 注意：本类<b>不</b>负责登录与登出（那是 SecurityConfiguration 里的 handler），也不签发 token。
 */
@Component
public class JwtAuthorizeFilter extends OncePerRequestFilter {

    /** JWT 工具：验签、抠出 id、按库里的角色重建 UserDetails；内部还会查 Redis 黑名单 */
    @Resource
    JwtUtils utils;

    /** 账号表 Mapper：每个已登录请求按主键读一行，取最新的 role 与 banned */
    @Resource
    AccountMapper accountMapper;

    /**
     * 每个请求只执行一次的鉴权入口（OncePerRequestFilter 保证 forward/include 时不会重复执行）。
     * <p>解析成功就把认证信息写进 SecurityContext 并挂上 userId 请求属性；
     * 解析失败当作匿名请求原样放行，让后置的授权规则去决定 401 还是 403。
     * <p>唯一的提前返回是被封禁账号：直接写 403 JSON，不再走链，
     * 这样被封的人连公开接口也用不了，且不必等 token 过期。
     *
     * @param request     原始请求，Authorization 头与写入的 userId 属性都在这里进出
     * @param response    原始响应，仅封禁分支会直接往里写 JSON
     * @param filterChain 后续过滤器链，正常路径必须调用，否则请求被静默吞掉
     * @throws ServletException 由下游过滤器抛出时原样上抛
     * @throws IOException      写响应体或下游 IO 失败时抛出
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {

        // 整串「Bearer xxx」原样取出，去掉前缀与前缀合法性校验都交给 JwtUtils.converseToken 统一处理
        String token = request.getHeader("Authorization");
        // 校验签名与过期时间；顺便会查 Redis 黑名单（登出后的 JTI），非法 token 返回 null
        DecodedJWT jwt = utils.resolveJwt(token);
        if (jwt != null) {
            // claims 里的 id 是签发时写进去的 uid，缺失或类型不对时会拿到 null，下面统一做空判断
            Integer id = utils.toId(jwt);
            // 账号可能已被物理删除（id 空）或查不到：此时 account 为 null，后面退回 token 自带权限
            Account account = id == null ? null : accountMapper.selectById(id);
            if (account != null && account.isBanned()) {
                // 封禁立即生效：原来只在登录时检查，已签发的 token 能一直用到过期
                response.setContentType("application/json;charset=UTF-8");
                // 手写 RestBean 是为了和其它拦截分支保持同一套响应结构，前端 code=403 能统一提示
                response.getWriter().write(RestBean.forbidden("此账号已被封禁，请联系管理员").asJsonString());
                // 不调用 filterChain：封禁是硬拒绝，继续走链反而会命中业务逻辑
                return;
            }
            // 权限以数据库里的最新角色为准：token 里的 authorities 只代表登录那一刻，
            // 管理员在后台改过角色（升或降）后不必等用户重新登录、也不必等 token 过期
            UserDetails user = utils.toUser(jwt, account == null ? null : account.getRole());
            // 第二个参数传 null（不留密码）：走 JWT 时不需要再认证一次，只借用 username 与 authorities
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());

            // 把来源 IP / sessionId 等细节放进 details，便于审计与后续扩展（当前业务未直接使用）
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            // 写进 SecurityContext 后，本请求内 @PreAuthorize、hasRole 判断才会生效
            SecurityContextHolder.getContext().setAuthentication(authentication);

            // 控制器里统一用 @RequestAttribute(Const.ATTR_USER_ID) 取当前用户，不再从 token 里重复解析
            request.setAttribute(Const.ATTR_USER_ID, id);


        }
        // 无论是否解析出用户都要放行：真正的 401/403 由 SecurityFilterChain 的授权规则统一产出
        filterChain.doFilter(request, response);
    }
}
