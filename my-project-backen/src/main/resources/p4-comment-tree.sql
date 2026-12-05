-- p4：多级评论（只执行一次）
-- 当前库已经执行过；新库按顺序执行即可。
--
-- 背景：评论从「一层楼中楼」升级成多级树。db_topic_comment.quote 存直接父评论 id，
-- 新加 root_id 存所属顶层评论 id —— 列表接口先按顶层评论分页，再用本页的 root_id 集合
-- 一次捞回全部后代建树，避免逐层递归查库（N+1）。
-- 本脚本还要修 jwt-1.0 迁移遗留的三类脏数据：quote=-1 表示顶层的旧约定、父评论已被删除的
-- 孤儿回复、以及只有 quote 没有 root_id 的历史行。
-- 坑：MySQL 8 的 UPDATE 不能自引用递归，所以 root_id 的回填只能「一遍往下推一层」地重复执行，
-- 重复次数要大于历史数据的最大层级；后端限制回复最多 10 层，因此这里重复 10 遍足够收敛。
-- 1. 备份
CREATE TABLE IF NOT EXISTS db_topic_comment_bak_p4 AS SELECT * FROM db_topic_comment; -- 改结构前的整表快照，回灌即可回滚

-- 2. 加 root_id：顶层评论的 root_id = 自身 id，回复继承父评论的 root_id
ALTER TABLE db_topic_comment
    ADD COLUMN root_id INT NULL AFTER quote, -- 先允许 NULL，等下面回填完再认为是有效数据；不设默认值避免误判
    ADD INDEX idx_comment_tid_root (tid, root_id), -- 列表接口的主查询：where tid=? and root_id in (...)，最左前缀正好是 tid
    ADD INDEX idx_comment_quote (quote); -- 删除子树、判断是否还有子回复时要按 quote 反查

-- 3. jwt-1.0 迁移过来的旧数据用 quote=-1 表示顶层评论，统一成 NULL
UPDATE db_topic_comment SET quote = NULL WHERE quote = -1; -- 用 NULL 表达「无父评论」，语义比 -1 干净，也方便 IS NULL 判断

-- 4. 顶层评论 root_id = 自身 id
UPDATE db_topic_comment SET root_id = id WHERE quote IS NULL; -- 顶层把自己当根，后续「按 root_id 取整棵树」就不用特殊处理顶层

-- 5. 父评论已经不存在（历史脏数据）的回复，提升为顶层评论，避免整条消失
UPDATE db_topic_comment c LEFT JOIN db_topic_comment p ON c.quote = p.id -- LEFT JOIN 后 p.id 为 NULL 的就是孤儿
SET c.quote = NULL, c.root_id = c.id -- 孤儿没有根可归，就地升为顶层，至少还能显示出来
WHERE c.quote IS NOT NULL AND p.id IS NULL; -- 只处理「有 quote 但父不存在」的行，正常回复不受影响

-- 6.1 递归回填 root_id（旧数据可能有多级）
UPDATE db_topic_comment c JOIN db_topic_comment p ON c.quote = p.id -- 内连接：只处理能对上父评论的行
SET c.root_id = p.root_id -- 子随父：直接把父的 root_id 抄下来，等价于沿 parent 指针上溯一层
WHERE c.quote IS NOT NULL AND (c.root_id IS NULL OR c.root_id <> p.root_id); -- 条件保证幂等，也保证每遍只推进未收敛的行
-- 6.2 递归回填 root_id（旧数据可能有多级）
UPDATE db_topic_comment c JOIN db_topic_comment p ON c.quote = p.id -- 第 2 遍：把第 1 遍刚填好的父节点根号再传给它的孩子
SET c.root_id = p.root_id -- 每执行一遍，正确根号就向下多传一层
WHERE c.quote IS NOT NULL AND (c.root_id IS NULL OR c.root_id <> p.root_id); -- 反复执行直到整列不再变化
-- 6.3 递归回填 root_id（旧数据可能有多级）
UPDATE db_topic_comment c JOIN db_topic_comment p ON c.quote = p.id -- 第 3 遍：覆盖 3 层深的回复链
SET c.root_id = p.root_id -- 与前两遍完全同构，只是多推进一层
WHERE c.quote IS NOT NULL AND (c.root_id IS NULL OR c.root_id <> p.root_id); -- 收敛后这条 UPDATE 影响 0 行，可以安全多跑
-- 6.4 递归回填 root_id（旧数据可能有多级）
UPDATE db_topic_comment c JOIN db_topic_comment p ON c.quote = p.id -- 第 4 遍：覆盖 4 层深
SET c.root_id = p.root_id -- 不改结构，只搬 root_id
WHERE c.quote IS NOT NULL AND (c.root_id IS NULL OR c.root_id <> p.root_id); -- 保留判断，避免无谓的写放大
-- 6.5 递归回填 root_id（旧数据可能有多级）
UPDATE db_topic_comment c JOIN db_topic_comment p ON c.quote = p.id -- 第 5 遍：覆盖 5 层深
SET c.root_id = p.root_id -- 重复执行的成本很低（表小），胜在逻辑简单可靠
WHERE c.quote IS NOT NULL AND (c.root_id IS NULL OR c.root_id <> p.root_id); -- 幂等条件同上
-- 6.6 递归回填 root_id（旧数据可能有多级）
UPDATE db_topic_comment c JOIN db_topic_comment p ON c.quote = p.id -- 第 6 遍：覆盖 6 层深
SET c.root_id = p.root_id -- 之所以不写存储过程/游标，是为了脚本能在 Navicat 里整段直接跑
WHERE c.quote IS NOT NULL AND (c.root_id IS NULL OR c.root_id <> p.root_id); -- 幂等条件同上
-- 6.7 递归回填 root_id（旧数据可能有多级）
UPDATE db_topic_comment c JOIN db_topic_comment p ON c.quote = p.id -- 第 7 遍：覆盖 7 层深
SET c.root_id = p.root_id -- 后端业务限制最多 10 层，所以最多只需要 10 遍
WHERE c.quote IS NOT NULL AND (c.root_id IS NULL OR c.root_id <> p.root_id); -- 幂等条件同上
-- 6.8 递归回填 root_id（旧数据可能有多级）
UPDATE db_topic_comment c JOIN db_topic_comment p ON c.quote = p.id -- 第 8 遍：覆盖 8 层深
SET c.root_id = p.root_id -- 与前面几遍一字不差地重复，是刻意的
WHERE c.quote IS NOT NULL AND (c.root_id IS NULL OR c.root_id <> p.root_id); -- 幂等条件同上
-- 6.9 递归回填 root_id（旧数据可能有多级）
UPDATE db_topic_comment c JOIN db_topic_comment p ON c.quote = p.id -- 第 9 遍：覆盖 9 层深
SET c.root_id = p.root_id -- 倒数第二遍
WHERE c.quote IS NOT NULL AND (c.root_id IS NULL OR c.root_id <> p.root_id); -- 幂等条件同上
-- 6.10 递归回填 root_id（旧数据可能有多级）
UPDATE db_topic_comment c JOIN db_topic_comment p ON c.quote = p.id -- 第 10 遍：覆盖 10 层深，与后端「回复层级最多 10 层」对齐
SET c.root_id = p.root_id -- 跑完这一遍仍为 NULL 的只可能是数据本身断裂，交给下面的核对语句查出来
WHERE c.quote IS NOT NULL AND (c.root_id IS NULL OR c.root_id <> p.root_id); -- 幂等条件同上

-- 核对 1：root_id 仍为 NULL 的行数，正常应为 0（非 0 说明有回复的父链在库里彻底断了）
SELECT COUNT(*) AS null_root_count FROM db_topic_comment WHERE root_id IS NULL;
-- 核对 2：root_id 与父评论不一致的行数，正常应为 0（非 0 说明回填遍数不够或数据被外部改动过）
SELECT COUNT(*) AS bad_root_count FROM db_topic_comment c JOIN db_topic_comment p ON c.quote = p.id WHERE c.root_id <> p.root_id;
