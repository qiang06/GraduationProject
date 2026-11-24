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
     */
    @Bean
    public MinioClient minioClient(){
        log.info("Init minio client...");
        return MinioClient.builder()
                .endpoint(endpoint)
                .credentials(username, password)
                .build();
    }
}
