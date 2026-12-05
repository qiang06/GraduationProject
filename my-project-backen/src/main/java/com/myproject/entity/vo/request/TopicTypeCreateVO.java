package com.myproject.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 管理端新建分类的请求体。
 *
 * <p>{@code code} 只在新建时提交，创建后不可修改（改名/改色走 {@link TopicTypeUpdateVO}），
 * 因为前端路由和后端匿名策略都依赖它。
 *
 * <p>职责与位置：{@code POST /api/admin/topic-type/create} 的请求体，由管理端控制器接收、
 * {@code TopicPostServiceImpl#createTopicType} 消费；成功后插入 {@code db_topic_type} 一行，
 * 该表既是发帖时的分类下拉来源，也是匿名策略（{@code anonymous}）的配置表。
 * <p>关键设计：{@code code} 是「机器名」，只允许小写字母/数字/下划线，且长度限制 2~32 ——
 * 它会被拼进前端路由与 Redis key，限制字符集等于同时挡掉了空格、斜杠和中文带来的转义问题。
 * <p>已知坑：唯一性不在注解里（Bean Validation 无法查库），而在 Service 里先 selectCount 再 insert，
 * 存在并发窗口，真撞到唯一索引会变成 500；{@code desc} 是 MySQL 保留字，落库需反引号，
 * MyBatis-Plus 的字段名映射已经处理过，自己写 SQL 时要记得。
 */
@Data
public class TopicTypeCreateVO {
    /** 稳定标识，前端路由/后端策略都用它，创建后不再修改 */
    @NotBlank
    @Pattern(regexp = "^[a-z0-9_]{2,32}$", message = "code 只能是小写字母、数字、下划线")
    // 这里写了 ^...$ 是因为文案要精确表达「整串」，虽然 @Pattern 本身按 matches() 整串匹配，多写不改变语义
    String code;

    /** 分类名，≤20 字 */
    @NotBlank
    @Length(max = 20)
    // 分类名会出现在导航栏和标签上，20 字是视觉上限；按字符数算，一个汉字算 1
    String name;

    /** 分类简介，显示在列表页标题下 */
    @Length(max = 255)
    // 可空：简介只是补充说明，255 字对应 varchar(255)，超了会被 MySQL 截断或报错
    String desc;

    /** 标签颜色，#RRGGBB */
    @Pattern(regexp = "^#[0-9a-fA-F]{6}$", message = "颜色必须是 #RRGGBB")
    // 只收 6 位十六进制（不收 #RGB 简写、不收 rgba()）：前端直接塞进 CSS 变量，格式统一才不怕注入
    String color;

    /** 该分类是否匿名展示（表白墙为 true） */
    // 可空，Service 用 Boolean.TRUE.equals 收敛 null→false，避免拆箱 NPE；显式 true 才是匿名版块
    Boolean anonymous;
}
