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
 */
@Mapper
public interface CommentMapper extends BaseMapper<Comment> {
}
