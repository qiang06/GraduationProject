-- ============================================================
-- P3：管理端基础字段
-- 在已有库上执行一次（ALTER 不是幂等的）
-- 执行前备份：db_topic_bak_p3、db_account_bak_p3
-- 新建库请直接跑 test.sql
-- ============================================================
--
-- 管理端（/admin，需 ROLE_admin）要能对帖子和账号做四件事，这里补上对应的开关列：
--   db_topic.locked    = 1 → 禁止评论、也禁止作者编辑（锁定的是「内容冻结」，不是隐藏）
--   db_topic.invisible = 1 → 屏蔽，普通用户的列表/收藏/置顶全部看不到，详情对他们返回「帖子不存在」
--   db_account.mute    = 1 → 禁言，写操作（发帖/评论/编辑/删帖/改失物状态）在 Service 里被 400 拦下
--   db_account.banned  = 1 → 封禁，登录直接 403；已登录的话下一个请求就在 JwtAuthorizeFilter 里被拦掉
-- 两个布尔列都用 TINYINT(1) + NOT NULL DEFAULT 0：默认「不锁定/不屏蔽/不禁言/不封禁」，
-- 老数据升级后行为与升级前完全一致，不会因为缺省值变成 NULL 导致 Java 侧 Boolean 拆箱 NPE。

-- 备份：改结构前留快照，包含当时全部数据，回滚时整表拷回即可
CREATE TABLE IF NOT EXISTS db_topic_bak_p3 AS SELECT * FROM db_topic; -- 帖子表快照
CREATE TABLE IF NOT EXISTS db_account_bak_p3 AS SELECT * FROM db_account; -- 账号表快照

-- 管理端：锁定（禁止评论/编辑）、屏蔽（普通用户不可见）
ALTER TABLE db_topic
    ADD COLUMN locked TINYINT(1) NOT NULL DEFAULT 0 AFTER top, -- 放在 top 之后：两个都是管理端看的标记位，物理相邻便于排查
    ADD COLUMN invisible TINYINT(1) NOT NULL DEFAULT 0 AFTER locked; -- 屏蔽比锁定更重，语义上分级排列

-- 管理端：禁言、封禁
ALTER TABLE db_account
    ADD COLUMN mute TINYINT(1) NOT NULL DEFAULT 0 AFTER role, -- 紧跟 role：权限与处罚状态集中在一起，管理员列表一眼看到
    ADD COLUMN banned TINYINT(1) NOT NULL DEFAULT 0 AFTER mute; -- 封禁是禁言的升级版，放在 mute 后面

-- 演示用：把 1 号账号设为管理员；登录后即可进入 /admin
UPDATE db_account SET role = 'admin' WHERE id = 1; -- 只提权 1 号账号（默认的 Admin），不影响其他演示账号；生产环境应删掉这行
