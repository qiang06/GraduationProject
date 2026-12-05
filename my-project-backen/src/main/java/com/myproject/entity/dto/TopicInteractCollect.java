package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 收藏关系表 {@code db_topic_interact_collect}，{@code (tid, uid)} 唯一。
 *
 * <p>用「有行/无行」表示是否收藏，没有软删除字段；取消收藏直接删行。
 * 「我的收藏」按 {@code time} 倒序，就是收藏时间倒序。
 *
 * <p>架构位置：<b>关系表，不是计数表</b> —— 收藏数由 {@code COUNT(*)} 得到，
 * 所以不存在「计数列和关系行对不上」的修复脚本。写入方是 InteractionServiceImpl 的切换接口，
 * 读取方有详情页（当前用户是否已收藏）和 /api/forum/collects（我的收藏列表，需联 db_topic 过滤屏蔽帖）。
 *
 * <p>关键设计与坑：① 表里没有主键，靠 {@code (tid, uid)} 唯一索引保证幂等，
 * 并发双击时第二个 insert 会撞唯一键，Service 里要捕获／或先删后插来兜底；<br>
 * ② 不实现 {@link com.myproject.entity.BaseData}，因为前端只需要布尔状态与计数，不会直接拿到关系行；<br>
 * ③ 删帖时要一起清理，否则「我的收藏」里会出现指向不存在帖子的脏行（列表接口也有过滤兜底）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@TableName("db_topic_interact_collect")
public class TopicInteractCollect {
    /** 帖子 id */
    // 与 uid 组成联合唯一键；同时也是按帖统计收藏数时的过滤列
    Integer tid;
    /** 收藏者账号 id */
    // 从登录态取，绝不信前端；「我的收藏」列表就是按它查
    Integer uid;
    /** 收藏时间 */
    // 服务端写当前时间；取消再收藏会生成新的时间，所以排序反映的是「最近一次收藏」，符合直觉
    Date time;
}
