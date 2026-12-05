-- P1 增量脚本：消息、点赞、收藏
-- 仅创建缺失对象，不删除或清空现有数据。适用于 MySQL 8。
--
-- 定位：本项目没有引入 Flyway/Liquibase，表结构演进全靠 test.sql（全量建库）加
-- p1~p7 这组按编号手工执行的增量脚本。执行顺序必须按编号来，后面的脚本依赖
-- 前面已加过的列（例如 p2 用 db_topic_type.code、p3 用 db_topic.top）。
-- 坑：三条建表语句都是 IF NOT EXISTS，重复执行不会报错，但也不会把已存在的旧表
-- 补成新结构 —— 老库缺列时必须手工 ALTER（文末那行就是 db_notification.is_read 的补救语句）。
-- 命名约定：表名统一 db_ 前缀，字符集固定 utf8mb4（帖子正文里会有 emoji，utf8 三字节存不下）。
--
-- 一、点赞表：一个用户对同一帖子最多一条记录，靠唯一键兜底而不是应用层「先查再插」
CREATE TABLE IF NOT EXISTS db_topic_interact_like (
    tid INT NOT NULL,                                   -- 帖子 id，逻辑外键指向 db_topic.id（本项目不建物理外键，删帖时由 Service 显式清理）
    uid INT NOT NULL,                                   -- 点赞用户 id，指向 db_account.id
    time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,   -- 点赞时间，收藏/点赞列表按它倒序；默认值让插入语句不用带时间
    UNIQUE KEY tid_uid_like (tid, uid),                 -- (帖子, 用户) 唯一：既是幂等保护，也是「我是否点过赞」的查询索引
    KEY idx_like_tid (tid),                             -- 单列索引：详情页统计某帖点赞总数（count where tid=?）
    KEY idx_like_uid (uid)                              -- 单列索引：统计某用户发出的点赞，唯一键左前缀覆盖不到 uid 单查
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;                -- InnoDB 才有事务与行锁；点赞切换是「先删后插」，需要事务

-- 二、收藏表：结构与点赞表同构，单独建表是为了各自独立计数、独立清理
CREATE TABLE IF NOT EXISTS db_topic_interact_collect (
    tid INT NOT NULL,                                   -- 被收藏的帖子 id
    uid INT NOT NULL,                                   -- 收藏者 id，「我的收藏」按 uid 查
    time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,   -- 收藏时间，收藏列表按它倒序（最近收藏在最前）
    UNIQUE KEY tid_uid_collect (tid, uid),              -- 同一用户对同一帖只能收藏一次，避免列表里出现重复卡片
    KEY idx_collect_tid (tid),                          -- 统计帖子被收藏次数
    KEY idx_collect_uid (uid)                           -- 查某用户的收藏清单
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;                -- 与点赞表保持一致的存储引擎与字符集，便于同库联表

-- 三、通知表：评论、回复、点赞、收藏、管理端操作都会写一行，消息列表按「未读优先 + 时间倒序」展示
CREATE TABLE IF NOT EXISTS db_notification (
    id INT NOT NULL AUTO_INCREMENT,                     -- 自增主键，前端「标记已读」按它定位
    uid INT NOT NULL,                                   -- 接收者 id；业务上不会给自己发通知，写入前 Service 会比对
    title VARCHAR(255) NOT NULL,                        -- 通知标题（如「收到一条新评论」），列表里直接展示
    content VARCHAR(500) NULL,                          -- 摘要正文；可为空，避免长评论把列表撑变形
    type VARCHAR(32) NOT NULL,                          -- 类型标签，如 comment/like/collect/system，前端据此选图标与跳转
    url VARCHAR(255) NULL,                              -- 点击通知后的跳转路径；系统通知没有可跳页面时留空
    time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,   -- 生成时间，列表排序依据
    is_read TINYINT(1) NOT NULL DEFAULT 0,              -- 0 未读 / 1 已读；实体字段必须叫 isRead，写成 read 会被 MySQL 保留字坑到
    PRIMARY KEY (id),                                   -- 单列主键，标记已读走主键更新最快
    KEY idx_notification_uid_read_time (uid, is_read, time) -- 联合索引命中「我的未读数」和「我的消息分页」两个高频查询
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;                -- 通知写入与列表读取都是短事务，InnoDB 足够

-- 如果 db_notification 是旧表且没有 is_read，请只执行下面这一行一次：
-- ALTER TABLE db_notification ADD COLUMN is_read TINYINT(1) NOT NULL DEFAULT 0 AFTER time;
