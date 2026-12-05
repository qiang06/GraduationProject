package com.myproject.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

/**
 * 通用 Bean 注册。
 *
 * <p>只有两个：密码编码器和外呼用的 {@link RestTemplate}。
 *
 * <p>架构位置：这两个 Bean 一个被 Security 的认证流程隐式取用（{@code DaoAuthenticationProvider} 会
 * 自动找容器里的 {@code PasswordEncoder}），一个被天气服务显式注入，它们没有更强的归属类，
 * 所以统一放在这里。
 *
 * <p>坑：{@code RestTemplate} 本身是线程安全的，可以全局共用一个；但它的超时必须显式设，
 * 默认值是「无限等待」，上游一旦卡住会一直占着 Tomcat 的工作线程，把整个后端拖死。
 * 另外这里用的是 {@code SimpleClientHttpRequestFactory}（JDK 自带 HttpURLConnection），
 * 它对 GZIP 响应不会自动解压，所以天气服务里需要手动解压（见 AGENTS.md 坑 7）。
 */
@Configuration
public class WebConfiguration {
    /** BCrypt：注册/改密时加密，登录时由 {@code DaoAuthenticationProvider} 比对；自带随机盐 */
    @Bean
    BCryptPasswordEncoder passwordEncoder(){
        // 不指定强度就用默认的 10 轮（2^10 次迭代）；调高更安全但登录会明显变慢，10 是常见折中值
        return new BCryptPasswordEncoder();
    }
    
    /** 调和风天气接口用；超时设置见下方注释（不设的话上游卡住会拖死 Tomcat 线程） */
    @Bean
    public RestTemplate restTemplate () {
        // 和风天气偶发卡住时不能让请求线程无限等待：3 秒连接、5 秒读取
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        // 连接超时 3 秒：只要 TCP 握手这么久还没成，基本就是网络或 DNS 问题，早失败早返回 400
        factory.setConnectTimeout(Duration.ofSeconds(3));
        // 读取超时 5 秒：和风正常一次 0.3 到 0.8 秒，给到 5 秒足够覆盖抖动，又不会长时间占线程
        factory.setReadTimeout(Duration.ofSeconds(5));
        // 把带超时的工厂交给 RestTemplate；注意它是不可变配置，创建后再改工厂不会生效
        return new RestTemplate(factory);
    }
}
