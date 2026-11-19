# 在线图书馆 · Archive 风格重构文档

把 `my-project` 的在线图书馆（`/index/library` 三个页面）从 Element Plus 默认外观，改成 20 世纪档案馆式的编辑排版风格。

**范围**：桌面浏览器（1280–1920，答辩投屏 1920）是主场景；手机端非目标，只保证不横向滚动、不重叠、信息不丢，不为手机单独设计版式。样张里 **1180×760 的三屏是验收目标**，390px 那组只是兜底参考。

**风格参考 [mikufoxxx/Wenku8_Flutter](https://github.com/mikufoxxx/Wenku8_Flutter) 的阅读器界面，不移植其代码、不引入 Flutter**。

> **状态（2026-11-18）**：P0–P3 已全部落地并逐项实测，`npm run build` 通过，实机截图见下方「最终状态」。
> 本文档保留的是**设计与实施方案原文**，若与代码冲突，以代码为准；实施结果以本节和 [02-重构方案.md](02-重构方案.md) §11 为准。

## 文件

| 文件 | 内容 | 什么时候看 |
|---|---|---|
| [01-设计规范.md](01-设计规范.md) | 视觉系统的唯一真源：三条戒律、配色、字号阶梯、48px 纸底网格、发丝线、玻璃配方、图标、动效、8 个组件规格、响应式降级、`--arc-*` 令牌 | 写 CSS 前通读；每个数值都带出处 |
| [02-重构方案.md](02-重构方案.md) | 现状盘点、改造原则、文件树、组件 props/emits、三个页面的新结构、CSS 隔离策略、P0–P5 分期、验收清单、风险表、**§11 实施结果** | 排工时、动手前看；§11 是回填的实测记录 |
| [03-样式预览.html](03-样式预览.html) | 单文件静态样张，`google-chrome` 直接打开即可。主体是 1180×760 的列表/详情/阅读器三屏，其后是 390px 兜底三屏、令牌与字号样张 | 定稿前先看这个，比读文档快 |
| [preview/](preview/) | 样张截图（`1-list-1180` … `4-mobile-390`）+ **实机截图**（`final-*`，见下） | 不想开浏览器时 |

三份文档的数值互相一致，全部从对标源码提取（`archive_design.dart` / `app_ui.dart` / `motion_ui.dart` / `archive_wave.dart` 等），不是目测。

## 最终状态（2026-11-18 实机）

### 已交付的三个页面

| 路由 | 文件 | 状态 |
|---|---|---|
| `/index/library` | `src/views/campus/LibraryList.vue` | 12 行档案行 + 分类 chips + 底线搜索框 + 骨架屏 / 空态 / 「已经到底了」 |
| `/index/library/:id` | `src/views/campus/LibraryDetail.vue` | 210×332 封面 + 信息列 + 02/PROGRESS 进度线 + 03/NOTES 与 04/FILE 双栏 |
| `/read/:id` | `src/views/campus/LibraryReader.vue` | 60px 顶栏 / 34px 副栏 / flex 正文 / 46px 底栏，全屏无内容栏；EPUB 与 PDF 两套渲染 |

新增文件：`src/assets/styles/archive.css`（令牌 + 骨架，656 行）、`src/utils/archive.js`、
`src/components/archive/` 下 8 个组件（`ArchiveIcon` / `ArchiveCode` / `ArchivePageHead` / `ArchiveSectionHead` /
`ArchiveButton` / `ArchivePager` / `ArchiveBookRow`）。后端、`router`、`net/api` **零改动**。

### 实机截图（2x 渲染，可直接贴进答辩 PPT）

| 截图 | 说明 |
|---|---|
| `preview/final-list-1280.png` | 列表 1280×800，内容栏 760 居中 |
| `preview/final-list-1440.png` | 列表 1440：chips 计数 `12 种`、12 行档案行、行尾 `已经到底了` |
| `preview/final-list-1920.png` | 列表 1920（**答辩投屏分辨率**） |
| `preview/final-detail-1280.png` / `-1440` / `-1920` | `WK-00014 百年孤独`，进度线与双栏规约齐全 |
| `preview/final-reader-epub-1440.png` / `-1920` | EPUB 分页阅读（内嵌 iframe 由 `fromSurface` 截取才能出图） |
| `preview/final-reader-pdf-1440.png` | PDF 单页纸面（`WK-00012 论语`，6 页） |

### 实测数字（可写进论文/答辩）

- **内容栏恒 760px**：1920 下 `x=695…1455`（中心 1075 ≈ `(228+1920)/2`）、1440 下 `455…1215`、1280 下 `375…1135`；
  页面里**没有第二处** `max-width`，只有 `archive.css:118` 的 `--arc-container-max`。
- **无横向溢出**：1280 / 1440 / 1920 三档 `documentElement.scrollWidth === innerWidth`，阅读器同样成立（全宽 1280）。
- **回归**：搜索「百年」→ 2 条、「论语」→ 1 条、清空 → 12 条；chips「考试」→ 2 条；分页器仅在 `totalPages>1` 出现（当前 12 条 = 1 页，故隐藏）。
- **阅读器**：EPUB `locations.generate(600)` → `400` 个位置；键盘 ←/→ 依次 `3/6 → 4 → 5 → 6`，到 6 时「下一页」禁用；
  字号 `100%(19px) → 120%(23px) → 110%(21px)`；目录抽屉 20 条、章节跳转 `page 4 → 13`；翻页 1.2s 防抖后进度落库，刷新页面仍在。
- **文件流**：`GET /api/campus/library/14/file` + `Range: bytes=0-1023` → **206**、`Content-Range: bytes 0-1023/477439`、
  `Accept-Ranges: bytes`、`application/epub+zip`（`CorsFilter` 暴露的那几个头都还在）。
- **构建**：`npm run build` 通过（28.23s），`LibraryReader` 846.68 kB（gzip 257.67，比重构前 845 kB 只多 1.7 kB），
  `element` 941.91 kB 未变；无新增 warning。
- **无 `el-*` 残留**：`views/campus/Library*.vue` 里 `grep "el-"` 只剩一句注释；`#409EFF` 全项目为 0。

### 未做（写进论文「未来工作」）

| 项 | 原因 |
|---|---|
| P4 纸书脊书架（`ArchiveSpine` / `ArchiveShelf`） | 桌面列表刻意不放书架：12 行档案行已占满首屏，书架会把它推下去；规范 §9.4 的 2.5D 参数保留，需要时按图施工 |
| P5 管理端 `CampusLibraryAdmin.vue` 换皮 | 后台是管理员自用，视觉优先级最低；[02-重构方案.md](02-重构方案.md) §9 已声明不改，现状仍是 Element Plus 表格 |
| 深色模式走查 | `archive.css` 的 `html.dark` 令牌已就位、页面可切换，但未逐页截图验收，答辩只演示浅色 |
| 手机版式 | 非目标。**已知限制**：`/index` 外壳的 228px 侧栏不响应式，390px 下内容区只剩 ~160px，
     全站（帖子广场同样）如此，不是图书馆重构引入；图书馆三页在 390 下无横向滚动、无重叠，但标题会被截断。

## 15 分钟路线

1. 打开 `03-样式预览.html`，确认风格方向（这一步不通过就别往下做）；
2. 读 `01` 的 §1 三条戒律 + §2 配色 + §3 字号 + §9 组件，够写第一版了；
3. 读 `02` 的 §3 文件树 + §6 分期，先做 P1（列表页）。

## 三条不能破的规则

1. **只有墨色可以是重色**。不允许出现第二个饱和色（原来那个 `#409EFF` 蓝色必须清掉）。
2. **先有线，再有块**。能用 `.6px` 发丝线分隔的地方，不要用卡片 + 圆角 + 投影。
3. **数字是第一等公民**。`WK-00012`、`01 / 02`、`P.142 / 386` 全部等宽字体、字距 1.05px、九号字。

## 前置约束

- 后端**零改动**：现有 `db_library_resource` + 三个 API（列表/详情/进度）已够用；
- 内容模型不变：PDF/EPUB 文件 + 外链书目，**不新增章节正文表、不做抓取**；
- 工期：P0–P3 约 **3 人日**（0.5 + 1 + 0.5 + 1），P4 书架 +0.5、P5 收尾 +0.5 是加分项；只剩 2 天就做 P0+P1，列表页优先于阅读器。
