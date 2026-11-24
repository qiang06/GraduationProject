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
import { createRouter, createWebHistory } from 'vue-router'
import { isRoleAdmin, unauthorized } from "@/net";

const router = createRouter({
    // History 模式（地址栏没有 #）；生产部署需要服务端把所有路径回退到 index.html

    history: createWebHistory(import.meta.env.BASE_URL),
    routes: [
        // ── 游客区：已登录用户进不来，会被守卫送去 /index ──
        {
            path: '/',
            name: 'welcome',
            component: () => import('@/views/WelcomeView.vue'),
            children: [
                {
                    path: '',
                    name: 'welcome-login',
                    component: () => import('@/views/welcome/LoginPage.vue'),
                    meta: {title: '登录'}
                },
                {
                    path: 'register',
                    name: 'welcome-register',
                    component: () => import('@/views/welcome/RegisterPage.vue'),
                    meta: {title: '注册'}
                },
                {
                    path: 'forget',
                    name: 'welcome-forget',
                    component: () => import('@/views/welcome/ForgetPage.vue'),
                    meta: {title: '找回密码'}
                }
            ]
        },
        // ── 主界面：必须登录 ──
        {
            path: '/index',
            name: 'index',
            component: () => import('@/views/IndexView.vue'),
            children: [
                {
                    path: '',
                    name: 'topic-list',
                    component: () => import('@/views/forum/TopicList.vue'),
                    meta: {title: '帖子广场'}
                },
                {
                    path: 'topic/:id',
                    name: 'topic-detail',
                    component: () => import('@/views/forum/TopicDetail.vue'),
                    meta: {title: '帖子详情'}
                },
                // 下面三个分类页与 topic-list 复用同一个 TopicList 组件，
                // 差别只在 meta.typeCode（决定请求哪个分类）与标题/提示文案。
                // 注意 IndexView 对 TopicList 开了 keep-alive 且没加 :key，
                // 所以四个路由共用同一份组件状态（见 AGENTS.md 坑 34）。
                {
                    path: 'lost',
                    name: 'topic-lost',
                    component: () => import('@/views/forum/TopicList.vue'),
                    meta: {typeCode: 'lost', title: '失物招领', hint: '丢了或捡到东西都可以发，找到后由作者标记「已找回」'}
                },
                {
                    path: 'activity',
                    name: 'topic-activity',
                    component: () => import('@/views/forum/TopicList.vue'),
                    meta: {typeCode: 'activity', title: '校园活动', hint: '社团、讲座、比赛等校园活动信息'}
                },
                {
                    path: 'confession',
                    name: 'topic-confession',
                    component: () => import('@/views/forum/TopicList.vue'),
                    meta: {typeCode: 'confession', title: '表白墙', hint: '匿名表达心意，其他人看不到你的用户名'}
                },
                {
                    path: 'grade',
                    name: 'grade',
                    component: () => import('@/views/grade/GradeView.vue'),
                    meta: {title: '成绩查询'}
                },
                {
                    path: 'notices',
                    name: 'campus-notices',
                    component: () => import('@/views/campus/NoticeList.vue'),
                    meta: {title: '教务通知'}
                },
                {
                    path: 'notices/:id',
                    name: 'campus-notice-detail',
                    component: () => import('@/views/campus/NoticeDetail.vue'),
                    meta: {title: '通知详情'}
                },
                {
                    path: 'schedule',
                    name: 'campus-schedule',
                    component: () => import('@/views/campus/ScheduleView.vue'),
                    meta: {title: '我的课程表'}
                },
                {
                    path: 'library',
                    name: 'campus-library',
                    component: () => import('@/views/campus/LibraryList.vue'),
                    meta: {title: '在线图书馆'}
                },
                {
                    path: 'library/:id',
                    name: 'campus-library-detail',
                    component: () => import('@/views/campus/LibraryDetail.vue'),
                    meta: {title: '资源详情'}
                },
                {
                    path: 'collects',
                    name: 'collects',
                    component: () => import('@/views/forum/CollectList.vue'),
                    meta: {title: '我的收藏'}
                },
                {
                    path: 'notifications',
                    name: 'notifications',
                    component: () => import('@/views/NotificationView.vue'),
                    meta: {title: '消息列表'}
                },
                {
                    path: 'user-setting',
                    name: 'user-setting',
                    component: () => import('@/views/settings/UserSetting.vue'),
                    meta: {title: '个人信息'}
                },
                {
                    path: 'privacy-setting',
                    name: 'privacy-setting',
                    component: () => import('@/views/settings/PrivacySetting.vue'),
                    meta: {title: '账号安全'}
                }
            ]
        },
        // ── 在线阅读：独立顶层路由，没有侧边栏（守卫里对 /read* 单独判登录）──
        {
            path: '/read/:id',
            name: 'library-reader',
            component: () => import('@/views/campus/LibraryReader.vue'),
            meta: {title: '在线阅读'}
        },
        // ── 管理后台：要求本地缓存里 role === 'admin' ──
        // 这只是「隐藏入口」，真正的权限由后端 /api/admin/** 的 ROLE_admin 把关；
        // IndexView / AdminView 进入时会用 /api/user/info 覆盖缓存里的 role（坑 15）。
        {
            path: '/admin',
            name: 'admin',
            component: () => import('@/views/AdminView.vue'),
            meta: {title: '管理后台'},
            children: [
                {
                    path: '',
                    redirect: '/admin/forum'
                },
                {
                    path: 'forum',
                    name: 'admin-forum',
                    component: () => import('@/views/admin/AdminForum.vue'),
                    meta: {title: '帖子管理'}
                },
                {
                    path: 'user',
                    name: 'admin-user',
                    component: () => import('@/views/admin/AdminUser.vue'),
                    meta: {title: '用户管理'}
                },
                {
                    path: 'campus',
                    name: 'admin-campus',
                    component: () => import('@/views/admin/AdminCampus.vue'),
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
router.beforeEach((to, from, next) => {
    const isUnauthorized = unauthorized()
    if (to.name?.startsWith('welcome') && !isUnauthorized) {
        next('/index')
    } else if (to.path.startsWith('/admin') && !isRoleAdmin()) {
        next('/index')
    } else if (to.fullPath.startsWith('/index') && isUnauthorized) {
        next('/')
    } else if (to.path.startsWith('/read') && isUnauthorized) {
        next('/')
    } else {
        next()
    }
})

// 每次跳转后同步浏览器标签页标题：meta.title 有值就拼成「标题 · 校园论坛」
router.afterEach((to) => {
    const title = to.meta && to.meta.title
    document.title = title ? `${title} · 校园论坛` : '校园论坛'
})

export default router
