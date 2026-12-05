package com.myproject.filter;

import com.myproject.utils.Const;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 跨域配置过滤器，仅处理跨域，添加跨域响应头
 *
 * <p>职责与位置：位于 {@code com.myproject.filter}，是过滤器链的**第一环**——
 * {@code @Order(Const.ORDER_CORS)} 是 -102，比限流过滤器（-101）和 JWT 过滤器都靠前，
 * 这样即使后面某一环直接写了 401/429 的响应体，浏览器也能拿到跨域头而不至于把它当网络错误。
 * <p>设计要点：{@code Access-Control-Allow-Origin} 是**回显请求头里的 Origin**，
 * 而不是写死 {@code *} 或某个固定域名：开发时前端跑在 5173、后端在 8080，
 * 部署后同源又不需要这些头，回显可以让两种形态都不用改配置。
 * <p>已知坑：① 回显 Origin 等价于放开全部来源，真正的访问控制全靠后面的 JWT 过滤器，
 * 不能指望 CORS 当安全边界；② {@code Allow-Methods} 里的 OPTIONS 重复了两次，
 * 是历史遗留写法，无害但不要顺手「修正」，字符串改动会进 diff；
 * ③ {@code Expose-Headers} 少一个头 PDF.js 就加载失败（见坑 26），删之前先想清楚。
 */
@Component
@Order(Const.ORDER_CORS)
public class CorsFilter extends HttpFilter {
    /**
     * 先补跨域头再放行：跨域头必须在响应提交（commit）之前写入，
     * 若放在 {@code chain.doFilter} 之后，后面的过滤器/Controller 一旦 flush 过缓冲区，头就加不进去了。
     */
    @Override
    protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
        // 第一步就把四个跨域头写进响应，后续任何环节（含 401/403/429 的失败响应）都自动带上
        this.addCorsHeader(request, response);
        // 继续走链上后续的限流过滤器、Spring Security 的 JWT 过滤器，本过滤器不拦截任何请求
        chain.doFilter(request, response);
    }

    /**
     * 添加所有跨域相关响应头
     * @param request 请求
     * @param response 响应
     */
    private void addCorsHeader(HttpServletRequest request, HttpServletResponse response) {
        // 回显请求的 Origin（如 http://localhost:5173）：不能用 * 配 Authorization，浏览器会拒绝带凭据的请求；取不到时为 null，仅影响同源/服务端调用
        response.addHeader("Access-Control-Allow-Origin",request.getHeader("Origin") );
        // 声明允许的方法：必须包含 OPTIONS，否则浏览器的预检请求直接被拒，后续真实请求根本发不出去
        response.addHeader("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS, PATCH, HEAD, OPTIONS");
        // 声明允许的请求头：Authorization 放行 JWT，Range 供电子书分段读取，漏了它们预检会失败
        response.addHeader("Access-Control-Allow-Headers", "Authorization, Content-Type, Range");
        // PDF.js 读取分段加载结果时需要这几个响应头，浏览器默认不暴露
        response.addHeader("Access-Control-Expose-Headers", "Content-Range, Accept-Ranges, Content-Length, Content-Disposition");

    }


}
