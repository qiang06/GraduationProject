package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 点赞关系表 {@code db_topic_interact_like}，{@code (tid, uid)} 唯一。
 *
 * <p>点赞数就是该 tid 的行数；切换点赞靠插入/删除行，不做计数列，
 * 避免并发下计数与实际关系不一致。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@TableName("db_topic_interact_like")
public class TopicInteractLike {
    /** 帖子 id */
    Integer tid;
    /** 点赞者账号 id */
    Integer uid;
    /** 点赞时间 */
    Date time;
}
