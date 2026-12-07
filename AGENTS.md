# AGENTS.md

> 校园论坛（毕业设计）——Spring Boot 3 + Vue 3 全栈项目，另含独立的 FastAPI 成绩查询服务。
>
> **本文件是本项目在当前 Linux 机器上的唯一权威说明**（2026-10-17 重写，取代 Windows 时期旧版）。
> `CLAUDE.md` 只是指向本文件的索引；`walkthrough.md` 是旧的架构分析（缺评论/点赞/收藏/通知/成绩查询），
> 只能当论文素材，**不要当运行依据**。与代码冲突时，以代码、`docker ps`、`git log` 的实际状态为准。

## 0. 项目定位

- 题目：**基于 Spring Boot 3 + Vue 3 的校园论坛系统设计与实现**
- 学生：作者本人（姓名 / 学号 / 专业 / 指导教师已脱敏，学校材料不入库）
- 任务书进度：开题 9.16–9.23 → 规划 9.23–10.13 → 实施 10.14–11.12 → 完善 11.13–11.23
- 仓库根 = 本目录；远程 `https://github.com/qiang06/GraduationProject.git`（分支 `master`）
- 开题报告范围：注册登录、资料与隐私、帖子、评论回复、点赞收藏、消息通知
- 实际多做：**超星成绩查询**（`grade-service` + `/index/grade`）、**管理端**（`/admin`）、**校园服务**（教务通知/我的课程表/在线图书馆，管理员本地维护）。开题报告里没有，答辩按「扩展模块」讲
- 三个可独立启动的部分：论坛后端 `:8080`、论坛前端 `:5173`、成绩服务 `:8000`

## 1. 在这台机器上跑起来

### 1.1 工具链（重要：java / mvn 不在 PATH）

| 工具 | 位置 | 说明 |
|---|---|---|
| JDK 17 | `~/.jdks/graalvm-jdk-17.0.12` | 系统没有装 `java`；这是 GraalVM 17 |
| Maven 3.9.16 | `<IDEA>/plugins/maven-plugin/lib/maven3` | 系统没有装 `mvn`，用 IDEA 自带的 |
| Node 22.23.3 / npm 10.9.9 | `~/.nvm/versions/node/v22.23.3/bin` | 已在 PATH |
| Python 3.12.3 | `/usr/bin/python3` | 成绩服务用自带 `.venv` |

```bash
# 终端里构建/测试前先执行（IDEA 路径随版本变化，升级 IDEA 后要同步改）
export JAVA_HOME="$HOME/.jdks/graalvm-jdk-17.0.12"
export IDEA_HOME="$HOME/.local/opt/idea-IU-263.7307.200"
export PATH="$JAVA_HOME/bin:$IDEA_HOME/plugins/maven-plugin/lib/maven3/bin:$PATH"
java -version && mvn -v
```

在 IDEA 里直接 Run 也可以（Project SDK = 17，指向上述 GraalVM）。

### 1.2 基础设施：已经在跑，不要重复 `up`

当前容器来自 `~/forum/docker-compose.yml`（compose project `forum`），数据从 Windows 迁移而来：

| 容器 | 端口 | 数据目录 | 不能动的点 |
|---|---|---|---|
| `mysql8` | 3306 | `/data/mysql-ci/mysql` | 必须 `--lower_case_table_names=2`，改了会 MY-011087 拒绝启动 |
| `redis_5.0` | 6385 | `/data/docker-data/redis_5.0` | 论坛连的是这个；`redis`(6379)、`redis_3.2`(6382) 是历史遗留 |
| `rabbitmq` | 5672 / 15672 | `/data/docker-data/rabbitmq` | hostname 固定 `f1ee050e5079`，改了 mnesia 不认旧队列 |
| `minio` | 9000 / 9001 | `/data/docker-data/miniodata` | bucket：`study`（图片）、`avatar`、`test` |

- 本目录的 `docker-compose.yml` 是可移植版本，端口与上面**完全相同**。基础设施在跑时再 `docker compose up` 会端口冲突。
- 数据库 `test` 已有演示数据（2026-11-24 清理后实测）：5 账号 / 15 帖 / 44 评论 / 11 赞 / 8 收藏 / 51 通知 / **13 分类**（其中 4 个空分类），以及校园服务 **6 条通知 / 7 门课程 / 10 条图书馆资源**。冗余测试帖已删，全库备份在 `docs/backup/test-2026-11-24-before-cleanup.sql`（不入库）。
- 确实要重启：`cd ~/forum && docker compose up -d`（数据在 `/data`，不会丢）。

### 1.3 启动顺序

```bash
# 1) 后端（先 export 1.1 里的 JAVA_HOME / PATH）
cd my-project-backen && mvn spring-boot:run          # :8080

# 2) 前端
cd my-project-fronted && npm install && npm run dev   # :5173

# 3) 成绩查询（可选，只影响 /index/grade）
cd grade-service && ./start.sh                        # :8000
```

### 1.4 健康检查

```bash
curl -s http://127.0.0.1:8080/api/forum/types        # 401 + RestBean JSON = 后端活着（未带 token 就该 401）
curl -s http://127.0.0.1:5173/ -o /dev/null -w '%{http_code}\n'
curl -s http://127.0.0.1:8000/grade/api/health       # {"ok":true,"ddddocr":true,...}
```

## 2. 目录

```
my-project/                         ← git 仓库根（本目录）
├── my-project-backen/              Spring Boot 3.5 后端
├── my-project-fronted/             Vue 3 + Vite 前端
├── grade-service/                  FastAPI 超星成绩服务（自带 .venv，不进 git）
├── docker-compose.yml              可移植基础设施（当前未用于运行，见 1.2）
├── .env.example                    后端环境变量样例
├── test.sql / p1-p7 增量          见第 4 节
├── AGENTS.md / CLAUDE.md           本文档 / 指向本文档
└── walkthrough.md                  旧版架构分析（不作为运行依据）
```

## 3. 后端（`my-project-backen/`）

### 3.1 分层

```
com.myproject
├── MyProjectBackenApplication.java
├── config/       Security（含 login/logout 处理器）、Rabbit、MinIO、MyBatis、Web
├── controller/   Authorize、Account、Forum、Interaction、Notification、Image、Object、Ip、Test(空)、exception/、admin/
├── entity/       BaseData、RestBean、dto/、vo/request/、vo/response/
├── filter/       CorsFilter(-102) → FlowLimitingFilter(-101) → JwtAuthorizeFilter
├── listener/     MailQueueListener（RabbitMQ 发信）
├── mapper/       MyBatis-Plus 接口
├── service/      接口 + impl/
└── utils/        Const、JwtUtils、FlowUtils、RedisCacheUtils、ContentSanitizer、ContentPreview、ControllerUtils、EpubValidator
```

### 3.2 统一响应 `RestBean<T>`

所有接口返回 `{ "code": 200, "data": ..., "message": "..." }`。
`200` 成功、`400` 参数/业务错误、`401` 未认证、`403` 无权限、`429` 限流。
认证、限流、异常处理器里都是直接写 `RestBean.xxx(...).asJsonString()` 到 response。

### 3.3 DTO ↔ VO

DTO 实现 `BaseData`，`asViewObject(VO.class)` 用反射**只拷贝同名字段**：
VO 必须有无参构造函数，字段缺失静默跳过，不做类型转换。新增字段两边都要加。

### 3.4 JWT

1. `POST /api/auth/login`（表单）→ Spring Security 认证 → 签 HMAC256，claims `id/name/authorities`，UUID 作 JTI
2. 返回 `AuthorizeVO{token, expire}`，前端存 localStorage（记住我）或 sessionStorage
3. 后续请求 `Authorization: Bearer <token>`，`JwtAuthorizeFilter` 解析后**用 `db_account.role` 重建 authorities**
   （不是直接用 token 里的），再写 `SecurityContext` 和 `request.attribute("userId")`。所以改角色/封禁立即生效，
   代价是每个已登录请求多一次主键查询（见坑 15）
4. 登出：把 JTI 按剩余 TTL 写入 Redis `jwt:blacklist:<uuid>`
5. **`spring.security.jwt.expire` 单位是天**（`Calendar.add(HOUR, expire*24)`），默认 7 → 7 天

账号可用**用户名或邮箱**登录（`loadUserByUsername` → `findAccountByNameOrEmail`）。

### 3.5 权限

- 公开：`/api/auth/**`、`/error`、`/images/**`、`/swagger-ui/**`、`/swagger-ui.html`、`/v3/api-docs/**`
- `/api/admin/**` 需要 `ROLE_admin`（字符串 `admin`），其余需要 `ROLE_user`；管理员也能使用普通用户接口
- 登录时被封禁的账号（`db_account.banned=1`）直接返回 403；**已登录的账号被后台封禁后，下一个请求就会被
  `JwtAuthorizeFilter` 拦下**（同样 403 `此账号已被封禁`），不用等 token 过期
- **接口文档（2026-11-24 接入）**：`springdoc-openapi-starter-webmvc-ui`，页面
  `http://localhost:8080/swagger-ui/index.html`，JSON `/v3/api-docs`；标题与 JWT Bearer 认证方案在
  `config/OpenApiConfig.java`，接口清单自动扫描（当前 72 个接口，71 个路径），新增 Controller 不用改配置。
  **版本锁 2.8.9，别升 2.8.17**：后者把 resource handler 拼成 `/swagger-ui/**/*swagger-initializer.js`，
  Spring 6.2 的 `PathPatternParser` 不允许 `**` 后面再有内容，后端直接 `APPLICATION FAILED TO START`
  （报 `Invalid mapping pattern detected`）。它建议的 `spring.mvc.pathmatch.matching-strategy=ant_path_matcher`
  能绕过，但那是全局改请求匹配策略，**不要用**。
  坑：`/doc.html` 是 knife4j 的路径，**本项目没装 knife4j**，访问它会落到 `.anyRequest()` 返回 401
  （HTTP 码被包成 200，body 里 `code:401`）；改 pom 后必须重启后端，IDEA 里的旧进程不会热加载新依赖

### 3.6 限流

`FlowLimitingFilter` 对所有方法计数：默认 2 秒窗口 50 次，超限封 30 秒（Redis `flow:counter:` / `flow:block:`）。
`spring.web.flow.trust-proxy` 默认 false，只有部署在可信反代后面才可打开，否则客户端能伪造 `X-Forwarded-For` 绕过。
另有业务级频率限制：发帖 10 秒/次、评论 3 秒/次（`limitOnceCheck`），图片上传 20 次/小时，验证码邮件 60 秒。

### 3.7 Redis key

`jwt:blacklist:`、`jwt:frequency:`、`flow:counter:`、`flow:block:`、`verify:email:limit:`、`verify:email:data:`、
`weather:cache:`、`forum:image:`、`forum:topic:create:`、`forum:topic:comment:`、`topic:preview:`（帖子列表缓存 2 分钟）。

## 4. 数据库

15 张表，实体都在 `entity/dto/`：

| 表 | 实体 | 用途 |
|---|---|---|
| `db_account` | Account | 账号：username / password(BCrypt) / email / role / **mute / banned** / avatar / register_time |
| `db_account_details` | AccountDetails | 性别、手机、QQ、微信、简介 |
| `db_account_privacy` | AccountPrivacy | 字段级隐私开关（boolean，false = 隐藏） |
| `db_image_store` | StoreImage | 图片元数据（uid / name / time） |
| `db_notification` | Notification | 通知（含 `is_read`） |
| `db_topic` | Topic | 帖子（title / content / **extra(JSON)** / uid / type / time / top / **locked / invisible**） |
| `db_topic_comment` | Comment | 评论（`quote` 为直接父评论，`root_id` 为顶层评论；多级树） |
| `db_topic_interact_like` | TopicInteractLike | 点赞，`(tid,uid)` 唯一 |
| `db_topic_interact_collect` | TopicInteractCollect | 收藏，`(tid,uid)` 唯一 |
| `db_topic_type` | TopicType | 分类（**code / anonymous** / name / desc / color） |
| `db_notice` | Notice | 教务通知（title / category / content / top / publisher / publish_time） |
| `db_course` | Course | 个人课程表（uid / name / teacher / location / weekday / start/end_section / weeks / color / note） |
| `db_library_resource` | LibraryResource | 图书馆资源（title / author / category / cover / description / url / **file_url / file_size / file_type**） |
| `db_library_progress` | LibraryProgress | 在线阅读进度，`(uid,rid)` 唯一（page / total_pages / percent / update_time） |
| `db_forum_announcement` | Announcement | 论坛公告，**单行配置 id 固定 1**（title / content 富文本 / update_time），后台编辑、帖子广场卡片展示 |

脚本：

- `test.sql`：**全量建表**，含 `DROP TABLE`。只用于空库，别在已有数据的库上跑
- `p1-incremental.sql`：老库增量（建点赞/收藏/通知表，`IF NOT EXISTS`）
- `p2-topic-extra.sql`：失物招领/校园活动/表白墙的增量（`db_topic.extra`、`db_topic_type.code/anonymous`、两个新分类）。**只执行一次**，执行前会自动建 `db_topic_bak_p2`、`db_topic_type_bak_p2` 两张备份表
- `p3-admin.sql`：管理端字段（`db_topic.locked/invisible`、`db_account.mute/banned`），并把 1 号账号设为管理员。**只执行一次**，会建 `db_topic_bak_p3`、`db_account_bak_p3` 备份表
- `p4-comment-tree.sql`：多级评论（`db_topic_comment.root_id` + 索引）。**只执行一次**，会建 `db_topic_comment_bak_p4`；同时兼容旧数据 `quote=-1`、父评论已丢失的孤儿回复，并递归回填 `root_id`
- `p5-campus-services.sql`：校园服务三张表（`db_notice` / `db_course` / `db_library_resource`）+ 演示数据。**只执行一次**；当前库已执行
- `p6-library-file.sql`：在线图书馆站内阅读（`db_library_resource` 加 `file_url/file_size/file_type` + `db_library_progress`）。**只执行一次**，会建 `db_library_resource_bak_p6`；当前库已执行
- `p7-forum-announcement.sql`：论坛公告表 `db_forum_announcement`（单行，id=1）+ 默认公告内容。**只执行一次**；当前库已执行（2026-10-22）
- 老库若 `db_notification` 缺列：`ALTER TABLE db_notification ADD COLUMN is_read TINYINT(1) NOT NULL DEFAULT 0 AFTER time;`
- `test.sql` 现在自带 12 个分类的种子数据；`p1`/`p2` 是纯增量脚本。新环境跑完 `test.sql` 就能直接发帖
- 没有 Flyway/Liquibase。容器的 `lower_case_table_names=2` 是**启动硬条件**（迁移数据的数据字典要求），不要改

## 5. 接口清单

### 认证 `/api/auth`（公开）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/login` | 表单 `username`+`password`，由 Spring Security 处理 |
| GET | `/logout` | JWT 进黑名单 |
| GET | `/ask-code?email=&type=` | `type` ∈ `register\|reset\|modify`，60 秒间隔 |
| POST | `/register` | `{username,email,password,code}` |
| POST | `/reset-confirm` | `{email,code}` 校验验证码 |
| POST | `/reset-password` | `{email,password,code}` |

### 用户 `/api/user`（需登录）

`GET /info`、`GET /details`、`POST /save-details`、`POST /modify-email`、`POST /change-password`、
`POST /save-privacy`、`GET /privacy`

### 论坛 `/api/forum`（需登录）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/weather?longitude=&latitude=` | 按坐标取天气，Redis 缓存 1 小时 |
| GET | `/weather/city?id=` | 按和风城市 ID 取天气（手动选城市用） |
| GET | `/weather/search?keyword=` | 城市检索，最多 10 条（中文/拼音都行） |
| GET | `/announcement` | 论坛公告（单行配置，`title/content/updateTime`；content 是 sanitize 后的 HTML，前端 v-html 渲染） |
| GET | `/types` | 分类列表 |
| POST | `/create` | 发帖（正文经 ContentSanitizer 白名单过滤） |
| GET | `/list?page=&size=&type=&typeCode=&keyword=` | 分页 + 分类 + 标题搜索，结果缓存 2 分钟；`typeCode` 与 `type` 二选一 |
| GET | `/detail?id=` | 帖子详情（含作者/隐私过滤后的联系方式、分类、extra、locked/invisible、点赞/收藏数） |
| GET | `/collects` | 我的收藏，按收藏时间倒序 |
| GET | `/top` | 置顶帖子，最多 10 条 |
| POST | `/update`、`/delete` | 仅作者可改/删，删帖级联清评论与互动 |
| POST | `/status` | body `{id,status:open\|resolved}`，仅失物招领作者可标记「已找回」 |
| POST | `/comment` | 富文本评论/回复；`content` 为 HTML（服务端 sanitize），纯文本 ≤2000 字、HTML ≤20000 字符；`quote` 为直接父评论，最多 10 层 |
| GET | `/comments?tid=&page=&size=` | 顶层评论分页，返回多级 `replies` 树；`CommentPageVO` 的 `total` 是顶层数（分页用），`allTotal` 是含所有回复的总数；匿名帖里楼主的评论对别人显示「匿名同学」 |
| POST | `/comment-delete` | 评论作者或楼主可删 |

### 校园服务 `/api/campus`（需登录）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/notices?page=&size=&category=&keyword=` | 教务通知列表（置顶优先，返回摘要） |
| GET | `/notices/{id}` | 通知详情（正文为 sanitize 后的 HTML） |
| GET | `/courses` | 我的课程表 |
| POST | `/courses/save` | 新增/修改自己的课程；`id` 为空是新增 |
| POST | `/courses/delete` | 删除自己的课程 |
| GET | `/library?page=&size=&category=&keyword=` | 图书馆资源列表 |
| GET | `/library/continue-reading` | 当前用户最近一次阅读（列表页「继续阅读」卡片），没有记录时 `data:null` |
| GET | `/library/{id}` | 资源详情（带当前用户的 `progress`：page / totalPages / percent） |
| POST | `/library/progress` | body `{rid,page,totalPages}`，按 `(uid,rid)` upsert，percent 由服务端算 |
| GET | `/library/{id}/file` | 站内阅读电子书文件流（PDF / EPUB，需登录），支持 `Range`，返回 `application/pdf` 或 `application/epub+zip` |

### 互动 `/api/forum/interaction`（需登录）

`GET ?tid=` 取计数与当前用户状态；`POST /like`、`POST /collect`（body `{id}`）切换，取消不通知，新增时给楼主发通知。

### 通知 `/api/notification`（需登录）

`GET /list?page=&size=`、`GET /unread`、`POST /read`（body `{id}`）、`POST /read-all`。
评论、回复、点赞、收藏会写 `db_notification`，并且不会给自己发。
管理端置顶/锁定/屏蔽、禁言/封禁会给作者/用户写一条 `system` 通知，消息列表里能看到。

### 图片

`POST /api/image/cache`（≤5MB）、`POST /api/image/avatar`（≤100KB），表单字段名 `file`；
返回 MinIO 相对路径。`GET /images/**` 从 MinIO 读并带 30 天 Cache-Control。
上传限流 20 次/小时，bucket `study`，路径 `/avatar/<uuid>` 或 `/cache/yyyyMMdd/<uuid>`。

### 管理端 `/api/admin/**`（需 ROLE_admin）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/forum/list?page=&size=&keyword=` | 全部帖子（含屏蔽帖，作者不匿名） |
| POST | `/forum/delete`、`/top`、`/locked`、`/invisible` | body `{id}` / `{tid,status}` |
| POST | `/forum/change-type` | body `{tid,type}` |
| POST | `/forum/type/create`、`/type/update`、`/type/delete` | 分类 CRUD；code 创建后不可改，分类下有帖子时不能删 |
| GET/POST | `/forum/announcement` | 读/存论坛公告；`save` body `{title(≤50),content}`，content 为空标签会被拒（按纯文本判空） |
| GET | `/user/list?page=&size=&keyword=` | 用户列表（含 mute/banned/role） |
| POST | `/user/save` | body `{id,role,mute,banned}`；不能封禁/降级当前管理员 |
| POST | `/user/change-password` | body `{id,newPassword}` |
| GET/POST | `/campus/notices`、`/campus/notices/save|delete|top` | 通知管理；`save` body `{id?,title,category,content,top,publisher}` |
| GET/POST | `/campus/courses`、`/campus/courses/delete` | 全部课程查询（只读+删除）；`GET` 支持 `keyword/uid` |
| GET/POST | `/campus/library`、`/campus/library/save|delete` | 图书馆资源管理 |
| POST | `/campus/library/file` | 上传站内阅读电子书（表单字段 `file`，≤50MB，PDF 校验 `%PDF-`、EPUB 校验 zip `mimetype` + 内嵌 `.xhtml/.opf/.ncx` 良构性，坏文件返回 400 并指出文件名/行号），返回 `{path,size,type}`（type = pdf/epub），保存资源时带回 |

### 其他

`GET /api/ip` 返回调用方 IP（前端首页显示用）；`TestController` 是空文件。

## 6. 前端（`my-project-fronted/`）

### 6.1 路由

`/`（WelcomeView）→ 登录 `/`、注册 `/register`、找回 `/forget`；
`/index`（IndexView）→ 帖子广场 `/index`、详情 `/index/topic/:id`、
失物招领 `/index/lost`、校园活动 `/index/activity`、表白墙 `/index/confession`、
教务通知 `/index/notices`、通知详情 `/index/notices/:id`、我的课程表 `/index/schedule`、
在线图书馆 `/index/library`、资源详情 `/index/library/:id`、在线阅读 `/read/:id`（独立全屏，不套左侧菜单）、
我的收藏 `/index/collects`、成绩 `/index/grade`、通知 `/index/notifications`、
资料 `/index/user-setting`、安全 `/index/privacy-setting`。
三个分类页复用 `TopicList.vue`，标题/提示/发帖预设类型来自路由 `meta`。

管理端：`/admin`（默认跳 `/admin/forum`）、`/admin/forum`、`/admin/user`、`/admin/campus`（校园服务，内含通知/课程表/图书馆三个子 tab）。

守卫：`/welcome*` 仅游客、`/index*` 与 `/read*` 仅登录、`/admin*` 要求 `isRoleAdmin()`（本地缓存里的 role === 'admin'，
`IndexView` 每次进来会用 `/api/user/info` 的 role 覆盖缓存，所以改角色后刷新页面即生效，见坑 15）。

### 6.2 网络层

- `src/net/index.js`：底层 `post/get`、`login`、`logout`、`unauthorized`、`isRoleAdmin`、`syncRole`；`code=401` 自动清 token 并跳登录。
  登录时把 `role` 一起写进 localStorage/sessionStorage，做管理端守卫时不用再查一次用户信息；
  `syncRole(role)` 用 `/api/user/info` 返回的最新角色覆盖缓存（`IndexView`/`AdminView` 进来时调），
  这样后台改过角色后刷新页面入口就对，见坑 15
- `src/net/api/`：按模块封装的业务接口（`auth/user/forum/notification/admin`，由 `api/index.js` 统一导出），
  页面里只 import `@/net/api`，不要再把 `/api/...` 字符串散落在组件里
- `src/net/grade.js`：成绩服务专用，**故意不复用论坛 JWT**。超星的 401 不能把用户从论坛踢出去；
  用 `sessionStorage.gradeSession` + 请求头 `X-Grade-Session`
- `main.js`：`axios.defaults.baseURL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080'`
- `store` 缓存 `forum.types`，`findTypeById()` / `avatarUserUrl()` 供 `TopicTag`、编辑器、列表共用

### 6.3 环境与构建

```bash
cp .env.example .env.local     # 需要改后端地址时
npm run dev                    # :5173
npm run build                  # dist/
```

- Vite 别名 `@` → `src/`
- `vite.config.js` 里 `/grade` 代理到 `127.0.0.1:8000`，**只在 dev server 生效**
- 生产构建产物没有 `/api`、`/images`、`/grade` 的反代，部署时要么 nginx 配三条，要么直接演示 `npm run dev`

### 6.4 组件

`Card`、`LightCard`、`ColorDot`、`TopicTag`、`TopicEditor`（VueQuill + 图片缩放插件）、`Weather`。
`TopicEditor` 每次打开（新建/编辑）都由 `props.show` 的 watcher 重置表单，清正文统一走 `clearBody()`：
必须调 `getQuill().setText('')`，只改 v-model 对空值无效，见坑 34。
**三个富文本（发帖 `TopicEditor`、评论 `CommentEditor`、管理端 `RichTextEditor`）的图片上传都走
`utils/quillSetup.js` 的 `createImageUploader()`**（配置给 Quill 2 内置的 `uploader` 模块），
粘贴、拖拽、工具栏「图片」按钮是同一条路径；不要再给 `toolbar.handlers` 写 `image`，
也不要用 `quill-image-super-solution-module` 的 `ImageExtend`（Quill 1 时代的东西，会重复插入，见坑 35）。
管理端页面在 `views/admin/`：`AdminForum`（论坛公告 + 帖子 + 分类）、`ForumAnnouncementAdmin`、`ForumTopicAdmin`、`ForumTopicTypeAdmin`、`AdminUser`；布局在 `views/AdminView.vue`。
帖子广场右上角的公告卡片不再是硬编码：`TopicList.vue` 启动时 `GET /api/forum/announcement`，正文用 `v-html` 渲染，取不到时显示占位文案；
编辑入口在「管理后台 → 论坛」最上面的「论坛公告」区域（`ForumAnnouncementAdmin.vue`，复用 `RichTextEditor.vue`），保存后用户刷新页面即可看到。
`TopicTag` 从 `store.forum.types` 取颜色，列表和详情统一用它，不要再写成灰色 `el-tag`。
帖子列表改为**无限滚动**：底部 sentinel + `IntersectionObserver` 自动加载下一页，底部状态显示「正在加载 / 加载更多 / 没有更多了 · 共 x 篇 / 重试」；
筛选、搜索、发帖后 `resetList()` 清空列表并滚回顶部，不再使用上一页/下一页。
帖子广场顶部有分类筛选 chips（「全部」+ `store.forum.types`），点击只改 `?type=id` 并复用同一个列表，不跳分类路由；
`/index/lost` 等分类路由仍保留各自的标题、提示和发帖预设类型。
「全部」是 **id=0 的伪分类**，由 `IndexView` 插在 `store.forum.types` 最前面，颜色是渐变
`linear-gradient(45deg, white, red, orange, gold, green, blue)`；`TopicEditor` 的下拉框必须过滤 `id > 0`，
否则「全部」会被当成可发布类型。
`GradeView.vue` 有 855 行，是最大的组件，改之前先读完整 script。
校园服务页面在 `views/campus/`：`NoticeList/NoticeDetail`、`ScheduleView`（周视图网格 + 列表切换）、`LibraryList/LibraryDetail/LibraryReader`；
管理端在 `views/admin/AdminCampus.vue` + `CampusNoticeAdmin/CampusCourseAdmin/CampusLibraryAdmin`，通知正文复用 `RichTextEditor.vue`。
在线图书馆站内阅读：`LibraryList` 顶部有「继续阅读」卡片（`/library/continue-reading`），`LibraryDetail` 在 `fileUrl` 存在时显示
「在线阅读 / 继续阅读」+ 外部链接；`LibraryReader.vue` 按 `fileType` 分两套渲染：
**PDF** 用 `pdfjs-dist`（worker 用 `?url` 引入）画单页 canvas，支持页码跳转、缩放、PDF 书签大纲；
**EPUB** 用 `epubjs` 的 `renderTo`（分页、字号缩放、`navigation.toc` 目录），进度按 `locations` 位置存 page/totalPages。
两者都支持上一页/下一页、键盘 ←/→、全屏，翻页后防抖 1 秒保存进度。
管理端 `CampusLibraryAdmin` 可上传 PDF / EPUB（≤50MB），上传结果 `{path,size,type}` 保存进资源。
天气卡片右上角「切换城市」：搜索走 `/weather/search`，选择后走 `/weather/city`，结果记在 `forum:weatherCity`。
`App.vue` 用 `el-config-provider` 把 Element Plus 切成 zh-cn；`IndexView` 的 `router-view` 对 `TopicList` 开了 `keep-alive`（切分类页保留滚动/筛选状态），并加了 `el-backtop`。
详情页评论数用 `commentTotal`（即 `CommentPageVO.allTotal`，含所有层级回复），分页用 `commentRootTotal`（顶层评论数），不要用 `comments.length`（只是当前页条数）。
详情页左侧是作者面板：头像/用户名/性别/邮箱/微信/QQ/手机/简介；后端按 `db_account_privacy` 过滤后的 `null`
统一显示「已隐藏或未填写」（`HIDDEN_TEXT`），不要显示成空白。列表卡片左上角也放作者头像/名字/时间（jwt-1.0 风格）。
详情页标题滚出视口后，右侧顶部出现吸顶 banner（返回列表 + 分类/锁定标签 + 标题）；`.banner-slot` 用
`position: sticky; height: 0` + `IntersectionObserver` 监听标题，避免出现/消失时把正文顶动。
评论用 `CommentEditor.vue`（底部居中卡片，Quill HTML，和发帖共用 toolbar/图片上传）和 `CommentItem.vue`（递归组件，`replies` 嵌套）；
卡片桌面端 820×420、16px 圆角、距底部 24px，移动端宽度 `calc(100vw - 24px)`。
视觉缩进最多 3 层，第 4 层起不再缩进但保留「回复 @xxx」。顶层评论分页，子回复随顶层一次返回。

`index.html` 只额外引了和风天气图标字体（jsdelivr）；Element Plus 组件样式由 auto-import 注入，
`main.js` 额外显式引入 `el-overlay/el-message/el-message-box` 三份样式（`ElMessageBox`/`ElMessage` 是 JS 直接调用，
不经过模板自动导入，不引就会渲染在左上角且没有边框/宽度），深色变量也在这里引入，**没有重复加载**。

## 7. 成绩服务（`grade-service/`）

独立进程，`:8000`，前端经 Vite 的 `/grade` 代理访问，同源无 CORS。

- 技术：FastAPI + requests + ddddocr（滑块识别）+ onnxruntime
- 登录：学号密码 → 过滑块（约 60% 识别率，默认换图重试 8 次）→ 换 shelf token（约 24h）
- 会话：自签随机 UUID，服务端内存 `SESSIONS`，请求头 `X-Grade-Session`，闲置 TTL 默认 7200 秒
- 懒加载：先 `/terms` 拿学期列表，点哪个拉哪个；单学期结果缓存 10 分钟
- 快照兜底：成功查询写 `snapshots/<学号>/<学期>.json`，超星挂了自动回落并返回 `offline: true`
- 平均绩点按学分加权自算（超星 `avgPoint` 实测恒 0）
- 凭据默认**不落盘**；`GRADE_PERSIST_CREDENTIAL=1` 才写 `.credentials/<学号>.json`（已 gitignore），用于跳过滑块
- 接口：`/grade/api/health`、`/login`、`/resume`、`/saved`、`/logout`、`/me`、`/terms`、`/term?term=`
- 环境变量：`GRADE_CAPTCHA_ATTEMPTS`、`GRADE_PERSIST_CREDENTIAL`、`GRADE_CREDENTIAL_DIR`、
  `GRADE_SESSION_TTL`、`GRADE_CACHE_TTL`、`GRADE_SNAPSHOT_DIR`
- **边界**：单账号、无多用户隔离、`/login` 不校验论坛身份，只适合本地演示，不能暴露公网

## 8. 已知坑 / 真实约束

1. **凭据已外置到 `.env`**：`application.yml` 里都是 `${ENV:}` 空默认值，邮件授权码 / 天气 key 放在仓库根
   `.env`（gitignored，后端自动加载，见第 7 条）。**别把真值写回 yml**；10-17 之前的旧 `target/*.jar`
   里还烤着明文邮箱授权码，已随 2026-10-22 重打包消失
2. **接口文档在 `/swagger-ui/index.html`**（springdoc，见 3.5）；`/doc.html` 是 knife4j 的路径，本项目没装，访问是 401
3. **JWT 过期单位是天**（见 3.4）
4. **评论最多 10 层**：第 11 层会被后端拒绝（`回复层级最多 10 层`）；视觉缩进最多 3 层
5. **正文经过 jsoup 白名单**：新增标签/属性要先改 `ContentSanitizer`，否则会被静默剥掉
6. **BaseData 反射**只按同名字段拷贝，源/目标都要有对应字段和无参构造
7. **天气**：和风返回 GZIP，`WeatherServiceImpl` 手动解压；`RestTemplate` 设了 3s 连接 / 5s 读取超时。
   浏览器定位（Chrome 的定位服务）在国内经常不可用，**不能依赖它**：前端天气卡片右上角有「切换城市」，
   选过的城市存 `localStorage.forum:weatherCity`，下次直接按 id 取；都没选时用 `DEFAULT_CITY`（当前北京）。
   注意和风 geoapi 的 `location` 参数**不要自己 URLEncoder**，RestTemplate 会对 URL 模板再编码一次，中文会变成 `%25E9...`
   天气 key 放在仓库根 `.env`（`WEATHER_API_KEY`），**后端会自动加载**（`application.yml` 的
   `spring.config.import`，同时列了 4 个相对路径候选：`../.env`、`./.env`、`./my-project/.env`、`../my-project/.env`）。
   `file:` 的相对路径是**相对进程工作目录**解析的，IDE 里跑时 cwd 往往是上一级 `GraduationProject`，
   所以 4 条都要留着；新增启动方式（换 IDE/换目录）先 `ls -l /proc/<pid>/cwd` 确认 cwd。
   排查诀窍：`/api/forum/weather*` 若在 **3ms 内**返回 400 / 空数组，说明根本没发网络请求 = key 为空，
   不是网络问题；正常一次调用约 0.3–0.8s。改过 `application.yml` 后 `scripts/demo-env.sh` 用的
   `target/*.jar` 必须重新 `mvn -DskipTests package`，否则跑的还是旧包（旧包甚至内置了真实邮箱授权码）
8. **头像 100KB / 图片 5MB** 是硬编码在 Controller 里的
9. **GraalVM native 插件**在 pom 里但没有 reachability metadata，不能真的 native 编译
10. **没有 mvnw**，且系统无 mvn（见 1.1）
11. **`.gitignore` 已就位**（2026-11-24 补齐）：构建产物、`.idea/`、`*.iml`、`.env*`、成绩服务的 `.venv/`/`.credentials/`/`snapshots/`、`docs/backup/`、学校材料（`*.doc`/`*.docx`）全在里面。历史遗留：`.idea/*.xml` 与两个 `.iml` 早在加 ignore 之前就被提交过，已 `git rm --cached`，本地文件仍在
12. **分类扩展字段**：`db_topic.extra` 只接受 `EXTRA_KEYS` 白名单里的键（失物招领 item/place/happenedAt/contact/status，校园活动 startAt/endAt/place/organizer），值会经 jsoup 去标签并截断到 120 字。新增分类字段要先改 `TopicPostServiceImpl.EXTRA_KEYS`，前端 `TopicEditor.vue` 的 `extraFields` 也要同步
13. **匿名**由 `db_topic_type.anonymous` 控制，不是把 uid 置空：列表里匿名帖的 uid 一律为 null；详情/评论只对非作者隐藏 uid，作者本人仍能编辑/删除。改这块时别把 uid 从数据库里弄丢
14. **改状态/编辑/删除要清 `topic:preview:` 缓存**，否则列表上的「已找回」和标题不会变
15. **管理端角色「库里说了算」**：`JwtAuthorizeFilter` 每个已登录请求都会用 `db_account.role` 重新构造权限
   （token 里的 authorities 只代表登录那一刻），所以后台改角色、封禁**立即生效**，不需要用户重新登录；
   被封禁的账号连旧 token 也会直接返回 403。前端「管理后台」入口读的是本地缓存里的 `role`，
   `IndexView`/`AdminView` 进来时用 `/api/user/info` 返回的 `role` 覆盖它（`net/index.js` 的 `syncRole()`），
   所以对方**刷新一次页面**入口就出来了。手工提权仍可用
   `UPDATE db_account SET role='admin' WHERE username='你的用户名';`
16. **屏蔽/锁定**：普通列表、收藏、置顶都会排除 `invisible=1`；详情对非作者返回「帖子不存在」（管理员例外），评论接口对非作者返回**空列表**而不是报错；
   `locked=1` 禁止评论和编辑（作者也不能编辑），管理员在列表里可以解锁
17. **分类 code** 创建后不可改（前端编辑时禁用），分类下还有帖子时不能删除；管理端帖子列表会把匿名帖的真实作者显示出来（审核需要）
18. **db_notification.is_read 对应实体字段必须叫 isRead**，不能叫 read：MyBatis-Plus 会生成 is_read AS read，而 READ 是 MySQL 保留字，消息列表直接 500。VO 里仍叫 read，在 Service 里手动 set
19. **禁言/封禁的即时提示**：写操作（发帖、编辑、评论、删帖、失物招领状态）在 Service 里检查 mute/banned 并返回 400，前端 defaultFailure 会弹 toast；登录时被封禁会在 onAuthenticationSuccess 直接 403；**已登录的会话被后台封禁后，下一个请求在 `JwtAuthorizeFilter` 里就被 403 拦掉**（见坑 15）
20. **多级评论**：`db_topic_comment.quote` 是直接父评论，`root_id` 是顶层评论。顶层 `root_id=id`，回复继承父的 `root_id`；`listComments` 按顶层分页后一次取本页所有 `root_id` 的后代建树。删除父评论会删整棵子树，不做软删除
21. **p4 历史数据**：jwt-1.0 迁移过来的评论用 `quote=-1` 表示顶层，且存在父评论已被删除的孤儿回复；`p4-comment-tree.sql` 会把 `-1` 改成 `NULL`、把孤儿提升为顶层，并递归回填 `root_id`。旧评论内容可能是 Quill Delta JSON，`CommentServiceImpl.normalizeContent` 在读取时转成安全 HTML，新评论直接存 sanitize 后的 HTML
22. **评论计数**：`CommentPageVO.total` 是顶层评论数（分页），`allTotal` 是含所有回复的总数（页面标题「评论 (x)」用后者）。前端 `commentRootTotal`/`commentTotal` 不要混用
23. **校园服务是本地数据**：学校没有开放教务/图书馆接口，通知、课程表、书目都由管理员在 `/admin/campus` 维护；论文/答辩必须写清「非实时对接」，不要包装成学校系统
24. **课程表是个人课表**：用户只能增删改查自己的 `db_course`，管理员只查看+删除；周视图用 CSS Grid 显式定位每个格子，不要让课程卡片参与自动排布，否则节次会错位
25. **图书馆不做借阅**：没有库存/借还/收藏；书目可以只有外链（`url` 必须 http/https），也可以由管理员上传公版/自有 PDF 或 EPUB 做站内阅读。封面走 `/api/image/cache`（5MB），阅读文件走 `/api/admin/campus/library/file`（50MB）→ MinIO `study/library/`
26. **电子书文件别走 `/images/**`**：站内阅读必须走 `/api/campus/library/{id}/file`（登录校验 + `Range` 分段）。`CorsFilter` 已放行 `Range` 并暴露 `Content-Range / Accept-Ranges / Content-Length / Content-Disposition`，删了这两个头 PDF.js 会加载失败
27. **阅读进度用 upsert**：`(uid,rid)` 唯一，`LibraryProgressMapper.upsert` 是 `INSERT ... ON DUPLICATE KEY UPDATE`；不要改成先查后插，快速翻页并发会撞唯一键。EPUB 的 page/totalPages 是 `locations` 位置数与当前位置，不是纸书页码
28. **上传上限**：`spring.servlet.multipart.max-file-size=50MB`、`max-request-size=55MB`；PDF 校验 `%PDF-`，EPUB 校验 zip 内 `mimetype=application/epub+zip` **加上内嵌 XML 良构性**（`EpubValidator`，见 33）。`/api/image/*` 仍是 5MB / 100KB 的代码校验，两套限制互不影响
29. **上传后取消会留孤儿文件**：管理员上传电子书后点「取消」不会删 MinIO 文件（当前接受）；删除/替换资源时会同步删文件与进度
30. **`/read/:id` 是独立顶层路由**，不经过 `IndexView`（没有左侧菜单），路由守卫对 `/read*` 单独判断登录态
31. **目录来源**：PDF 靠文件内嵌书签（PDF.js `getOutline()`），Chrome「打印为 PDF」没有书签，按钮会禁用并提示；EPUB 靠 `navigation.toc`，但 Gutenberg 的 EPUB 有时只有一条 license 条目。带书签的 PDF 演示文件在 `docs/demo/论语（公版·带书签）.pdf`（LibreOffice 从带 `h2` 标题的 HTML 导出，保留 5 章书签），管理端重新上传即可替换

32. **论坛公告是单行配置**：`db_forum_announcement` 只有 id=1 一行，`saveAnnouncement` 用 `saveOrUpdate`，不要改成多行/列表；
    内容入库和读取都过 `ContentSanitizer`，判空要按纯文本（`<p> </p>` 这种空标签不算内容）。
    种子数据的时间写的是本地时间 `2025-08-09 12:00:00`：MySQL 容器 `NOW()` 是 UTC，直接用会比本地早 8 小时（JDBC 按 `serverTimezone=Asia/Shanghai` 解释库里的 datetime）

33. **EPUB 的 `.xhtml` 条目是严格 XML 解析**：epub.js 的 `Archive.handleResponse` 按扩展名分派 —— `.xhtml` 走
    `application/xhtml+xml`（`DOMParser`，严格），`.html`/`.htm` 走 `text/html`（宽松）。所以只要 `.xhtml` 里在
    `</html>` 之后还有内容（盗版书转换器常在这里塞公众号/微信广告），读者一点「在线阅读」就会看到浏览器原生的
    **"Extra content at the end of the document"** 报错页盖住整块书页 —— 这不是 Vue 异常，前端 `try/catch` 拦不住，
    控制台也不报错。`EpubValidator` 在上传时就按同样严格程度校验 `.xhtml/.opf/.ncx` 的良构性并返回 400（带文件名+行号）。
    排查同类问题的顺序：`unzip -l book.epub` → 用 `xml.parsers.expat` 逐个 parse → 看报错行号是否与浏览器提示一致

34. **发帖编辑器的正文要清就得调 Quill API，改 v-model 没用**：`@vueup/vue-quill` 的 content watcher 第一句是
    `if (!quill || !newContent || internalModelEquals(newContent)) return` —— 把 `editor.text` 置成 `''`（或
    `'<p><br></p>'`）会**直接 return**，Quill 里上一次的正文原封不动。再加上 `IndexView` 对 `TopicList` 开了
    `keep-alive` 且 `<component :is>` **没有 `:key`**，`/index`、`/index/lost`、`/index/activity`、`/index/confession`
    共用同一个组件实例和同一个 `<topic-editor>`，于是「在帖子广场写一半（或刚发完）→ 切到失物招领 → 再点发帖」
    会看到上一次的正文（标题会清空，只有富文本不清，很容易误判成「状态共用」）。
    正确做法是 `TopicEditor.clearBody()`：`editor.text = ''` 之外再 `refEditor.value.getQuill().setText('')`
    （编辑器还没 ready 时会 throw 字符串，要 `try/catch`）。同理，任何「清空富文本」的地方都不能只改 v-model。
    排查手法：打开抽屉后读 `.ql-editor` 的 `innerHTML`，而不是读绑定的字符串

35. **粘贴一进就是两份 / 图片插两张：`ImageExtend` 撞上 Quill 2**。`package.json` 里写的 `@vueup/vue-quill ^1.2.0`
    实际装的是 **1.5.5，依赖 quill 2.0.2**（`node_modules/quill` 顶层还留着一个 1.3.7，是历史残留，别被它骗了）。
    Quill 2 的 `Clipboard` 模块自带粘贴处理（`onCapturePaste`：文字自己插；图片调 `quill.uploader.upload()`，
    默认实现是 `FileReader` 转 **base64 data URI** 塞进正文），而 `quill-image-super-solution-module` 的 `ImageExtend`
    是 Quill 1 时代的模块，它会**再挂一个 paste 监听**再插一遍：
    - 文字变两份：`["text/plain","text/html"].indexOf(item.types)` 这个判断写错了 —— `DataTransferItem` 根本没有
      `types` 属性，`indexOf(undefined)` 返回 **-1**，而 `-1` 在 `if` 里是真值，所以它的 `insertText` 分支**永远执行**；
    - 图片变两张：一张 base64（Quill 2 默认 uploader）+ 一张服务器 URL（ImageExtend 走 XHR）。
    修法：三个富文本统一改成 Quill 2 内置 `uploader`（`utils/quillSetup.js` 的 `createImageUploader()`），
    删掉 `toolbar.handlers.image` 和 `ImageExtend`。工具栏「图片」按钮因此改由 snow 主题默认实现处理
    （弹 `input.ql-image[type=file]`，accept 取自 `uploader.options.mimetypes`），粘贴/拖拽/按钮三者同一条路径。
    另外 `apiImageCache()` 返回的是 MinIO 相对路径 `/cache/...`，必须拼 `axios.defaults.baseURL + '/images'` 再插，
    否则 `img.src` 会按 5173 解析成 404。超过 5MB 的图片现在会明确弹「超过 5MB，已跳过」（旧版是**静默失败**，
    很容易被当成「按钮坏了」）。排查手法：`DOMDebugger.getEventListeners` 数一数 `.ql-editor` 上有几个 `paste` 监听

36. **`<transition mode="out-in">` 包路由组件 = 每次切页白屏，必须 F5**（2026-12-05 修，答辩前发现的最后一个 P0）。
    `IndexView.vue` 与 `WelcomeView.vue` 的 `router-view` 都写成
    `<transition mode="out-in" name="el-fade-in-linear"><component :is="Component"/></transition>`。
    `out-in` 的语义是「旧组件的 leave 回调里再挂载新组件」，而本项目里旧节点在 leave 回调触发前就离开了文档
    （`IndexView` 有 `keep-alive`：`deactivate` 把元素同步搬进隐藏容器；`WelcomeView` 是同一处 `router-view` 重渲染），
    `transitionend` 因此永远收不到 → 回调不执行 → 新组件永不插入，内容区只剩一个空注释节点。
    CSS 是好的（`--el-transition-fade-linear` = `opacity .2s linear` 确实生效过），所以现象是**过渡开始了但永不结束**。
    修法：两处都去掉 `mode="out-in"`（保留 `name` 的淡入淡出，进出同时进行）。
    **不要**用 `:key="$route.fullPath"` 绕：那会让四个分类路由各建一个实例，`keep-alive` 失效并复活坑 34。
    回归判据（headless Chrome 真点击，不能 `goto`）：`/index` → 点卡片 → `/index/topic/29` 有内容 → 点「返回列表」回 10 条 →
    点侧栏「失物招领/校园活动/表白墙/教务通知/在线图书馆/个人信息设置/账号安全设置」均有内容 →
    `/` 点「注册账号」`/register` 表单出现。**用 `page.goto` 抓图永远抓不到这个 bug**（整页加载不走前端路由）。

37. **敏感词是「归一化 + Trie」，不是 `contains`**（2026-12-07 加；答辩老师问「有人在论坛发反动言论怎么办」）。
    代码：`utils/SensitiveWordFilter.java` + `resources/sensitive-words.txt`（45 条，UTF-8，`#` 注释与空行跳过）。
    三个写入口都过同一道闸，位置**在频率限制之后、白名单过滤之前**：
    `TopicPostServiceImpl.createTopic`（标题+正文）、`updateTopic`（编辑同样查，否则「先发正常内容再改成违规内容」就绕过去了）、
    `CommentServiceImpl.createComment`（正文，失败走 `Map.of("error", …)`）。插入步骤时**必须同步改方法 javadoc 里的顺序行**。
    - 归一化三步：jsoup `.text()` 去标签 → 全角转半角（`c - 0xFEE0`，范围 FF01–FF5E）→ 只保留 `isLetterOrDigit` → `toLowerCase`。
      所以「法 轮 功」「法<b>轮</b>功」「法·轮·功」「ＦＡＬＵＮＧＯＮＧ」共用同一个词条，词表不必为每种写法各写一行。
    - 命中后返回笼统文案「内容含有违规信息，请修改后再发布/评论/保存」，**绝不回显命中的词**（回显等于告诉对方改哪个字），
      原词只进 WARN 日志（`命中敏感词「x」，已拒绝本次写入`）。
    - 词表读不到 = **fail-open**（`log.warn` + `ready()` 返回 false，过滤器空转），宁可漏拦也不让一次配置失误锁死全站发帖；
      `MAX_SCAN_LENGTH = 40000` 只扫前 4 万字符，防超长正文拖慢请求。
    - 为什么不用正则：几十上百词条拼成 `a|b|c` 既会回溯，也表达不了「中间插空格」。
    - 边界（被追问时照实说）：词表是演示用的最小集，没有拼音/形近字/拆字全覆盖；生产该换成持续维护的词库直连第三方内容安全接口；
      现在是**事后处置**（管理员可屏蔽/删除）而非先审后发，举报入口也还没做。
    - 判红：`mvn test -Dtest=SensitiveWordFilterTests`（10 例）；接口级三条
      `POST /api/forum/create` 正文/标题/标签拆分各一条，均返回 400 `内容含有违规信息`，正常帖 200。

## 9. 构建与验证清单

```bash
# 后端
cd my-project-backen
mvn test                 # 44 个用例：PageVO、参数校验、XSS 白名单、正文摘要、EPUB 上传校验、敏感词过滤
mvn -DskipTests package  # target/*.jar

# 前端
cd my-project-fronted
npm run build            # 必须能过，这是答辩前的硬指标

# 冒烟
curl -s http://127.0.0.1:8000/grade/api/health
```

手工冒烟顺序：注册（需邮箱验证码）→ 登录 → 发帖（富文本+图片）→ 搜索 → 详情 → 评论/回复 → 点赞/收藏 →
换另一个账号验证通知 → 资料/隐私设置 → 我的收藏 → 成绩查询（可选）→
校园服务：教务通知列表/详情 → 我的课程表周视图/添加课程 → 在线图书馆搜索/详情 → `/admin/campus` 三个子 tab。

管理端：用 admin 账号登录 → 右上角「管理后台」→ 帖子置顶/锁定/屏蔽/删除/改分类 → 分类增删改 → 用户禁言/封禁/改密。
普通用户账号访问 `/admin` 会被路由守卫送回 `/index`，直接打 `/api/admin/**` 会 403。

2026-10-17 实测基线：`mvn test` 29/29 通过（14.6s）；`npm run build` 通过（8.1s，`element` chunk 约 940KB，有体积告警）；
P0 前端重构后（`net/api` 分层、store types、TopicTag、keep-alive/backtop、zh-cn、评论总数修复）构建仍通过。
`/grade/api/health` 返回 `{"ok":true,"ddddocr":true}`。
同日在 8081 单独起包冒烟 P2：失物招领 extra 保存/更新/已找回状态、表白墙列表与详情匿名、楼主评论对他人匿名、`typeCode=lost/confession` 筛选均通过（测试帖已删除，数据回到 19 帖/27 评论/0 通知）。
P1/P2 冒烟：`/api/forum/collects`、`/api/forum/top`、详情 author 隐私过滤；管理端帖子/分类/用户 CRUD、置顶/锁定/屏蔽、禁言、非管理员 403 全部通过。
消息列表 500 已修（isRead + MySQL 保留字）；管理端置顶/锁定/屏蔽/禁言会写 system 通知；禁言/封禁后写操作会返回明确提示。
评论已改富文本 + 多级：HTML sanitize、2000 字/20000 字符、最多 10 层、视觉 3 层、删除子树、旧 Delta/纯文本兼容。
`mvn test` 29/29；`npm run build` 通过（8.7s）；headless Chrome 冒烟通过（论坛/评论/校园服务/管理端，无 console error）。
校园服务实测：通知 6 条、课程 3/4 门、图书馆 10 条；非管理员打 `/api/admin/campus/**` 返回 403；通知 XSS 过滤、课程归属校验、图书馆 CRUD 均通过。

2026-10-21 站内阅读实测：`p6-library-file.sql` 已执行（备份表 `db_library_resource_bak_p6`）；上传 388KB / 2MB PDF、`%PDF-` 校验（伪造文件返回 400）、未登录返回 `code:401`、全量 200 / `Range` 206、详情带 `progress`、`continue-reading`、翻页后进度落库、PDF.js 11 页渲染、翻页/缩放/大纲跳转、390px 移动端、管理端上传 UI 均通过；`npm run build` 通过。测试用的临时资源已删除，保留 1 本公版《论语》演示资源（id=12，可替换成自己的 PDF）。

2026-10-21 EPUB 追加实测：后端上传 EPUB（zip `mimetype` 校验，伪造文件返回 400）、文件端点返回 `application/epub+zip`；前端 `epubjs` 渲染、分页/翻页、字号缩放、`navigation.toc` 目录、阅读进度按 `locations` 落库均通过；`npm run build` 通过（LibraryReader chunk 约 845KB，含 PDF.js + epub.js）。EPUB 测试资源已删除。

2026-10-22 论坛公告实测：`p7-forum-announcement.sql` 已执行（`db_forum_announcement` 单行 id=1，种子内容 697 字符）；
`GET /api/forum/announcement` 正常用户可读、未登录 401；`POST /api/admin/forum/announcement` 管理员 200、普通用户 403；
XSS 用例 `<script>` / `onerror` / `javascript:` href 均被剥掉；空标题 400（「标题」不能为空）、只有空标签的正文 400（公告内容不能为空）。
前端：`/admin/forum` 顶部出现「论坛公告」编辑区（标题 + 富文本 + 上次更新时间），UI 改标题点保存 → toast「论坛公告已保存」→ 帖子广场卡片立即显示新内容且无残留 HTML 标签；
1600/1280 桌面宽度无横向溢出（管理端 420 宽下整体只剩 160px 是 `AdminView` 固定侧栏的老问题，不是这次引入的）。`npm run build` 通过（8.24s）。临时测试账号已删除（回到 4 个账号）。

2026-10-22 全量功能回归（脚本化，跑在 IDEA 起的 8080 上）：认证/资料/隐私 25 项、评论互动通知图片 25 项、管理端 25 项、校园服务 34 项、隐私与限流 7 项，合计 **116 项检查全部通过**（中途 8 项失败全是我脚本payload写错，非产品缺陷）。
前端 15 个页面（帖子广场/三个分类页/通知/课表/图书馆/收藏/消息/资料/安全/帖子详情/管理端三个页面）headless Chrome 走查：无 console error、无 4xx/5xx 请求。
测试中修掉 3 个真实缺陷：
- `DetailsSaveVO.username` 补 `@NotBlank`：原来不传 username 会执行 `UPDATE username = NULL`，账号用户名被抹掉后无法再按用户名登录（数据破坏性，最严重的一个）
- `PrivacySaveVO.type` 之前缺失会 NPE 变 500，现在 Service 判空 + default 分支都返回 400「隐私项不能为空 / 不支持的隐私项」
- `ChangePasswordVO` 两个字段补 `@NotBlank`：原来缺字段会抛 `rawPassword cannot be null`，现在是「密码」「新密码」不能为空
另外确认：屏蔽帖子后普通用户看详情是 400「帖子不存在」、评论接口是空列表（文档已同步）；作者本人在详情页看到的手机号/邮箱同样受自己隐私开关影响（设计如此，不是缺陷）。

2026-10-24 在线图书馆「XML 报错」定位（现象：`/read/14` 阅读器工具栏正常，书页区域变成浏览器原生的
`This page contains the following errors: error on line 20 at column 1: Extra content at the end of the document`）：
根因是演示书目《百年孤独》EPUB 的 `titlepage.xhtml` 在 `</html>` 之后被塞进一句盗版广告（第 20 行），
epub.js 对 `.xhtml` 用 `application/xhtml+xml` 严格解析 → 首屏就是那个报错页；同书 4 个 `.html` 章节有同样垃圾但被 text/html 容忍。
处理：① 修书（删掉 5 处 `</html>` 之后的内容，重打包成合法 EPUB）→ 管理员上传 → `db_library_resource.id=14.file_url` 指到新对象
（`/library/3f7ab7b5a91a4785917ecf3891b68a05.epub`，477439B），旧对象的 MinIO 文件已清；② 新增 `EpubValidator`，
上传时校验 `.xhtml/.opf/.ncx` 良构性，坏书 400 并指出文件名+行号（原来只校验 zip 的 `mimetype`）。
验证：`mvn test` 34/34（新增 `EpubValidatorTests` 5 例）；8081 临时实例实测——原始坏书 400（`titlepage.xhtml 第 20 行`）、
无 mimetype 的伪 zip 400、修复后的书 200；8080 上 `id=14` 文件流 200 `application/epub+zip` 477439B；
headless Chrome 用 uid=19（进度 page=1）复现「改前出错 / 改后正常显示封面」。
注意：8080 是 IDEA 里跑的旧进程，**校验代码要重启后端才生效**；演示前建议把两本书都从 `/admin/campus` 重新上传一遍确认。

2026-10-24 两个体验缺陷修复（用户反馈）：
① **发帖输入框跨菜单残留正文**。现象：在帖子广场写一半（或刚发完一帖），切到失物招领/校园活动/表白墙再点发帖，
富文本里还是上一次的内容，标题却是空的。根因两层：`IndexView` 的 `<component :is>` 没有 `:key`，四个分类路由共用
同一个 `TopicList` 实例和同一个 `<topic-editor>`；而 `TopicEditor` 重置时只写了 `editor.text = ''`，
`@vueup/vue-quill` 的 content watcher 对空值直接 return，Quill 文档根本没被清（见坑 34）。
修：新增 `TopicEditor.clearBody()`（`editor.text=''` + `getQuill().setText('')`，try/catch），打开抽屉时统一走它。
CDP 验证：改前「切到失物招领再发帖」= `bodyHTML "<p>上一次留在正文里的内容 ABC</p>" / 当前字数 15`；
改后 = `"<p><br></p>" / 当前字数 0`，类型下拉正确预选「失物招领」；同一页关掉再开也是空的；
编辑已有帖子（id=48）标题「大时代」+ 正文「有谁看到了，可以联系我，谢谢」+ 类型「校园活动」仍正确回填。
② **管理端改角色后「管理后台」入口不出现**。实测角色是**真的改成功了**（`POST /api/admin/user/save` 200、
库里 `role=admin`、`/api/user/info` 返回 `role:"admin"`），但前端只在登录那一刻把 role 写进 token 存储，
而 `JwtAuthorizeFilter` 又只看 token 里的 authorities → 被提权的人不重新登录就既看不到入口、旧 token 打管理接口还是 403。
修（**数据库成为权限唯一真源**）：`JwtAuthorizeFilter` 每个已登录请求用 `db_account.role` 重建 authorities
（`JwtUtils.toUser(jwt, role)` 重载，admin → `ROLE_admin`+`ROLE_user`），顺便在这里拦封禁（403 `此账号已被封禁，请联系管理员`）；
前端加 `net/index.js` 的 `syncRole()`，`IndexView` / `AdminView` 拿到 `/api/user/info` 后覆盖缓存里的 role，
`AdminUser` 改角色后 toast 提示「该用户刷新页面后即按新角色生效」，管理端描述也同步改了；
`AdminView` 顺带补上 `apiUserInfo`（原来直接在地址栏开 `/admin` 时顶栏用户名/头像空白），被降权时提示并送回 `/index`。
8081 临时实例实测：库里 admin + 旧 token(ROLE_user) → `/api/admin/user/list` **200**（改前 403）；
库里退回 user + 旧 token(ROLE_admin) → **403**（降权立即生效）；封禁后普通请求 → 403 `此账号已被封禁`，解封恢复 200；
同场景在 8080（旧代码）仍放行，说明要重启后端。前端 CDP：注入 `role:'user'` 的旧缓存 → 进 `/index` 后缓存变 `admin`，
悬停头像下拉出现「我的收藏 / **管理后台** / 个人设置 / 消息列表 / 退出登录」，点击进 `/admin/forum`，右上角显示用户名。
`mvn test` 34/34；`npm run build` 通过（11.4s）。测试用的 uid=3 角色/密码、uid=19 封禁状态已还原。

2026-10-24 富文本粘贴/图片上传三连修（用户反馈「粘贴一下变两张」「图片按钮用不了」）：
复现：CDP 打开发帖抽屉，往 `.ql-editor` 派发带 `text/plain` 的 paste → `<p>粘贴进来的文字粘贴进来的文字</p>`
（两份）；派发带 `File` 的 paste → `<img src="/images/cache/...">` + `<img src="data:image/png;base64,...">`
（两张，一张被存成 base64 塞进正文）。根因是 `@vueup/vue-quill` 1.5.5 用的是 **quill 2.0.2**，
它自带粘贴处理，而 `ImageExtend`（Quill 1 时代模块）又挂了一个 paste 监听重复插入；它的文字分支判断写成
`["text/plain","text/html"].indexOf(item.types)`，`item.types` 是 `undefined` → `indexOf` 返回 **-1**（真值）→ 永远插入。
修：新增 `net/api/image.js` 的 `apiImageCache()` 与 `utils/quillSetup.js` 的 `createImageUploader()`，
发帖/评论/管理端公告三个富文本统一改用 Quill 2 内置 `uploader`，删掉 `toolbar.handlers.image`、
`ImageExtend`、`QuillWatch`（`quill-image-super-solution-module` 依赖已不再使用）。
实测（headless Chrome + 真实鼠标点击）：发帖框粘贴文字 **1 份**且保留格式（`<p>Y<strong>粗体</strong>Y</p>`）；
粘贴图片 **1 张** `http://localhost:8080/images/cache/...`（无 base64）；工具栏图片按钮 → 文件框打开
（`accept=image/png, image/jpeg, image/gif, image/webp`）→ 选文件 → +1 张；
6MB 图片 → toast「图片「big.png」超过 5MB，已跳过」且不插入（旧版静默失败，容易被当成按钮坏了）；
评论编辑器、管理端公告编辑器同样各 1 份文字 + 1 张图片；图片缩放（点击图片出现 12×12 手柄 + 尺寸标签）仍正常。
`npm run build` 通过（9.0s）。上传的测试图片是 MinIO 里的孤儿对象（未引用，可忽略）。

2026-12-07 敏感词过滤（答辩后补的最后一项功能，填的是「内容层」的空）：
新增 `utils/SensitiveWordFilter.java` + `resources/sensitive-words.txt`（45 条），接入 `createTopic` / `updateTopic` / `createComment` 三个写入口，
行为与设计细节见坑 37。`mvn test` **44/44** 通过（原 34 + 新增 `SensitiveWordFilterTests` 10 例；
日志打出 `敏感词词表已加载：45 个词条（sensitive-words.txt）`）。
接口级实测（8080，`当年明月` 登录）：正文含「法轮功」→ 400 `内容含有违规信息，请修改后再发布`；
标题含「颠覆国家政权」→ 同上；正文写成 `法<b>轮</b>功 / 颠 覆 国 家 政 权`（标签拆分 + 插空格）→ 同上；
评论写「卖 冰 毒 找我」→ 400 `…请修改后再评论`；编辑已发帖子改成「恐怖分子」→ 400 `…请修改后再保存`；
正常帖 200、正常评论 200（说明没有误伤）。
事后查库 `db_topic` / `db_topic_comment` 里 `like '%法轮功%'`、`'%冰毒%'`、`'%恐怖分子%'`、标题 `'%颠覆国家政权%'` 均为 0 行，
测试帖（id=64）及其评论已删除，帖子数回到 15。
**没有覆盖的**：词表缺失/损坏的 fail-open 分支、`MAX_SCAN_LENGTH` 截断（单测里已注明），以及「命中后是否该先审后发」——那是产品决策，不做。

## 10. 仓库卫生

- 2026-11-24 做过一次整理：188 个改动 + 30 个未跟踪全部按模块提交，工作区干净；打标签 `v1.0-defense`
- 整理前的状态留在标签 `backup/pre-cleanup-2026-11-24`，要回滚先 `git log --oneline v1.0-defense` 对比
- 第三方同学的材料（他人姓名 / 学号，`*.doc`、`snapshots/<他人学号>`）已移出仓库到 `../_第三方材料/`（不入库，也不写进公开文档）
- `application.yml` 的凭据外部化后再提交，或至少确认没有新增明文
- `p2`/`p3` 迁移会建 `db_*_bak_p2`、`db_*_bak_p3` 备份表，确认数据无误后可删
