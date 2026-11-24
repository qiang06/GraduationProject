# 校园论坛 API 测试报告

- 测试时间：2026-10-23
- 被测对象：`my-project-backen`（Spring Boot，:8080）、`grade-service`（FastAPI，:8000）
- 测试方式：真实 HTTP 调用（curl 脚本），含正向功能、参数校验、权限边界、XSS 防护、限流、并发无关的状态流转
- 测试账号：临时创建 `apituser`(user) / `apitadmin`(admin) / `apitthird`(user) 三个账号，**测试结束已删除**；帖子、评论、课程、通知等测试数据已清理

## 一、结论

| 模块 | 用例数 | 通过 | 结果 |
|---|---|---|---|
| 认证 `/api/auth` | 7 | 7 | ✅ |
| 用户 `/api/user` | 10 | 10 | ✅ |
| 论坛 `/api/forum` | 14 | 14 | ✅ |
| 评论与互动 | 8 | 8 | ✅ |
| 通知 | 4 | 4 | ✅ |
| 校园服务 `/api/campus` | 14 | 14 | ✅ |
| 权限边界 | 3 | 3 | ✅ |
| 管理端 `/api/admin` | 18 | 18 | ✅ |
| XSS 防护 | 2 | 2 | ✅ |
| 其他（IP/天气） | 3 | 3 | ✅ |
| 登出与黑名单 | 2 | 2 | ✅ |
| **后端合计** | **85** | **85** | ✅ |
| 成绩服务 `/grade/api` | 13 | 13 | ✅（无真实超星账号，仅测边界） |

后端 85 项检查全部通过；另有一项「屏蔽后普通用户看详情」我最初用**作者本人**身份去测，属用例写错——
改用第三方账号复验后确认行为符合设计（第三方 400「帖子不存在」、评论返回空列表、列表不出现、作者本人可见）。

**发现的真实问题：3 个轻微缺陷 + 1 个数据卫生问题，均不影响主流程与答辩演示。**
其中缺陷 1 已于 2026-11-24 修复（见该节末尾的实测记录），缺陷 2/3 仍为提示项。

## 二、发现的缺陷

### 1. `/api/forum/detail` 的 id 参数非法时返回 500（应 400）— 轻微 ✅ 已修复

```
GET /api/forum/detail?id=abc   → {"code":500,"message":"服务器内部错误"}
GET /api/forum/detail?id=      → {"code":500,"message":"服务器内部错误"}
GET /api/forum/detail          → Spring 默认 400 JSON（不是 RestBean 格式）
```

后端日志已确认根因：`NumberFormatException: For input string: "abc"`，是 `id` 直接按 `Integer` 绑定时解析失败，
异常落到全局处理器变成 500。**同类风险**：任何把 query 参数直接绑定为 `Integer/Long` 的接口
（`detail`、`notices/{id}`、`library/{id}`、分页参数等）传入非数字都会有同样表现。

- 影响：前端正常调用不会触发；但审阅/答辩时若演示"故意传错参数"，会看到 500 而不是友好的参数错误。
- 建议：在全局异常处理里增加 `MethodArgumentTypeMismatchException` → 400「参数格式错误」；
  或对 `id` 用 `@RequestParam(required=true) @Positive Long id` + 校验。
- **2026-11-24 修复记录（实测）**：`controller/exception/ValidationController` 增加
  `handleTypeMismatch`，复用已有的 `FIELD_LABELS` 字段中文名表。重新打包后在 8080 实测：
  `/api/forum/detail?id=abc` → `400「编号」格式错误，应为数字`；
  `?id=` → 同上；`/api/campus/notices/abc` → 400；`/api/campus/library/abc` → 400；
  `/api/forum/list?page=abc` → `400「页码」格式错误，应为数字`；
  正常请求（`detail?id=28`、`list?page=1`、`announcement`、`notices`、`library`、`notification/list`）仍为 200。
  `mvn test` 34/34 通过。

### 2. 分页参数从 1 开始（文档未写明）— 提示项

`page=0` 会返回 400「「页码」不能小于 1」。这是**正确行为**，但 AGENTS.md 的接口清单没写起始页，
外部调用者（或论文附录里的示例请求）容易写成 `page=0` 而困惑。建议在文档接口表里标注 `page 从 1 开始`。

### 3. 成绩服务两处小瑕疵 — 轻微

```
POST /grade/api/login  {"username":"XXXXXX"}        → 400 "请填写学号"   ← 实际缺的是密码
POST /grade/api/resume  (不带 body)                   → 422 FastAPI 原生校验错误
```

- 第 1 条：只传学号时提示"请填写学号"，文案应该是"请填写密码"，前端若按 code 判断不受影响，但直接看提示会误导。
- 第 2 条：`/resume` 声明了必须的 body（Pydantic 模型），不带 body 时返回的是 FastAPI 的 422
  `{"detail":[...]}`，与其它接口统一的 `{"code":"XXX","message":"..."}` 信封不一致。
  前端始终带 body 所以不会遇到，但和 README 里"`SAVED_SESSION_INVALID` 401"的描述对不上。
- 建议：`/resume` 的 body 字段设默认值（都 `Optional`），让"没有可用凭据"走文档里的 401；
  `/login` 的缺字段提示区分学号/密码。

### 4. 数据卫生：4 条孤儿点赞 + 3 条孤儿收藏 — 需人工确认

```
db_topic_interact_like    中 tid ∈ {12,13,14} 共有 4 条，对应帖子已不存在
db_topic_interact_collect 中 tid ∈ {13,14}   共有 3 条
```

这些**不是本次测试产生**的（本次只操作 43/45 号帖，且走的是接口删除、级联已生效，孤儿评论为 0）。
说明历史上有帖子被**绕过 Service 直接 SQL 删除**（或删帖时级联逻辑曾有遗漏），留下悬挂互动记录。

- 影响：目前只影响聚合统计口径（若按 tid JOIN 统计无影响，按 uid 统计会多算）。
- 建议：清理并加个定期核对 SQL：
  ```sql
  DELETE l FROM db_topic_interact_like l LEFT JOIN db_topic t ON l.tid=t.id WHERE t.id IS NULL;
  DELETE c FROM db_topic_interact_collect c LEFT JOIN db_topic t ON c.tid=t.id WHERE t.id IS NULL;
  ```

## 三、已验证通过的关键行为（可作为答辩材料）

**认证与安全**
- 无 token / 伪造 token 访问受保护接口 → 401；登出后 JTI 进黑名单，旧 token 立即 401
- 用户名/邮箱/验证码格式校验、`ask-code` 的 type 白名单、重置密码验证码校验均返回 400
- 普通用户访问 `/api/admin/**` 全部 403（帖子、用户、校园服务三类都验过）

**论坛**
- 发帖/编辑/删除、他人编辑他人帖子被拒（400）
- 发帖 10 秒限频、评论 3 秒限频、空标题、非法分类均 400 且有明确文案
- 标题搜索（中文 URL 编码）、按 `typeCode` 筛选、置顶、我的收藏正常
- 多级评论：`quote` 回复成功，`comments` 返回树形结构，`total` 为顶层数、`allTotal` 为总数
- **XSS**：`<script>` 与 `onerror` 在入库/输出后均被剥除（详情接口响应里搜不到）

**互动与通知**
- 点赞/收藏切换（再点一次即取消），`interaction` 返回计数与当前用户状态
- 评论、点赞会给楼主写通知（自己给自己不发），单条已读、全部已读正常

**校园服务**
- 通知列表/详情、课程增删（删他人课程 400）、图书馆列表/详情、`continue-reading`
- 在线阅读：全量 `200`、`Range: bytes=0-1023` → `206`、未登录 → 401（三态都验过）
- 阅读进度 upsert 落库正常

**管理端**
- 置顶/取消置顶、锁定（锁定后作者评论被拒 400）、解锁、屏蔽/取消屏蔽、改分类
- 屏蔽语义验证：第三方详情 400「帖子不存在」、第三方评论空列表、第三方列表不出现、**作者本人仍可见**（符合设计）
- 禁言（禁言后评论 400）/解除禁言、管理员不能封禁自己（400）
- 论坛公告读、校园服务三类列表（通知/课程/图书馆）均可读

**成绩服务**
- `health` 返回 `{"ok":true,"ddddocr":true}`，说明滑块识别依赖就绪
- 缺学号/密码 400 `BAD_REQUEST`；无会话访问受保护接口 401 `SESSION_REQUIRED`；
  伪造 `X-Grade-Session` → 401 `SESSION_EXPIRED`；`/saved` 无凭据 → `available:false`
- **未能测试**：真实超星登录（需要学号+密码+过滑块），以及登录后的 `me/terms/term` 真实数据。
  这部分需要你用自己的账号跑一次，或依赖 `snapshots/` 里的历史快照。

## 四、环境说明

- 测试开始时三个服务都已停止，用 `bash scripts/demo-env.sh start` 重新拉起（后端 jar 直接跑，非 IDEA）
- 后端日志：`~/.cache/demo-video/run/backend.log`，成绩服务日志：同目录 `grade.log`
- 数据基线（清理后）：4 账号 / 22 帖 / 39 评论 / 13 分类 / 7 课程 / 12 图书馆资源
  （帖数比 AGENTS.md 记的 20 多 2 条，是测试前就存在的漂移，不是本次产生）
- 天气接口实测 0.4–3.9 秒返回，`WEATHER_API_KEY` 已正常加载（不是"3ms 空响应"那种 key 缺失）

## 五、建议优先级

1. ~~**P2**：补 `MethodArgumentTypeMismatchException` → 400，消除 `detail?id=abc` 的 500（一行异常处理器的事）~~
   —— 2026-11-24 已修复并实测（见缺陷 1 末尾）
2. **P2**：`/grade/api/resume` body 改可选，统一错误信封
3. **P3**：修 `/grade/api/login` 缺密码时的提示文案
4. **P3**：清理孤儿互动 + 文档标注 `page` 从 1 开始
