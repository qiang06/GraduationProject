-- p7：论坛公告（后台可编辑，帖子广场右上角卡片展示）
-- 只执行一次；单行配置表，id 固定为 1。
-- 内容为 HTML（与教务通知一样走 ContentSanitizer 白名单），前端用 v-html 渲染。
--
-- 定位：公告原本是 TopicList.vue 里硬编码的一段文字，改一次要重新打包前端。
-- 改成单行配置表后，管理员在「管理后台 → 论坛 → 论坛公告」用富文本编辑，保存即生效。
-- 设计取舍：为什么不做成列表（多条公告）？
--   帖子广场右上角只有一块卡片，展示多条需要轮播/折叠，产品上没必要；
--   单行（id 恒为 1）+ saveOrUpdate 的写法最省事，也不会出现「哪一条才算当前公告」的歧义。
-- 安全：正文入库与读取都过 ContentSanitizer，<script>/onerror/javascript: 都会被剥掉；
-- 前端判空要按纯文本判（<p> </p> 这种空标签不算有内容），否则会出现一张空白卡片。

-- 表：id 用 DEFAULT 1 而不是 AUTO_INCREMENT，从结构上就排除「多行」的可能
CREATE TABLE IF NOT EXISTS `db_forum_announcement` (
  `id` int NOT NULL DEFAULT 1,                                        -- 固定 1，主键保证唯一；写入时总是带 id=1
  `title` varchar(50) NOT NULL DEFAULT '论坛公告',                     -- 卡片标题，限制 50 字符，前端表单同长度
  `content` mediumtext,                                               -- 正文 HTML；用 mediumtext 而不是 varchar，富文本带样式容易超长
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, -- 后台显示「上次更新时间」，修改时自动刷新
  PRIMARY KEY (`id`)                                                  -- 单列主键，单行配置靠它兜底
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;   -- 与教务通知一致，正文含中文标点与富文本标签

-- 种子数据：开箱就有一条像样的公告，不至于演示时卡片是空的
-- ON DUPLICATE KEY UPDATE id = id 是「插入或什么都不做」的写法，重复执行本脚本不会覆盖管理员后来改过的内容
-- 时间写死本地时间 2025-08-09 12:00:00（MySQL 容器 NOW() 是 UTC，直接用会比本地早 8 小时，JDBC 按 Asia/Shanghai 解释库里的值）
INSERT INTO `db_forum_announcement` (`id`, `title`, `content`, `update_time`)
VALUES (1, '论坛公告', '<p>亲爱的同学们：</p><p>为营造健康、文明、和谐的校园网络环境，保障论坛交流质量，现就校园论坛发帖规范及相关注意事项公告如下：</p><p><strong>内容要求</strong></p><p>发帖内容需积极向上，与校园生活、学习、活动等相关，禁止发布广告、虚假信息、人身攻击或违反法律法规的内容。</p><p>鼓励分享学习经验、活动资讯、校园趣事等正能量内容。</p><p><strong>文明交流</strong></p><p>讨论时请保持理性，尊重他人观点，禁止恶意引战、谩骂或使用不文明语言。</p><p>如遇争议，可联系版主或管理员协调处理。</p><p>2025年8月9日</p>', '2025-08-09 12:00:00') -- 正文只用 p/strong 这类白名单标签，确保过 ContentSanitizer 后不被改动
ON DUPLICATE KEY UPDATE `id` = `id`; -- 已存在则原地不动：保护管理员在后台编辑过的内容，重跑脚本是安全的
