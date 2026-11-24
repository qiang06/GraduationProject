package com.myproject;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 校园论坛后端启动类。
 *
 * <p>{@code @SpringBootApplication} 会以 {@code com.myproject} 为根包扫描全部组件，
 * 因此 {@code config/}、{@code controller/}、{@code service/}、{@code mapper/}
 * （接口上带 {@code @Mapper}）、{@code filter/}、{@code listener/} 都在扫描范围内，
 * 不需要额外声明 {@code @MapperScan}。
 *
 * <p>启动前提：MySQL、Redis、RabbitMQ、MinIO 四个基础设施可用（见项目根 compose 文件），
 * 默认端口 8080；JDK 必须是 17（Spring Boot 3 要求）。
 */
@SpringBootApplication
public class MyProjectBackenApplication {

	public static void main(String[] args) {
		SpringApplication.run(MyProjectBackenApplication.class, args);
	}

}
