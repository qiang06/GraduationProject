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
 *
 * <p>这个类本身不承载任何业务：它唯一的职责是「把 Spring 容器点着」。所以排障时如果启动失败，
 * 先看控制台第一段异常是不是某个 Bean（数据源、Redis 连接、队列声明）初始化失败，
 * 而不是怀疑这里写错了什么。启动类被移动包路径会导致整站 404，因为组件扫描根也跟着变。
 */
@SpringBootApplication
public class MyProjectBackenApplication {

	/**
	 * 进程入口，把控制权交给 Spring Boot。
	 *
	 * <p>传入的 {@code args} 会原样交给 Spring，支持 {@code --server.port=8081} 这类命令行覆盖，
	 * 答辩演示时用它临时换端口跑第二份实例做对比验证很方便。
	 *
	 * @param args 命令行参数，可为空
	 */
	public static void main(String[] args) {
		// 启动内嵌 Tomcat 并初始化整个容器；这一句返回后进程会一直阻塞在容器的非守护线程上，直到被关闭
		SpringApplication.run(MyProjectBackenApplication.class, args);
	}

}
