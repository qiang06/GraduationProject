<!--
  成绩查询（/index/grade）—— 超星教务成绩，账号体系与论坛完全独立。

  - 数据不经过论坛后端：走 src/net/grade.js → 本地 FastAPI 成绩服务 :8000（dev 下由 Vite 的 /grade 代理转发）。
    会话是自签 UUID，存 sessionStorage.gradeSession + 请求头 X-Grade-Session，**故意不复用论坛 JWT**：
    超星那边 401 只清成绩会话，绝不会顺手把用户从论坛踢出去。
  - 登录要过超星滑块，由服务端 ddddocr 识别（成功率约六成），所以失败文案直接写「再点一次登录重试」；
    readableError() 负责把 CAPTCHA_FAILED / CAPTCHA_UNAVAILABLE / SERVICE_DOWN 这些 error.code 翻成人话。
  - 学期列表懒加载：先拿 /terms，用户点哪个学期才拉哪个（loadTerm），单学期结果服务端缓存 10 分钟；
    超星挂掉时后端回落到本地快照，termData.offline === true，页面顶部显示离线提示。
  - 概览卡的学分/绩点来自后端 summary，平均绩点是按学分加权自算的（超星返回的 avgPoint 实测恒为 0，不可信）。
  - probeSaved / probeResumable 只是探测服务端有没有存上次凭据（GRADE_PERSIST_CREDENTIAL=1 时才有），
    有就允许一键恢复登录、跳过滑块。
  - 这是全项目最大的单文件组件之一（855 行），改之前先把 script 读完，别只改模板。
-->
<script setup>
import {computed, nextTick, onMounted, onUnmounted, reactive, ref, watch} from 'vue'
import {ElMessage} from 'element-plus'
import {ArrowLeft, ArrowRight, DataLine, Lock, Refresh, SwitchButton, User} from '@element-plus/icons-vue'
import LightCard from '@/components/LightCard.vue'
import {
    // 探活与清场：先问服务端「滑块依赖是否就绪」「上次凭据还能不能复用」，再决定登录卡显示什么
    checkSaved,
    clearSession,
    fetchHealth,
    fetchTerm,
    fetchTerms,
    // 登录态相关的动作：滑块登录、退出、凭据恢复，以及判断错误码是不是「会话已过期」
    gradeLogin,
    gradeLogout,
    gradeResume,
    isSessionError,
    // 学号记忆只存学号、不存密码：读出来用于表单预填与「继续上次会话」按钮上的学号提示
    readLastStudentId,
    readStudent,
    rememberStudentId,
    takeToken
} from '@/net/grade'

/** 是否已持有有效的超星会话：false 显示凭据表单，true 显示学期与成绩面板 */
const signedIn = ref(false)
/** 超星返回的学生信息（姓名 / 学号）；登录成功前为 null，模板统一用可选链兜底 */
const student = ref(null)
/** 登录请求进行中：滑块识别通常要 3~8 秒，必须用 loading 锁住按钮，避免用户连点触发多次登录 */
const loggingIn = ref(false)
/** 登录失败的人话文案，直接渲染在 el-alert 里；空串表示当前无错误 */
const loginError = ref('')
/** 失败的错误码（如 CAPTCHA_FAILED），模板据此决定是否额外给一个「重新尝试登录」按钮 */
const loginErrorCode = ref('')
/** 密码输入框的组件实例：只在「密码为空」时用来把焦点送回输入框，不参与取值 */
const passwordRef = ref()
/** 表单模型：只装超星凭据；登录成功后立刻清空 password，内存里不留明文 */
const form = reactive({studentId: '', password: ''})
/** 服务端确认「该学号有落盘凭据」时记下的学号；空串表示当前没有可恢复会话 */
const resumableId = ref('')
/** 「继续上次会话」请求进行中，防止重复点击换取多个会话 */
const resuming = ref(false)
/** 服务端是否开启凭据落盘（GRADE_PERSIST_CREDENTIAL=1）；关着时恢复入口一律不显示 */
const persistEnabled = ref(false)
/** 当前学号在服务端是否真的存有可用凭据，由 probeSaved 探测后写入 */
const savedAvailable = ref(false)
/** 学号输入的防抖定时器句柄；普通变量即可，不需要响应式，卸载时也不清理 */
let savedProbeTimer = null

/** 可恢复的目标学号：优先用记住的，否则用当前输入的 */
// 两个来源合并：服务端记住的学号优先，没有才用输入框里刚敲的（trim 掉首尾空格）
const resumeTarget = computed(() => resumableId.value || form.studentId.trim())
// 三个条件缺一不可：服务端开了落盘、该学号确实存过、且能拿到目标学号
const canResume = computed(() => persistEnabled.value && savedAvailable.value && !!resumeTarget.value)

/** 可选学期列表（形如 2025-2026-1），由 /terms 一次性返回；条目多所以只做横向滑动 */
const terms = ref([])
/** 学期列表容器的 DOM 引用，updateSlideState 与 slideTerms 靠它读滚动位置和宽度 */
const termScroll = ref(null)
/** 左侧箭头可点：左边还有更早的学期被裁掉 */
const canSlideLeft = ref(false)
/** 右侧箭头可点：右边还有更晚的学期被裁掉 */
const canSlideRight = ref(false)
/** 超星认定的「当前学期」，只用于给对应标签加一个角标 */
const currentTerm = ref('')
/** 用户正在查看的学期：决定哪张学期卡高亮、刷新按钮刷新哪一个 */
const activeTerm = ref('')
/** 学期列表加载中，整块显示 v-loading 遮罩 */
const loadingTerms = ref(false)
/** 单个学期成绩加载中：表格位换成骨架屏，避免上一个学期的数据闪一下 */
const loadingTerm = ref(false)
/** 当前学期成绩包（term / courses / summary / offline / cached / released / fetchedAt）；null 表示还没取到 */
const termData = ref(null)
/** 学期级错误文案（服务不可用、HTTP 失败等），配「重新加载」按钮 */
const termError = ref('')

// 表格数据源：termData 未返回时给空数组，避免 el-table 收到 null 报错
const courses = computed(() => (termData.value && termData.value.courses) || [])
// 概览卡数据源：老快照可能没有 summary，退化成空对象，模板里用 ?? 显示破折号
const summary = computed(() => (termData.value && termData.value.summary) || {})

/**
 * 学期区高度固定为三行，超出部分靠左右滑动查看。
 * 必须同步按钮的可用状态，否则用户会以为“滑到头了”。
 */
function updateSlideState() {
    // 组件尚未挂载、或学期列表为空时 termScroll 还是 null，先判空，别让 scroll 事件抛异常
    const el = termScroll.value
    // 拿不到容器就把两个箭头都置灰：宁可不能点，也不要显示成可点却点不动
    if (!el) {
        // 左箭头状态在这里统一复位
        canSlideLeft.value = false
        // 右箭头同样复位，两个状态必须成对更新
        canSlideRight.value = false
        // 无容器时直接结束，不做后面的尺寸计算
        return
    }
    // 留 4px 容差，避免小数宽度导致边界抖动
    canSlideLeft.value = el.scrollLeft > 4
    // 视口右边界小于内容宽度才说明右边还有内容，同样留 4px 容差
    canSlideRight.value = el.scrollLeft + el.clientWidth < el.scrollWidth - 4
}

/**
 * 学期列表左右滑动。
 * 一次滚 80% 可视宽度、最少 240px：用比例而不是固定值，窄屏也能一次跨过一整列，不会只挪半个标签。
 * direction 只取 -1（更早）或 1（更晚）。
 */
function slideTerms(direction) {
    // 取容器引用；用 ref 而不是 document.querySelector，避免影响页面里其它滚动区域
    const el = termScroll.value
    // 列表尚未渲染时的点击直接忽略，不做无效滚动
    if (!el) return
    // scrollBy 是相对当前位置滚动，所以可以连续点，不需要自己记偏移量
    el.scrollBy({
        // Math.max 保证窄屏也有 240px 最小步长，否则 clientWidth 很小时几乎不动
        left: direction * Math.max(el.clientWidth * 0.8, 240),
        // smooth 让滚动有过渡，用户能看清列表滑到了哪里
        behavior: 'smooth'
    })
}

/**
 * 把 2025-2026-1 这类学期 id 翻成「2025-2026 第一学期」。
 * 只认四位数年份 + 纯数字学期号；格式不符（空值、老数据）时原样返回，保证页面不会出现 undefined。
 */
function termLabel(term) {
    // 用 exec 而不是 test，是为了顺手拿到三段捕获组；term 可能为 null，所以先兜成空串
    const matched = /^(\d{4})-(\d{4})-(\d+)$/.exec(term || '')
    // 不匹配就原样返回：宁可显示生 id，也不显示 undefined
    if (!matched) return term
    // 只映射到第三学期，超星目前最多三个学期
    const names = {'1': '第一学期', '2': '第二学期', '3': '第三学期'}
    // 出现 4 及以后的学期号时兜底成「第N学期」，避免拼出空白后缀
    const suffix = names[matched[3]] || ('第' + matched[3] + '学期')
    // 拼成「起止学年 + 学期名」，与教务系统里的叫法一致
    return matched[1] + '-' + matched[2] + ' ' + suffix
}

/** 分数展示：null、undefined、空串统一显示破折号；0 分必须照常显示，所以不能用逻辑或兜底 */
function scoreValue(row) {
    // 单独取字段而不是直接判断 row.finalScore，避免同一表达式写三遍
    const raw = row.finalScore
    // 三个条件分开写就是为了放过数字 0：0 分是有效成绩，不能被当成缺失
    return raw === null || raw === undefined || raw === '' ? '—' : raw
}

/** 是否挂科：分数能转成数字且小于 60。注意 Number(null) 与 Number(空串) 都等于 0，会被判成挂科 */
function isFail(row) {
    // 后端分数是字符串（可能是「优秀」「缺考」这类等级），先做一次数值化
    const numeric = Number(row.finalScore)
    // 只有真正是数字才比较，非数字一律不算挂科；null 走上面注释里的已知边界
    return !Number.isNaN(numeric) && numeric < 60
}

/**
 * 生成 el-table 的 sort-method：按数值比较，非数字压到最小。
 * 后端返回的分数是字符串，直接比较会退化成字典序（100 会排在 60 前面），所以必须先 Number。
 */
function sortByNumber(field) {
    // 返回一个比较函数，让 el-table 在点击表头时按列调用
    return (a, b) => {
        // 左值数值化，缺键时得到 NaN，交给下面的兜底处理
        const left = Number(a[field])
        // 右值同理：两边必须用同一套规则，否则排序结果不稳定
        const right = Number(b[field])
        // NaN 统一当成 -1（比任何有效分都小），避免 NaN 参与减法后整列乱序
        const safeLeft = Number.isNaN(left) ? -1 : left
        // 右侧同一规则，保证比较是对称的
        const safeRight = Number.isNaN(right) ? -1 : right
        // 差值即排序结果；完全相等时 el-table 自己保持原有顺序
        return safeLeft - safeRight
    }
}

/**
 * 把后端返回的 error.code 翻成用户能看懂的中文。
 * 服务端只回英文码，文案统一放前端：改措辞不用重启 FastAPI，也方便答辩时逐类讲解失败原因。
 */
function readableError(error) {
    // 滑块识别失败最常见（约四成），文案要明确让用户「再点一次」，否则容易被当成密码错
    if (error.code === 'CAPTCHA_FAILED') {
        // 直接返回完整提示，不拼接后端原文，避免把英文堆栈怼给用户
        return '滑块验证未通过。这是超星的风控环节，识别率并非百分之百，请再点一次登录重试。'
    }
    // 服务端缺 ddddocr（没装依赖或装错版本），这是部署问题，要提示装依赖而不是让用户重试
    if (error.code === 'CAPTCHA_UNAVAILABLE') {
        // 提示具体原因，管理员照这句话就能定位
        return '服务端缺少 ddddocr 依赖，无法自动识别滑块。请先安装依赖后再试。'
    }
    // 前端连不上 8000，最常见原因是忘记启动成绩服务
    if (error.code === 'SERVICE_DOWN') {
        // 带上端口号，方便直接去启动
        return '没有连上成绩服务。请确认本地成绩服务已启动（127.0.0.1:8000）。'
    }
    // 兜底：后端 message 可能为空，再不行给一句通用文案，保证 alert 不出现空白
    return error.message || '登录失败，请稍后重试'
}

/**
 * 用学号密码登录超星。
 * 副作用：写入 student / signedIn、记住学号、清空密码，成功后紧接着拉学期与当前学期成绩。
 * 失败一律不抛出，全部转成 loginError 文案，滑块失败还要让用户能原地重试。
 */
async function handleLogin() {
    // 每次提交先清掉上一次的错误码与文案，否则旧提示会盖住新结果
    loginError.value = ''
    // 错误码单独清，避免上一轮的「重新尝试登录」按钮残留
    loginErrorCode.value = ''
    // 学号为空直接拦下，省掉一次必然失败的请求（也挡住误触提交）
    if (!form.studentId.trim()) {
        // 用字段级错误提示，不弹 toast：登录卡本来就有错误区，位置更集中
        loginError.value = '请填写学号'
        // trim 后为空也走这里，直接 return 不进入请求
        return
    }
    // 密码为空时不弹提示条，而是把焦点送回密码框，键盘操作更连贯
    if (!form.password) {
        // 仍然写一条文案，方便纯鼠标操作的用户知道缺什么
        loginError.value = '请填写密码'
        // 可选链：表单还没渲染完时 passwordRef 可能是 undefined
        passwordRef.value?.focus()
        return
    }
    // 置 loading：滑块最长要重试 8 次，期间必须禁止重复提交
    loggingIn.value = true
    try {
        // trim 只在提交时做，输入框里保留用户原样输入；滑块识别在服务端完成
        const data = await gradeLogin(form.studentId.trim(), form.password)
        // student 只用于顶部展示姓名与学号，取不到时模板显示「同学」
        student.value = data.student
        // 切到已登录分支，登录卡连同错误提示一起消失
        signedIn.value = true
        // 记住学号（localStorage）：下次进来预填，也作为「继续上次会话」的默认目标
        rememberStudentId(form.studentId.trim())
        // 已经真正登录成功，恢复入口没有意义了，清掉避免误导
        resumableId.value = ''
        // 密码用完立刻从内存清掉，防止退出或切换页面时残留明文
        form.password = ''
        // 成功提示走全局 toast，登录卡上没有富余位置放成功态
        ElMessage.success('登录成功')
        // 登录后才有会话，先拉学期；失败由 loadTerms 内部处理，这里不重复 try
        await loadTerms()
    } catch (error) {
        // 错误码留给模板判断是否展示「重新尝试登录」按钮
        loginErrorCode.value = error.code || ''
        // 统一翻译成人话，不把后端英文异常直接怼给用户
        loginError.value = readableError(error)
    } finally {
        // 无论成败都要解锁按钮，否则失败后按钮会一直转圈
        loggingIn.value = false
    }
}

/**
 * 用服务端落盘的凭据恢复登录，跳过滑块验证。
 * 只有 persistEnabled、savedAvailable 都为真且有学号时按钮才会出现（见 canResume）。
 */
async function handleResume() {
    // 按钮理论上已经 disabled，这里再守一层：状态错位时也不发出无效请求
    if (!canResume.value) return
    // 清掉旧错误，让恢复失败的提示能立刻刷出来
    loginError.value = ''
    // 错误码同样清空，恢复流程里不出现「重新尝试登录」按钮
    loginErrorCode.value = ''
    // 置 loading，恢复也要等一次换 token 的网络往返
    resuming.value = true
    try {
        // 学号来自 resumeTarget（记住的优先，其次输入框），服务端据此找凭据文件
        const data = await gradeResume(resumeTarget.value)
        // 拿回学生信息用于顶部展示
        student.value = data.student
        // 直接进已登录分支，不经过密码表单
        signedIn.value = true
        // 恢复不算「登录」，文案要区分，免得用户以为密码被记住了
        ElMessage.success('已恢复上次登录状态')
        // 与正常登录后一样，立刻拉学期与当前学期成绩
        await loadTerms()
    } catch (error) {
        // 凭据被超星作废或文件已删：关掉恢复入口，逼用户走一次密码登录
        savedAvailable.value = false
        // 明确告诉用户要自己输密码，比只显示 401 友好
        loginError.value = '上次登录的凭据已失效，请输入密码重新登录'
    } finally {
        // 解锁按钮，失败后还能再点一次
        resuming.value = false
    }
}

/**
 * 退出超星账号：先让服务端销毁会话，再清空本地所有成绩状态。
 * 刻意保留学号（回填输入框），同一台机器下次登录不用重新输。
 */
async function handleLogout() {
    // 先把学号捞出来：下面会把 resumableId 与 form 都清空，现在不存就丢了
    const lastId = resumableId.value || form.studentId || readLastStudentId()
    // 服务端销毁会话（同时删除落盘凭据）；即使失败也继续清前端状态，不让界面卡在已登录
    await gradeLogout()
    // 切回登录卡
    signedIn.value = false
    // 清掉姓名学号，避免退出后顶部还显示上一个人的信息
    student.value = null
    // 学期列表属于上一个会话，必须清空
    terms.value = []
    // 成绩包清空，防止换账号登录后先闪一眼旧数据
    termData.value = null
    // 高亮学期清空，否则重新登录后会误高亮上一次点的学期
    activeTerm.value = ''
    // 「当前学期」角标也清空，等新的 /terms 回来再填
    currentTerm.value = ''
    // 后端在退出时已删除落盘凭据，这里必须同步清掉恢复入口，
    // 否则按钮还在、点下去必然失败
    resumableId.value = ''
    // 密码清空：退出后表单里不该有明文
    form.password = ''
    // 学号回填，用户多半还是同一个人，省一次输入
    if (lastId) form.studentId = lastId
}

/**
 * 拉学期列表，并立刻加载「当前学期」的成绩。
 * 两步串行是刻意的：学期接口顺带返回学生信息，成绩接口只认单个学期，没法一次全取。
 */
async function loadTerms() {
    // 置列表 loading，学期区显示遮罩，避免用户以为没有学期可点
    loadingTerms.value = true
    // 先清上一次的错误，否则旧报错会一直挂在新结果上方
    termError.value = ''
    try {
        // 后端没回 terms 时给空数组，模板的 v-if="terms.length" 才会落到空状态分支
        const data = await fetchTerms()
        // 没有 terms 字段就当空列表，绝不把 undefined 塞进 v-for
        terms.value = data.terms || []
        // 优先后端认定的当前学期；缺失时退化为第一个（通常是最新一个）
        currentTerm.value = data.current || (terms.value[0] || '')
        // 等 DOM 真正渲染出学期容器后再量尺寸，否则 termScroll 为 null、箭头状态算错
        await nextTick()
        // 量一次：决定左右箭头初始是否可点（学期多时右侧一定是可点的）
        updateSlideState()
        // 学期接口顺带返回学生信息，覆盖一次可让刷新页面后的姓名/学号仍然正确
        if (data.student) student.value = data.student
        // 有当前学期就顺手把成绩拉下来，用户不用再点一次
        if (currentTerm.value) {
            // 这里 await：让 loadingTerms 覆盖「列表 + 首屏成绩」全过程，界面不会先空一下
            await loadTerm(currentTerm.value)
        }
    } catch (error) {
        // 401 / 会话失效：退回登录态，并且要在那里重新探测可恢复会话
        if (isSessionError(error)) {
            // 文案写明是超星侧过期，不是论坛登录过期，避免用户以为要重新登录论坛
            fallbackToLogin('超星登录状态已过期，请重新登录')
            // 已切到登录分支，不再往下写 termError
            return
        }
        // 其它错误（服务没起、超星 500）留在成绩区展示，登录态保留
        termError.value = readableError(error)
    } finally {
        // 无论成败都要解除遮罩，否则学期区会一直转圈
        loadingTerms.value = false
    }
}

/** 把后端给的秒级时间戳格式化成「时:分」；0 或空值返回空串（模板里那行整块不渲染） */
function formatFetched(seconds) {
    // 快照兜底的数据可能没有 fetchedAt，这里必须给空串，否则会渲染出 Invalid Date
    if (!seconds) return ''
    // 后端存的是秒、JS 要毫秒，所以乘 1000；只取时分，日期信息由学期名体现
    return new Date(seconds * 1000).toLocaleTimeString('zh-CN', {hour: '2-digit', minute: '2-digit'})
}

/** 强制刷新当前学期（force=true 绕过服务端 10 分钟缓存），供成绩单右上角「刷新」使用 */
async function refreshTerm() {
    // 还没选中学期（列表为空或加载失败）时没有可刷新的对象
    if (!activeTerm.value) return
    // force=true 才会真的重新打超星；不带 force 会拿回同一份缓存，用户会以为刷新失灵
    await loadTerm(activeTerm.value, true)
    // 只有没出错才提示成功，否则成功 toast 会和错误横幅同时出现
    if (!termError.value) ElMessage.success('已从超星重新获取最新成绩')
}

/**
 * 加载单个学期成绩。
 * force=false 时服务端用 10 分钟缓存；force=true 直接穿透到超星。
 * 会话失效统一交给 fallbackToLogin，其余错误只落在 termError 上。
 */
async function loadTerm(term, force = false) {
    // 空学期（列表未就绪时误触）直接返回，避免打出 term 为空的无意义请求
    if (!term) return
    // 先记 activeTerm：即使请求失败，高亮也停在用户点的那张卡上，不会跳回旧学期
    activeTerm.value = term
    // 骨架屏与刷新按钮的 loading 都读这个状态
    loadingTerm.value = true
    // 清掉上一次的错误，避免旧提示盖住这次结果
    termError.value = ''
    try {
        // 一期请求整包替换 termData，不做字段合并，防止两个学期的字段混在一起
        termData.value = await fetchTerm(term, force)
    } catch (error) {
        // 会话失效单独处理：清会话回登录页，而不是显示「加载失败」让用户干瞪眼
        if (isSessionError(error)) {
            // 文案说明是超星侧过期；fallbackToLogin 内部还会重新探测可恢复凭据
            fallbackToLogin('超星登录状态已过期，请重新登录')
            // 已切到登录分支，不再写本地错误
            return
        }
        // 业务/网络失败要清空旧学期数据，否则会出现「报错横幅 + 上一个学期成绩」的错配
        termData.value = null
        // 错误留在成绩区，用户点「重新加载」可原地重试
        termError.value = readableError(error)
    } finally {
        // 解锁骨架屏与刷新按钮
        loadingTerm.value = false
    }
}

/** 成绩区「重新加载」按钮：重试当前学期，不强制穿透缓存 */
function retryTerm() {
    // activeTerm 为空时按钮点不到，这里仍做防御，避免漏判时打出无效请求
    if (activeTerm.value) loadTerm(activeTerm.value)
}

/** 向后端核实该学号是否真的有可用凭据，不依赖浏览器记忆 */
/**
 * 会话失效时退回登录态。
 * 关键：必须同时重新探测可恢复会话——服务重启后 sessionStorage 里的旧令牌
 * 会先让页面进入已登录分支，失败后才落到这里，如果不再探测就永远看不到“继续上次会话”。
 */
function fallbackToLogin(message) {
    // 清 sessionStorage 里的成绩令牌：不清的话后续请求还会带着失效令牌反复 401
    clearSession()
    // 切回登录卡，学期与成绩区整体卸载
    signedIn.value = false
    // 用调用方给的文案（如「超星登录状态已过期」）作为登录错误提示
    loginError.value = message
    // 错误码清空：这条提示不是登录接口返回的，不该顺带弹「重新尝试登录」
    loginErrorCode.value = ''
    // 成绩包清空，防止重登后先闪一眼上一个会话的数据
    termData.value = null
    // 学期错误也清空：它描述的是上一轮的失败，留着会干扰新登录
    termError.value = ''
    // 关键：重新探测服务端是否还存着可恢复凭据，否则「继续上次会话」入口永远不出现
    probeResumable()
}

// 上面那条注释说的就是这个函数：真正的可用性判断交给服务端 /saved，不信浏览器记忆
async function probeSaved(studentId) {
    // 服务端没开落盘、或没有学号可查时直接标成不可用，省一次网络请求
    if (!persistEnabled.value || !studentId) {
        // 明确置 false：上一次探测的结果可能还是 true，不能留着
        savedAvailable.value = false
        // 提前返回，不进入 try
        return
    }
    try {
        // 只问「有没有」，不碰凭据内容，凭据始终留在服务端
        const data = await checkSaved(studentId)
        // 用两个叹号归一成布尔，后端回的是 available 字段
        savedAvailable.value = !!data.available
    } catch (e) {
        // 探测失败一律当作没有凭据：宁可让用户输密码，也不要给一个必然失败的按钮
        savedAvailable.value = false
    }
}

/**
 * 探测成绩服务是否在线、是否开了凭据落盘，并顺带预填上次用过的学号。
 * 首次进页面（未登录分支）与会话失效回退时都会调，必须能承受服务没启动的情况。
 */
async function probeResumable() {
    try {
        // health 是唯一的探测入口：连不上就说明服务没起，后面的保存查询也没必要发
        const health = await fetchHealth()
        // 归一成布尔：后端字段可能缺失（老版本代码）
        persistEnabled.value = !!health.persistCredential
    } catch (e) {
        // 服务没起时不必打扰用户，登录表单的错误提示已经覆盖这种情况
        // 服务没起时不额外提示（登录表单的错误已经能说明问题），但也不能让异常冒到控制台
        return
    }
    // 浏览器记住的学号：既用于预填输入框，也作为默认的恢复目标
    const lastId = readLastStudentId()
    // 有记住的学号才走恢复流程，否则只显示密码登录
    if (lastId) {
        // 记成恢复目标，模板按钮上会显示这个学号
        resumableId.value = lastId
        // 只在输入框还空着时预填，绝不覆盖用户已经手动敲进去的学号
        if (!form.studentId) form.studentId = lastId
    }
    // 用最终目标学号去核实：可能来自记住的值，也可能是用户刚输入的
    await probeSaved(resumeTarget.value)
}

// 用户改学号时（含粘贴）延迟核实，避免每次按键都打请求
watch(() => form.studentId, (value) => {
    // 每次输入都重置定时器：真正的探测只在停止输入 500ms 后发生一次
    clearTimeout(savedProbeTimer)
    // 500ms 是输入停顿与响应速度的折中；trim 去掉首尾空格，避免拿带空格的学号去查
    savedProbeTimer = setTimeout(() => probeSaved(value.trim()), 500)
})

// 单独包一层而不是直接把 updateSlideState 传进去，是为了卸载时能按同一引用移除监听
function handleResize() {
    // 复用同一套边界计算，避免两处逻辑各写一遍后漂移
    updateSlideState()
}

onUnmounted(() => {
    // 卸载时必须摘掉 resize 监听，否则来回切页面会越挂越多，回调里访问的还是旧容器
    window.removeEventListener('resize', handleResize)
})

/**
 * 进页面先尝试免密续期：sessionStorage 里还有成绩令牌就直接进已登录分支。
 * 令牌只是服务端内存会话的索引，服务重启后必然失效，所以失败路径要靠 loadTerms 的 401 兜底。
 */
onMounted(() => {
    // 尺寸变化监听：学期区是固定三行网格，窗口一变可滚动量就变了，箭头状态要跟着重算
    window.addEventListener('resize', handleResize)
    // takeToken() 在返回令牌的同时会把它重新写进 axios 请求头（刷新页面后内存里的头丢了）
    if (takeToken()) {
        // 姓名学号从 sessionStorage 一起恢复，避免首屏显示「同学」
        student.value = readStudent()
        // 直接进已登录分支，跳过登录卡
        signedIn.value = true
        // 不 await：挂载阶段先把界面切到成绩态，数据回来自然渲染
        loadTerms()
        // 已走免密分支，不再探测可恢复凭据
        return
    }
    // 没有令牌：探测服务端是否有可恢复凭据，有就显示「继续上次会话」
    probeResumable()
})
</script>

<template>
    <!-- 页面根容器：未登录显示超星凭据表单，已登录显示学期条 + 概览 + 成绩单 -->
    <div class="grade-page">
        <!-- 未登录：超星凭据表单 -->
        <LightCard v-if="!signedIn" class="login-card">
            <!-- 登录卡头部：图标 + 标题 + 一句话说明「这里用的是超星账号，不是论坛账号」 -->
            <div class="login-head">
                <!-- 纯装饰图标，aria-hidden 让读屏跳过，避免多读一个无意义图形 -->
                <div class="login-badge" aria-hidden="true">
                    <el-icon>
                        <DataLine/>
                    </el-icon>
                </div>
                <!-- 标题写「成绩查询」而不是「登录」，让用户一眼确认自己在哪个页面 -->
                <h1>成绩查询</h1>
                <!-- 说明文案点明账号来源，减少拿论坛密码来试的误操作 -->
                <p>使用超星（学习通）账号登录，即可按学期查看成绩与绩点</p>
            </div>

            <!-- 表单整体包一层 el-form，@submit.prevent 拦住浏览器原生提交（否则回车会刷新页面） -->
            <el-form label-position="top" @submit.prevent="handleLogin">
                <!-- 可恢复会话时才出现这一块：服务端存着凭据就能跳过一次滑块 -->
                <div v-if="canResume" class="resume-block">
                    <!-- 按钮文案里带上目标学号，多账号场景下让用户确认恢复的是哪个号 -->
                    <el-button :loading="resuming" class="login-submit" size="large" type="primary" plain @click="handleResume">
                        <el-icon>
                            <Refresh/>
                        </el-icon>
                        继续上次会话（{{ resumeTarget }}）
                    </el-button>
                    <!-- 补充说明：恢复走的是服务端已存的凭据，不是浏览器记住了密码 -->
                    <p class="resume-note">上次登录凭据仍有效，可直接查询，无需再次验证滑块。</p>
                </div>
                <!-- 学号项标 required：只是视觉星号，真正的校验在 handleLogin 里 -->
                <el-form-item label="学号" required>
                    <!-- 学号输入：clearable 方便换号；autocomplete=username 让浏览器密码管理器能对上号 -->
                    <el-input
                        v-model="form.studentId"
                        :prefix-icon="User"
                        autocomplete="username"
                        placeholder="请输入学号"
                        size="large"
                        clearable/>
                    <!-- clearable 的清除按钮只在悬停时出现，且清空不会触发校验，所以必填判断一律放在 handleLogin 里 -->
                </el-form-item>
                <!-- 密码项同样只做视觉必填；回车直接提交，走与按钮同一条路径 -->
                <el-form-item label="密码" required>
                    <!-- ref 用于「密码为空」时聚焦；autocomplete=current-password 才不会被当成注册表单 -->
                    <el-input
                        ref="passwordRef"
                        v-model="form.password"
                        :prefix-icon="Lock"
                        autocomplete="current-password"
                        placeholder="请输入密码"
                        size="large"
                        type="password"
                        show-password
                        @keyup.enter="handleLogin"/>
                    <!-- 回车与按钮走同一个 handleLogin：登录期间两者都被 loggingIn 锁住，不会并发出两次滑块请求 -->
                </el-form-item>

                <!-- 错误区用 el-alert 而不是 toast：滑块失败要看文案再重试，toast 会自己消失 -->
                <el-alert
                    v-if="loginError"
                    :closable="false"
                    class="login-alert"
                    role="alert"
                    show-icon
                    type="error">
                    <!-- 文案走 #title 插槽而不是默认插槽：默认插槽是「描述」位置，字号更小、颜色更灰，错误码会被弱化 -->
                    <template #title>{{ loginError }}</template>
                    <!-- 只有滑块失败才额外给重试按钮：缺依赖、服务没起时重试也是白重试 -->
                    <el-button
                        v-if="loginErrorCode === 'CAPTCHA_FAILED'"
                        :loading="loggingIn"
                        class="alert-retry"
                        size="small"
                        type="primary"
                        @click="handleLogin">
                        <!-- 文案写「重新尝试登录」而不是「重试」：下一步仍是完整登录流程，会重新弹一次滑块 -->
                        重新尝试登录
                    </el-button>
                </el-alert>

                <!-- 主按钮：loading 期间文案换成「正在登录（含滑块验证）」，让用户知道卡在哪一步 -->
                <el-button
                    :loading="loggingIn"
                    class="login-submit"
                    size="large"
                    type="primary"
                    @click="handleLogin">
                    <!-- 文案随 loggingIn 切换：耗时几乎全在滑块识别上，说清卡在哪一步才不会让人以为页面死了 -->
                    {{ loggingIn ? '正在登录（含滑块验证，请稍候）' : '登录并查询成绩' }}
                </el-button>
            </el-form>

            <!-- 隐私说明：明确「不保存密码」，这是成绩模块最容易被质疑的一点，必须写在界面上 -->
            <p class="login-hint">
                学号与密码仅用于本次会话向超星换取登录态，不会保存在本系统。关闭页面后需要重新登录。
            </p>
        </LightCard>

        <template v-else>
            <!-- 已登录：学期与成绩 -->
            <!-- 顶部身份条：左侧姓名学号，右侧退出超星账号 -->
            <div class="grade-head">
                <div class="grade-identity">
                    <!-- 姓名可能缺失（超星偶发不回 name），用「同学」兜底，避免标题空一行 -->
                    <h2>{{ student?.name || '同学' }}</h2>
                    <!-- 学号不做兜底：登录成立时它必然存在，为空反而说明状态异常 -->
                    <span>学号 {{ student?.studentId }}</span>
                </div>
                <!-- 退出只影响成绩会话，不动论坛登录态（成绩会话是独立的自签 UUID） -->
                <el-button :icon="SwitchButton" plain @click="handleLogout">退出超星账号</el-button>
            </div>

            <!-- 学期条：固定三行网格 + 左右箭头，学期再多也不撑高整页 -->
            <LightCard class="term-bar">
                <!-- v-loading 盖住整个学期区，加载时用户仍能看到「学期」标签，位置不跳 -->
                <div v-loading="loadingTerms" class="term-inner">
                    <!-- 标签写死「学期」而不是「选择学期」，窄屏下更省宽度 -->
                    <span class="term-label">学期</span>
                    <!-- 箭头与列表必须包在同一个 v-if 里，
                         否则后面的 v-else-if 会挂到箭头按钮上，导致空状态误渲染 -->
                    <template v-if="terms.length">
                        <!-- 左箭头：canSlideLeft 才可点，否则用户会以为滑到头了 -->
                        <el-button
                            :disabled="!canSlideLeft"
                            :icon="ArrowLeft"
                            aria-label="查看更早的学期"
                            circle
                            class="term-nav"
                            size="small"
                            @click="slideTerms(-1)"/>
                        <!-- 滚动容器：@scroll.passive 用被动监听跟手更新箭头状态，不阻塞滚动 -->
                        <div
                            ref="termScroll"
                            class="term-list"
                            role="group"
                            aria-label="选择学期"
                            @scroll.passive="updateSlideState">
                            <!-- 每个学期一枚 chip；正在查看的用 primary 高亮，aria-pressed 同步给读屏 -->
                            <el-button
                                v-for="item in terms"
                                :key="item"
                                :aria-pressed="item === activeTerm"
                                :title="item"
                                :type="item === activeTerm ? 'primary' : 'default'"
                                class="term-chip"
                                size="large"
                                @click="loadTerm(item)">
                                {{ termLabel(item) }}
                                <!-- 「当前」角标标的是超星认定的当前学期，可能和正在查看的不是同一个 -->
                                <el-tag v-if="item === currentTerm" class="term-tag" size="small" type="success">当前</el-tag>
                            </el-button>
                        </div>
                        <!-- 右箭头：学期多时默认可点，滚到最右才置灰 -->
                        <el-button
                            :disabled="!canSlideRight"
                            :icon="ArrowRight"
                            aria-label="查看更晚的学期"
                            circle
                            class="term-nav"
                            size="small"
                            @click="slideTerms(1)"/>
                        <!-- 箭头放在滚动容器之外：滚到尽头置灰时不会被 overflow 裁掉，窄屏下整条改纵向排列 -->
                    </template>
                    <el-empty v-else-if="!loadingTerms" description="没有可查询的学期"/>
                </div>
            </LightCard>

            <!-- 学期级错误横幅：带「重新加载」，避免用户只能刷新整页 -->
            <el-alert
                v-if="termError"
                :closable="false"
                class="grade-alert"
                role="alert"
                show-icon
                type="error">
                <!-- 学期级错误只影响成绩区，不禁用上面的学期条：换个学期仍可能正常拉到数据 -->
                <template #title>{{ termError }}</template>
                <!-- 重新加载只重试当前学期，不重新拉列表（列表失败时 activeTerm 为空，按钮点不到） -->
                <el-button :icon="Refresh" size="small" type="primary" @click="retryTerm">重新加载</el-button>
            </el-alert>

            <!-- 骨架屏撑住表格高度，切换学期时页面不会先塌下去再弹开 -->
            <el-skeleton v-if="loadingTerm" :rows="6" animated class="grade-skeleton"/>

            <template v-else-if="termData">
                <!-- 这两处都是「有数据但不可尽信」的提示：离线快照说明来源，缓存命中说明新旧，都不拦着用户看 -->
                <el-alert
                    v-if="termData.offline"
                    :closable="false"
                    class="grade-alert"
                    show-icon
                    type="warning"
                    title="当前展示的是离线缓存数据。超星服务暂时不可用，数据可能不是最新的。"/>

                <!-- 概览四格：绩点、学分、门数、通过情况，全部来自后端 summary -->
                <div class="summary-grid">
                    <!-- 平均绩点由后端按学分加权自算（超星返回的 avgPoint 实测恒为 0，不可用） -->
                    <LightCard class="summary-item">
                        <span class="summary-label">平均绩点</span>
                        <strong class="summary-value">{{ summary.gpa ?? '—' }}</strong>
                        <span class="summary-note">按学分加权</span>
                    </LightCard>
                    <!-- 学分合计只统计本学期有成绩的课程，空值由 ?? 显示破折号 -->
                    <LightCard class="summary-item">
                        <span class="summary-label">学分合计</span>
                        <strong class="summary-value">{{ summary.totalCredit ?? '—' }}</strong>
                        <span class="summary-note">本学期所选课程</span>
                    </LightCard>
                    <!-- 课程门数优先用后端 summary，缺失时退回本地 courses 的长度 -->
                    <LightCard class="summary-item">
                        <span class="summary-label">课程门数</span>
                        <strong class="summary-value">{{ summary.courseCount ?? courses.length }}</strong>
                        <span class="summary-note">{{ termLabel(termData.term) }}</span>
                    </LightCard>
                    <!-- 通过情况写成「通过 / 未通过」，用 em 弱化分母避免误读 -->
                    <LightCard class="summary-item">
                        <span class="summary-label">通过情况</span>
                        <!-- 两个数字之间用斜杠分隔；任一侧缺失就都显示破折号，不做部分猜测 -->
                        <strong class="summary-value">
                            {{ summary.passCount ?? '—' }} <em>/ {{ summary.noPassCount ?? '—' }}</em>
                        </strong>
                        <span class="summary-note">通过 / 未通过</span>
                    </LightCard>
                </div>

                <!-- 有课程才渲染成绩单；空列表走下面的空状态卡 -->
                <LightCard v-if="courses.length" class="course-card">
                    <!-- 卡片头：标题 + 缓存/未公布标记 + 更新时间 + 刷新 -->
                    <div class="course-head">
                        <!-- 标题带上学期名，避免滚动后分不清在看哪个学期 -->
                        <h3>{{ termLabel(termData.term) }} 成绩单</h3>
                        <!-- 「10 分钟内已获取」的解释放进 tooltip，不占版面 -->
                        <el-tooltip
                            content="本学期成绩在 10 分钟内已从超星取回，直接复用可避免频繁请求。点上方“刷新成绩”可强制重新获取。"
                            placement="top">
                            <!-- 命中服务端 10 分钟缓存时打标：提示这份数据可能不是刚刚的 -->
                            <el-tag v-if="termData.cached" size="small" type="info">10 分钟内已获取</el-tag>
                        </el-tooltip>
                        <!-- 成绩未公布：后端 released 为 false，此时列表通常为空 -->
                        <el-tag v-if="!termData.released" size="small" type="warning">尚未公布</el-tag>
                        <!-- 右侧操作区：更新时间 + 刷新，margin-left:auto 把它顶到最右 -->
                        <div class="course-head-right">
                            <!-- 更新时间来自后端 fetchedAt（秒级时间戳），快照数据可能没有 -->
                            <span v-if="termData.fetchedAt" class="fetched-at">更新于 {{ formatFetched(termData.fetchedAt) }}</span>
                            <!-- 刷新按钮加 tooltip 说明它是强制穿透缓存，与上面的缓存标记对应 -->
                            <el-tooltip content="强制重新向超星获取本学期成绩" placement="top">
                                <!-- 刷新复用 loadingTerm，避免两个 loading 状态互相打架 -->
                                <el-button
                                    :icon="Refresh"
                                    :loading="loadingTerm"
                                    size="small"
                                    text
                                    @click="refreshTerm">
                                    <!-- text 模式把按钮压成一条细链接，不与上方「刷新成绩」主按钮抢视觉重心 -->
                                    刷新
                                </el-button>
                            </el-tooltip>
                        </div>
                    </div>
                    <!-- 表格横向滚动容器：窄屏列多时靠它兜住，不撑破卡片 -->
                    <div class="table-scroll">
                        <!-- 成绩表：stripe 隔行底色，列宽固定，长文本用 show-overflow-tooltip 省略 -->
                        <el-table :data="courses" stripe style="width: 100%">
                            <!-- 课程名不排序（超星给的顺序有意义），给足宽度并允许悬浮看全名 -->
                            <el-table-column label="课程名称" min-width="220" prop="courseName" show-overflow-tooltip/>
                            <!-- 分数列：sort-method 走数值比较，单元格里再按是否挂科染色 -->
                            <el-table-column :sort-method="sortByNumber('finalScore')" label="分数" prop="finalScore" sortable width="100">
                                <template #default="{row}">
                                    <!-- 分数染色：挂科标红加粗；缺考（空值）只显示破折号、不上色 -->
                                    <span :class="{'score-fail': isFail(row)}">{{ scoreValue(row) }}</span>
                                </template>
                            </el-table-column>
                            <!-- 绩点列：null 显示破折号，避免 0.00 被误读成「绩点为 0」 -->
                            <el-table-column :sort-method="sortByNumber('finalGradePoint')" label="绩点" prop="finalGradePoint" sortable width="100">
                                <template #default="{row}">{{ row.finalGradePoint ?? '—' }}</template>
                            </el-table-column>
                            <!-- 学分列：同样兜底，缺学分的老课程不会显示成 0 学分 -->
                            <el-table-column :sort-method="sortByNumber('finalCredit')" label="学分" prop="finalCredit" sortable width="90">
                                <template #default="{row}">{{ row.finalCredit ?? '—' }}</template>
                            </el-table-column>
                            <!-- 考核方式（考试/考查）由超星返回，缺失时显示破折号 -->
                            <el-table-column label="考核方式" prop="finalSource" width="110">
                                <template #default="{row}">{{ row.finalSource || '—' }}</template>
                            </el-table-column>
                            <!-- 任课教师姓名可能很长，用 show-overflow-tooltip 截断 -->
                            <el-table-column label="任课教师" prop="teacherName" width="130" show-overflow-tooltip>
                                <template #default="{row}">{{ row.teacherName || '—' }}</template>
                            </el-table-column>
                            <!-- 状态列直接由 isFail 推导，与分数列保持同一判断，不做二次计算 -->
                            <el-table-column label="状态" width="100">
                                <template #default="{row}">
                                    <el-tag :type="isFail(row) ? 'danger' : 'success'" size="small">
                                        <!-- 标签文字与分数列的染色共用 isFail，同一行两处显示不会自相矛盾 -->
                                        {{ isFail(row) ? '未通过' : '通过' }}
                                    </el-tag>
                                </template>
                            </el-table-column>
                            <!-- 表格收尾三层：列 → 表 → 横向滚动容器；窄屏靠最外层容器滚，卡片本身不滚 -->
                        </el-table>
                    </div>
                </LightCard>

                <LightCard v-else class="empty-card">
                    <!-- 空状态：区分「已公布但没记录」和「尚未公布」，两种文案不同 -->
                    <el-empty :description="termData.released ? '本学期没有成绩记录' : '本学期成绩尚未公布'">
                        <!-- 空状态下的操作区：一句提示 + 刷新按钮，给用户一个下一步 -->
                        <div class="empty-actions">
                            <!-- 提示可以切学期，因为不少课的成绩分散在不同学期 -->
                            <span class="empty-hint">可以切换到其他学期查看</span>
                            <!-- 刷新同样强制穿透缓存，方便成绩刚公布时立刻拉到 -->
                            <el-button :icon="Refresh" :loading="loadingTerm" plain size="small" @click="refreshTerm">
                                <!-- 与表格头部的刷新共用 refreshTerm 和 loadingTerm，两个入口不会各转一个圈 -->
                                刷新成绩
                            </el-button>
                        </div>
                    </el-empty>
                </LightCard>
            </template>
            <!-- 两层 template 的分界：内层是「已有 termData」分支，外层是「学期列表非空」分支，两者都不能插兄弟节点 -->
        </template>
    </div>
</template>

<style scoped>
/* 页面容器：与论坛其它页面一致，1100px 上限 + 居中，底部留 40px 防内容贴边 */
.grade-page {
    max-width: 1100px;
    margin: 20px auto;
    padding: 0 16px 40px;
}

/* ---------- 登录态 ---------- */
/* 登录卡：单列窄卡，48px 上边距让它在首屏视觉居中 */
.login-card {
    max-width: 460px;
    margin: 48px auto;
    padding: 28px 24px;
}

/* 登录卡头部整体居中，标题与说明形成一组 */
.login-head {
    text-align: center;
    margin-bottom: 20px;
}

/* 圆角方形图标底：主色浅底 + 主色图标，跟随 Element Plus 的主题变量走暗色主题 */
.login-badge {
    width: 48px;
    height: 48px;
    margin: 0 auto 12px;
    /* 用 grid + place-items 居中单行图标：比 flex 少写 justify/align 两行等效声明 */
    display: grid;
    place-items: center;
    border-radius: 14px;
    font-size: 24px;
    /* 图标色与底色都取主题变量，暗色主题自动跟随，这里不用再写 @media 覆盖 */
    color: var(--el-color-primary);
    background: var(--el-color-primary-light-9);
}

/* 标题：下边距 6px，与说明文字拉开层次 */
.login-head h1 {
    margin: 0 0 6px;
    font-size: 22px;
    color: var(--el-text-color-primary);
}

/* 说明文字：13px 小字 + 1.6 行高，长句折行时不挤 */
.login-head p {
    margin: 0;
    font-size: 13px;
    line-height: 1.6;
    color: var(--el-text-color-secondary);
}

/* 错误区与下方提交按钮保持 16px 间距 */
.login-alert {
    margin-bottom: 16px;
}

/* 恢复会话区块：用底部细线把它和账号密码表单分开 */
.resume-block {
    margin-bottom: 16px;
    padding-bottom: 16px;
    border-bottom: 1px solid var(--el-border-color-lighter);
}

/* 恢复区块的补充说明：小字弱化，不抢主按钮注意力 */
.resume-note {
    margin: 8px 0 0;
    font-size: 12px;
    line-height: 1.6;
    color: var(--el-text-color-secondary);
}

/* alert 里的重试按钮与文案拉开 8px，避免贴在一起 */
.alert-retry {
    margin-top: 8px;
}

/* 主按钮撑满整行，min-height 44px 保证触屏可点区域足够 */
.login-submit {
    width: 100%;
    min-height: 44px;
}

/* 隐私说明：小字弱化，放在卡片最底部 */
.login-hint {
    margin: 16px 0 0;
    font-size: 12px;
    line-height: 1.6;
    color: var(--el-text-color-secondary);
}

/* ---------- 成绩态 ---------- */
/* 成绩态顶部：姓名学号与退出按钮两端对齐，窄屏改纵向（见底部媒体查询） */
.grade-head {
    display: flex;
    align-items: center;
    /* space-between 把身份信息顶左、退出按钮顶右；窄屏改 column 后它失效，由底部媒体查询接管 */
    justify-content: space-between;
    gap: 16px;
    margin-bottom: 16px;
}

/* 姓名：20px，是这一屏的视觉主体 */
.grade-identity h2 {
    margin: 0 0 4px;
    font-size: 20px;
    color: var(--el-text-color-primary);
}

/* 学号：13px 次要色，作为姓名的补充信息 */
.grade-identity span {
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 学期条卡片：内边距比普通卡片小，避免整块过高挤掉成绩 */
.term-bar {
    margin-bottom: 16px;
    padding: 14px 16px;
}

/* 学期条内部用 flex：标签、箭头、滚动列表在同一行垂直居中 */
.term-inner {
    display: flex;
    /* 三行标签块较高，标签与箭头都对整块垂直居中 */
    align-items: center;
    gap: 8px;
    min-height: 44px;
}

/* 「学期」标签不参与伸缩，宽度由文字本身决定 */
.term-label {
    flex: none;
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 学期列表：列优先的三行网格 + 横向滚动；flex:1 配 min-width:0 才能被正确收窄 */
.term-list {
    /* 固定最多三行，列优先填充；超出的学期靠左右滑动查看 */
    display: grid;
    grid-auto-flow: column;
    grid-template-rows: repeat(3, auto);
    grid-auto-columns: max-content;
    gap: 8px;
    /* flex:1 必须配 min-width:0：flex 子项默认 min-width:auto，不清零就收不窄，横向滚动永远不会触发 */
    flex: 1;
    min-width: 0;
    overflow-x: auto;
    overflow-y: hidden;
    /* 彻底隐藏原生滚动条：它就是之前看起来像进度条的东西 */
    scrollbar-width: none;
    -ms-overflow-style: none;
    scroll-behavior: smooth;
    /* 给 hover 时的边框留出空间，避免被裁切 */
    padding: 2px;
}

/* 彻底隐藏 WebKit 的原生滚动条：它看起来像一条进度条，容易误导用户 */
.term-list::-webkit-scrollbar {
    display: none;
}

/* 箭头按钮不参与伸缩，列表再长也不会把它挤走 */
.term-nav {
    flex: none;
}

/* 学期 chip：8px 圆角，颜色变化带过渡，切换时有反馈但不拖沓 */
.term-chip {
    flex: none;
    margin: 0;
    border-radius: 8px;
    transition: background-color 0.2s ease, border-color 0.2s ease, color 0.2s ease;
}

/* hover 只对未选中的 chip 生效，避免选中态被 hover 覆盖成同一颜色 */
.term-chip:not(.el-button--primary):hover {
    border-color: var(--el-color-primary);
    color: var(--el-color-primary);
    background: var(--el-color-primary-light-9);
}

/* 「当前」角标与文字留 4px，不贴字 */
.term-tag {
    margin-left: 4px;
}

/* 卡片头右侧操作区：靠 margin-left:auto 顶到最右，与标题分开 */
.course-head-right {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-left: auto;
}

/* 更新时间用等宽数字，秒数变化时宽度不跳 */
.fetched-at {
    font-size: 12px;
    color: var(--el-text-color-secondary);
    font-variant-numeric: tabular-nums;
}

/* 空状态里的操作区：提示与按钮水平排列 */
.empty-actions {
    display: flex;
    align-items: center;
    gap: 12px;
}

/* 学期级错误横幅与下方内容保持间距 */
.grade-alert {
    margin-bottom: 16px;
}

/* 骨架屏与学期条之间留 8px，避免视觉上粘在一起 */
.grade-skeleton {
    margin-top: 8px;
}

/* 概览四格：auto-fit + 最小 180px，宽屏一行四个，窄屏自动折行 */
.summary-grid {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
    gap: 12px;
    margin-bottom: 16px;
}

/* 单个概览格：纵向排列标签、数值、注释 */
.summary-item {
    padding: 16px;
    display: flex;
    flex-direction: column;
    gap: 6px;
}

/* 概览标签：小字次要色 */
.summary-label {
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 概览数值：26px + 等宽数字，四格数字对得齐 */
.summary-value {
    font-size: 26px;
    line-height: 1.2;
    color: var(--el-text-color-primary);
    font-variant-numeric: tabular-nums;
}

/* 数值里的分母用 em 弱化，字号与颜色都降一级 */
.summary-value em {
    font-size: 15px;
    font-style: normal;
    color: var(--el-text-color-secondary);
}

/* 概览注释：比标签更弱的 12px，用来说明数值口径 */
.summary-note {
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 成绩单卡片：16px 内边距，与概览卡保持一致的圆角 */
.course-card {
    padding: 16px;
}

/* 卡片头 flex 布局：标题、标记、操作区一行排开 */
.course-head {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 12px;
}

/* 成绩单标题：16px，比概览数值轻，避免抢焦点 */
.course-head h3 {
    margin: 0;
    font-size: 16px;
    color: var(--el-text-color-primary);
}

/* 表格横向滚动兜底：列多时只在卡片内部滚动，不影响整页 */
.table-scroll {
    overflow-x: auto;
}

/* 挂科分数：危险色 + 600 字重，扫一眼就能找到 */
.score-fail {
    color: var(--el-color-danger);
    font-weight: 600;
}

/* 空状态卡：24px 内边距，给 el-empty 留出呼吸空间 */
.empty-card {
    padding: 24px;
}

/* 空状态提示文字：13px 次要色 */
.empty-hint {
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 窄屏（最大 640px）：身份条改纵向，学期区也改纵向，避免横向挤成一团 */
@media (max-width: 640px) {
    .grade-head {
        align-items: flex-start;
        /* 改纵向后交叉轴变成水平方向，flex-start 让身份块靠左，而不是被 stretch 拉满整行 */
        flex-direction: column;
    }

    .term-inner {
        align-items: stretch;
        /* 纵向排列时 stretch 让标签、箭头、学期列表各占满一行宽度，标签不必再单独定宽 */
        flex-direction: column;
    }

    /* 窄屏收成两行，避免学期区占掉半屏 */
    .term-list {
        /* 只留两行：三行会把学期区撑到近半屏，成绩表要滑很久才看得见 */
        grid-template-rows: repeat(2, auto);
    }

    .summary-value {
        font-size: 22px;
    }
}

/* 尊重系统的「减少动态效果」设置：动画与过渡压到 0.01ms，滚动改成立即跳转 */
@media (prefers-reduced-motion: reduce) {
    .grade-page * {
        animation-duration: 0.01ms !important;
        /* 写 0.01ms 而不是 0：时长为 0 时 transitionend 不会触发，依赖它收尾的逻辑会卡住 */
        transition-duration: 0.01ms !important;
    }

    .term-list {
        /* 平滑滚动也必须关掉，否则开了「减少动态效果」的用户仍会看到学期条自己滑过去 */
        scroll-behavior: auto;
    }
}
</style>
