-- ============================================================
-- P2：失物招领 / 校园活动 / 表白墙
-- 在已有库上执行一次即可（ALTER 不是幂等的）
-- 执行前会建两张备份表：db_topic_bak_p2、db_topic_type_bak_p2
-- 新建库请直接跑 test.sql，不要跑本文件
-- ============================================================
--
-- 本脚本解决三件事：
-- 1) 给 db_topic 加 JSON 扩展字段 extra，让失物招领/校园活动这类「按分类不同字段」的
--    需求不再各自加列（服务端只认 EXTRA_KEYS 白名单里的键：失物招领 item/place/happenedAt/
--    contact/status，校园活动 startAt/endAt/place/organizer）。
-- 2) 给 db_topic_type 加 code（稳定英文标识，前端路由与后端筛选都用它，不再靠中文名或自增 id 猜）
--    和 anonymous（是否匿名展示），匿名由分类控制而不是把 uid 置空，否则作者本人也没法再编辑。
-- 3) 补齐「失物招领」「表白墙」两个分类。
-- 坑：ALTER 不幂等，重复执行整段会报 Duplicate column，所以只能跑一次；备份语句用
-- CREATE TABLE ... AS SELECT，快照的是执行那一刻的数据，出问题可以直接拿备份表回灌。

-- 备份：先留快照再改结构，失败时可从这两张表整行拷回（备份表保留原列结构，新列不会同步过去）
CREATE TABLE IF NOT EXISTS db_topic_bak_p2 AS SELECT * FROM db_topic;
CREATE TABLE IF NOT EXISTS db_topic_type_bak_p2 AS SELECT * FROM db_topic_type;

-- 帖子扩展字段：失物招领的 item/place/status、活动的时间地点等
ALTER TABLE db_topic ADD COLUMN extra JSON NULL AFTER content; -- 放 content 之后：JSON 是变长列，跟正文一起读，避免频繁跨页；可为 NULL 表示该分类无扩展字段
ALTER TABLE db_topic ADD KEY idx_topic_type (type); -- 列表页按 type 过滤是最高频查询，没有这个索引会退化成全表扫

-- 类型元数据：稳定的 code 供前端路由/后端判断使用；anonymous 控制是否匿名展示
ALTER TABLE db_topic_type
    ADD COLUMN code VARCHAR(32) NULL AFTER id, -- 先允许 NULL 再回填再建唯一键：已有数据不能直接加 NOT NULL 列
    ADD COLUMN anonymous TINYINT(1) NOT NULL DEFAULT 0 AFTER code; -- 默认 0（不匿名），只有表白墙等敏感分类才置 1

-- 回填历史分类的 code：按自增 id 硬编码映射，只对 code 仍为空的旧行生效
UPDATE db_topic_type SET code = CASE id
    WHEN 1 THEN 'chat'     -- 闲聊灌水
    WHEN 2 THEN 'friend'   -- 交友
    WHEN 3 THEN 'feedback' -- 意见反馈
    WHEN 4 THEN 'love'     -- 情感交流（表白墙后来独立成 confession，这个分类保留历史数据）
    WHEN 5 THEN 'pitfall'  -- 踩坑避雷
    WHEN 6 THEN 'daily'    -- 校园日常
    WHEN 7 THEN 'study'    -- 学习交流
    WHEN 8 THEN 'activity' -- 校园活动（下面会被改名为「校园活动」）
    WHEN 9 THEN 'qa'       -- 问答
    WHEN 10 THEN 'other'   -- 其他兜底
    ELSE code END          -- 认不出的 id 保持原值（NULL），交给后面手工处理，不瞎猜
WHERE code IS NULL;        -- 加条件是幂等关键：重跑不会覆盖已被管理员改过的 code

-- 原来的「活动」就是校园活动，直接复用，避免出现两个活动分类
UPDATE db_topic_type
SET name = '校园活动', `desc` = '社团、讲座、比赛等校园活动信息' -- desc 是 MySQL 保留字，必须反引号包起来
WHERE id = 8; -- 按 id 定位而不是按旧名字，改名后重跑也不会找不到

-- 新增两个分类；code 是前端「失物招领/表白墙」页面路由与 typeCode 筛选的约定值，不要随意改
INSERT INTO db_topic_type (code, name, `desc`, color, anonymous) VALUES
    ('lost', '失物招领', '丢了或捡到东西都可以发，找到后可标记「已找回」', '#e6a23c', 0), -- 橙色标签；不匿名，丢东西需要能联系到人
    ('confession', '表白墙', '匿名表达心意，作者对其他人不可见', '#f56c6c', 1); -- 红色标签；anonymous=1，列表/详情对非作者隐藏 uid

-- 最后再加唯一键：上面 INSERT 已经保证 code 不重复，此时建索引不会因历史脏数据失败
ALTER TABLE db_topic_type ADD UNIQUE KEY uk_topic_type_code (code);
