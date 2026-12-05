package com.myproject.listener;

import jakarta.annotation.Resource;
import org.springframework.amqp.rabbit.annotation.RabbitHandler;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 用于处理邮件发送的消息队列监听器
 * <p>
 * 位置：注册/找回密码/改绑邮箱要发验证码邮件，但 SMTP 一次要几百毫秒到几秒，
 * 放在接口里同步发会让用户干等、SMTP 抖动还会把接口拖成 500。所以
 * {@code AccountServiceImpl.registerEmailVerifyCode} 只把 {@code {type,email,code}}
 * 丢进 RabbitMQ 的 {@code mail} 队列（{@code Const.MQ_MAIL}）就立刻返回，
 * 真正的发信动作由本类的消费者在独立线程里完成。
 * <p>
 * 设计要点与坑：
 * <ul>
 *   <li>队列名写死成 {@code "mail"}，和 {@code Const.MQ_MAIL} 是同一个字符串，改一处就要同步另一处；</li>
 *   <li>用 {@link RabbitHandler} 而不是在方法里强转，是因为队列上可能挂多个 handler，由 Spring 按参数类型分派；</li>
 *   <li>这里<b>不</b>校验验证码、也不写 Redis：验证码在投递前就已经存进
 *       {@code verify:email:data:}，本类只负责「把已生成的验证码念给用户听」；</li>
 *   <li>异常会往上抛给 AMQP 容器，默认策略是重新入队，配 {@code spring.rabbitmq.listener.simple.retry}
 *       才会重试；如果 SMTP 长期不通，消息会堆在队列里而不是丢掉，用户重发一次即可。</li>
 * </ul>
 */
@Component
@RabbitListener(queues = "mail")
public class MailQueueListener {

    /** Spring Boot 按 {@code spring.mail.*} 自动装配的邮件发送器，支持纯文本与 MIME 两种用法 */
    @Resource
    JavaMailSender sender;

    /** 发件人地址：直接取配置里的登录账号，避免和 SMTP 认证账号不一致被服务器拒收 */
    @Value("${spring.mail.username}")
    String username;

    /**
     * 处理邮件发送
     * <p>
     * 消息体是一个 {@code Map}（序列化器为 Jackson2JsonMessageConverter，所以收回来就是 Map）。
     * {@code type} 决定用哪套文案，未知类型走 {@code default} 返回 null 并静默跳过 ——
     * 宁可少发一封信，也不要因为脏消息把消费者打成死循环。
     *
     * @param data 邮件信息，含 {@code type}（register/reset/modify）、{@code email}、{@code code}
     */
    @RabbitHandler
    public void sendMailMessage(Map<String, Object> data) {
        // 收件人只有这一个来源，取不到就直接抛 NPE 让消息进重试/死信，而不是发到错误地址
        String email = data.get("email").toString();
        // JSON 反序列化后数字是 Integer；验证码 6 位，不会溢出，这里直接强转即可
        Integer code = (Integer) data.get("code");
        // switch 表达式（Java 14+）负责「类型 → 文案」的分派，漏写 default 编译就过不了
        SimpleMailMessage message = switch (data.get("type").toString()) {
            case "register" ->
                    // 注册：告知欢迎语 + 验证码，强调 3 分钟有效期（和 Redis 里的 TTL 保持一致）
                    createMessage("欢迎注册我们的网站",
                            "您的邮件注册验证码为: "+code+"，有效时间3分钟，为了保障您的账户安全，请勿向他人泄露验证码信息。",
                            email);
            case "reset" ->
                    // 找回密码：文案里必须提醒「如非本人操作请无视」，否则用户会以为账号被盗
                    createMessage("您的密码重置邮件",
                            "你好，您正在执行重置密码操作，验证码: "+code+"，有效时间3分钟，如非本人操作，请无视。",
                            email);
            case "modify" ->
                    // 改绑邮箱：验证码发到「新邮箱」，能收到就证明这个地址确实归本人所有
                    createMessage("您的邮件修改验证邮件",
                            "您好，您正在绑定新的电子邮件地址，验证码: "+code+"，有效时间3分钟，如非本人操作，请无视。",
                            email);
            // 未知 type：不认识的模板一律不发，避免把内部异常信息拼进正文发给用户
            default -> null;
        };
        // 没有匹配到模板就结束本方法，既不发信也不抛异常，脏消息到此为止
        if(message == null) return;
        // 真正的 SMTP 交互点：耗时都在这一行，失败会抛 MailException 交给 AMQP 容器处理
        sender.send(message);
    }

    /**
     * 快速封装简单邮件消息实体
     * <p>
     * 用 {@link SimpleMailMessage}（纯文本）而不是 MimeMessage：验证码邮件不需要 HTML，
     * 纯文本还能少踩垃圾邮件的判定，也避免正文里出现被邮箱客户端渲染的标签。
     *
     * @param title   标题
     * @param content 内容
     * @param email   收件人
     * @return 邮件实体
     */
    private SimpleMailMessage createMessage(String title, String content, String email){
        // 每次新建实例：SimpleMailMessage 不是线程安全的，多个消费者线程不能共用同一个对象
        SimpleMailMessage message = new SimpleMailMessage();
        // 主题
        message.setSubject(title);
        // 正文
        message.setText(content);
        // 收件人（单个）
        message.setTo(email);
        // 发件人必须显式设置：不设时部分 SMTP 服务器会以 EHLO 域当发件人，被判定为伪造而拒收
        message.setFrom(username);
        // 交给调用方发送
        return message;
    }
}
