package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 帖子互动的计数与当前用户状态（点赞/收藏按钮的初始渲染数据）。
 *
 * <p>计数直接用点赞/收藏表的行数统计：关系表里有没有这一行就是「有没有点过」，
 * 没有单独的计数字段，所以不存在计数与关系不同步的问题。
 */
@Data
public class TopicInteractionVO {
    /** 点赞总数 */
    Integer likeCount;
    /** 收藏总数 */
    Integer collectCount;
    /** 当前用户是否点赞 */
    boolean liked;
    /** 当前用户是否收藏 */
    boolean collected;
}
