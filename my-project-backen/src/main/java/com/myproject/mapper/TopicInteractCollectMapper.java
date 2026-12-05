package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.TopicInteractCollect;
import org.apache.ibatis.annotations.Mapper;

/**
 * 帖子收藏关系表 {@code db_topic_interact_collect} 的数据访问层。
 *
 * <p>「有没有收藏」= 关系表里有没有这一行；收藏数 = 该帖的行数统计。
 * 因此这里只需要 insert/delete/count，不需要额外的计数列。
 *
 * <p>调用方：{@code InteractionServiceImpl} 的切换接口（存在则删、不存在则插，一次请求一个方向），
 * 以及「我的收藏」列表（按本表查出 tid 集合，再回查帖子并按收藏时间倒序）。
 *
 * <p>并发注意：{@code (tid, uid)} 唯一索引是最后一道防线 —— 连点两下收藏会并发走到「都判断为未收藏」，
 * 靠唯一键让其中一条插失败即可，不要改成先 count 再 insert 然后指望它一定准确。
 *
 * <p>取消收藏不发通知、也不回滚已发的那条，所以通知列表里可能留着一条「已失效」的收藏提醒，属于预期。
 */
@Mapper
public interface TopicInteractCollectMapper extends BaseMapper<TopicInteractCollect> {
}
