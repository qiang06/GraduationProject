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
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@TableName("db_topic_interact_collect")
public class TopicInteractCollect {
    /** 帖子 id */
    Integer tid;
    /** 收藏者账号 id */
    Integer uid;
    /** 收藏时间 */
    Date time;
}
