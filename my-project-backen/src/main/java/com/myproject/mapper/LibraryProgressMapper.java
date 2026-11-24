package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.LibraryProgress;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

/**
 * 阅读进度表 {@code db_library_progress} 的数据访问层。
 *
 * <p>读写都用 {@link BaseMapper}；唯一的例外是 {@link #upsert(LibraryProgress)}：
 * 阅读器翻页会高频回报进度，用「插入失败再改」两次 SQL 太浪费，交给 MySQL 一条语句搞定。
 */
@Mapper
public interface LibraryProgressMapper extends BaseMapper<LibraryProgress> {

    /**
     * (uid, rid) 唯一索引 + ON DUPLICATE KEY UPDATE，避免翻页时并发插入撞唯一键。
     *
     * <p>{@code update_time = NOW()} 用数据库时间，避免多实例部署时机器时钟不一致。
     *
     * @param progress 进度对象，percent 已由 Service 按 page/totalPages 算好
     * @return 受影响行数（新建为 1，更新为 2，值没变为 0）
     */
    @Insert("INSERT INTO db_library_progress(uid, rid, page, total_pages, percent) " +
            "VALUES(#{uid}, #{rid}, #{page}, #{totalPages}, #{percent}) " +
            "ON DUPLICATE KEY UPDATE page = VALUES(page), total_pages = VALUES(total_pages), " +
            "percent = VALUES(percent), update_time = NOW()")
    int upsert(LibraryProgress progress);
}
