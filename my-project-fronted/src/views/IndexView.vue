<!--
  用户端总体布局（壳组件）：顶栏（搜索 + 头像下拉）+ 左侧三级菜单 + 右侧 <router-view>。
  1) 用户信息：进入本页就先拉 /api/user/info，同时用返回的 role 覆盖本地缓存
     （syncRole），这样后台改过角色/封禁后，用户刷新一次页面入口与权限就对了（见 AGENTS.md 坑 15）。
  2) 分类元数据：store.forum.types 全应用只拉一次，并在最前面插一个 id=0 的「全部」伪分类，
     只有分类筛选栏用得到；发帖编辑器的下拉框会过滤掉 id=0（坑 13 附近说明）。
  3) 只对 TopicList 开 keep-alive：四个分类页共用同一个实例（<component :is> 没有 :key），
     所以切分类会保留列表与滚动位置；代价是富文本残留，TopicEditor 必须走 clearBody()（坑 34）。
  补充：本组件是「壳」，自身不含业务请求以外的逻辑；右侧内容区由 /index/* 子路由填充，
  左侧 el-menu 用 index 值当路由路径，因此菜单项与 router/index.js 的 path 必须逐字对齐，
  改路由时忘了改菜单只会表现为「点了不跳」，不会报错，排查时先对这两份清单。
-->
<script setup>
import {apiAuthLogout, apiForumTypes, apiUserInfo} from '@/net/api'
import {isRoleAdmin, syncRole} from '@/net'
// 业务接口只从 @/net/api 取；@/net 这层另外只拿两个工具：isRoleAdmin 读缓存里的角色，syncRole 覆盖它
import router from "@/router";
import {useStore} from "@/store";
import {ref, reactive} from 'vue'
// 用的是 router/index.js 导出的同一个实例，不是 useRouter()：壳组件在 setup 顶层就能跳转
import {ElMessage} from "element-plus";
// 图标是 Element Plus 的独立包，必须按名字引入：模板里的 <chat-dot-square/> 会解析成这里的 ChatDotSquare
import {
    Back,
    Bell,
    Calendar,
    ChatDotSquare, Collection,
    Document,
    // 名单被格式化工具按字母序折成多行，本身没有分组语义；只引模板真正用到的，别整包 import
    Location, Lock, Message,
    Notification, Operation,
    Position,
    Search,
    Umbrella, User
} from "@element-plus/icons-vue";

// 取全局 store 实例（单例，多次 useStore 拿到同一个对象）
const store = useStore()

// 首屏遮罩开关：初值 true，用户信息回来后才撤掉，避免菜单/顶栏先闪一帧空数据
const loading = ref(true)
// 进入布局立刻拉当前用户；这是回调式封装，只有 code=200 时回调才执行
apiUserInfo((data) => {
    // 先把最新角色写回本地缓存，再触发渲染：下拉菜单里的「管理后台」读的就是缓存里的 role
    syncRole(data.role)
    // 整个账号信息放进 store，顶栏用户名/邮箱、头像（store.avatarUrl 由它派生）都读这里
    store.user = data
    // 放在最后一行撤遮罩：保证上面两步（角色缓存、store 赋值）都完成后再显示界面
    loading.value = false
})
// 分类元数据全应用只拉一次，TopicTag / 发帖编辑器共用
if (!store.forum.types.length) {
    // 和 jwt-1.0 一样：在真实分类前插一个「全部」伪分类，只有分类筛选栏会用到它；
    // 发帖编辑器的下拉框会过滤掉 id=0，避免把「全部」当成可发布类型
    apiForumTypes(data => {
        // 整体替换数组而不是 push：store 可能在别处被重置，替换保证只有一份元数据
        store.forum.types = [
            {name: '全部', id: 0, color: 'linear-gradient(45deg, white, red, orange, gold, green, blue)'},
            // 后端异常时 data 可能是 null，兜底成空数组，避免展开运算符对 null 报错
            ...(data || [])
        ]
    })
}

/** 退出登录：把当前 JTI 写进 Redis 黑名单，然后回登录页。 */
function userLogout() {
    // 后端把 JTI 写进 Redis 黑名单，成功后回登录页（token 由 net/index.js 的 logout 清理）
    apiAuthLogout(() => router.push("/"))
}

/** 跳「个人信息设置」（右侧内容区，不新开窗口） */
function goUserSetting() {
    // 用子路由路径跳转，仍在 IndexView 壳内，左侧菜单高亮会跟着 default-active 走
    router.push('/index/user-setting')
}

/** 跳「我的收藏」 */
function showCollects() {
    // 收藏列表复用 TopicList 之外的独立页面，跳转后不回退历史栈，保持下拉菜单语义
    router.push('/index/collects')
}

/** 跳「消息列表」（站内通知，不是聊天） */
function showMessages() {
    // 站内通知是独立路由 /index/notifications，与评论区提醒无关
    router.push('/index/notifications')
}

/**
 * 搜索帖子标题：走路由 query（?keyword=），TopicList 监听 $route.query 后 resetList() 重新拉第一页。
 * 故意不跳路由，这样分类筛选、搜索共用同一个列表实例。
 */
function searchTopics() {
    // 先 trim：只输空格等于没搜索，要当成「清空关键词」处理
    const text = searchInput.text.trim()
    // 有关键词才带 query，否则传空对象把旧 keyword 覆盖掉（否则会残留上一次的搜索结果）
    router.push({ path: '/index', query: text ? { keyword: text } : {} })
}

// 顶栏搜索框状态；type 是历史遗留字段（jwt-1.0 的按类型搜索），当前只用 text
const searchInput = reactive({
    // 遗留字段：后端曾支持按 type 搜索，现已不读它，保留是为了不改动历史数据结构
    type: "1",
    // 输入框绑定值；虽然在 searchTopics 之后声明，但只在点击/回车时才读取，不存在 TDZ 问题
    text: ""
})
</script>


<template>

    <!-- 整页遮罩：loading 为 true 时盖住还没拉到用户信息的界面，element-loading-text 是遮罩上的提示 -->
    <div v-loading="loading" class="main-content" element-loading-text="正在加载,请稍后...">
        <!-- 数据到位才渲染容器：避免 store.user 为空时顶栏读 username 报错（模板里没有可选链） -->
        <el-container v-if="!loading" style="height: 100%">
            <!-- 顶栏：左侧 logo、右侧搜索框 + 头像下拉 + 用户名邮箱 -->
            <el-header class="main-content-header">
                <!-- 演示用 logo，直接引用 Element Plus 官方图片地址，离线环境会显示成破图（不影响功能） -->
                <el-image class="logo" src="https://element-plus.org/images/element-plus-logo.svg"/>

                <!-- 右侧信息区：flex:1 让它吃掉剩余宽度，内部再右对齐 -->
                <div class="user-info" style="flex: 1">
                    <!-- 搜索区：居中、限宽 500px，避免宽屏下输入框被拉得过长 -->
                    <div style="flex: 1;padding: 0 20px;text-align: center">
                        <!-- 回车即搜；clearable 点叉清空但不自动触发搜索，需要再回车/点按钮 -->
                        <el-input v-model="searchInput.text" placeholder="搜索帖子标题..."
                                  clearable @keyup.enter="searchTopics"
                                  style="width: 100%;max-width: 500px ">
                            <!-- 前置图标纯装饰，不绑事件 -->
                            <template #prefix>
                                <el-icon>
                                    <Search/>
                                </el-icon>
                            </template>
                            <!-- 后置按钮：键盘不可用时也能搜；aria-label 给读屏器用 -->
                            <template #append>
                                <el-button :icon="Search" aria-label="搜索帖子" @click="searchTopics"/>
                            </template>
                        </el-input>
                    </div>
                    <!-- 头像下拉菜单：所有「个人相关」入口都收在这里，顶栏只占一个头像的位置 -->
                    <el-dropdown>
                        <!-- 头像地址来自 store.avatarUrl，未设置头像时是默认图 -->
                        <el-avatar :src="store.avatarUrl"/>
                        <template #dropdown>
                            <!-- 收藏入口：所有登录用户都可见 -->
                            <el-dropdown-item @click="showCollects">
                                <el-icon>
                                    <collection/>
                                </el-icon>
                                <!-- 图标与文案分两行只是排版习惯：el-dropdown-item 内部是 flex，点击区域仍覆盖整行 -->
                                我的收藏
                            </el-dropdown-item>
                            <el-dropdown-item v-if="isRoleAdmin()" @click="router.push('/admin')">
                                <!-- 读的是本地缓存的 role（上面的 syncRole 会刷新它），不是再查一次后端 -->
                                <el-icon>
                                    <operation/>
                                </el-icon>
                                管理后台
                            </el-dropdown-item>
                            <!-- 资料设置：改昵称/头像/联系方式 -->
                            <el-dropdown-item @click="goUserSetting">
                                <el-icon>
                                    <operation/>
                                </el-icon>
                                个人设置
                            </el-dropdown-item>
                            <!-- 站内通知：评论/回复/点赞/系统通知都在这个列表 -->
                            <el-dropdown-item @click="showMessages">
                                <el-icon>
                                    <message/>
                                </el-icon>
                                消息列表
                            </el-dropdown-item>
                            <!-- divided 画一条分隔线：把「退出登录」这种破坏性操作用视觉隔开 -->
                            <el-dropdown-item divided @click="userLogout">
                                <el-icon>
                                    <Back/>
                                </el-icon>
                                <!-- 退出只做两件事：后端把当前 JTI 拉黑，本地 token 由 net/index.js 的 logout 清掉 -->
                                退出登录
                            </el-dropdown-item>
                        </template>
                    </el-dropdown>
                    <!-- 用户名 + 邮箱两行：邮箱字号更小、灰色，弱化次要信息 -->
                    <div class="profile">
                        <!-- 用户名（store.user 可能还没填充任何字段，但此时整体被 v-if 挡住不会渲染） -->
                        <div>{{ store.user.username }}</div>
                        <!-- 邮箱：用来让用户确认自己登的是哪个账号（支持邮箱登录，容易混） -->
                        <div>{{ store.user.email }}</div>
                    </div>
                </div>
            </el-header>
            <!-- 主体：左菜单 + 右内容，高度由内层 calc(100vh - 55px) 撑满 -->
            <el-container>
                <!-- 侧栏固定 230px 宽，比 Element 默认 300px 窄，给内容区留出更多空间 -->
                <el-aside width="230px">
                    <!-- 菜单自己滚动：分类多了不会把整页顶出滚动条，最小高度对齐顶栏剩余空间 -->
                    <el-scrollbar style="min-height: calc(100vh - 55px);">
                        <!-- default-active 绑 fullPath：详情页 /index/topic/12 也能高亮对应菜单项；
                             router 模式下 index 值直接当路由跳转；三个分组默认全展开 -->
                        <el-menu
                            :default-active="$route.fullPath"
                            :default-openeds="['1','2','3']"
                            router
                            style="height: calc(100vh - 55px);">
                            <!-- index 值就是路由路径：el-menu 开了 router 模式，点菜单等于 router.push -->
                            <el-sub-menu index="1">
                                <!-- 分组标题：图标 + 加粗文字，index="1" 只作展开标识，不是路由 -->
                                <template #title>
                                    <el-icon>
                                        <location/>
                                    </el-icon>
                                    <span><b>校园论坛</b></span>
                                </template>
                                <!-- 帖子广场：全部帖子 + 分类筛选 + 无限滚动，是系统主入口 -->
                                <el-menu-item index="/index">
                                    <template #title>
                                        <el-icon>
                                            <chat-dot-square/>
                                        </el-icon>
                                        <!-- 文字必须包在 span 里：Element 的省略号样式挂在 .el-menu-item span 上，裸文本会把侧栏顶宽 -->
                                        <span>帖子广场</span>
                                    </template>
                                </el-menu-item>
                                <!-- 失物招领：复用 TopicList，靠路由 meta 换标题与发帖预设分类 -->
                                <el-menu-item index="/index/lost">
                                    <template #title>
                                        <el-icon>
                                            <bell/>
                                        </el-icon>
                                        <!-- index 要和 router/index.js 里的 path 逐字一致：el-menu 的 router 模式就是拿这个字符串去 push -->
                                        <span>失物招领</span>
                                    </template>
                                </el-menu-item>
                                <!-- 校园活动：同上，只是分类 code=activity -->
                                <el-menu-item index="/index/activity">
                                    <template #title>
                                        <el-icon>
                                            <notification/>
                                        </el-icon>
                                        <!-- 四个分类页共用 TopicList，图标只是视觉区分，真正决定列表内容的是路由 meta 里的 typeCode -->
                                        <span>校园活动</span>
                                    </template>
                                </el-menu-item>
                                <!-- 表白墙：匿名分类，列表里作者 uid 被后端置空（见坑 13） -->
                                <el-menu-item index="/index/confession">
                                    <template #title>
                                        <el-icon>
                                            <umbrella/>
                                        </el-icon>
                                        <!-- 匿名分类：作者 uid 在后端列表里就被置空，前端不需要为此多做一层隐藏 -->
                                        <span>表白墙</span>
                                    </template>
                                </el-menu-item>
                            </el-sub-menu>
                            <el-sub-menu index="2">
                                <!-- 校园服务分组：数据由管理员本地维护，不是学校实时接口（见坑 23） -->
                                <template #title>
                                    <el-icon>
                                        <position/>
                                    </el-icon>
                                    <span><b>校园服务</b></span>
                                </template>
                                <!-- 成绩查询：走独立的 FastAPI 服务（/grade 代理），不复用论坛 JWT -->
                                <el-menu-item index="/index/grade">
                                    <template #title>
                                        <el-icon>
                                            <document/>
                                        </el-icon>
                                        <!-- 这一项进的是独立 FastAPI 服务：会话走 sessionStorage.gradeSession，与论坛 JWT 互不影响 -->
                                        <span>成绩查询</span>
                                    </template>
                                </el-menu-item>
                                <!-- 教务通知：列表 + 详情，正文是 sanitize 过的 HTML -->
                                <el-menu-item index="/index/notices">
                                    <template #title>
                                        <el-icon>
                                            <notification/>
                                        </el-icon>
                                        <!-- 通知正文由管理端富文本编辑，入库前已过 ContentSanitizer，详情页可以直接 v-html -->
                                        <span>教务通知</span>
                                    </template>
                                </el-menu-item>
                                <!-- 我的课程表：周视图网格，只显示当前用户自己的课 -->
                                <el-menu-item index="/index/schedule">
                                    <template #title>
                                        <el-icon>
                                            <calendar/>
                                        </el-icon>
                                        <!-- 课表按 uid 隔离：这里只是自己的入口，管理员那侧在 /admin/campus 只能查看和删除 -->
                                        <span>我的课程表</span>
                                    </template>
                                </el-menu-item>
                                <!-- 在线图书馆：列表/详情/站内阅读（阅读页是独立顶层路由，不套本布局） -->
                                <el-menu-item index="/index/library">
                                    <template #title>
                                        <el-icon>
                                            <collection/>
                                        </el-icon>
                                        <!-- 站内阅读页是 /read/:id 独立顶层路由，点进去后左侧菜单整块消失，属于设计如此 -->
                                        <span>在线图书馆</span>
                                    </template>
                                </el-menu-item>
                            </el-sub-menu>
                            <el-sub-menu index="3">
                                <!-- 个人设置分组 -->
                                <template #title>
                                    <el-icon>
                                        <operation/>
                                    </el-icon>
                                    <span><b>个人设置</b></span>
                                </template>
                                <!-- 个人信息：昵称、头像、性别、联系方式等 -->
                                <el-menu-item index="/index/user-setting">
                                    <template #title>
                                        <el-icon>
                                            <user/>
                                        </el-icon>
                                        <!-- 这两项都在本布局内切子路由，不新开页面：改完设置刷新仍停在同一个路由 -->
                                        <span>个人信息设置</span>
                                    </template>
                                </el-menu-item>
                                <!-- 账号安全：改密码、改邮箱、字段级隐私开关 -->
                                <el-menu-item index="/index/privacy-setting">
                                    <template #title>
                                        <el-icon>
                                            <Lock/>
                                        </el-icon>
                                        <!-- 隐私开关是字段级的（db_account_privacy）：关掉后详情页显示「已隐藏或未填写」，而不是留一片空白 -->
                                        <span>账号安全设置</span>
                                    </template>
                                </el-menu-item>
                            </el-sub-menu>

                        </el-menu>
                        <!-- 菜单到此收尾：三个分组对应 el-menu 上 :default-openeds 里的 '1' / '2' / '3'，增删分组要同步那份数组 -->
                    </el-scrollbar>

                </el-aside>
                <!-- 内容区：内边距交给子页面自己控制（这里 padding 0），背景色也在这里定 -->
                <el-main class="main-content-page">
                    <!-- 内容区独立滚动：高度固定，滚动条由 el-scrollbar 接管，el-backtop 才有正确的 target -->
                    <el-scrollbar style="height: calc(100vh - 55px)">
                        <!-- 拿到当前匹配到的组件，交给 transition + keep-alive 包装 -->
                        <router-view v-slot="{ Component }">
                            <!-- 注意：这里不能加 mode="out-in"。out-in 要等旧页面的 leave 结束（transitionend）
                                 才挂载新页面，而 keep-alive 会在离开的瞬间把旧元素移到缓存容器里（脱离文档流），
                                 transitionend 永远不会触发 → 新组件一直没被插入，内容区只剩一个空注释节点，
                                 表现为「切栏目/点进帖子后整块白，必须 F5 才显示」（2026-12-05 实测复现）。
                                 去掉 mode 后进出同时进行，淡入效果还在，新页面一定会被挂载。 -->
                            <transition name="el-fade-in-linear">
                                <!-- include="TopicList" 是按组件 name 匹配的：只有它会被缓存，
                                     四个分类路由共用同一实例，切回来保留筛选与滚动位置（见坑 34） -->
                                <!-- :is 换组件但故意不加 :key：加了 key 就会销毁重建，keep-alive 白开 -->
                                <keep-alive include="TopicList">
                                    <component :is="Component" style="height: 100%"/>
                                </keep-alive>
                            </transition>
                        </router-view>
                        <!-- 回到顶部按钮：target 必须指到内层滚动容器，指窗口没用（外层是 100vh 固定高度） -->
                        <el-backtop target=".main-content-page .el-scrollbar__wrap" :right="20" :bottom="70"/>
                        <!-- 放在 el-scrollbar 最后一个子节点：这样它相对滚动容器定位，而不是被内容区盖在下层 -->
                    </el-scrollbar>
                </el-main>
                <!-- 三层容器的收尾顺序：先关 el-main，再关内层 el-container（顶栏 + 主体的那层） -->
            </el-container>
        </el-container>
    </div>


</template>


<style scoped>

/* 内容区容器：0 padding 让子页面自己贴边排版，浅灰底衬托白色卡片 */
.main-content-page {
    /* 去掉 el-main 默认的 20px 内边距，否则卡片左右各多一圈留白 */
    padding: 0;
    /* 浅灰背景：卡片是白色，需要底色区分边界 */
    background-color: #f7f8fa;
}

/* 深色模式下的内容区底色：Element Plus 的 .dark 挂在 html 上，这里只覆盖背景 */
.dark .main-content-page {
    /* 比纯黑略灰，和深色卡片（#1d1e1f 一档）拉开层次 */
    background-color: #212225;
}

/* 最外层占满整个视口：配合内部两处 calc(100vh - 55px) 计算滚动高度 */
.main-content {
    /* 固定一屏高，让内部滚动区自己滚动而不是整页滚 */
    height: 100vh;
    /* 固定一屏宽，避免出现横向滚动条 */
    width: 100vw;
}

/* 顶栏：55px 是本组件的高度基准，下面多处 calc 都减这个数，改高度要同步改 */
.main-content-header {
    /* 一条细分割线替代阴影，视觉更轻 */
    border-bottom: solid 1px var(--el-border-color);
    /* 与三处 calc(100vh - 55px) 对应，改这里必须一起改 */
    height: 55px;
    /* 让 logo 与右侧信息区横向排列 */
    display: flex;
    /* 垂直居中，避免 logo 与搜索框基线不齐 */
    align-items: center;
    /* 把 padding 与 border 算进 55px 内，否则总高会变成 57px 而撑出滚动条 */
    box-sizing: border-box;

    /* logo 高度固定 32px，宽度按比例自适应 */
    .logo {
        /* 32px 约为顶栏 55px 的 58%，留出上下呼吸空间 */
        height: 32px;
    }

    /* 右侧区域：内部再横排「搜索框 + 头像 + 用户名邮箱」 */
    .user-info {
        /* 横向排列，搜索框在左、账号信息在右 */
        display: flex;
        /* 整体靠右：搜索框的 flex:1 会占掉左侧空白 */
        justify-content: flex-end;
        /* 三项垂直居中对齐 */
        align-items: center;

        /* 头像可点（点开下拉菜单），用指针光标给反馈 */
        .el-avatar:hover {
            /* 只有 hover 态换手型，平时保持默认箭头以免误以为整片区域可点 */
            cursor: pointer;
        }

        /* 用户名 + 邮箱两行文本块 */
        .profile {
            /* 与右边界留 20px，和左侧搜索区的 padding 对称 */
            margin-right: 20px;
            /* 文本右对齐，长短用户名都贴着头像那一侧 */
            text-align: right;

            /* 第一行是用户名：字号大、加粗，作为主视线落点 */
            :first-child {
                /* 18px 比正文大一号，顶栏里足够醒目又不喧宾夺主 */
                font-size: 18px;
                /* 加粗进一步强化层级 */
                font-weight: bold;
                /* 行高收到 20px，减少两行之间的空隙 */
                line-height: 20px;

            }

            /* 第二行是邮箱：弱化成辅助信息 */
            :last-child {
                /* 10px 足够看清又不与用户名争视线 */
                font-size: 10px;

                /* 灰色进一步弱化（深色模式下可读性一般，属已知取舍） */
                color: grey;
            }
        }
    }
}

</style>
