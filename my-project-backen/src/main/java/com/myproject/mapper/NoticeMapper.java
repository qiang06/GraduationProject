package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Notice;
import org.apache.ibatis.annotations.Mapper;

/**
 * 教务通知表 {@code db_notice} 的数据访问层。
 *
 * <p>列表页要排除正文（用 select 指定列或查询后再转 VO），排序为
 * {@code top DESC, publish_time DESC}，都用 {@link BaseMapper} 的条件构造器表达。
 */
@Mapper
public interface NoticeMapper extends BaseMapper<Notice> {
}
