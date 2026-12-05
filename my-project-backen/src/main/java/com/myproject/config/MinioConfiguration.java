package com.myproject.config;

import io.minio.MinioClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MinIO 对象存储客户端配置。
 *
 * <p>图片、头像、电子书文件都存在 MinIO 里：图片 bucket 为 {@code study}，
 * 路径形如 {@code /avatar/<uuid>}、{@code /cache/yyyyMMdd/<uuid>}、{@code /library/<uuid>.epub}。
 * 数据库里只保存相对路径，读取时再拼 bucket 前缀。
 *
 * <p>连接参数来自 {@code application.yml} 的 {@code spring.minio.*}，随基础设施
 * （{@code localhost:9000}）变化时只改配置不改代码。
 *
 * <p>坑：{@code MinioClient} 是线程安全的重量级对象，必须做成单例 Bean 复用，
 * 千万不要在每次上传时 new 一个（每个实例都会带自己的 OkHttp 连接池，频繁 new 会把文件句柄耗光）。
 * 另一个坑是配置项写成 {@code ${...}} 而没有默认值，缺配置时这里是启动期报错而不是运行期空指针，
 * 这是刻意留的：宁可起不来，也不要跑到上传接口才 500。
 */
@Slf4j
@Configuration
public class MinioConfiguration {

    /** MinIO 服务地址，例如 http://localhost:9000 */
    @Value("${spring.minio.endpoint}")
    String endpoint;
    /** 访问密钥（MinIO 的 access key） */
    @Value("${spring.minio.username}")
    String username;
    /** 私有密钥（MinIO 的 secret key） */
    @Value("${spring.minio.password}")
    String password;

    /**
     * 构造全局唯一的 {@link MinioClient}。
     *
     * <p>这里只是建客户端，不校验 bucket 是否存在：bucket 由基础设施预先创建
     * （{@code study} / {@code avatar} / {@code test}），启动阶段连不上也不会阻塞应用。
     *
     * @return 可直接注入到 Service 的 MinIO 客户端，全站共用一个
     */
    @Bean
    public MinioClient minioClient(){
        // 打一行日志，方便在启动日志里确认 MinIO 配置确实被加载了（值本身不打印，避免密钥泄漏）
        log.info("Init minio client...");
        // 用建造者模式拼客户端：endpoint 决定请求发往哪台 MinIO，credentials 决定用哪组密钥签名
        return MinioClient.builder()
                // 服务地址，带 http 前缀；写成 https 时 SDK 会走 TLS
                .endpoint(endpoint)
                // 用 access key 与 secret key 组成签名凭据，MinIO 每个请求都要用它算 V4 签名
                .credentials(username, password)
                // build 出来的是不可变实例，内部已建好连接池，之后所有上传下载共用它
                .build();
    }
}
