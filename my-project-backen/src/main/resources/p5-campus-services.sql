-- p5：校园服务（教务通知 / 我的课程表 / 在线图书馆）
-- 只执行一次。三个模块的数据都由管理员在后台维护，不依赖学校接口。
--
-- 定位：这是毕业设计的「扩展模块」，与前台的论坛主体解耦，接口都在 /api/campus/** 下。
-- 学校没有开放教务/图书馆数据接口，所以三张表的数据全部由管理员在 /admin/campus 手工维护，
-- 论文里必须写清「非实时对接」，不要包装成学校系统的真实对接。
-- 三个模块的边界：
--   教务通知 db_notice      —— 只读列表 + 详情（正文是 sanitize 过的 HTML，前端 v-html 渲染）
--   我的课程表 db_course    —— 个人数据，用户只能增删改查自己 uid 名下的行，管理员只读 + 删除
--   在线图书馆 db_library_resource —— 只做书目展示与站内阅读，不做借阅/库存/借还
-- 坑：三张表都是 CREATE TABLE IF NOT EXISTS + 无条件 INSERT，重复执行会插入重复演示数据，
-- 所以只能执行一次（当前库已执行）。

-- 表一：教务通知（对应实体 Notice，接口 /api/campus/notices）
CREATE TABLE IF NOT EXISTS db_notice (
  id int NOT NULL AUTO_INCREMENT,                                  -- 自增主键，详情页按它取
  title varchar(120) NOT NULL,                                     -- 通知标题，列表里单行省略展示
  category varchar(20) NOT NULL DEFAULT '教务',                    -- 分类（教务/选课/考试/其他），前端按它做筛选 chips
  content text NOT NULL,                                           -- 正文 HTML，入库前经 ContentSanitizer 白名单过滤，防 XSS
  top tinyint(1) NOT NULL DEFAULT 0,                               -- 1 = 置顶，列表排序先按它倒序再按发布时间倒序
  publisher varchar(50) NOT NULL DEFAULT '教务处',                 -- 发布单位，纯展示字段
  publish_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,        -- 发布时间，列表排序依据；默认值省去插入时手写
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, -- 后台改完自动刷新，便于显示「最后更新」
  PRIMARY KEY (id),                                                -- 单列主键
  KEY idx_notice_list (top, publish_time),                          -- 列表主查询 where 排序就是 (top desc, publish_time desc)，走这条
  KEY idx_notice_category (category)                                -- 按分类筛选
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci; -- 统一 utf8mb4，正文里有中文标点与 emoji

-- 表二：个人课程表（对应实体 Course，接口 /api/campus/courses）
CREATE TABLE IF NOT EXISTS db_course (
  id int NOT NULL AUTO_INCREMENT,                                  -- 自增主键，编辑/删除按它定位
  uid int NOT NULL,                                                -- 所属用户 id；所有读写都必须带上它做归属校验，否则会改到别人的课表
  name varchar(80) NOT NULL,                                       -- 课程名，周视图格子里的主文字
  teacher varchar(50) DEFAULT NULL,                                -- 任课老师，可为空（不知道也能先占位）
  location varchar(80) DEFAULT NULL,                               -- 上课地点，可为空
  weekday tinyint NOT NULL,                                        -- 星期几，1=周一 … 7=周日；周视图用它定位列
  start_section tinyint NOT NULL,                                  -- 起始节次（1 起），与 end_section 一起算出跨几格
  end_section tinyint NOT NULL,                                    -- 结束节次，必须 >= start_section，由 Service 校验
  weeks varchar(40) DEFAULT NULL,                                  -- 周次范围，存字符串如 1-16周（可能是 1-8周、单周），不拆表是为了简单
  color varchar(20) DEFAULT '#409EFF',                             -- 课程卡片颜色，前端直接拿来当背景色
  note varchar(200) DEFAULT NULL,                                  -- 备注（带教材、实验课在晚上等）
  create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,         -- 创建时间，纯记录
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, -- 修改时间，自动维护
  PRIMARY KEY (id),                                                -- 单列主键
  KEY idx_course_uid (uid),                                        -- 「我的课表」where uid=?，最常用
  KEY idx_course_weekday (weekday)                                  -- 管理端按星期统计/排序时用
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci; -- 与通知表一致

-- 表三：图书馆资源（对应实体 LibraryResource，接口 /api/campus/library）
-- 注意：这里只建 p5 时期的列，file_url/file_size/file_type 由 p6 追加（站内阅读用）
CREATE TABLE IF NOT EXISTS db_library_resource (
  id int NOT NULL AUTO_INCREMENT,                                  -- 自增主键，阅读进度表 db_library_progress.rid 指向它
  title varchar(120) NOT NULL,                                     -- 书名/资源名
  author varchar(80) DEFAULT NULL,                                 -- 作者/机构，可为空
  category varchar(20) NOT NULL DEFAULT '其他',                    -- 分类（专业/文学/考试/其他），前端筛选用
  cover varchar(255) DEFAULT NULL,                                 -- 封面图相对路径（MinIO /cache/...），可为空则前端显示占位
  description text,                                                -- 简介，长文本不限长度
  url varchar(500) DEFAULT NULL,                                   -- 站外链接，Service 会校验必须是 http/https，防止 javascript: 伪协议
  create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,         -- 创建时间
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, -- 修改时间
  PRIMARY KEY (id),                                                -- 单列主键
  KEY idx_library_category (category)                               -- 按分类筛选与列表分页
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci; -- 与另两张表保持一致

-- 演示通知：6 条，category 覆盖 选课/考试/其他/教务，前两条 top=1（列表最前面）
-- publish_time 写死具体时间而不是用 NOW()，保证任何机器导入后排序都一样，便于截图和答辩演示
INSERT INTO db_notice (title, category, content, top, publisher, publish_time) VALUES
('关于2026-2027学年第一学期选课的通知', '选课', '<p>本学期选课将于 <strong>10月20日 9:00</strong> 开放，请同学们登录教务系统完成选课。</p><p>注意事项：</p><ul><li>先修课程未通过的同学不能选后续课程；</li><li>选课结束后不再受理补选；</li><li>如有问题请联系学院教务办。</li></ul>', 1, '教务处', '2026-10-15 09:00:00'), -- 置顶①：含 ul/li/strong，用来演示正文富文本渲染
('期中考试安排及考场纪律提醒', '考试', '<p>本学期期中考试安排在 <strong>11月2日-11月6日</strong>，具体场次请查看附件或教务系统。</p><p>请携带学生证、身份证提前 15 分钟入场，严禁携带手机等电子设备。</p>', 1, '教务处', '2026-10-12 14:30:00'), -- 置顶②：两条置顶之间按发布时间倒序
('图书馆开放时间调整通知', '其他', '<p>因设备维护，图书馆三楼自习区将于本周六（10月18日）8:00-12:00 暂停开放，其他区域正常开放。</p>', 0, '图书馆', '2026-10-11 10:00:00'), -- 非置顶：发布单位是图书馆，用来演示 publisher 字段不是固定值
('关于开展学籍信息核对的通知', '教务', '<p>请全体在校生登录教务系统核对本人学籍信息，重点核对姓名、学号、专业、班级。</p><p>如有错误，请于10月25日前到学院教务办登记修改。</p>', 0, '教务处', '2026-10-09 08:30:00'), -- 非置顶：category=教务 的代表数据
('创新创业大赛校内选拔报名开始', '其他', '<p>2026年大学生创新创业大赛校内选拔开始报名，截止时间10月30日。</p><p>团队负责人请将项目计划书发送至创新创业学院邮箱。</p>', 0, '创新创业学院', '2026-10-08 16:00:00'), -- 非置顶：发布单位是学院，演示跨部门通知
('国庆假期返校安全提示', '教务', '<p>请同学们合理安排返校时间，注意交通安全；返校后及时向辅导员报备。</p>', 0, '学生处', '2026-10-06 18:00:00'); -- 非置顶：时间最早，排在最后，用来验证分页顺序

-- 演示书目 / 资源：10 条，覆盖 专业/文学/考试/其他 四个分类
-- 这一批只有站外 url（外链模式），站内阅读的 file_url 由 p6 追加列后由管理员上传产生
INSERT INTO db_library_resource (title, author, category, description, url) VALUES
('Java核心技术 卷I', '凯·S.霍斯特曼', '专业', 'Java 基础语法、集合、并发与常用类库，适合作为 Java 入门到进阶的参考书。', 'https://book.douban.com/'), -- 专业类，正好对应本项目技术栈
('深入理解计算机系统', 'Randal E. Bryant', '专业', '从程序员视角理解计算机系统，涵盖数据表示、汇编、存储器层次与链接。', 'https://book.douban.com/'), -- 专业类
('算法导论', 'Thomas H. Cormen', '专业', '算法设计与分析的经典教材，适合系统学习数据结构与算法。', 'https://book.douban.com/'), -- 专业类
('活着', '余华', '文学', '一个人和他命运之间的友情，讲述普通人在时代中的坚韧。', 'https://book.douban.com/'), -- 文学类（这本书后来被换成站内 EPUB 做阅读演示）
('百年孤独', '加西亚·马尔克斯', '文学', '魔幻现实主义代表作，布恩迪亚家族七代人的传奇故事。', 'https://book.douban.com/'), -- 文学类（同上，站内阅读演示用书）
('人类简史', '尤瓦尔·赫拉利', '其他', '从认知革命到科学革命，重新理解人类的过去与未来。', 'https://book.douban.com/'), -- 其他类
('大学英语四级真题详解', '星火英语', '考试', '历年四级真题与解析，适合考前集中训练。', 'https://www.icourse163.org/'), -- 考试类：外链指向慕课平台
('考研数学基础过关660题', '李永乐', '考试', '考研数学基础阶段习题集，覆盖高数、线代与概率。', 'https://www.icourse163.org/'), -- 考试类
('中国大学MOOC', '高等教育出版社', '其他', '国内高校优质在线课程平台，可按学校或专业检索课程。', 'https://www.icourse163.org/'), -- 其他类：资源不一定是书，也可以是站点
('超星数字图书馆', '超星', '其他', '电子图书与学术资源检索平台，校内访问效果更佳。', 'https://www.chaoxing.com/'); -- 其他类：与成绩服务同一个数据来源方，演示时可一并讲

-- 演示课表（uid 1=Admin，uid 2=user；密码/账号不变，仅预置课程）
-- 之所以固定 uid 1/2：默认演示账号就是这两个，导入后登录即可看到周视图有内容，不用先手工加课
INSERT INTO db_course (uid, name, teacher, location, weekday, start_section, end_section, weeks, color, note) VALUES
(2, '高等数学A', '张老师', '教1-101', 1, 1, 2, '1-16周', '#409EFF', '带教材和习题册'), -- user 的周一 1-2 节
(2, '大学英语II', '李老师', '外语楼203', 2, 3, 4, '1-16周', '#67C23A', ''), -- user 的周二 3-4 节；note 用空串而不是 NULL，验证前端空备注不渲染
(2, '数据结构', '王老师', '计算机楼305', 3, 5, 6, '1-16周', '#E6A23C', '实验课在周四晚上'), -- user 的周三 5-6 节
(2, '体育II', '赵老师', '田径场', 5, 7, 8, '1-16周', '#F56C6C', '穿运动鞋'), -- user 的周五 7-8 节；跨到 7-8 节用来验证格子高度
(1, '计算机网络', '刘老师', '计算机楼201', 1, 3, 4, '1-16周', '#909399', ''), -- Admin 的周一 3-4 节
(1, '操作系统', '陈老师', '计算机楼302', 3, 1, 2, '1-16周', '#9B59B6', ''), -- Admin 的周三 1-2 节
(1, '形势与政策', '孙老师', '教2-201', 4, 9, 10, '1-8周', '#1ABC9C', ''); -- Admin 的周四 9-10 节；weeks 只有 8 周，用来演示非整学期课程
