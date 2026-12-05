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
    // 一条 INSERT ... ON DUPLICATE KEY UPDATE 同时覆盖「首次阅读」和「继续阅读」两种情况，
    // 依赖建表时 (uid, rid) 上的唯一索引 —— 索引被删掉的话这里会变成插入重复行
    @Insert("INSERT INTO db_library_progress(uid, rid, page, total_pages, percent) " +
            // update_time 故意不在插入列里：交给表上的默认值/CURRENT_TIMESTAMP，避免客户端时钟参与
            "VALUES(#{uid}, #{rid}, #{page}, #{totalPages}, #{percent}) " +
            // 冲突时只更新进度相关列，uid/rid 已经是同一行了，不需要也不能改
            "ON DUPLICATE KEY UPDATE page = VALUES(page), total_pages = VALUES(total_pages), " +
            // 注意 VALUES(col) 是 MySQL 8.0.20 起标记为弃用的旧写法，换成新别名语法要改测试，暂时保持
            "percent = VALUES(percent), update_time = NOW()")
    int upsert(LibraryProgress progress);
}
