package com.myproject.filter;

import com.myproject.entity.RestBean;
import com.myproject.utils.Const;
import com.myproject.utils.FlowUtils;
import jakarta.annotation.Resource;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.PrintWriter;

/**
 * 限流控制过滤器
 * 防止用户高频请求接口，借助Redis进行限流
 *
 * <p>职责与位置：{@code @Order(Const.ORDER_FLOW_LIMIT)} = -101，排在跨域过滤器（-102）之后、
 * Spring Security 的 JWT 过滤器之前，所以**未登录的请求也会被计数**——
 * 这是有意的：登录接口本身最需要防爆破。真正的业务级频率限制（发帖 10 秒/次、
 * 评论 3 秒/次、验证码邮件 60 秒）在 Service 里另有 {@code limitOnceCheck}，两层互不替代。
 * <p>设计要点：计数与封禁全在 Redis（{@code flow:counter:} / {@code flow:block:}），
 * 多实例部署时天然共享；判断顺序是「先看封禁键，再累加计数」，
 * 所以被封的 IP 连计数都不再累加，30 秒后键自动过期即解封，不需要定时任务。
 * <p>已知坑：① 客户端地址默认取 {@code getRemoteAddr()}，只有在可信反代后面才可打开
 * {@code trust-proxy}，否则 {@code X-Forwarded-For} 可被任意伪造，限流等于没有；
 * ② Redis 挂掉时 {@code FlowUtils} 会记 warn 后放行请求（可用性优先），
 * 也就是说限流失效不会报错，排查「怎么没限住」时先看 Redis；
 * ③ 命中限流返回的是自己写的 429 JSON，不走 Spring 的异常处理器，
 * 所以这里必须手动设 Content-Type，否则前端拿到的会是乱码文本。
 */
@Slf4j
@Component
@Order(Const.ORDER_FLOW_LIMIT)
public class FlowLimitingFilter extends HttpFilter {

    // Redis 客户端：限流计数器与封禁标记都存在 Redis，多实例部署时共享同一份状态
    @Resource
    StringRedisTemplate template;
    //指定时间内最大请求次数限制
    // 对应 spring.web.flow.limit，默认 50（环境变量 FLOW_LIMIT 可覆盖）；窗口内超过这个次数就封禁
    @Value("${spring.web.flow.limit}")
    int limit;
    //计数时间周期
    // 对应 spring.web.flow.period，单位秒，默认 2；即「2 秒内最多 50 次」，键的 TTL 也是它
    @Value("${spring.web.flow.period}")
    int period;
    //超出请求限制封禁时间
    // 对应 spring.web.flow.block，单位秒，默认 30；封禁键 flow:block:<ip> 到期即自动解封
    @Value("${spring.web.flow.block}")
    int block;
    //是否信任反向代理传递的真实IP请求头，仅在服务位于可信代理之后时开启
    // 对应 spring.web.flow.trust-proxy，默认 false；打开后才会读 X-Forwarded-For / X-Real-IP，配错等于放开伪造入口
    @Value("${spring.web.flow.trust-proxy:false}")
    boolean trustProxy;

    // 限流工具：真正的 INCR + EXPIRE + 写封禁键都在 FlowUtils#limitPeriodCheck 里，本类只负责判定与响应
    @Resource
    FlowUtils utils;

    /**
     * 过滤入口：先算出客户端地址，再分「预检请求」与「普通请求」两条路判断，最后决定放行或直接写 429。
     */
    @Override
    protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
        // 先解析出用于计数的客户端地址：后面所有 Redis 键都以它为后缀，解析错了就等于给别人计数
        String address = this.resolveAddress(request);
        // 预检请求单独处理：它不带业务语义，只计数、不看封禁键，避免 OPTIONS 把 CORS 预检也拦死
        if ("OPTIONS".equals(request.getMethod())) {
            // 预检也照样计数（防止用 OPTIONS 洪泛），但超限时只是回 429，不额外写封禁键
            if (!tryCount(address)) {
                // 预检被限流：同样回 429 JSON，浏览器会把这次预检判为失败，后续真实请求不再发出
                this.writeBlockMessage(response);
                // 直接返回，不能再调 chain.doFilter，否则响应已提交还要继续处理
                return;
            }
            // 普通请求：先查封禁键（被封期间连计数都不做，省一次 INCR），没被封再尝试计数
        } else if (template.hasKey(Const.FLOW_LIMIT_BLOCK + address) || !tryCount(address)) {
            // 命中封禁键或本次计数超限，两种情况都按「请求频率过快」拒绝，对客户端不区分（避免暴露封禁状态）
            this.writeBlockMessage(response);
            // 已写出 429 响应体，必须在此终止，否则链上后续过滤器会往已提交的响应里再写内容
            return;
        }
        // 未被限流：交给后续过滤器与 Controller，本过滤器不修改请求也不修改正常响应
        chain.doFilter(request, response);
    }

    /**
     * 解析客户端地址
     * 默认使用连接来源地址；只有在配置为信任代理时，才采用代理转发的真实IP，
     * 否则客户端可以伪造 X-Forwarded-For 绕过限流。
     * @param request 请求
     * @return 用于限流的客户端地址
     */
    private String resolveAddress(HttpServletRequest request) {
        // 只有显式打开 trust-proxy 才看代理头；默认 false 时直接走 getRemoteAddr，杜绝伪造
        if (trustProxy) {
            // X-Forwarded-For 是逗号分隔的链（client, proxy1, proxy2），只有第一段是真实客户端
            String forwarded = request.getHeader("X-Forwarded-For");
            // 判空而不是判 null：某些代理会发空字符串，空串会让所有客户端共用一个 Redis 键
            if (forwarded != null && !forwarded.isBlank()) {
                // 找第一个逗号的位置：有逗号才需要截断，无逗号说明整串就是单个地址
                int comma = forwarded.indexOf(',');
                // comma > 0 时取逗号前的部分（首个地址），否则整串即地址；统一 trim 掉代理可能带上的空格
                return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
            }
            // 退而求其次看 X-Real-IP：nginx 常用它传单个真实地址
            String realIp = request.getHeader("X-Real-IP");
            // 同样判空，空字符串会让限流键退化成 flow:counter: 这种全部客户端共用的键
            if (realIp != null && !realIp.isBlank()) {
                // trim 后返回，去掉代理可能附带的空白字符
                return realIp.trim();
            }
        }
        // 兜底：TCP 连接的对端地址（直连时就是浏览器所在机器），同时也是 trust-proxy 关闭时的唯一依据
        return request.getRemoteAddr();
    }

    /**
     * 尝试对指定IP地址请求计数，如果被限制则无法继续访问
     * 计数与封禁均通过 Redis 原子操作完成，无需本地锁
     * @param address 请求IP地址
     * @return 是否操作成功
     */
    private boolean tryCount(String address) {
        // 计数前再查一次封禁键：doFilter 里的 OR 短路和预检分支都可能绕过上一处检查，这里补一道
        if (template.hasKey(Const.FLOW_LIMIT_BLOCK + address))
            // 已被封禁直接返回 false，连 INCR 都不做，封禁期内不给它续命新的计数键
            return false;
        // 计数键：flow:counter:<ip>，由 FlowUtils 负责 INCR 并在首次写入时设置 period 秒 TTL
        String counterKey = Const.FLOW_LIMIT_COUNTER + address;
        // 封禁键：flow:block:<ip>，超限时由 FlowUtils 写入并设置 block 秒 TTL，到期自动解封
        String blockKey = Const.FLOW_LIMIT_BLOCK + address;
        // 交给 FlowUtils 用 INCR 的返回值判断是否超限（先 INCR 再判，避免 hasKey+set 之间被并发插队）
        return utils.limitPeriodCheck(counterKey, blockKey, block, limit, period);
    }

    /**
     * 为响应编写拦截内容，提示用户操作频繁
     * @param response 响应
     * @throws IOException 可能的异常
     */
    private void writeBlockMessage(HttpServletResponse response) throws IOException {
        // 用 429 Too Many Requests 而不是 400：前端网络层和运维日志都能一眼区分「被限流」和「参数错」
        response.setStatus(429);
        // 必须显式指定带 charset 的 JSON：这段响应绕过了 Spring 的消息转换器，不设就可能被当纯文本按 ISO-8859-1 解码成乱码
        response.setContentType("application/json;charset=utf-8");
        // 取输出流写响应体；HTTP 响应只能用 Writer 或 OutputStream 其中一种，这里统一用 Writer
        PrintWriter writer = response.getWriter();
        // 复用统一的 RestBean 结构（code=429 + 中文提示），保证前端 defaultFailure 能按常规流程弹 toast
        writer.write(RestBean.failure(429, "请求频率过快，请稍后再试").asJsonString());
    }
}
