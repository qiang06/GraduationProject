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
 */
@Configuration
public class RabbitConfiguration {

    /**
     * 邮件队列，队列名固定 {@code mail}。
     *
     * <p>用 {@code durable("mail")} 声明持久化队列：RabbitMQ 重启后队列还在，
     * 但注意消息本身是否持久化取决于发送时的投递模式。
     * Bean 名 {@code mailQueue} 必须与监听端 {@code @RabbitListener(queues = "mail")} 对应。
     */
    @Bean("mailQueue")
    public Queue queue(){
        return QueueBuilder
                .durable("mail")
                .build();
    }

    /**
     * 用 Jackson 把消息体序列化成 JSON。
     *
     * <p>默认的 Java 序列化对端不可读、也有反序列化风险；转成 JSON 后
     * 生产端与消费端的消息对象只要字段同名即可互认，调试时在管理台
     * （{@code localhost:15672}）也能直接看清内容。
     */
    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
