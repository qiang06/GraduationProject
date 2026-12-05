-- test.sql：论坛 + 校园服务的全量建表脚本（空库初始化用）
-- 执行方式：mysql -uroot -p test < test.sql（Navicat 里整段运行亦可）
--
-- 定位：这是唯一一份「从零到可运行」的脚本，p1~p7 是它之后的历史增量。
-- 新环境只需要跑这一份 + 启动后端，就能注册/发帖/看校园服务，再不用逐个补 p1~p7。
-- 三条铁律：
-- 1) 文件头是 Navicat 的导出信息，说明数据源自 MySQL 8.0.43 的 test 库，别当垃圾删掉（论文截图要对得上）。
-- 2) 前 11 张表用的是 DROP TABLE + CREATE TABLE，**会清掉已有数据**，只能在空库或本地演示库上跑；
--    校园服务那 5 张表故意写成 CREATE TABLE IF NOT EXISTS，重复执行不会误删管理员维护的通知/书目。
-- 3) 没有物理外键：uid/tid/rid 这些关联全靠代码保证，靠 SET FOREIGN_KEY_CHECKS = 0 让 DROP 顺序不受依赖限制，
--    末尾再置回 1，避免后续会话在「外键检查已关」的危险状态下继续操作。
-- 表前缀统一 db_，字符集统一 utf8mb4 / utf8mb4_0900_ai_ci（要存 emoji 与中文标点）。

/*
 Navicat Premium Dump SQL

 Source Server         : 本地Mysql
 Source Server Type    : MySQL
 Source Server Version : 80043 (8.0.43)
 Source Host           : localhost:3306
 Source Schema         : test

 Target Server Type    : MySQL
 Target Server Version : 80043 (8.0.43)
 File Encoding         : 65001

 Date: 04/05/2026 13:41:21
*/

SET NAMES utf8mb4;                                 -- 建表前后都按 utf8mb4 通信，避免中文/emoji 在建表阶段就被截断
SET FOREIGN_KEY_CHECKS = 0;                        -- 先关外键检查：DROP 顺序不必照顾依赖（虽然本脚本没有物理外键，导出习惯保留）

-- ----------------------------
-- Table structure for db_account
-- ----------------------------
DROP TABLE IF EXISTS `db_account`;                 -- 账号主表，重建会丢用户：只在空库执行
CREATE TABLE `db_account`  (
  `id` int NOT NULL AUTO_INCREMENT,                                                    -- 自增主键，全库其它表的 uid 都指向它
  `username` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL, -- 登录名；允许 NULL 是历史遗留，业务上必须有值（注册时校验）
  `password` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL, -- BCrypt 密文（$2a$10$ 开头，60 字符），绝不存明文
  `email` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,    -- 邮箱，兼作登录名与找回密码的收件地址
  `role` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,     -- 角色字符串：user / admin；JwtAuthorizeFilter 每个请求都用它重建权限，所以它就是权限的唯一真源
  `mute` tinyint(1) NOT NULL DEFAULT 0,                                                -- 1 = 禁言：能登录能浏览，写操作（发帖/评论/改帖）被拒
  `banned` tinyint(1) NOT NULL DEFAULT 0,                                              -- 1 = 封禁：登录直接 403，已登录的旧 token 下一个请求就被拦
  `avatar` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,   -- 头像在 MinIO 的相对路径（/avatar/xxx），为 NULL 时前端用默认头像
  `register_time` datetime NULL DEFAULT NULL,                                          -- 注册时间，个人主页展示
  PRIMARY KEY (`id`) USING BTREE                                                       -- 单列主键，只按 id 取，不需要联合索引
) ENGINE = InnoDB AUTO_INCREMENT = 4 CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = Dynamic; -- AUTO_INCREMENT=4 是导出时的水位，导数据后会接着涨，不用改

-- ----------------------------
-- Table structure for db_account_details
-- ----------------------------
DROP TABLE IF EXISTS `db_account_details`;
CREATE TABLE `db_account_details`  (
  `id` int NOT NULL,                                                                   -- 主键 = db_account.id，一对一关系，**不是自增**：插入时要显式带上账号 id
  `gender` tinyint NULL DEFAULT NULL,                                                  -- 性别：0 未知 / 1 男 / 2 女，用 tinyint 而不是字符串省空间
  `phone` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,   -- 手机号，可为空；展示时受 db_account_privacy.phone 控制
  `qq` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,      -- QQ 号，同上受隐私开关控制
  `wx` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,      -- 微信号，同上
  `desc` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,    -- 个人简介；desc 是 MySQL 保留字，必须保留反引号，否则语法错误
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for db_account_privacy
-- ----------------------------
DROP TABLE IF EXISTS `db_account_privacy`;
CREATE TABLE `db_account_privacy`  (
  `id` int NOT NULL,                                                                   -- 主键 = db_account.id，与资料表一样是一对一、非自增
  `phone` tinyint NULL DEFAULT NULL,                                                   -- 1 = 公开，0 或 NULL = 隐藏；NULL 兼容老数据（按隐藏处理）
  `email` tinyint NULL DEFAULT NULL,                                                   -- 邮箱是否公开；详情页对非本人统一显示「已隐藏或未填写」
  `wx` tinyint NULL DEFAULT NULL,                                                      -- 微信是否公开
  `qq` tinyint NULL DEFAULT NULL,                                                      -- QQ 是否公开
  `gender` tinyint NULL DEFAULT NULL,                                                  -- 性别是否公开
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for db_image_store
-- ----------------------------
DROP TABLE IF EXISTS `db_image_store`;
CREATE TABLE `db_image_store`  (
  `uid` int NULL DEFAULT NULL,                                                         -- 上传者 id，用于追责与「只删自己的图」判断
  `name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,    -- MinIO 对象名（/cache/yyyyMMdd/uuid.png 形式）
  `time` datetime NULL DEFAULT NULL                                                    -- 上传时间，按它清历史图片
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = Dynamic; -- 注意：没有主键，纯记录表；同 uid 可重复，不做去重

-- ----------------------------
-- Table structure for db_notification
-- ----------------------------
DROP TABLE IF EXISTS `db_notification`;
CREATE TABLE `db_notification`  (
  `id` int NOT NULL AUTO_INCREMENT,                                                    -- 自增主键，「已读」按它定位单条
  `uid` int NULL DEFAULT NULL,                                                         -- 收件人 id；评论/回复/点赞/收藏都写给对方，不给自己发
  `title` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,  -- 通知标题（如「有人回复了你的帖子」）
  `content` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL, -- 通知正文摘要，长文本会被截断，点进去看详情
  `type` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,    -- 类型：comment / reply / like / collect / system，前端据此选图标与跳转
  `url` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,     -- 点击跳转的目标路由（如 /index/topic/12）
  `time` datetime NULL DEFAULT NULL,                                                   -- 产生时间，消息列表按它倒序
  `is_read` tinyint NOT NULL DEFAULT 0,                                                -- 0 未读 / 1 已读；字段名必须映射成实体 isRead，叫 read 会撞 MySQL 保留字导致列表 500
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB AUTO_INCREMENT = 3 CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = Dynamic; -- 未读计数用 count(is_read=0) 现算，没有另建索引

-- ----------------------------
-- Table structure for db_topic
-- ----------------------------
DROP TABLE IF EXISTS `db_topic`;
CREATE TABLE `db_topic`  (
  `id` int NOT NULL AUTO_INCREMENT,                                                    -- 自增主键，评论/点赞/收藏的 tid 都指向它
  `title` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,  -- 标题，列表卡片与搜索都用它
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL,                      -- 正文 HTML（Quill 产出，入库前经 ContentSanitizer 白名单过滤）
  `extra` json NULL,                                                                    -- 分类扩展字段：只存 EXTRA_KEYS 白名单内的键（失物招领/校园活动的 item、place、时间、联系方式等），不为每个分类加列
  `uid` int NULL DEFAULT NULL,                                                         -- 作者 id；匿名帖在返回时置 null，但库里**必须保留真实 uid**，否则作者无法再编辑/删除
  `type` int NULL DEFAULT NULL,                                                        -- 分类 id，指向 db_topic_type.id
  `time` datetime NULL DEFAULT NULL,                                                   -- 发布时间，列表默认排序依据
  `top` tinyint NULL DEFAULT 0,                                                         -- 1 = 置顶；置顶帖单独有 /api/forum/top 接口
  `locked` tinyint(1) NOT NULL DEFAULT 0,                                              -- 1 = 锁定：禁止评论与编辑（作者也不行），管理员可解锁
  `invisible` tinyint(1) NOT NULL DEFAULT 0,                                           -- 1 = 屏蔽：普通列表/收藏/置顶都过滤，非作者看详情返回「帖子不存在」
  PRIMARY KEY (`id`) USING BTREE,
  INDEX `idx_topic_type`(`type` ASC) USING BTREE                                        -- 分类筛选与「本分类第几页」都走它
) ENGINE = InnoDB AUTO_INCREMENT = 20 CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = Dynamic; -- 列表按 time 倒序没建索引：数据量小（演示级），避免过度设计

-- ----------------------------
-- Table structure for db_topic_comment
-- ----------------------------
DROP TABLE IF EXISTS `db_topic_comment`;
CREATE TABLE `db_topic_comment`  (
  `id` int NOT NULL AUTO_INCREMENT,                                                    -- 自增主键，也是树节点标识（顶层评论的 root_id = 自己 id）
  `uid` int NULL DEFAULT NULL,                                                         -- 评论者 id；匿名帖里「楼主评论」对别人显示匿名，库里仍存真实 uid
  `tid` int NULL DEFAULT NULL,                                                         -- 所属帖子 id，指 db_topic.id
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL,                      -- 评论正文 HTML（服务端 sanitize）；旧数据可能是 Quill Delta JSON，读取时由 normalizeContent 转换
  `time` datetime NULL DEFAULT NULL,                                                   -- 发表时间，同层按正序排（盖楼顺序）
  `quote` int NULL DEFAULT NULL,                                                       -- 直接父评论 id，NULL 表示顶层；jwt-1.0 老数据用 -1 表示顶层，由 p4 脚本统一改成 NULL
  `root_id` int NULL DEFAULT NULL,                                                     -- 顶层评论 id；回复继承父的 root_id，于是「按顶层分页后一次取回全部后代」只要一个 IN 查询
  PRIMARY KEY (`id`) USING BTREE,
  INDEX `idx_comment_tid_root`(`tid`, `root_id`) USING BTREE,                           -- 核心查询：where tid=? and root_id in (...) 建树，这条索引直接覆盖
  INDEX `idx_comment_quote`(`quote`) USING BTREE                                        -- 删父评论要按 quote 找出子树，以及统计某条评论的回复数
) ENGINE = InnoDB AUTO_INCREMENT = 25 CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for db_topic_interact_collect
-- ----------------------------
DROP TABLE IF EXISTS `db_topic_interact_collect`;
CREATE TABLE `db_topic_interact_collect`  (
  `tid` int NULL DEFAULT NULL,                                                         -- 被收藏的帖子 id
  `uid` int NULL DEFAULT NULL,                                                         -- 收藏人 id
  `time` datetime NULL DEFAULT NULL,                                                   -- 收藏时间；「我的收藏」按它倒序
  UNIQUE INDEX `tid_uid_collect`(`tid` ASC, `uid` ASC) USING BTREE                      -- (tid,uid) 唯一 = 数据库层防重复收藏，业务层不必先查再插，并发也安全
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = Dynamic; -- 中间表没有自增主键，靠唯一索引做聚簇，删帖时按 tid 批量清

-- ----------------------------
-- Table structure for db_topic_interact_like
-- ----------------------------
DROP TABLE IF EXISTS `db_topic_interact_like`;
CREATE TABLE `db_topic_interact_like`  (
  `tid` int NULL DEFAULT NULL,                                                         -- 被点赞的帖子 id
  `uid` int NULL DEFAULT NULL,                                                         -- 点赞人 id
  `time` datetime NULL DEFAULT NULL,                                                   -- 点赞时间，用于「最近点赞」与通知排序
  UNIQUE INDEX `tid_uid_like`(`tid` ASC, `uid` ASC) USING BTREE                         -- 同样用唯一索引代替主键：重复点赞会被 INSERT 直接拒掉
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = Dynamic; -- 与收藏表结构完全对称，只是语义不同（点赞会发通知）

-- ----------------------------
-- Table structure for db_topic_type
-- ----------------------------
DROP TABLE IF EXISTS `db_topic_type`;
CREATE TABLE `db_topic_type`  (
  `id` int NOT NULL AUTO_INCREMENT,                                                    -- 自增主键，db_topic.type 指向它
  `code` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,     -- 英文代号（chat/lost/activity…），前端路由与接口的 typeCode 用它；创建后不可改
  `anonymous` tinyint(1) NOT NULL DEFAULT 0,                                           -- 1 = 该分类下发的帖子匿名（表白墙）：列表里 uid 置空，详情只对非作者隐藏
  `name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,    -- 分类名，前端标签与发帖下拉框显示
  `desc` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,    -- 分类说明，分类页顶部的提示文案；保留字，反引号不能去
  `color` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL,   -- 标签色（#409eff 这类），TopicTag 组件统一从这里取
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE INDEX `uk_topic_type_code`(`code` ASC) USING BTREE                             -- code 唯一：接口按 code 反查分类 id 时必须只有一条
) ENGINE = InnoDB AUTO_INCREMENT = 13 CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = Dynamic;

-- ----------------------------
-- 分类种子数据（新库必须有分类，否则发帖时选不到类型）
-- ----------------------------
INSERT INTO `db_topic_type` (`id`, `code`, `anonymous`, `name`, `desc`, `color`) VALUES
(1, 'chat', 0, '日常闲聊', '在这里分享你的各种日常', '#1E90FF'),                       -- 最早的默认分类，老帖基本都在它下面
(2, 'friend', 0, '真诚交友', '在校园里寻找与自己志同道合的朋友', '#CE1EFF'),          -- 交友
(3, 'feedback', 0, '问题反馈', '反馈你在校园里遇到的问题', '#E07373'),                -- 反馈，管理端会重点看
(4, 'love', 0, '恋爱官宣', '向大家展示你的恋爱成果', '#E0CE73'),                      -- 情感
(5, 'pitfall', 0, '踩坑记录', '将你遇到的坑分享给大家，防止其他人再次入坑', '#3BB62A'), -- 技术踩坑
(6, 'daily', 0, '日常', '分享日常生活', '#409eff'),                                   -- 与 chat 语义重叠，历史遗留，保留以免老帖的 type 失效
(7, 'study', 0, '学习', '学习交流讨论', '#67c23a'),                                   -- 学习
(8, 'activity', 0, '校园活动', '社团、讲座、比赛等校园活动信息', '#e6a23c'),          -- 校园活动：extra 里的 startAt/endAt/place/organizer 只在分类用它时才生效
(9, 'qa', 0, '问答', '问题求助解答', '#f56c6c'),                                      -- 问答
(10, 'other', 0, '其他', '其他话题讨论', '#909399'),                                  -- 兜底分类
(11, 'lost', 0, '失物招领', '丢了或捡到东西都可以发，找到后可标记「已找回」', '#e6a23c'), -- 失物招领：extra 存 item/place/happenedAt/contact/status，作者可改 status=resolved
(12, 'confession', 1, '表白墙', '匿名表达心意，作者对其他人不可见', '#f56c6c');        -- 唯一 anonymous=1 的分类；最后写，便于对照上面「匿名由分类开关控制」的说明

-- ----------------------------
-- 校园服务：通知 / 我的课程表 / 在线图书馆
-- ----------------------------
CREATE TABLE IF NOT EXISTS `db_notice` (                                            -- 教务通知（扩展模块，学校无接口，管理员在 /admin/campus 维护）
  `id` int NOT NULL AUTO_INCREMENT,                                                    -- 自增主键
  `title` varchar(120) NOT NULL,                                                        -- 通知标题
  `category` varchar(20) NOT NULL DEFAULT '教务',                                       -- 分类：教务/选课/考试/其他，前端 chips 筛选用
  `content` text NOT NULL,                                                              -- 正文 HTML，入库前经 ContentSanitizer 过滤，前端 v-html 渲染
  `top` tinyint(1) NOT NULL DEFAULT 0,                                                  -- 1 = 置顶，列表先按 top 倒序再按 publish_time 倒序
  `publisher` varchar(50) NOT NULL DEFAULT '教务处',                                     -- 发布单位，纯展示
  `publish_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,                           -- 发布时间，排序依据
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, -- 最后更新时间，自动维护
  PRIMARY KEY (`id`),
  KEY `idx_notice_list` (`top`, `publish_time`),                                         -- 列表主查询的排序组合，走这条索引避免 filesort
  KEY `idx_notice_category` (`category`)                                                 -- 按分类筛选
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `db_course` (                                            -- 个人课程表（每人只能看改自己的 uid）
  `id` int NOT NULL AUTO_INCREMENT,                                                    -- 自增主键，编辑/删除按它定位（还要再校验 uid 归属）
  `uid` int NOT NULL,                                                                   -- 所属用户 id，所有读写都必须带上它做归属判断
  `name` varchar(80) NOT NULL,                                                          -- 课程名
  `teacher` varchar(50) DEFAULT NULL,                                                   -- 任课老师，可为空
  `location` varchar(80) DEFAULT NULL,                                                  -- 上课地点，可为空
  `weekday` tinyint NOT NULL,                                                            -- 星期几 1~7，周视图用它定位列
  `start_section` tinyint NOT NULL,                                                      -- 起始节次（1 起）
  `end_section` tinyint NOT NULL,                                                        -- 结束节次，必须 >= start_section，由 Service 校验
  `weeks` varchar(40) DEFAULT NULL,                                                      -- 周次字符串（1-16周 / 1-8周），不拆表是刻意的简化
  `color` varchar(20) DEFAULT '#409EFF',                                                 -- 卡片颜色，前端直接用作背景
  `note` varchar(200) DEFAULT NULL,                                                      -- 备注（实验课时间、需带教材等）
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,                              -- 创建时间
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,   -- 修改时间，自动维护
  PRIMARY KEY (`id`),
  KEY `idx_course_uid` (`uid`),                                                          -- 「我的课表」where uid=?，最高频
  KEY `idx_course_weekday` (`weekday`)                                                   -- 管理端按星期查看/排序
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `db_library_resource` (                                  -- 图书馆资源（只做书目展示 + 站内阅读，没有借阅/库存）
  `id` int NOT NULL AUTO_INCREMENT,                                                    -- 自增主键，db_library_progress.rid 指向它
  `title` varchar(120) NOT NULL,                                                        -- 书名/资源名
  `author` varchar(80) DEFAULT NULL,                                                     -- 作者/机构，可为空
  `category` varchar(20) NOT NULL DEFAULT '其他',                                         -- 分类：专业/文学/考试/其他
  `cover` varchar(255) DEFAULT NULL,                                                     -- 封面 MinIO 路径，为空则前端显示占位
  `description` text,                                                                    -- 简介，长文本
  `url` varchar(500) DEFAULT NULL,                                                       -- 站外链接，Service 校验必须 http/https，防 javascript: 伪协议
  `file_url` varchar(255) DEFAULT NULL,                                                  -- 站内阅读文件的 MinIO 路径（p6 追加），NULL 表示只支持外链
  `file_size` bigint DEFAULT NULL,                                                       -- 文件字节数，详情页显示体积
  `file_type` varchar(16) DEFAULT NULL,                                                  -- pdf / epub，前端据此选渲染器
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,                              -- 创建时间
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,   -- 修改时间
  PRIMARY KEY (`id`),
  KEY `idx_library_category` (`category`)                                                -- 分类筛选与分页
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;                     -- 建表时已直接包含 p6 追加的三列，新库不必再跑 p6

CREATE TABLE IF NOT EXISTS `db_library_progress` (                                  -- 在线阅读进度（p6 新建，每用户每本书一行）
  `id` int NOT NULL AUTO_INCREMENT,                                                    -- 自增主键，业务上靠 (uid,rid) 定位
  `uid` int NOT NULL,                                                                   -- 用户 id
  `rid` int NOT NULL,                                                                   -- 资源 id，指 db_library_resource.id
  `page` int NOT NULL DEFAULT 1,                                                         -- 当前页（PDF 页码 / EPUB locations 位置序号）
  `total_pages` int NOT NULL DEFAULT 0,                                                  -- 总页数/总位置数；EPUB 要等 locations 生成后才有值，故默认 0
  `percent` int NOT NULL DEFAULT 0,                                                      -- 进度百分比，服务端算好存库，避免前端算法不一致
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,   -- 「继续阅读」按它倒序取最近一本
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_library_progress_uid_rid` (`uid`, `rid`),                               -- 唯一键是 INSERT ... ON DUPLICATE KEY UPDATE 生效的前提
  KEY `idx_library_progress_recent` (`uid`, `update_time`)                               -- where uid=? order by update_time desc limit 1
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 论坛公告：单行配置，id 固定 1，由后台「论坛公告」区域维护
CREATE TABLE IF NOT EXISTS `db_forum_announcement` (                                -- 单行配置表：id 用 DEFAULT 1 而非自增，结构上就排除了多行可能
  `id` int NOT NULL DEFAULT 1,                                                          -- 固定 1，主键保证唯一
  `title` varchar(50) NOT NULL DEFAULT '论坛公告',                                       -- 卡片标题，与前端表单同长度上限
  `content` mediumtext,                                                                  -- 正文 HTML；用 mediumtext 是因为富文本带样式容易超 64KB
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,   -- 后台显示「上次更新时间」
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO `db_forum_announcement` (`id`, `title`, `content`, `update_time`)        -- 种子公告：开箱就有一份像样的内容，演示时不至于卡片空白
VALUES (1, '论坛公告', '<p>亲爱的同学们：</p><p>为营造健康、文明、和谐的校园网络环境，保障论坛交流质量，现就校园论坛发帖规范及相关注意事项公告如下：</p><p><strong>内容要求</strong></p><p>发帖内容需积极向上，与校园生活、学习、活动等相关，禁止发布广告、虚假信息、人身攻击或违反法律法规的内容。</p><p>鼓励分享学习经验、活动资讯、校园趣事等正能量内容。</p><p><strong>文明交流</strong></p><p>讨论时请保持理性，尊重他人观点，禁止恶意引战、谩骂或使用不文明语言。</p><p>如遇争议，可联系版主或管理员协调处理。</p><p>2025年8月9日</p>', '2025-08-09 12:00:00') -- 时间写死本地时间：容器 NOW() 是 UTC，直接用会比本地早 8 小时
ON DUPLICATE KEY UPDATE `id` = `id`;                                                -- 已存在则原地不动，重跑脚本不会覆盖管理员改过的公告

SET FOREIGN_KEY_CHECKS = 1;                        -- 恢复外键检查，避免本会话后续操作在危险状态下继续
