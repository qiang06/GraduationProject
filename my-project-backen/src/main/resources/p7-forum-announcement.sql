-- p7：论坛公告（后台可编辑，帖子广场右上角卡片展示）
-- 只执行一次；单行配置表，id 固定为 1。
-- 内容为 HTML（与教务通知一样走 ContentSanitizer 白名单），前端用 v-html 渲染。

CREATE TABLE IF NOT EXISTS `db_forum_announcement` (
  `id` int NOT NULL DEFAULT 1,
  `title` varchar(50) NOT NULL DEFAULT '论坛公告',
  `content` mediumtext,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO `db_forum_announcement` (`id`, `title`, `content`, `update_time`)
VALUES (1, '论坛公告', '<p>亲爱的同学们：</p><p>为营造健康、文明、和谐的校园网络环境，保障论坛交流质量，现就校园论坛发帖规范及相关注意事项公告如下：</p><p><strong>内容要求</strong></p><p>发帖内容需积极向上，与校园生活、学习、活动等相关，禁止发布广告、虚假信息、人身攻击或违反法律法规的内容。</p><p>鼓励分享学习经验、活动资讯、校园趣事等正能量内容。</p><p><strong>文明交流</strong></p><p>讨论时请保持理性，尊重他人观点，禁止恶意引战、谩骂或使用不文明语言。</p><p>如遇争议，可联系版主或管理员协调处理。</p><p>2025年8月9日</p>', '2025-08-09 12:00:00')
ON DUPLICATE KEY UPDATE `id` = `id`;
