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
 */
@Configuration
public class WebConfiguration {
    /** BCrypt：注册/改密时加密，登录时由 {@code DaoAuthenticationProvider} 比对；自带随机盐 */
    @Bean
    BCryptPasswordEncoder passwordEncoder(){
        return new BCryptPasswordEncoder();
    }
    
    /** 调和风天气接口用；超时设置见下方注释（不设的话上游卡住会拖死 Tomcat 线程） */
    @Bean
    public RestTemplate restTemplate () {
        // 和风天气偶发卡住时不能让请求线程无限等待：3 秒连接、5 秒读取
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return new RestTemplate(factory);
    }
}
