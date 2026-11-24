package com.myproject.entity.vo.response;

import com.alibaba.fastjson2.JSONObject;
import lombok.Data;

import java.util.Date;

/**
 * 帖子详情（{@code GET /api/forum/detail?id=}）。
 *
 * <p>比列表项多了完整正文、作者资料和当前用户的点赞/收藏状态。
 * 匿名帖对非作者会把 {@code uid}/{@code username} 置空，但库里仍保留真实 uid（见坑 13）。
 */
@Data
public class TopicDetailVO {
    /** 帖子 id */
    Integer id;
    /** 标题 */
    String title;
    /** 正文 HTML */
    String content;
    /** 作者 uid；匿名帖对非作者为 null */
    Integer uid;
    /** 作者用户名；匿名帖对非作者为「匿名同学」 */
    String username;
    /** 作者头像 */
    String avatar;
    /** 分类 id */
    Integer type;
    /** 分类名 */
    String typeName;
    /** 分类标识（lost/activity/confession 等） */
    String typeCode;
    /** 类型专属字段（失物招领/校园活动） */
    JSONObject extra;
    /** 作者资料，已按隐私开关过滤 */
    TopicAuthorVO author;
    /** 发帖时间 */
    Date time;
    /** 是否置顶：1 置顶 */
    Integer top;
    /** 是否锁定：1 锁定后禁止评论和编辑（作者也不能编辑） */
    Integer locked;
    /** 是否屏蔽：1 屏蔽后非作者看不到（管理员例外） */
    Integer invisible;
    /** 点赞数 */
    Integer likeCount;
    /** 收藏数 */
    Integer collectCount;
    /** 当前用户是否已点赞 */
    boolean liked;
    /** 当前用户是否已收藏 */
    boolean collected;
}
