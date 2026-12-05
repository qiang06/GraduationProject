package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 管理端修改分类的请求体。
 *
 * <p>刻意不含 {@code code}：分类标识被前端路由和后端匿名策略引用，创建后不允许改。
 *
 * <p>职责与位置：{@code POST /api/admin/forum/type/update} 的请求体，由管理端控制器接收、
 * {@code TopicPostServiceImpl#updateTopicType} 处理；只覆盖 name/desc/color/anonymous 四列，
 * 其余列（含 code）保持库里的原值。
 * <p>关键设计：「VO 里没有的字段就是不允许改的字段」—— 这是本项目的通用约定。
 * 少一个 code 字段就等于少一处校验，比在 Service 里写「如果 code 非空就报错」更不容易被绕过。
 * <p>已知坑：{@code anonymous} 从 false 改成 true 是立即生效的全局变化，
 * 该分类下所有历史帖子的作者在别人眼里立刻变成「匿名同学」，不需要作者重新发帖；
 * 反过来从 true 改回 false 会一次性暴露所有历史作者，演示时别在真实数据上乱拨。
 */
@Data
public class TopicTypeUpdateVO {
    /** 分类 id */
    @NotNull
    @Min(1)
    // id 必填：没有 id 就无从确定改哪一行；@Min(1) 顺手挡掉 0 和负数这类不可能的主键
    Integer id;

    /** 分类名 */
    @NotBlank
    @Length(max = 20)
    // 名字必填，与新建时保持一致；Service 里还会 trim 一次，避免出现只差首尾空格的同名分类
    String name;

    /** 分类简介 */
    @Length(max = 255)
    // 允许为空：传 null 时 Service 会把 desc 置空（想「保持原样」的前端必须把旧值一起带回来）
    String desc;

    /** 标签颜色，#RRGGBB */
    @Pattern(regexp = "^#[0-9a-fA-F]{6}$", message = "颜色必须是 #RRGGBB")
    // 与新建分类用同一条正则：颜色会被前端直接写进 CSS 变量，格式必须收敛成 6 位十六进制
    String color;

    /** 该分类是否匿名展示 */
    // 可空，Service 用 Boolean.TRUE.equals 把 null 收敛成 false（即「取消匿名」），不会拆箱 NPE
    Boolean anonymous;
}
