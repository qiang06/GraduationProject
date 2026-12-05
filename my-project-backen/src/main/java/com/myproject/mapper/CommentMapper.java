package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Comment;
import org.apache.ibatis.annotations.Mapper;

/**
 * 评论表 {@code db_comment} 的数据访问层。
 *
 * <p>评论树（顶层 + 多级回复）由 Service 在内存里按 {@code root_id}/{@code quote}
 * 组装，没有用递归 SQL，所以这里保持纯 {@link BaseMapper}。
 * 删除父评论时按 root_id 批量删除整棵子树也在 Service 层完成。
 *
 * <p>表名以实体上的 {@code @TableName("db_topic_comment")} 为准（上面括注的旧名是早期文档的写法，
 * 建表语句见 {@code test.sql}），排查慢查询时别在库里找一个不存在的表。
 *
 * <p>两条查询路径值得记住：按 {@code tid} 分页取顶层（{@code root_id = id} 且 {@code quote} 为空），
 * 再按本页 {@code root_id} 集合一次性取所有后代 —— 所以 {@code root_id} 上必须有索引（p4 脚本已建），
 * 否则评论多的帖子会退化成全表扫描。
 *
 * <p>本表不做软删除：删父评论就是物理删整棵子树，恢复不了，改删除逻辑前先确认这个前提没变。
 */
@Mapper
public interface CommentMapper extends BaseMapper<Comment> {
}
