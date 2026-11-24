<!--
  管理后台的壳布局：左侧三个一级菜单（帖子 / 用户 / 校园服务）+ 顶栏（回用户端 / 头像 / 退出），
  右侧 <router-view> 渲染 views/admin/ 下的具体页面。
  路由守卫（router/index.js）用本地缓存的 role 判断是否放行，本组件进来时再用 /api/user/info 覆盖缓存，
  被降权就提示并送回 /index（权限真源在后端 db_account.role，见 AGENTS.md 坑 15）。
-->
<script setup>
import {useStore} from '@/store'
import {apiAuthLogout, apiUserInfo} from '@/net/api'
import {syncRole} from '@/net'
import router from '@/router'
import {ElMessage} from 'element-plus'
import {Back, ChatDotSquare, Collection, User} from '@element-plus/icons-vue'

const store = useStore()

/**
 * 直接在地址栏打开 /admin 时 store.user 还是空的（用户信息原本只在 IndexView 拉），
 * 顶栏的用户名/头像会是空白；顺便把最新角色同步回本地缓存，
 * 这样被人降权后再刷新管理端会被送回用户端，而不是停在这儿一直 403。
 */
apiUserInfo((data) => {
    syncRole(data.role)
    store.user = data
    if (data.role !== 'admin') {
        ElMessage.warning('账号权限已变更，已返回用户端')
        router.replace('/index')
    }
})

function logout() {
    // 登出会清本地 token 并回 WelcomeView（后端负责把 JTI 拉黑）
    apiAuthLogout(() => router.push('/'))
}
</script>

<template>
    <div class="admin-layout">
        <el-container style="height: 100%">
            <el-aside width="220px" class="admin-aside">
                <div class="logo">校园论坛 · 管理后台</div>
                <el-menu router :default-active="$route.path" style="border: none">
                    <!-- index 即路由路径，el-menu 的 router 模式下点击就跳转；高亮靠 $route.path -->
                    <el-menu-item index="/admin/forum">
                        <el-icon><ChatDotSquare/></el-icon>
                        帖子管理
                    </el-menu-item>
                    <el-menu-item index="/admin/user">
                        <el-icon><User/></el-icon>
                        用户管理
                    </el-menu-item>
                    <el-menu-item index="/admin/campus">
                        <el-icon><Collection/></el-icon>
                        校园服务
                    </el-menu-item>
                </el-menu>
            </el-aside>
            <el-container>
                <el-header class="admin-header">
                    <div class="admin-title">管理后台</div>
                    <el-button link type="primary" @click="router.push('/index')">
                        <el-icon><Back/></el-icon>
                        回到用户端
                    </el-button>
                    <!-- store.avatarUrl 是计算属性，把 MinIO 相对路径拼成可访问地址；store.user 由上面的 apiUserInfo 填充 -->
                    <el-avatar :size="28" :src="store.avatarUrl"/>
                    <span class="admin-user">{{ store.user.username }}</span>
                    <el-button link type="danger" @click="logout">退出登录</el-button>
                </el-header>
                <el-main class="admin-main">
                    <router-view/>
                </el-main>
            </el-container>
        </el-container>
    </div>
</template>

<style scoped>
.admin-layout {
    height: 100vh;
    width: 100vw;
    background: var(--el-bg-color-page);
}

.admin-aside {
    border-right: 1px solid var(--el-border-color);
    background: var(--el-bg-color);
}

.logo {
    height: 56px;
    display: flex;
    align-items: center;
    justify-content: center;
    font-weight: 700;
    font-size: 15px;
    border-bottom: 1px solid var(--el-border-color);
    color: var(--el-text-color-primary);
}

.admin-header {
    height: 56px;
    display: flex;
    align-items: center;
    gap: 14px;
    border-bottom: 1px solid var(--el-border-color);
    background: var(--el-bg-color);
}

.admin-title {
    flex: 1;
    font-weight: 600;
    color: var(--el-text-color-primary);
}

.admin-user {
    font-size: 14px;
    color: var(--el-text-color-regular);
}

.admin-main {
    padding: 20px;
    overflow-y: auto;
}
</style>
