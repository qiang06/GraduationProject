package com.myproject.config;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 配置：验证码邮件的异步队列。
 *
 * <p>注册／找回密码要发邮件，SMTP 一次可能要几百毫秒到几秒，放在请求里会让
 * 「获取验证码」接口卡住。所以请求线程只把邮件任务丢进队列，
 * 由 {@code MailQueueListener} 在消费端真正发信。
 *
 * <p>坑：这里没有声明 Exchange 与 RoutingKey，是刻意的「默认交换机（direct，名字空串）+ 队列名即路由键」
 * 极简用法。好处是少一层配置，坏处是没有重试死信队列：如果 SMTP 一直失败，
 * 消息会被 {@code default-requeue-rejected} 反复重投，日志会刷屏，需要人工看日志。
 * 另一个坑是队列的 durable 只保证队列本身能在 Broker 重启后重建，消息本身是否落盘取决于发送时的
 * {@code MessageDeliveryMode}，不要把 durable 误当成「消息一定不丢」。
 */
@Configuration
public class RabbitConfiguration {

    /**
     * 邮件队列，队列名固定 {@code mail}。
     *
     * <p>用 {@code durable("mail")} 声明持久化队列：RabbitMQ 重启后队列还在，
     * 但注意消息本身是否持久化取决于发送时的投递模式。
     * Bean 名 {@code mailQueue} 必须与监听端 {@code @RabbitListener(queues = "mail")} 对应。
     *
     * @return 队列声明对象，Spring 启动时由 RabbitAdmin 自动提交到 Broker
     */
    @Bean("mailQueue")
    public Queue queue(){
        // 用 QueueBuilder 而不是 new Queue 是因为前者能显式表达「持久化」这一语义，读起来不靠猜构造参数顺序
        return QueueBuilder
                // 队列名 mail，同时开启 durable；重名队列已存在且参数不一致时 Broker 会拒绝声明并报错
                .durable("mail")
                // 生成 Queue 实例，实际创建动作发生在 RabbitAdmin 连接 Broker 之后
                .build();
    }

    /**
     * 用 Jackson 把消息体序列化成 JSON。
     *
     * <p>默认的 Java 序列化对端不可读、也有反序列化风险；转成 JSON 后
     * 生产端与消费端的消息对象只要字段同名即可互认，调试时在管理台
     * （{@code localhost:15672}）也能直接看清内容。
     *
     * @return JSON 消息转换器，Spring AMQP 会自动取用这个 Bean 替换默认实现
     */
    @Bean
    public MessageConverter jsonMessageConverter() {
        // 覆盖默认的 SimpleMessageConverter；定义成 Bean 后 RabbitTemplate 与监听容器都会自动采用
        return new Jackson2JsonMessageConverter();
    }
}
