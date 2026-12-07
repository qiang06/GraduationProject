# my-project-fronted

校园论坛前端：Vue 3（`<script setup>`）+ Vite 6 + Vue Router 4 + Element Plus（zh-cn）+ Pinia + Axios + Quill 2。
后端在 `../my-project-backen`（:8080），完整说明见 **仓库根 [`../README.md`](../README.md)** 与 [`../AGENTS.md`](../AGENTS.md)。

## 启动

```bash
npm install
cp .env.example .env.local     # 需要改后端地址时编辑 VITE_API_BASE_URL
npm run dev                    # http://localhost:5173
```

后端必须先起来（`curl -s localhost:8080/api/forum/types` 返回 `code:401` 即就绪）。
`/grade*` 由 `vite.config.js` 代理到 `127.0.0.1:8000`，**只在 dev server 生效**；成绩服务可选，不启动只影响 `/index/grade`。

## 构建

```bash
npm run build      # 输出 dist/
```

产物不含 `/api`、`/images`、`/grade` 的反代，部署时需在 nginx 配这三条（或本地演示直接用 `npm run dev`）。

## 目录约定

| 路径 | 内容 |
|---|---|
| `src/views/` | 页面：`WelcomeView`（登录/注册/找回）、`IndexView`（左侧菜单外壳）、`AdminView`（管理端外壳） |
| `src/views/admin/` | 管理端：`AdminForum` / `AdminUser` / `AdminCampus` 及各子页 |
| `src/views/campus/` | 校园服务：教务通知、课程表、图书馆、全屏阅读器 `LibraryReader` |
| `src/components/` | `TopicEditor` / `CommentEditor` / `RichTextEditor`（三个富文本）、`TopicTag`、`Weather` 等 |
| `src/net/` | 网络层：`index.js`（拦截器、登录态、`code=401` 跳转）+ `api/`（按模块封装）+ `grade.js`（独立成绩会话） |
| `src/store/` | Pinia：缓存论坛分类 `forum.types` |
| `src/utils/` | `quillSetup.js`（三个富文本共用的图片上传）、格式化等 |

约定：页面里只 `import { ... } from '@/net/api'`，不要把 `/api/...` 字符串散落在组件里；
富文本图片上传统一走 `utils/quillSetup.js` 的 `createImageUploader()`（Quill 2 内置 `uploader`），
不要再给 `toolbar.handlers` 写 `image`，也不要引入 `ImageExtend`（Quill 1 时代模块，会重复插入）。

## 已知坑（改代码前先看）

- 清空富文本必须调 `getQuill().setText('')`，只改 `v-model` 无效（`@vueup/vue-quill` 对空值直接 return）。
- `router-view` 不要用 `<transition mode="out-in">`：`keep-alive` 下过渡回调永不触发，表现为每次切页白屏。
- 路由守卫的 `role` 来自本地缓存，`IndexView`/`AdminView` 进入时会用 `/api/user/info` 覆盖，所以后台改角色后要刷新一次页面。

更多细节（坑位编号、接口清单、验证基线）见 [`../AGENTS.md`](../AGENTS.md)。
