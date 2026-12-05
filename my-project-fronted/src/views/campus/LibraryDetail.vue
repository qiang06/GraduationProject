<!--
  图书馆 · 资源详情（/index/library/:id，档案册风格）

  结构：书封 + 编号/标题/元信息/简介/进度/操作 —— 第二行两栏「阅读说明 / 文件规格」。
  视觉规则见 docs/library-redesign/01-设计规范.md；这里只保留原页面的数据与跳转逻辑。
  只有 fileUrl 存在时才出现「在线阅读 / 继续阅读」（进 /read/:id 全屏阅读器），progress 来自后端
  按 (uid,rid) 存的阅读进度；封面走 /images/**，文件流不经过这里。
  数据来源只有一个接口：GET /api/campus/library/{id}，返回资源本身 + 当前用户的 progress。
-->
<script setup>
import {computed, onMounted, ref} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import axios from 'axios'
import {ElMessage} from 'element-plus'
import {apiCampusLibraryDetail} from '@/net/api'
// 下面四个是档案册风格的纯展示组件（Arc*）：只吃 props 出 UI，不发请求、不持有业务状态
import ArchiveCode from '@/components/archive/ArchiveCode.vue'
import ArchiveButton from '@/components/archive/ArchiveButton.vue'
import ArchiveIcon from '@/components/archive/ArchiveIcon.vue'
import ArchiveSectionHead from '@/components/archive/ArchiveSectionHead.vue'

// 当前路由实例：只读 route.params.id；本页不做「同页切换资源」的热更新，换资源会重新挂载组件
const route = useRoute()
// 编程式导航：返回列表、进阅读器都走它，避免用 window.location 造成整页刷新
const router = useRouter()
// 后端返回的资源对象；初值 null 是「还一条数据都没有」的哨兵，模板靠它区分骨架屏与空态
const resource = ref(null)
// 首次请求未返回前为 true：骨架屏与真实内容互斥，否则会先闪一帧「资源不存在」
const loading = ref(true)

// 是否具备站内阅读文件：只有 fileUrl 存在才允许进 /read/:id，纯外链资源不给「在线阅读」按钮
const hasFile = computed(() => !!resource.value?.fileUrl)
// 阅读进度（page / totalPages / percent）；null 表示没读过，按钮文案据此在「在线阅读 / 继续阅读」间切换
const progress = computed(() => resource.value?.progress || null)

// 档案编号：id 左补 0 到 5 位再拼 WK- 前缀，纯视觉标记，不参与任何业务判断
const wkCode = computed(() => 'WK-' + String(resource.value?.id ?? 0).padStart(5, '0'))
// 书封左上角序号：?? 0 兜住未加载状态，保证不会渲染成 "NO.undefined"
const coverNo = computed(() => 'NO.' + (resource.value?.id ?? 0))

/** PDF · 466 KB —— 没有站内文件时给「外部链接」 */
// 另外：后端 LibraryResourceVO 没有 createTime 之类的字段，时间维度只能用 updateTime 近似
const fileLine = computed(() => {
    // 先攥局部引用，省掉下面多次解引用 resource.value（也避免读两次拿到不一致的快照）
    const r = resource.value
    // 数据还没到：返回空串，模板里 v-if="fileLine" 会把这一段元信息整体隐藏
    if (!r) return ''
    // 没有站内文件：优先提示「外部链接」，两者都没有则明确说无文件可读（比留空更能解释按钮为何不出现）
    if (!r.fileUrl) return r.url ? '外部链接' : '暂无可读文件'
    // 有站内文件：格式默认 pdf（老数据没有 fileType）+ 大小；filter(Boolean) 去掉大小为空的空串，避免出现尾部孤立的分隔点
    return [(r.fileType || 'pdf').toUpperCase(), formatSize(r.fileSize)].filter(Boolean).join(' · ')
})

/** 入库日期（取 updateTime，后端 VO 只暴露这个时间字段） */
const stamp = computed(() => formatDate(resource.value?.updateTime))

// 文件规格表的数据源：每项是 [标签, 值] 二元数组，模板按 row[0] / row[1] 取值，:key 也复用 row[0]
const specRows = computed(() => {
    // 还没有数据就给空数组，v-for 渲染 0 行，不会出现「格式 / undefined」这种脏内容
    const r = resource.value
    if (!r) return []
    // 顺序即展示顺序：格式 → 大小 → 入库 → 来源
    return [
        // 格式：只有真正有站内文件时才敢写「可分页阅读」，否则如实标注仅外链
        ['格式', hasFile.value ? (r.fileType || 'pdf').toUpperCase() + ' · 站内可分页阅读' : '仅外部链接'],
        // 大小：formatSize 对视作空的值返回空串，这里补破折号，避免右侧格子空白
        ['大小', formatSize(r.fileSize) || '——'],
        // 入库：日期解析失败时同样兜破折号，不显示 Invalid Date
        ['入库', stamp.value || '——'],
        // 来源：刻意强调「非实时对接」，防止把管理员本地维护的书目误解成学校图书馆接口
        ['来源', hasFile.value ? '站内文件（非实时对接）' : '外部链接（非实时对接）']
    ]
})

/**
 * 拉取资源详情：成功写 resource，失败弹提示并退回列表。
 * <p>失败时不停在本页，是因为详情页没有可降级的占位内容，停在空页面比回列表更迷惑。
 */
function load() {
    // 重新请求前先回到骨架态（onMounted 首次本来就是 true，这一步覆盖将来重试的场景）
    loading.value = true
    // 成功回调：整对象覆盖 resource，模板的 v-if 链会自动从骨架切到正文
    apiCampusLibraryDetail(route.params.id, data => {
        resource.value = data
        // 撤骨架必须放在赋值之后，否则会闪一帧「资源不存在」
        loading.value = false
    }, message => {
        // 失败先撤骨架，否则骨架会一直转下去，用户以为还在加载
        loading.value = false
        // 用网络层/后端给的原消息提示，比统一文案更容易定位 401 / 404
        ElMessage.warning(message)
        // 详情不存在就没有可停留的内容，直接回列表；用 push 保留浏览历史，用户还能「后退」
        router.push('/index/library')
    })
}

/**
 * 把后端存的封面路径补成能直接给 img.src 的绝对地址。
 * <p>兼容三种形态：完整 http(s) 外链原样返回；已带 /images/ 前缀的直接拼后端地址；
 * 其余（MinIO 返回的 /cache/... 、/avatar/...）统一挂到 /images 前缀下。
 */
function coverUrl(path) {
    // 空值给空串（模板里 img 的 v-if 已挡住，这里只是双保险，不返回 undefined）
    if (!path) return ''
    // 已经是完整外链（封面允许管理员填外站图）就不要再拼 baseURL，否则变成 http://后端/http://...
    if (/^https?:\/\//i.test(path)) return path
    // baseURL 由 main.js 统一设置，换环境/打包时不需要改这里
    const base = axios.defaults.baseURL || ''
    // /images/** 由后端代理到 MinIO；不带该前缀的相对路径要补上，否则浏览器会按 5173 去请求而 404
    return path.startsWith('/images/') ? base + path : base + '/images' + path
}

/**
 * 字节数转人类可读大小。
 * <p>不足 1MB 时按 KB 显示且最少 1KB —— 几百字节的封面若显示 "0 KB" 会像数据坏了。
 */
function formatSize(bytes) {
    // 未上传文件时 fileSize 是 null/0，返回空串把兜底交给调用方（规格表用破折号）
    if (!bytes) return ''
    // 统一按 1024 进制换算，和系统/浏览器显示 MB 的口径一致
    const mb = bytes / 1024 / 1024
    // ≥1MB 保留一位小数；否则四舍五入到 KB，用 Math.max(1, ...) 兜住四舍五入后为 0 的情况
    return mb >= 1 ? `${mb.toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`
}

/**
 * 把后端返回的时间串格式化成 yyyy-MM-dd。
 * <p>非法日期（空串、脏数据）返回空串，交给模板用破折号兜底，绝不渲染 NaN。
 */
function formatDate(value) {
    // 没有值直接退出，省一次 Date 构造
    if (!value) return ''
    // 交给 Date 解析，兼容 "2026-10-21 12:00:00" 与 ISO 两种写法
    const d = new Date(value)
    // 解析失败得到 Invalid Date，必须显式判断，否则后面会拼出 NaN-NaN-NaN
    if (Number.isNaN(d.getTime())) return ''
    // 补零工具：月份/日期固定两位，得到「2026-01-05」而不是「2026-1-5」
    const pad = n => String(n).padStart(2, '0')
    // 用本地时区取值渲染（getMonth 从 0 开始，所以要 +1），和后端「入库」的直觉一致
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

/** 返回资源列表页（顶部「全部资源」面包屑的点击行为）。 */
function goList() {
    // 一律 push 回列表首页，不带上原来的分页/筛选参数（列表页自身用路由 query 与 keep-alive 保状态）
    router.push('/index/library')
}

/** 进入全屏阅读器 /read/:id。 */
function openReader() {
    // 没有站内文件就不要跳：阅读器拿到没有 fileUrl 的资源只会白屏
    if (!hasFile.value) return
    // 只传资源 id，阅读器自己再按 id 拉文件流和进度，避免在这里重复请求
    router.push(`/read/${resource.value.id}`)
}

/** 在新标签页打开外部链接。 */
function openResource() {
    // 防御：url 可能在详情加载后被后台清空，这里再判一次，给出可读提示而不是静默无反应
    if (!resource.value?.url) {
        ElMessage.warning('该资源暂时没有阅读链接')
        return
    }
    // noopener/noreferrer：第三方站点拿不到 window.opener，避免被反向导航劫持
    window.open(resource.value.url, '_blank', 'noopener,noreferrer')
}

// 挂载后再拉数据：此时 route 已就绪，也不会在 setup 执行期发请求（便于单元测试里控制时机）
onMounted(load)
</script>

<template>
    <!-- 档案册外壳：arc-backdrop 只负责纸纹背景，arc-page 才是内容容器 -->
    <div class="arc-shell lib-detail-shell">
        <div class="arc-backdrop"></div>

        <div class="arc-page lib-detail">
            <!-- 返回入口：整块可点，不依赖内部文字的具体宽度 -->
            <div class="arc-back" @click="goList">
                <archive-icon name="chevron-left" :size="14"/>
                全部资源
            </div>

            <!-- 加载骨架 -->
            <div v-if="loading" class="lib-detail__grid">
                <!-- 骨架用整块 div：封面区没有文字，用纯色占位即可 -->
                <div class="arc-skel lib-detail__sk-cover"></div>
                <div class="lib-detail__sk-body">
                    <!-- 下面几根 i 用行内 width/height 模拟「编号 / 标题 / 三行简介」的排布，保证骨架与真实布局同高 -->
                    <i class="arc-skel" style="width:72px;height:9px"></i>
                    <i class="arc-skel" style="width:58%;height:26px;margin-top:12px"></i>
                    <!-- 标题条比简介条更高更宽，骨架阶段就能看出「这是一本书的标题」而不是一块灰砖 -->
                    <i class="arc-skel" style="width:88%;height:11px;margin-top:16px"></i>
                    <i class="arc-skel" style="width:80%;height:11px;margin-top:8px"></i>
                    <i class="arc-skel" style="width:70%;height:11px;margin-top:8px"></i>
                    <!-- 三根简介条依次变短，走出段落收尾的参差感；等宽会让骨架看起来像表格 -->
                </div>
            </div>

            <div v-else-if="!resource" class="arc-empty">资源不存在或已被删除</div>

            <template v-else>
                <div class="lib-detail__grid">
                    <!-- 左：书封（有图用图，没图画一张纸色+墨块的封面） -->
                    <div class="lib-detail__cover">
                        <!-- cover 为空时整块换成下面的 .lib-cover 文字封面，避免 img 变成破图标 -->
                        <img v-if="resource.cover" :src="coverUrl(resource.cover)" :alt="resource.title"/>
                        <!-- 无封面兜底：用编号 + 书名 + 作者拼一张「墨块书封」，任何资源都有视觉主体 -->
                        <div v-else class="lib-cover">
                            <span class="arc-code lib-cover__no">{{ coverNo }}</span>
                            <div class="lib-cover__body">
                                <h2 class="lib-cover__title">{{ resource.title }}</h2>
                                <!-- 作者为空时显示「佚名」，避免书封上出现空白行导致排版塌陷 -->
                                <p class="lib-cover__author">{{ resource.author || '佚名' }}</p>
                            </div>
                            <span class="arc-code lib-cover__code">{{ wkCode }}</span>
                        </div>
                    </div>

                    <!-- 右：编号 / 标题 / 元信息 / 简介 / 进度 / 操作 -->
                    <div class="lib-detail__info">
                        <archive-code :text="wkCode"/>
                        <h1 class="arc-h1 lib-detail__title">{{ resource.title }}</h1>

                        <div class="lib-detail__meta">
                            <!-- 作者：同上用「佚名」兜底 -->
                            <span>{{ resource.author || '佚名' }}</span>
                            <i>·</i>
                            <!-- 分类是后台必填项，不兜底 -->
                            <span>{{ resource.category }}</span>
                            <!-- 分段渲染：fileLine 为空时连分隔点一起隐藏，不会留下悬空的「·」 -->
                            <template v-if="fileLine">
                                <i>·</i>
                                <span>{{ fileLine }}</span>
                            </template>
                            <!-- 同理：解析不出日期时整段不渲染 -->
                            <template v-if="stamp">
                                <i>·</i>
                                <span>{{ stamp }} 入库</span>
                            </template>
                        </div>

                        <!-- 简介：纯文本，换行由 CSS 的 white-space: pre-line 保留 -->
                        <p class="lib-detail__desc">{{ resource.description || '暂无简介' }}</p>

                        <!-- 进度块：只有读过（progress 非空）才出现，没读过不占版面 -->
                        <div v-if="progress" class="lib-detail__block">
                            <div class="arc-section__head">
                                <span class="arc-code">02 / PROGRESS</span>
                                <span class="arc-section__rule"/>
                                <span class="arc-section__dot"/>
                                <!-- 小圆点就是这一小节的收尾，head 内部只有「编号 + 横线 + 圆点」三件 -->
                            </div>
                            <div class="lib-detail__prow">
                                <!-- 百分比由后端算好（page/totalPages），前端只负责展示 -->
                                <archive-code :text="`已读 ${progress.percent}%`"/>
                                <div class="arc-track">
                                    <!-- 内联宽度做进度条；clamp 到 0~100，防止脏数据把条撑出容器 -->
                                    <i :style="{width: Math.min(100, Math.max(0, progress.percent)) + '%'}"/>
                                </div>
                                <!-- EPUB 的 page/totalPages 是 locations 位置数，不是纸书页码，展示口径要统一 -->
                                <archive-code :text="`P.${progress.page} / ${progress.totalPages}`"/>
                            </div>
                        </div>

                        <div class="lib-detail__actions">
                            <!-- 主操作：有站内文件才给，读过一次文案变「继续阅读」 -->
                            <archive-button v-if="hasFile" variant="solid" @click="openReader">
                                {{ progress ? '继续阅读' : '在线阅读' }}
                            </archive-button>
                            <!-- 次操作：只要填了外链就显示，和站内阅读并存（有的书既有附件也有来源页） -->
                            <archive-button v-if="resource.url" variant="outline" @click="openResource">
                                外部链接
                                <archive-icon name="arrow-up-right" :size="13"/>
                            </archive-button>
                            <!-- 两者都没有时说明为什么这里没有按钮，避免用户以为页面坏了 -->
                            <span v-if="!hasFile && !resource.url" class="arc-muted">暂未提供阅读文件或外链</span>
                        </div>
                    </div>
                </div>

                <!-- 第二行两栏：阅读说明 / 文件规格 -->
                <div class="lib-detail__cols">
                    <section>
                        <archive-section-head code="03 / NOTES" title="阅读说明"/>
                        <!-- 固定文案：说明站内阅读的能力边界（分页、字号、目录、进度自动保存） -->
                        <p class="lib-detail__note">
                            站内阅读支持分页、字号调节与目录跳转；翻页后进度自动保存，下次进来可从上一次的位置继续。
                        </p>
                        <!-- 补充说明纯外链资源的用法，避免用户找不到「在线阅读」时以为缺功能 -->
                        <p class="lib-detail__note">
                            没有站内文件的书目，可通过外部链接前往原站点查阅。
                        </p>
                    </section>
                    <section>
                        <archive-section-head code="04 / FILE" title="文件规格"/>
                        <!-- 规格表：row[0] 是字段名、row[1] 是值，key 用字段名保证稳定（同资源内不会重复） -->
                        <dl class="arc-meta">
                            <div v-for="row in specRows" :key="row[0]">
                                <!-- 一组 dt/dd 就是表格的一行：左边字段名、右边值，栅格由 .arc-meta 内部样式排 -->
                                <dt>{{ row[0] }}</dt>
                                <dd>{{ row[1] }}</dd>
                            </div>
                        </dl>
                    </section>
                </div>
                <!-- 两栏区块到此结束：窄屏（小于 768px）时 .lib-detail__cols 会把它们叠成单列 -->
            </template>
        </div>
    </div>
</template>

<style scoped>
/* 页面纵向留白：顶部与面包屑拉开距离，底部留白让最后一栏不贴边 */
.lib-detail {
    padding-top: 22px;
    padding-bottom: 40px;
}

/* ---- 顶部：书封 + 信息 ---- */
/* 两栏：固定 210px 书封 + 自适应正文；minmax(0, 1fr) 防止长标题把栅格撑破 */
.lib-detail__grid {
    display: grid;
    grid-template-columns: 210px minmax(0, 1fr);
    gap: 30px;
    margin-top: 18px;
}

/* 书封容器：用 aspect-ratio 固定 210:332 的书籍比例，漏出的封面图直接被裁掉 */
.lib-detail__cover {
    position: relative;
    aspect-ratio: 210 / 332;
    /* 圆角半径取档案册变量，书封、骨架、列表缩略图三处共用同一个值 */
    border-radius: var(--arc-r-cover);
    overflow: hidden;
    background: var(--arc-paper);
    box-shadow: 0 1px 3px rgba(24, 24, 24, .12);
}

/* 真实封面图：撑满容器并 cover 裁切，保证不同尺寸的封面都不变形 */
.lib-detail__cover img {
    display: block;
    width: 100%;
    height: 100%;
    object-fit: cover;
}

/* 无封面时的「墨块书封」：编号在上、书名居中、底部一条纸色编号带 */
.lib-cover {
    display: flex;
    flex-direction: column;
    width: 100%;
    height: 100%;
    /* 深墨底 + 纸色字：没有封面图的书目也要有和真实封面同等分量的视觉主体 */
    background: #1B1B1B;
    color: #F3EFE6;
}

/* 左上角序号：半透明纸色，弱化成装饰 */
.lib-cover__no {
    padding: 13px 14px 0;
    color: rgba(243, 239, 230, .52);
}

/* 书名区：flex:1 + 垂直居中，让长短书名都落在书封视觉中心 */
.lib-cover__body {
    flex: 1;
    display: flex;
    flex-direction: column;
    justify-content: center;
    /* 内边距按 210px 书封宽推的：再加宽会把长书名挤成三四行 */
    padding: 0 16px 14px;
    min-height: 0;
}

/* 书封书名：20px 加粗、行高 1.34；overflow-wrap:anywhere 防止英文长单词顶出边界 */
.lib-cover__title {
    margin: 0;
    font-size: 20px;
    line-height: 1.34;
    font-weight: 700;
    letter-spacing: .2px;
    /* 用 anywhere 而不是 break-word：书封宽度锁死，长英文单词必须能被切开，否则直接顶出封面 */
    overflow-wrap: anywhere;
}

/* 书封作者：比书名小一号且降低不透明度，主次分明 */
.lib-cover__author {
    margin: 10px 0 0;
    font-size: var(--arc-fs-note);
    line-height: 1.5;
    color: rgba(243, 239, 230, .62);
}

/* 底部编号带：纸色底 + 深墨字，模拟实体书脊上的索书号标签 */
.lib-cover__code {
    display: block;
    /* 上下留白靠 padding 微调（上 5 下 6 视觉才居中），不再加 line-height，否则会跟着字号一起变 */
    padding: 5px 0 6px;
    text-align: center;
    background: var(--arc-surface);
    color: var(--arc-ink-3);
}

/* 右侧信息列：min-width:0 让内部长文本可以正常换行/省略，不被栅格的最小内容宽度顶开 */
.lib-detail__info {
    min-width: 0;
    padding-top: 2px;
}

/* 详情标题：比列表页大，负字距让中文标题更紧凑 */
.lib-detail__title {
    margin: 4px 0 0;
    font-size: 26px;
    line-height: 1.24;
    letter-spacing: -.6px;
}

/* 元信息行：允许换行（窄屏时作者/分类/格式会掉到第二行），gap 交给 i 的 padding 处理 */
.lib-detail__meta {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 0;
    /* 分隔点间距全交给 .lib-detail__meta i 的左右 padding；用 gap 会在折行后于行首多出一段空白 */
    margin-top: 12px;
    font-size: var(--arc-fs-body);
    color: var(--arc-ink-2);
}

/* 分隔点：用 i 标签但去掉斜体，纯做视觉分隔符 */
.lib-detail__meta i {
    padding: 0 7px;
    font-style: normal;
    color: var(--arc-ink-3);
}

/* 简介：行高 1.85 便于长段落阅读 */
.lib-detail__desc {
    margin: 14px 0 0;
    font-size: var(--arc-fs-body);
    line-height: 1.85;
    color: var(--arc-ink);
    /* 库里简介是纯文本，可能带换行；用 pre-line 保留段落但折叠多余空格，
       否则原作者录入的连续空格会在两端对齐时变成难看的空隙 */
    white-space: pre-line;
}

/* 进度块与上方简介拉开距离，读起来是一个独立小节 */
.lib-detail__block {
    margin-top: 18px;
}

/* 进度行：左编号 + 1px 墨线 + 右页码 */
.lib-detail__prow {
    display: flex;
    align-items: center;
    gap: 12px;
    margin-top: 12px;
}

/* 最左侧「已读 x%」用主墨色强调，右侧页码保持次级灰 */
.lib-detail__prow .arc-code:first-child {
    color: var(--arc-ink);
}

/* 操作区：按钮可换行，窄屏时两个按钮上下排而不是被压缩 */
.lib-detail__actions {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 10px;
    /* 与上方进度块/简介拉开 22px，让操作区读起来是页面的落点而不是又一段正文 */
    margin-top: 22px;
}

/* ---- 第二行：说明 / 规格 ---- */
/* 等宽两栏，minmax(0, 1fr) 同样是为了不让内部长串把栏宽撑开 */
.lib-detail__cols {
    display: grid;
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
    gap: 48px;
    margin-top: 38px;
}

/* 说明段落：比正文小一号、行高更大，和规格表的视觉重量对齐 */
.lib-detail__note {
    margin: 0 0 6px;
    font-size: var(--arc-fs-note);
    line-height: 1.9;
    color: var(--arc-ink-2);
}

/* 规格表在第二行区块里比默认位置更靠下一点，和左侧标题基线对齐 */
.lib-detail__cols .arc-meta {
    margin-top: 14px;
}

/* ---- 骨架 ---- */
/* 骨架封面：沿用真实封面的比例与圆角，替换时不会出现尺寸跳动 */
.lib-detail__sk-cover {
    aspect-ratio: 210 / 332;
    border-radius: var(--arc-r-cover);
}

/* 骨架右侧：列方向排列，宽度由各根 i 的行内 width 控制 */
.lib-detail__sk-body {
    display: flex;
    flex-direction: column;
    padding-top: 2px;
}

/* 骨架条必须是块级，否则 i 的默认行内宽度会吃掉 style 里的 width */
.lib-detail__sk-body i {
    display: block;
}

/* ---- 窄屏兜底：单列，不横向滚动 ---- */
@media (max-width: 767px) {
    /* 手机端：书封与信息改为上下排，缝隙收到 20px */
    .lib-detail__grid {
        grid-template-columns: minmax(0, 1fr);
        gap: 20px;
    }

    /* 手机上不铺满整宽的书封更好看：固定 150px 并居中 */
    .lib-detail__cover {
        width: 150px;
        margin-inline: auto;
    }

    /* 标题降到大标题档位，避免小屏两行就占满一屏 */
    .lib-detail__title {
        font-size: var(--arc-fs-title);
    }

    /* 说明/规格两栏也叠成单列，间距略缩以节省纵向空间 */
    .lib-detail__cols {
        grid-template-columns: minmax(0, 1fr);
        /* 两栏叠成单列后不再需要 48px 的栏间距，与上方 margin 一起收到 30px */
        gap: 30px;
        margin-top: 30px;
    }
}
</style>
