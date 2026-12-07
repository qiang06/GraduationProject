# 校园论坛 · Campus Forum

基于 **Spring Boot 3 + Vue 3** 的校园论坛系统。除了论坛本体（JWT 登录、发帖、多级评论、点赞收藏、消息通知、管理后台），
还带一组复用同一内容模型的扩展模块：**失物招领 / 校园活动 / 表白墙**、**教务通知 / 我的课程表 / 在线图书馆（PDF · EPUB 站内阅读）**，
以及一个独立部署的 **超星成绩查询服务**。

> 毕业设计作品 · 独立完成 · 姓名 / 学号 / 专业 / 指导教师均已脱敏，不进公开仓库
>
> 仓库包含三个可独立启动的部分：论坛后端 `:8080`、论坛前端 `:5173`、成绩查询服务 `:8000`。

[功能一览](#功能一览) · [界面预览](#界面预览) · [技术栈](#技术栈) · [快速开始](#快速开始) · [配置项](#配置项) · [设计要点](#设计要点) · [已知边界](#已知边界) · [测试与验证](#测试与验证)

---

## 功能一览

| 模块 | 能力 |
|---|---|
| 账号体系 | 注册（邮箱验证码）、登录（用户名或邮箱）、找回密码、改密、头像；资料字段含性别/手机/QQ/微信/简介 |
| 隐私控制 | 邮箱、手机、QQ、微信等字段可逐项隐藏，服务端按开关过滤后返回 `null`，前端统一显示「已隐藏或未填写」 |
| 论坛 | 分类筛选 chips、无限滚动列表、标题搜索、富文本发帖（Quill 2 + 图片上传）、编辑、删除、置顶、详情 |
| 评论 | 富文本评论、多级回复（最多 10 层、视觉缩进 3 层）、顶层分页、父评论删除整棵子树、旧数据（Delta / 纯文本）兼容 |
| 互动 | 点赞、收藏（`(tid, uid)` 唯一）、计数与状态回显、我的收藏 |
| 通知 | 评论/回复/点赞/收藏/系统通知，未读数与全部已读 |
| 分类模块 | 失物招领（结构化字段 + 已找回状态）、校园活动（起止时间/地点/主办方）、表白墙（匿名发布，楼主评论同样匿名） |
| 校园服务 | 教务通知（分类/搜索/置顶/详情）、我的课程表（周视图网格 + 个人增删改查）、在线图书馆（书目/搜索/详情/外链 + PDF & EPUB 站内阅读 + 阅读进度续读） |
| 管理后台 | `/admin`：帖子置顶/锁定/屏蔽/删除/改分类、分类 CRUD、用户禁言/封禁/改密、论坛公告（单行配置，富文本）、校园服务三张表维护、电子书上传（PDF/EPUB 校验） |
| 成绩查询 | 独立 FastAPI 服务：学号密码 + 滑块识别登录超星，学期列表懒加载、结果缓存、快照兜底、学分加权平均绩点自算 |
| 基础设施 | JWT（HMAC256，7 天）、Redis 双层限流与缓存、RabbitMQ 异步发信、MinIO 图片/文件存储、Swagger 接口文档 |

**规模**：后端 72 个接口、15 张业务表；前端 20 余个页面（含 4 个管理端页面与独立全屏阅读器）；`mvn test` 44 个单元测试全绿。

## 界面预览

帖子广场：分类筛选 chips、置顶区、论坛公告与天气卡片（右侧栏），列表为无限滚动。

![帖子广场](docs/screenshots/01-plaza.png)

帖子详情：左侧作者面板（联系方式按隐私开关过滤）、右侧多级评论树、吸顶返回条。

![帖子详情](docs/screenshots/02-topic.png)

在线图书馆：编号索引式书目列表，支持「继续阅读」。

![在线图书馆](docs/screenshots/03-library.png)

站内阅读器（`/read/:id`，独立全屏路由）：PDF.js 渲染，页码跳转、缩放、书签大纲、进度自动保存。

![阅读器](docs/screenshots/04-reader.png)

管理后台：论坛公告富文本编辑 + 帖子管理（置顶/锁定/屏蔽/删除/改分类）。

![管理后台](docs/screenshots/05-admin.png)

成绩查询：独立的登录态（`X-Grade-Session`），与论坛 JWT 完全解耦。

![成绩查询](docs/screenshots/06-grade.png)

> 截图中账号为演示数据，联系方式已打码。

## 技术栈

| 层 | 选型 |
|---|---|
| 后端 | Java 17 · Spring Boot 3.5 · Spring Security · Spring Web · MyBatis-Plus 3.5 · MySQL 8 |
| 鉴权 | JWT（java-jwt / HMAC256）· Redis 黑名单 · 数据库实时重建权限 |
| 中间件 | Redis（限流 / 缓存 / 验证码 / 登出黑名单）· RabbitMQ（异步邮件）· MinIO（图片与电子书） |
| 内容处理 | jsoup 白名单过滤 · 自研敏感词过滤（归一化 + Trie）· EPUB 严格 XML 良构性校验 |
| 文档 | springdoc-openapi 2.8.9（Swagger UI） |
| 前端 | Vue 3（`<script setup>`）· Vite 6 · Vue Router 4 · Element Plus（zh-cn）· Pinia · Axios · Quill 2 · PDF.js · epub.js |
| 成绩服务 | Python 3.12 · FastAPI · requests · ddddocr（滑块识别）· onnxruntime |

## 目录结构

```
my-project/
├── my-project-backen/       Spring Boot 3 后端（Maven 工程，:8080）
│   └── src/main/resources/   test.sql（全量建表）+ p1~p7 增量脚本 + sensitive-words.txt
├── my-project-fronted/      Vue 3 + Vite 前端（:5173）
├── grade-service/           FastAPI 成绩查询服务（:8000，自带 .venv）
├── docs/                    接口测试报告、演示脚本/视频说明、界面改版记录、README 截图
├── scripts/                 demo-env.sh（演示环境）、selfcheck.sh（本地自检）
├── docker-compose.yml       可移植基础设施（MySQL / Redis / RabbitMQ / MinIO）
├── .env.example             环境变量样例（真实值不进仓库）
├── AGENTS.md                本机运行与维护说明（坑位清单最全，排障先看这里）
└── CLAUDE.md                指向 AGENTS.md 的最短索引
```

## 快速开始

### 1. 基础设施

```bash
# 四个依赖服务（端口与下面的配置一致）
docker compose up -d mysql redis rabbitmq minio
```

| 服务 | 端口 | 默认账号 |
|---|---|---|
| MySQL 8 | 3306 | `root / root`，库名 `test` |
| Redis | 6385 | 无密码 |
| RabbitMQ | 5672 / 15672（控制台） | `admin / admin123` |
| MinIO | 9000 / 9001（控制台） | `minio / password`，bucket `study`、`avatar` |

> 复用已有的 MySQL 数据目录时，容器必须带 `--lower_case_table_names=2`（数据字典要求，否则启动即 `MY-011087`）；
> 全新 `docker compose up` 无需操心这一点。
> 若这四个服务已经在跑（端口同上），**不要重复 `up`**，直接跳到下一步。

### 2. 数据库

全新库执行 `my-project-backen/src/main/resources/test.sql`（15 张表 + 12 个分类种子数据，含 `DROP TABLE`，**只用于空库**）。

已有库按顺序补增量脚本，`p2`–`p7` 每支**只执行一次**（会自动建 `db_*_bak_pN` 备份表）：

| 脚本 | 内容 |
|---|---|
| `p1-incremental.sql` | 点赞 / 收藏 / 通知表 |
| `p2-topic-extra.sql` | `db_topic.extra`、分类 `code/anonymous`、失物招领与活动分类 |
| `p3-admin.sql` | `locked/invisible`、`mute/banned`，并把 1 号账号设为管理员 |
| `p4-comment-tree.sql` | 多级评论 `root_id` + 索引，兼容 `quote=-1` 与孤儿回复 |
| `p5-campus-services.sql` | 校园服务三张表 + 演示数据 |
| `p6-library-file.sql` | 站内阅读字段 + `db_library_progress` |
| `p7-forum-announcement.sql` | 论坛公告表（单行，id=1） |

管理员入口 `/admin` 要求 `db_account.role = 'admin'`，提权：

```sql
UPDATE db_account SET role = 'admin' WHERE username = '你的用户名';
```

### 3. 后端（:8080）

需要 JDK 17 与 Maven 3.9：

```bash
cd my-project-backen
cp ../.env.example ../.env      # 填 MAIL_PASSWORD / WEATHER_API_KEY 等，不填也能启动
mvn spring-boot:run             # 或 mvn -DskipTests package && java -jar target/*.jar
```

验证：`curl -s http://127.0.0.1:8080/api/forum/types` 返回 `{"code":401,...}` 即后端已就绪（未带 token 就该 401）。
接口文档：<http://localhost:8080/swagger-ui/index.html>（JSON `/v3/api-docs`）。

### 4. 前端（:5173）

```bash
cd my-project-fronted
npm install
cp .env.example .env.local      # 需要改后端地址时设置 VITE_API_BASE_URL
npm run dev
```

生产构建 `npm run build` → `dist/`。构建产物不含反代，部署时需为 `/api`、`/images`、`/grade` 各配一条。

### 5. 成绩查询（:8000，可选）

```bash
cd grade-service
./start.sh                      # 首次会建 .venv 并装依赖
```

只影响 `/index/grade` 页面；Vite 已把 `/grade` 代理到 `127.0.0.1:8000`（仅 dev server 生效）。
健康检查：`curl -s http://127.0.0.1:8000/grade/api/health` → `{"ok":true,"ddddocr":true,...}`。

## 配置项

`application.yml` 里的敏感配置一律写成 `${ENV:默认值}`，真实值只放仓库根 `.env`（已 gitignore，后端通过
`spring.config.import` 自动加载）：

| 变量 | 用途 |
|---|---|
| `DB_USERNAME` / `DB_PASSWORD` | MySQL 账号（默认 `root / root`） |
| `JWT_SECRET` | 签名密钥，**部署前必须换成足够长的随机串** |
| `MAIL_USERNAME` / `MAIL_PASSWORD` | SMTP 发信（验证码邮件）；为空时注册/找回走不通 |
| `WEATHER_API_KEY` | 和风天气 key；为空时天气接口返回 400（前端显示占位） |
| `RABBITMQ_USERNAME` / `RABBITMQ_PASSWORD` | 邮件队列 |
| `MINIO_USERNAME` / `MINIO_PASSWORD` | 图片与电子书存储 |
| `REDIS_PASSWORD` | 本机 Redis 无密码，留空即可 |

成绩服务另有 `GRADE_SESSION_TTL`、`GRADE_CACHE_TTL`、`GRADE_CAPTCHA_ATTEMPTS`、`GRADE_PERSIST_CREDENTIAL` 等，见其 README。

## 设计要点

- **统一响应 `RestBean<T>`**：`{code, data, message}`，200/400/401/403/429 语义固定；认证、限流、异常处理器同样返回该结构。
- **权限以数据库为唯一真源**：`JwtAuthorizeFilter` 每个已登录请求都用 `db_account.role` 重建 authorities。后台改角色、
  封禁**立即生效**，不必等 token 过期；代价是每个请求多一次主键查询。
- **双层限流**：网关式 IP 限流（2 秒 50 次，超限封 30 秒）+ 业务级频率（发帖 10 秒、评论 3 秒、上传 20 次/小时、验证码 60 秒）。
- **内容安全四道闸**：参数长度/格式注解 → 频率与禁言/封禁 → **敏感词过滤**（归一化 + Trie，45 条演示词表）→ **jsoup 白名单**
  （标签与属性白名单，`extra` 字段另有键白名单）。命中敏感词只记日志、不回显，避免提示对方「改哪个字」。
- **多级评论**：`quote` 为直接父评论、`root_id` 为顶层评论；按顶层分页，一次取本页所有后代建树，删除父评论删整棵子树。
- **缓存一致性**：列表结果缓存 2 分钟（`topic:preview:`），编辑/删帖/改状态时主动清除，避免列表陈旧。
- **站内阅读**：文件不走 `/images/**`，由 `/api/campus/library/{id}/file` 提供登录校验 + `Range` 分段；
  进度按 `(uid, rid)` upsert，避免快速翻页并发撞唯一键；EPUB 上传时按严格 XML 校验 `.xhtml/.opf/.ncx` 良构性，坏书直接 400 并指出行号。

## 已知边界

诚实的取舍清单，被问到时照实说：

- **敏感词是事后处置**，不是先审后发：命中即拒绝写入，但词表是演示用的最小集，未覆盖拼音/形近字/拆字；
  举报与申诉闭环未做。生产环境应换成持续维护的词库或第三方内容安全接口。词表缺失时**故意 fail-open**（漏拦好过锁死全站）。
- **校园服务是本地数据**：学校未开放教务/图书馆接口，通知、课程表、书目均由管理员在 `/admin/campus` 维护，非实时对接。
- **图书馆不做借阅**：没有库存/借还/收藏概念，只做书目展示、外链与站内阅读。
- **成绩服务只适合本地演示**：单账号、服务端内存会话、`/login` 不校验论坛身份，不可暴露公网。
- **无 Flyway/Liquibase**：表结构演进靠 `p1`–`p7` 增量脚本人工执行。
- **前端只做开发服务器验证**：生产部署需要自行补 nginx 反代与静态托管。

## 测试与验证

```bash
# 后端单测：44 个用例，覆盖分页、参数校验、XSS 白名单、正文摘要、EPUB 校验、敏感词过滤
cd my-project-backen && mvn test

# 前端构建必须通过
cd my-project-fronted && npm run build

# 敏感词专项
cd my-project-backen && mvn test -Dtest=SensitiveWordFilterTests
```

单元测试**不加 `@SpringBootTest`**，不连 MySQL/Redis/MinIO，因此无基础设施也能跑。手工冒烟顺序见 `AGENTS.md` §9。

## 文档

| 文档 | 内容 |
|---|---|
| [AGENTS.md](AGENTS.md) | 本机运行方式、接口清单、37 条已知坑、验证基线（排障首选） |
| [docs/api-test-report.md](docs/api-test-report.md) | 接口级测试报告（116 项检查） |
| [grade-service/README.md](grade-service/README.md) | 成绩服务接口、环境变量与限制 |
| [docs/demo-video/README.md](docs/demo-video/README.md) | 演示录像脚本与分镜 |
| [docs/library-redesign/README.md](docs/library-redesign/README.md) | 在线图书馆界面改版记录 |

## 说明

- 仓库内的帖子、课程、通知、成绩快照等均为本地造的演示数据，不含真实用户信息。
- `db_library_resource` 里现有的几本 EPUB 只用于本地演示「站内阅读」链路，属第三方版权作品；
  **对外发布或提交评审前请删除或换成公版/已授权资源**（`docs/demo/论语（公版·带书签）.pdf` 是公版示例）。
- 学校材料（开题报告、任务书、成绩单等含学号/姓名的文档）不进本仓库，已在 `.gitignore` 中排除 `*.doc` / `*.docx`。
- 本项目为个人毕业设计作品，以 [MIT 许可证](LICENSE) 开源；如用于二次开发请自行替换密钥与数据库。
