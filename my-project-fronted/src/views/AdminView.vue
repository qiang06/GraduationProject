<!--
  管理后台的壳布局：左侧三个一级菜单（帖子 / 用户 / 校园服务）+ 顶栏（回用户端 / 头像 / 退出），
  右侧 <router-view> 渲染 views/admin/ 下的具体页面。
  路由守卫（router/index.js）用本地缓存的 role 判断是否放行，本组件进来时再用 /api/user/info 覆盖缓存，
  被降权就提示并送回 /index（权限真源在后端 db_account.role，见 AGENTS.md 坑 15）。
-->
<script setup>
// 本组件只负责「外壳 + 一次鉴权复核」，具体列表/表单都在 views/admin/ 下的子页面里
import {useStore} from '@/store'
import {apiAuthLogout, apiUserInfo} from '@/net/api'
import {syncRole} from '@/net'
import router from '@/router'
import {ElMessage} from 'element-plus'
import {Back, ChatDotSquare, Collection, User} from '@element-plus/icons-vue'

// 与 IndexView 共用同一个 'general' store：管理端不另建 store，否则角色/头像两边会各存一份互相覆盖
const store = useStore()

/**
 * 直接在地址栏打开 /admin 时 store.user 还是空的（用户信息原本只在 IndexView 拉），
 * 顶栏的用户名/头像会是空白；顺便把最新角色同步回本地缓存，
 * 这样被人降权后再刷新管理端会被送回用户端，而不是停在这儿一直 403。
 */
apiUserInfo((data) => {
    // 先把最新角色写回 localStorage/sessionStorage，路由守卫下次读到的就是新值（否则还会按旧角色放行）
    syncRole(data.role)
    // 顶栏用户名、头像都读 store.user，这里补上；直接开 /admin 时它是初始的空对象
    store.user = data
    // 后端才是权限真源：被降权后即使 token 还有效，也不许继续停留在这个页面
    if (data.role !== 'admin') {
        // 明确告知原因，否则用户会以为是自己点错链接，而不是账号被改了角色
        ElMessage.warning('账号权限已变更，已返回用户端')
        // 用 replace 而非 push：不留历史记录，避免用户按返回键又回到 /admin 触发来回跳
        router.replace('/index')
    }
})

/** 退出登录：清本地 token 后回欢迎页，后端负责把本次 JWT 的 JTI 写进 Redis 黑名单。 */
function logout() {
    // 登出会清本地 token 并回 WelcomeView（后端负责把 JTI 拉黑）
    apiAuthLogout(() => router.push('/'))
}
</script>

<template>
    <!-- 最外层容器：高度锁 100vh，滚动只发生在 .admin-main 内部，顶栏与侧栏始终可见 -->
    <div class="admin-layout">
        <!-- el-container 高度补 100%：父级已定高，这里漏写会让侧栏只包住菜单而撑不满一屏 -->
        <el-container style="height: 100%">
            <!-- 侧栏宽度固定 220px：管理端只有三个一级菜单，再宽只会挤压右侧表格 -->
            <el-aside width="220px" class="admin-aside">
                <!-- 品牌区，高度 56px 与顶栏一致，让两条下边框连成一条水平线 -->
                <div class="logo">校园论坛 · 管理后台</div>
                <!-- router 模式 + default-active 绑当前路径：点击即跳转，刷新后仍能高亮到当前页 -->
                <el-menu router :default-active="$route.path" style="border: none">
                    <!-- index 即路由路径，el-menu 的 router 模式下点击就跳转；高亮靠 $route.path -->
                    <el-menu-item index="/admin/forum">
                        <!-- 帖子管理的落地页：论坛公告 + 帖子置顶/锁定/屏蔽 + 分类增删改 -->
                        <el-icon><ChatDotSquare/></el-icon>
                        帖子管理
                    </el-menu-item>
                    <!-- 用户管理：分页列表 + 改角色 / 禁言 / 封禁 / 重置密码，不能操作当前管理员自己 -->
                    <el-menu-item index="/admin/user">
                        <el-icon><User/></el-icon>
                        用户管理
                    </el-menu-item>
                    <!-- 校园服务：通知 / 课程表 / 图书馆三个子 tab，数据由管理员本地维护（非对接教务系统） -->
                    <el-menu-item index="/admin/campus">
                        <el-icon><Collection/></el-icon>
                        校园服务
                    </el-menu-item>
                    <!-- 三个一级菜单到此结束：以后加第四个入口要同时改这里和 router/index.js，否则点击会 404 -->
                </el-menu>
            </el-aside>
            <el-container>
                <!-- 顶栏：左侧标题吃掉剩余宽度，右侧依次是回用户端、头像、用户名、退出 -->
                <el-header class="admin-header">
                    <!-- flex:1 把后面的按钮和用户信息一起推到行尾 -->
                    <div class="admin-title">管理后台</div>
                    <!-- 用 push 而非 replace：用户端链接仍留在历史里，可以来回切换 -->
                    <el-button link type="primary" @click="router.push('/index')">
                        <el-icon><Back/></el-icon>
                        回到用户端
                    </el-button>
                    <!-- store.avatarUrl 是计算属性，把 MinIO 相对路径拼成可访问地址；store.user 由上面的 apiUserInfo 填充 -->
                    <el-avatar :size="28" :src="store.avatarUrl"/>
                    <!-- 头像旁边的用户名；接口未返回前是空串，所以这里不做加载态，靠顶栏整体不闪烁来容忍 -->
                    <span class="admin-user">{{ store.user.username }}</span>
                    <!-- 危险色按钮：退出属于会中断当前操作的动作用红色区分，避免误点 -->
                    <el-button link type="danger" @click="logout">退出登录</el-button>
                </el-header>
                <!-- 子页面出口：/admin/forum、/admin/user、/admin/campus 三个页面共用这个 router-view -->
                <el-main class="admin-main">
                    <router-view/>
                    <!-- 子页面自己叠卡片间距，el-main 只提供 20px 内边距和纵向滚动，不再包一层容器 -->
                </el-main>
            </el-container>
        </el-container>
    </div>
</template>

<style scoped>
/* 外壳容器：撑满视口宽高，背景用 Element Plus 的页面底色变量，深色模式下自动跟随 */
.admin-layout {
    height: 100vh;
    width: 100vw;
    background: var(--el-bg-color-page);
}

/* 侧栏：右侧一条描边区分主内容区，背景用卡片底色，与页面底色形成层次 */
.admin-aside {
    border-right: 1px solid var(--el-border-color);
    background: var(--el-bg-color);
}

/* 品牌区：flex 居中让标题垂直居中；定高 56px 与 .admin-header 对齐，两边下边框才能接上 */
.logo {
    height: 56px;
    display: flex;
    align-items: center;
    justify-content: center;
    /* 居中用 flex 而不是 line-height：改字号时行高会跟着变，flex 居中不受字号影响 */
    font-weight: 700;
    font-size: 15px;
    border-bottom: 1px solid var(--el-border-color);
    color: var(--el-text-color-primary);
}

/* 顶栏：高度必须与 .logo 一致，否则左右两块会错开一条缝；gap 控制按钮与用户信息的间距 */
.admin-header {
    height: 56px;
    display: flex;
    align-items: center;
    gap: 14px;
    /* 间距一律用 gap 而不是给子元素加 margin：增删按钮时不会留下多余空隙，也不用管元素顺序 */
    border-bottom: 1px solid var(--el-border-color);
    background: var(--el-bg-color);
}

/* 标题占满剩余空间（flex:1），把右侧的按钮组整体推到行尾 */
.admin-title {
    flex: 1;
    font-weight: 600;
    color: var(--el-text-color-primary);
}

/* 用户名用次级文字色，视觉上弱于标题，避免和左侧栏抢注意力 */
.admin-user {
    font-size: 14px;
    color: var(--el-text-color-regular);
}

/* 内容区：内边距 20px 与各子页面的卡片间距统一；纵向滚动收在这里，顶栏因此不会跟着滚走 */
.admin-main {
    padding: 20px;
    overflow-y: auto;
}
</style>
