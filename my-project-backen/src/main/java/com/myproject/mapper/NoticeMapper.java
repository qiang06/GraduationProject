package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Notice;
import org.apache.ibatis.annotations.Mapper;

/**
 * 教务通知表 {@code db_notice} 的数据访问层。
 *
 * <p>列表页要排除正文（用 select 指定列或查询后再转 VO），排序为
 * {@code top DESC, publish_time DESC}，都用 {@link BaseMapper} 的条件构造器表达。
 *
 * <p>数据来源要说清：学校没有开放教务接口，这些通知是管理员在 {@code /admin/campus} 手工维护的「本地数据」
 * （AGENTS.md 坑 23），所以这里没有任何对接/同步逻辑，列表能显示什么完全取决于库里有什么。
 *
 * <p>正文是富文本（sanitize 后入库），列表页为了少传数据只取摘要；
 * 详情接口才读 {@code content}，不要为了省事在列表里把整篇正文一起查出来。
 */
@Mapper
public interface NoticeMapper extends BaseMapper<Notice> {
}
