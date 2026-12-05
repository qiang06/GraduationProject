/**
 * 前端路由表与全局守卫。
 *
 * 三套布局：
 * - `/`（WelcomeView）：登录 / 注册 / 找回密码，游客页面，无侧边栏；
 * - `/index/*`（IndexView）：登录后的主界面，左侧菜单 + 顶栏；
 * - `/admin/*`（AdminView）：管理后台，独立侧边栏；
 * 另外 `/read/:id` 是**独立的顶层路由**，故意不挂在 `/index` 下 ——
 * 在线阅读要整屏显示，不能有左侧菜单（见 AGENTS.md 坑 30）。
 *
 * 页面都用动态 import 按路由懒加载，首屏只下载登录页所需的代码。
 * `meta.title` 供 afterEach 设置浏览器标题，`meta.typeCode` 供分类页区分数据源。
 */
/*
 * 维护要点（改动前先看）：
 * 1. 路由 name 是全局唯一的字符串，代码里用 name 跳转（如 deleteAccessToken 的 welcome-login），
 *    改 name 必须全局搜一遍，否则跳转会静默失败；
 * 2. `/index` 下四个分类路由指向同一个 TopicList 组件，只有 meta 不同；
 *    IndexView 对 TopicList 开了 keep-alive 且 `<component :is>` 没加 :key，
 *    所以它们共用同一个组件实例（坑 34，改状态时务必注意）；
 * 3. 守卫里只用本地缓存判断（unauthorized / isRoleAdmin 都不发请求），
 *    真正鉴权在后端；前端这层只负责「别把界面给不该看的人」，不是安全边界。
 */
// createRouter 建实例，createWebHistory 用 HTML5 History 模式（地址栏不带 #）
import { createRouter, createWebHistory } from 'vue-router'
// 两个都不发请求：unauthorized 看本地有没有票据，isRoleAdmin 看缓存里的 role
import { isRoleAdmin, unauthorized } from "@/net";

/** 全局唯一的路由实例，main.js 里 app.use(router)，net/index.js 里也直接 import 它做跳转 */
const router = createRouter({
    // History 模式（地址栏没有 #）；生产部署需要服务端把所有路径回退到 index.html

    // base 取 Vite 的 BASE_URL：默认 '/'，部署到子目录时由构建环境变量决定，不必改代码
    history: createWebHistory(import.meta.env.BASE_URL),
    // 路由表：数组顺序不影响匹配精度，vue-router 按 path 具体程度自行排序
    routes: [
        // ── 游客区：已登录用户进不来，会被守卫送去 /index ──
        {
            // 根路径即登录页
            path: '/',
            // 名字给守卫用：to.name.startsWith('welcome') 判断是不是游客区
            name: 'welcome',
            // 三个游客页共用同一个外壳（左侧插画 + 右侧表单卡片），所以放在 children 里
            component: () => import('@/views/WelcomeView.vue'),
            // 子路由用相对 path：'' 就是 '/'，'register' 就是 '/register'
            children: [
                {
                    // 空字符串表示「父路径本身」，即 '/'
                    path: '',
                    // 登录页的名字，net/index.js 里的 deleteAccessToken 就跳到它
                    name: 'welcome-login',
                    // 懒加载：首屏只下载这一个页面，其余页访问到时才拉
                    component: () => import('@/views/welcome/LoginPage.vue'),
                    // meta.title 供 afterEach 拼浏览器标题
                    meta: {title: '登录'}
                },
                {
                    // '/register'
                    path: 'register',
                    // 注册页：需要邮箱验证码（type=register）
                    name: 'welcome-register',
                    // 懒加载注册表单
                    component: () => import('@/views/welcome/RegisterPage.vue'),
                    // 标签页标题「注册 · 校园论坛」
                    meta: {title: '注册'}
                },
                {
                    // '/forget'，找回密码（走验证码重置，不是邮件链接）
                    path: 'forget',
                    // 名字带 welcome 前缀，保证已登录用户访问时也被守卫送回 /index
                    name: 'welcome-forget',
                    // 懒加载找回密码表单
                    component: () => import('@/views/welcome/ForgetPage.vue'),
                    // 标签页标题
                    meta: {title: '找回密码'}
                }
            ]
        },
        // ── 主界面：必须登录 ──
        {
            // 登录后所有功能页的父路径
            path: '/index',
            // 父路由名字，代码里基本不直接用它跳转，靠下面的子路由 name
            name: 'index',
            // 主界面外壳：左侧菜单 + 顶栏 + 天气卡片 + 公告卡片，子页面渲染在中间的 router-view
            component: () => import('@/views/IndexView.vue'),
            // 子路由对应左侧菜单的各个入口
            children: [
                {
                    // '/index' 本身 = 帖子广场（默认首页）
                    path: '',
                    // 列表页名字，CategoryChips / 发帖成功后的返回都依赖它
                    name: 'topic-list',
                    // 帖子广场组件；三个分类页复用同一个文件
                    component: () => import('@/views/forum/TopicList.vue'),
                    // 没有 typeCode：表示「全部」，前端会插入 id=0 的伪分类
                    meta: {title: '帖子广场'}
                },
                {
                    // 动态段 :id 是帖子 id，详情页靠它发 /api/forum/detail?id=
                    path: 'topic/:id',
                    // 详情页名字，列表卡片点击时用 name + params 跳转
                    name: 'topic-detail',
                    // 详情页组件：作者面板 + 正文 + 多级评论
                    component: () => import('@/views/forum/TopicDetail.vue'),
                    // 固定标题（不拼帖子标题，避免长标题撑坏标签栏）
                    meta: {title: '帖子详情'}
                },
                // 下面三个分类页与 topic-list 复用同一个 TopicList 组件，
                // 差别只在 meta.typeCode（决定请求哪个分类）与标题/提示文案。
                // 注意 IndexView 对 TopicList 开了 keep-alive 且没加 :key，
                // 所以四个路由共用同一份组件状态（见 AGENTS.md 坑 34）。
                {
                    // '/index/lost'
                    path: 'lost',
                    // 失物招领
                    name: 'topic-lost',
                    // 与帖子广场共用组件，靠 meta 区分文案与 typeCode
                    component: () => import('@/views/forum/TopicList.vue'),
                    // typeCode 交给后端 /api/forum/list?typeCode=lost 做筛选；hint 是列表页顶部的一行说明
                    meta: {typeCode: 'lost', title: '失物招领', hint: '丢了或捡到东西都可以发，找到后由作者标记「已找回」'}
                },
                {
                    // '/index/activity'
                    path: 'activity',
                    // 校园活动：需要开始/结束时间、地点、主办方等 extra 字段
                    name: 'topic-activity',
                    // 同一个列表组件
                    component: () => import('@/views/forum/TopicList.vue'),
                    // typeCode=activity 让后端按分类 code 过滤，extra 字段白名单在 TopicPostServiceImpl
                    meta: {typeCode: 'activity', title: '校园活动', hint: '社团、讲座、比赛等校园活动信息'}
                },
                {
                    // '/index/confession'
                    path: 'confession',
                    // 表白墙
                    name: 'topic-confession',
                    // 复用列表组件
                    component: () => import('@/views/forum/TopicList.vue'),
                    // 该分类 db_topic_type.anonymous=1，列表里 uid 一律为 null，作者本人仍可编辑
                    meta: {typeCode: 'confession', title: '表白墙', hint: '匿名表达心意，其他人看不到你的用户名'}
                },
                {
                    // '/index/grade'
                    path: 'grade',
                    // 成绩查询：页面自己管超星会话，与论坛登录态无关（见 net/grade.js）
                    name: 'grade',
                    // GradeView 是全项目最大的组件（855 行），懒加载很有必要
                    component: () => import('@/views/grade/GradeView.vue'),
                    // 标签页标题
                    meta: {title: '成绩查询'}
                },
                {
                    // '/index/notices'：校园服务的教务通知列表
                    path: 'notices',
                    // 与下面的 notices/:id 是两个独立路由，不是父子关系
                    name: 'campus-notices',
                    // 列表页：置顶优先 + 分类/关键词筛选 + 分页
                    component: () => import('@/views/campus/NoticeList.vue'),
                    // 标签页标题
                    meta: {title: '教务通知'}
                },
                {
                    // '/index/notices/:id'：通知详情，正文是 sanitize 后的 HTML
                    path: 'notices/:id',
                    // 详情页名字，列表点击时按 name + params 跳
                    name: 'campus-notice-detail',
                    // 详情组件：v-html 渲染正文，返回按钮回到 campus-notices
                    component: () => import('@/views/campus/NoticeDetail.vue'),
                    // 标签页标题
                    meta: {title: '通知详情'}
                },
                {
                    // '/index/schedule'：我的课程表（周视图网格 + 列表切换）
                    path: 'schedule',
                    // 课程表是个人数据，后端按 uid 过滤
                    name: 'campus-schedule',
                    // 周视图用 CSS Grid 显式定位格子，别让卡片参与自动排布（坑 24）
                    component: () => import('@/views/campus/ScheduleView.vue'),
                    // 标签页标题
                    meta: {title: '我的课程表'}
                },
                {
                    // '/index/library'：在线图书馆资源列表
                    path: 'library',
                    // 列表页顶部还有「继续阅读」卡片（/library/continue-reading）
                    name: 'campus-library',
                    // 资源列表组件
                    component: () => import('@/views/campus/LibraryList.vue'),
                    // 标签页标题
                    meta: {title: '在线图书馆'}
                },
                {
                    // '/index/library/:id'：资源详情
                    path: 'library/:id',
                    // 详情页展示封面/简介/外链，以及「在线阅读 / 继续阅读」入口
                    name: 'campus-library-detail',
                    // 详情组件
                    component: () => import('@/views/campus/LibraryDetail.vue'),
                    // 标签页标题
                    meta: {title: '资源详情'}
                },
                {
                    // '/index/collects'：我的收藏（按收藏时间倒序）
                    path: 'collects',
                    // 名字较短，收藏为空时的「去逛逛」按钮会用 name 跳 topic-list
                    name: 'collects',
                    // 收藏列表复用卡片样式，但数据源是 /api/forum/collects
                    component: () => import('@/views/forum/CollectList.vue'),
                    // 标签页标题
                    meta: {title: '我的收藏'}
                },
                {
                    // '/index/notifications'：站内消息（评论/回复/点赞/收藏/系统通知）
                    path: 'notifications',
                    // 与 net/api/notification.js 的四个接口配套
                    name: 'notifications',
                    // 消息列表组件：分页 + 单条已读 + 一键已读
                    component: () => import('@/views/NotificationView.vue'),
                    // 标签页标题
                    meta: {title: '消息列表'}
                },
                {
                    // '/index/user-setting'：个人信息（资料 + 邮箱 + 密码）
                    path: 'user-setting',
                    // 对应 net/api/user.js 里除 privacy 之外的那批接口
                    name: 'user-setting',
                    // 设置页组件
                    component: () => import('@/views/settings/UserSetting.vue'),
                    // 标签页标题
                    meta: {title: '个人信息'}
                },
                {
                    // '/index/privacy-setting'：账号安全（字段级隐私开关）
                    path: 'privacy-setting',
                    // 开关状态存 db_account_privacy，false 表示对外隐藏
                    name: 'privacy-setting',
                    // 隐私设置组件
                    component: () => import('@/views/settings/PrivacySetting.vue'),
                    // 标签页标题
                    meta: {title: '账号安全'}
                }
            ]
        },
        // ── 在线阅读：独立顶层路由，没有侧边栏（守卫里对 /read* 单独判登录）──
        {
            // 顶层 '/read/:id'：不挂在 /index 下，所以不会渲染左侧菜单，可整屏阅读
            path: '/read/:id',
            // 名字用于详情页「在线阅读」按钮跳转
            name: 'library-reader',
            // 阅读器组件：PDF 走 pdfjs-dist、EPUB 走 epubjs，体积大所以务必懒加载
            component: () => import('@/views/campus/LibraryReader.vue'),
            // 标签页标题
            meta: {title: '在线阅读'}
        },
        // ── 管理后台：要求本地缓存里 role === 'admin' ──
        // 这只是「隐藏入口」，真正的权限由后端 /api/admin/** 的 ROLE_admin 把关；
        // IndexView / AdminView 进入时会用 /api/user/info 覆盖缓存里的 role（坑 15）。
        {
            // 管理后台父路径
            path: '/admin',
            // 父路由名字，AdminView 顶部导航用 name 高亮当前 tab
            name: 'admin',
            // 布局组件：自己一套侧边栏，与 IndexView 完全分开
            component: () => import('@/views/AdminView.vue'),
            // 标签页标题
            meta: {title: '管理后台'},
            // 三个管理子页面
            children: [
                {
                    // '/admin' 本身不带页面，直接重定向到帖子管理，避免出现空白页
                    path: '',
                    // 用字符串路径重定向；redirect 也支持函数/命名路由，这里写死最简单
                    redirect: '/admin/forum'
                },
                {
                    // '/admin/forum'：论坛公告 + 帖子 + 分类三块
                    path: 'forum',
                    // 名字供 AdminView 菜单使用
                    name: 'admin-forum',
                    // 管理端帖子列表包含被屏蔽的帖子，作者也不匿名（审核需要）
                    component: () => import('@/views/admin/AdminForum.vue'),
                    // 标签页标题
                    meta: {title: '帖子管理'}
                },
                {
                    // '/admin/user'：用户列表 + 角色/禁言/封禁/改密
                    path: 'user',
                    // 名字供菜单使用
                    name: 'admin-user',
                    // 用户管理组件；不能封禁/降级当前管理员（后端也拦）
                    component: () => import('@/views/admin/AdminUser.vue'),
                    // 标签页标题
                    meta: {title: '用户管理'}
                },
                {
                    // '/admin/campus'：校园服务管理（通知/课程表/图书馆三个子 tab）
                    path: 'campus',
                    // 名字供菜单使用
                    name: 'admin-campus',
                    // 管理端组件；内部再用 el-tabs 切三个子模块，不再细分路由
                    component: () => import('@/views/admin/AdminCampus.vue'),
                    // 标签页标题
                    meta: {title: '校园服务管理'}
                }
            ]
        }
    ]
})

/**
 * 全局前置守卫：只做「本地有没有 token / 是不是管理员」这类粗判断，不发请求（避免首屏卡顿）。
 *
 * 判断顺序有意为之：
 * 1. 已登录还去登录/注册页 → 送去 /index；
 * 2. 非管理员进 /admin → 送回 /index（后端另有 403 兜底）；
 * 3. 未登录访问 /index 或 /read → 回登录页。
 */
/*
 * 实现细节：
 * - 用 v3 风格 (to, from, next)，没有返回值，靠 next(...) 控制去向；
 * - 判断顺序按「最特殊情况优先」排：先处理游客区，再处理管理端，最后处理需要登录的页面；
 * - /index 用 fullPath 判断、/read 用 path 判断，两者等价，历史原因保留不同写法；
 * - 这里刻意不做「已登录但角色被改」的处理 —— 那件事交给 IndexView / AdminView 调 syncRole 同步。
 */
router.beforeEach((to, from, next) => {
    // 取一次本地登录态：内部会顺带清理已过期的票据，后面的判断都复用它，避免多次读 storage
    const isUnauthorized = unauthorized()
    // 1) 目标是游客区（登录/注册/找回）且已经登录：不该再看到表单，直接进主页
    if (to.name?.startsWith('welcome') && !isUnauthorized) {
        // 用字符串路径跳转，不依赖 name，避免改名后这里失效
        next('/index')
    } else if (to.path.startsWith('/admin') && !isRoleAdmin()) {
        // 2) 目标是管理后台但不是管理员：送回主页；直接调 /api/admin/** 仍会被后端 403
        next('/index')
    } else if (to.fullPath.startsWith('/index') && isUnauthorized) {
        // 3) 未登录却访问主界面：回登录页；带 query 的路由（如 ?type=1）也一并拦住
        next('/')
    } else if (to.path.startsWith('/read') && isUnauthorized) {
        // 在线阅读是顶层路由，不经过 /index 判断，必须单独拦一次，否则链接能被未登录者打开
        next('/')
    } else {
        // 其余情况放行（游客区的未登录访问、已登录访问业务页、管理员的 /admin）
        next()
    }
})

// 每次跳转后同步浏览器标签页标题：meta.title 有值就拼成「标题 · 校园论坛」
router.afterEach((to) => {
    // 兜底两层判空：有些重定向目标没有 meta，直接取 .title 会抛 TypeError
    const title = to.meta && to.meta.title
    // 有标题就带后缀，没有就用站点名，保证标签栏永远不空
    document.title = title ? `${title} · 校园论坛` : '校园论坛'
})

// 默认导出路由实例：main.js 里 app.use(router)，net/index.js 里 router.push 也用它
export default router
