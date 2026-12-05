<!--
  资料设置（/index/user-setting）—— 左侧账号信息，右侧邮箱修改。

  - 进来先 GET /api/user/details 回填表单；性别 `0` 男 / `1` 女；简介 textarea maxlength=200。
  - 用户名 validateUsername 只做前端即时校验（非空 + 只能是中文/英文/数字，不含特殊字符，输入框 maxlength=10），
    唯一性最终以后端 save-details 的结果为准。
  - 邮箱修改是两步：先 apiAuthAskCode(email, 'modify') 拿验证码（后端 60 秒间隔、Redis 存 verify:email:*），
    前端 coldTime 只是本地倒计时，刷新页面就没了，真正的限流在服务端。
  - 头像走 el-upload 直传 /api/image/avatar，**不经过 axios 封装**：必须手动带 accessHeader()，
    且 on-success 拿到的是原始 RestBean（判断 code === 200），不是封装后的 data。
    限制硬编码在后端：JPG/PNG、≤100KB（见 AGENTS.md 坑 8）。

  架构位置：IndexView 的 router-view 之一（左侧菜单「个人设置 → 个人资料」），
  与 PrivacySetting.vue 分工 —— 本页管「值」（用户名/性别/联系方式/简介/邮箱/头像），
  那页管「别人能否看到这些值」，所以本页保存成功不代表隐私开关是开的。
  设计取舍：三个后端接口（save-details / modify-email / avatar）分属三张表，
  失败互不影响，因此各自维护 loading/遮罩，不用一个全局 loading 串起来。
  已知坑：① 两张 <el-form> 共用同一个 rules 对象，改规则会同时影响资料表单与邮箱表单；
  ② 邮箱验证码那一项 prop="code" 却没有任何规则，空验证码会直接提交给后端挨 400；
  ③ uploadSuccess 不判断 response.code，上传被后端拒绝时会把 undefined 写进头像字段
  （avatarUrl getter 有兜底占位图，所以表现为「头像没变」而不是报错）。
-->
<script setup>


import Card from "@/components/Card.vue";
import {Message, Refresh, Select, User} from "@element-plus/icons-vue";
import {useStore} from "@/store/index.js";
import {computed, reactive, ref} from 'vue'
import {accessHeader} from "@/net/index.js";
import {apiAuthAskCode, apiUserDetails, apiUserModifyEmail, apiUserSaveDetails} from "@/net/api";
import {ElMessage} from "element-plus";
import axios from "axios";


// 全局 store：本页只读写 store.user（username / email / avatar / registerTime），不碰 forum
const store = useStore()
// 注册时间展示值：后端给的是 'YYYY-MM-DD HH:mm:ss' 不带时区的字符串，交给浏览器按本地时区解析并格式化
// 注意这里不能直接渲染 store.user.registerTime —— 未拉取时它是 null，会显示成 Invalid Date
const registerTime = computed(() => new Date(store.user.registerTime).toLocaleString())

// 资料表单的组件实例：saveDetails 里 validate() / scrollToField() 都通过它调用
const baseFormRef = ref()
// 邮箱表单的组件实例：发送验证码与更新邮箱前各自校验一次，两个表单互不影响
const emailFormRef = ref()
// 简介的展示副本：保存成功后同步成表单值，右侧「这个用户很懒……」的兜底文案用它判断是否为空
const desc = ref('')

// 资料表单数据：字段名与后端 DetailsSaveVO 一致（username/gender/phone/qq/wx/desc）
const baseForm = reactive({
    // 用户名，回填时取 store.user.username（来自 /api/user/info），保存成功后要把新值写回 store
    username: '',
    // 性别：0 男、1 女；这里的 1 只是占位初值，真实值由 apiUserDetails 回填（null 会落成 0）
    gender: 1,
    // 手机号：对应 db_account_details.phone，表单里是必填项（rules.phone.required = true）
    phone: '',
    // QQ 号：可空，填了才校验格式（5 位以上、首位非 0）
    qq: '',
    // 微信号：可空，5~20 位
    wx: '',
    // 个人简介：最多 200 字，textarea 六行；空串时右侧卡片显示兜底文案
    desc: ''
})
// 邮箱表单数据：只有新邮箱和验证码两项，提交给 POST /api/user/modify-email
const emailForm = reactive({
    // 新的邮箱地址，回填为 store.user.email（即当前绑定的邮箱），用户在此基础上改
    email: '',
    // 邮件验证码，类型是 modify；后端按 code + email 到 Redis 里比对
    code: ''
})
// 两个加载态：form 是整页首次回填的遮罩（初始 true 防止闪出空表单），base 是保存按钮的 loading
const loading = reactive({
    // 首次 GET /api/user/details 返回前置 true，卡片整体盖一层 v-loading
    form: true,
    // 保存资料请求期间的按钮转圈，同时充当重复提交保护
    base: false
})

// 用户名即时校验：只挡「空」和「特殊字符」，长度交给下面 rules 的 min/max，重名交给后端
const validateUsername = (rule, value, callback) => {
    // 空值单独报错，避免用户只看到「不能包含特殊字符」而不知道是没填
    if (value === '') {
        callback(new Error('请输入用户名'))
    } else if (!/^[a-zA-Z0-9\u4e00-\u9fa5]+$/.test(value)) {
        // 只放行英文字母/数字/常用汉字（\u4e00-\u9fa5 是基本区，生僻字与 emoji 会被判非法）
        callback(new Error('用户名不能包含特殊字符，只能是中文/英文'))
    } else {
        // 空参数即通过；用户名唯一性前端查不了，只能等 save-details 的 400 提示
        callback()
    }
}
// 历史遗留：下面这段旧的 rules 已被下一段的完整版本取代（缺少手机号/QQ/微信/简介规则），保留仅作对照，不要启用
// const rules = {
//   username: [
//     {validator: validateUsername, trigger: ['blur', 'change']},
//     {min: 2, max: 10, message: '用户名的长度必须在2-10个字符之间', trigger: ['blur', 'change']},
//   ], email: [
//     {required: true, message: '请输入邮件地址', trigger: 'blur'},
//     {type: 'email', message: '请输入合法的电子邮件地址', trigger: ['blur', 'change']}
//   ]
// }
// 校验规则表：两张表单共用这一份，Element Plus 按 el-form-item 的 prop 取同名规则，
// 所以 email/code 只作用在邮箱表单上，username/phone/qq/wx/desc 只作用在资料表单上
const rules = {
    username: [
        // required 与 validateUsername 里的空值判断重复：前者管「输入框标红 + 星号」，后者管提示文案
        {required: true, message: '请输入用户名', trigger: 'blur'},
        {validator: validateUsername, trigger: ['blur', 'change']},
        // 与输入框 maxlength=10 一致，前端就挡掉超长；后端另有长度校验
        {min: 2, max: 10, message: '用户名的长度必须在2-10个字符之间', trigger: ['blur', 'change']}
    ],
    phone: [
        // 手机号是必填：详情页作者面板的手机号全靠它，留空会让同学之间联系不上
        {required: true, message: '请输入手机号', trigger: 'blur'},
        // 大陆手机号：1 开头、第二位 3~9、共 11 位；不校验号段是否真实存在
        {pattern: /^1[3-9]\d{9}$/, message: '请输入有效的中国大陆手机号', trigger: 'blur'}
    ],
    qq: [
        // QQ 号首位不能是 0，且至少 5 位（[0-9]{4,}）；上限交给输入框 maxlength=13
        {pattern: /^[1-9][0-9]{4,}$/, message: '请输入有效的QQ号', trigger: 'blur'}
    ],
    wx: [
        // 微信号只校验长度：真实规则（字母开头、6~20 位）与这里不同，放宽是为了不挡住老号
        {min: 5, max: 20, message: '微信号长度5-20位', trigger: 'blur'}
    ],
    desc: [
        // 与 textarea 的 maxlength=200 呼应，防止粘贴绕过输入框的截断
        {max: 200, message: '个人简介最多200字', trigger: 'blur'}
    ],
    email: [
        // 邮箱必填：它是找回密码的唯一通道（/api/auth/ask-code?type=reset）
        {required: true, message: '请输入邮件地址', trigger: 'blur'},
        // type: 'email' 用 Element Plus 内置的邮箱正则，比手写宽松匹配更稳
        {type: 'email', message: '请输入合法的电子邮件地址', trigger: ['blur', 'change']}
    ]
}

/**
 * 保存资料（用户名/性别/手机号/QQ/微信/简介）。
 * <p>整体覆盖式提交：后端按 DetailsSaveVO 整条 update，未填的字段会被写成空值，
 * 所以进入页面必须先跑 apiUserDetails 把 baseForm 填满。
 *
 * @returns {void} 无返回值；失败通过第三个回调弹 warning，同时解除按钮 loading
 */
function saveDetails() {
    // validate 回调第二参 invalidFields 是「字段名 -> 错误数组」，只在 isValid === false 时有内容
    baseFormRef.value.validate((isValid, invalidFields) => {
        if (isValid) {
            // 先置 loading，挡住连点造成的重复提交（save-details 不是幂等操作的外部代价）
            loading.base = true
            // 后端 DetailsSaveVO.gender 是 int，这里统一转成数字再提交
            apiUserSaveDetails({...baseForm, gender: Number(baseForm.gender)}, () => {
                ElMessage.success('用户信息保存成功')
                store.user.username = baseForm.username // 修正写法
                desc.value = baseForm.desc
                // 只有成功才解除 loading：失败分支在下面单独解，避免后台请求挂着按钮一直转
                loading.base = false
            }, (message) => {
                ElMessage.warning(message)
                // 失败也要解 loading，否则用户改完重名再次提交时按钮永远转圈
                loading.base = false
            })
        } else {
            // 获取第一个未通过验证的字段并弹窗提示
            const firstField = Object.keys(invalidFields)[0]
            const firstError = invalidFields[firstField][0].message
            ElMessage.error(firstError)
            // 滚动到第一个错误字段（Element Plus 提供的方法）
            baseFormRef.value.scrollToField(firstField)
        }
    })
}

// 历史遗留：下面是被 apiUserSaveDetails 封装取代的旧实现，直接 post 且把用户名写进了 store.user.usernamew（拼写错误），
// 保留仅为对照「为什么要抽 net/api 层」，不要启用
// function saveDetails() {
//   baseFormRef.value.validate(isValid => {
//     if (isValid) {
//       loading.base = true
//       post('/api/user/save-details', baseForm, () => {
//         ElMessage.success('用户信息保存成功')
//         store.user.usernamew = baseForm.username
//         desc.value = baseForm.desc
//         loading.base = false
//       }, (message) => {
//         ElMessage.warning(message)
//         loading.base = false
//       })
//     }
//   })
// }


// 进页面即拉详细资料（写在 setup 顶层而不是 onMounted，少一帧空表单）；
// 新注册用户可能还没有 db_account_details 记录，此时后端返回各字段为 null 的对象，下面按 null 处理
apiUserDetails(data => {
    // 用户名不在 details 表里，取自 /api/user/info 缓存下来的 store.user.username
    baseForm.username = store.user.username
    // 性别用 ?? 兜底成 0（男）：老数据/未填时 gender 为 null，直接 Number(null) = 0 也成立，但语义更明确
    baseForm.gender = Number(data.gender ?? 0)
    // 手机号/QQ/微信原样回填；null 进 el-input 会显示为空串，正好符合「未填写」的观感
    baseForm.phone = data.phone
    baseForm.wx = data.wx
    baseForm.qq = data.qq
    // 链式赋值：表单与展示副本一起更新，右侧卡片立刻能显示简介（注意只在这一处同步）
    baseForm.desc = desc.value = data.desc
    // 邮箱属于 db_account 而不是 details，回填用 store 里的当前绑定邮箱
    emailForm.email = store.user.email
    // 回填完成才解遮罩，避免用户看到空白表单以为是「资料被清空了」
    loading.form = false
})

// 验证码倒计时剩余秒数：0 表示可以再次点击「获取验证码」；只是本地计时，刷新页面即失效
const coldTime = ref(0)
// 邮箱格式是否合法：由邮箱表单的 @validate 回调维护，用来禁用「获取验证码」按钮，避免白发一封邮件
const isEmailValid = ref(true)
/**
 * 邮箱表单校验结果收集。
 * <p>Element Plus 的 @validate 每次只回调「当前变化的那一格」，这里只关心 email：
 * 它一变就同步 isEmailValid，按钮的 disabled 随之切换。
 *
 * @param {string}  prop    触发校验的字段名
 * @param {boolean} isValid 该字段当下是否通过
 */
const onValidate = (prop, isValid) => {
    // 只在 email 变化时更新：code 那一格没有规则，回调进来也不必处理
    if (prop === 'email')
        // 用未取反的布尔值直传，保持「true = 合法 = 可点」的语义，读代码时不用再脑内反转
        isEmailValid.value = isValid
}

/**
 * 发送改绑邮箱的验证码。
 * <p>type 固定 'modify'，后端按此到 Redis 取 verify:email:data/modify，并对同一邮箱做 60 秒限流；
 * 前端先置 60 秒倒计时，失败再清零，保证「后端限流」与「按钮可用性」不会互相打脸。
 *
 * @returns {void} 无返回值；验证码只发到邮件，页面上只做 toast 提示
 */
function sendEmailCode() {
    // 发信前先本地校验邮箱格式：格式错就发出去只会浪费一次限流额度
    emailFormRef.value.validate(isValid => {
        if (isValid) {
            // 先置满 60 秒再发请求：请求在途期间按钮就已经是禁用态，防止连点发多封
            coldTime.value = 60
            apiAuthAskCode(emailForm.email, 'modify', () => {
                ElMessage.success(`验证码已成功发送到邮箱：${emailForm.email}，请注意查收`)
                // 每秒自减；用局部 handle 保存句柄，减到 0 时清掉，避免定时器空转到页面关闭
                const handle = setInterval(() => {
                    coldTime.value--
                    if (coldTime.value === 0) {
                        // 只在归零时清理：提前 clear 会让数字停在中间值，按钮永远点不动
                        clearInterval(handle)
                    }
                }, 1000)
            }, (message) => {
                ElMessage.warning(message)
                // 失败（如服务端 60 秒限流未到）就把倒计时删掉，让用户能立刻重试而不是干等
                coldTime.value = 0
            })
        }
        // 校验失败不额外提示：邮箱输入框已经被标红，再弹一次是重复噪音
    })
}

/**
 * 提交新邮箱 + 验证码完成改绑。
 * <p>成功后同步更新 store.user.email，否则右侧/顶栏仍显示旧邮箱，用户会以为没改成功。
 *
 * @returns {void} 无返回值；验证码错误、邮箱已被占用等失败由 net 层 defaultFailure 弹提示
 */
function modifyEmail() {
    // 只校验表单本身（邮箱格式 + 必填）；验证码对不对只能等后端回答
    emailFormRef.value.validate(isValid => {
        if (isValid) {
            // 直接把 reactive 的 emailForm 交出去：后端 ModifyEmailVO 只要 email + code 两个字段
            apiUserModifyEmail(emailForm, () => {
                ElMessage.success('邮件修改成功')
                // 立刻更新本地缓存，其他地方（如找回密码提示）读到的就是新邮箱
                store.user.email = emailForm.email
                // 清掉验证码：它是一次性的，留着下次提交必然报「验证码错误」
                emailForm.code = ''
            })
        }
    })
}

/**
 * el-upload 的上传前置校验（返回 false 即中止上传）。
 * <p>前端只做粗筛，真正的限制在后端 ImageController：JPG/PNG 且 ≤100KB，
 * 两边阈值必须一致，否则会出现「前端放过去、后端 400」的困惑。
 *
 * @param {File} rawFile 浏览器选中的原始文件
 * @returns {boolean} true 继续上传，false 中止并已弹提示
 */
function beforeAvatarUpload(rawFile) {
    // 只接受 jpeg/png：gif/webp 后端不收；注意这是浏览器给的 MIME，改扩展名也骗不过后端魔数校验
    if (rawFile.type !== 'image/jpeg' && rawFile.type !== 'image/png') {
        ElMessage.error('头像只能是 JPG/PNG 格式的')
        // 返回 false 让 el-upload 直接放弃本次上传，不发请求
        return false
    } else if (rawFile.size / 1024 > 100) {
        // 用 KB 与后端 100KB 口径对齐（1024 进制），刚好 100KB 的文件放行
        ElMessage.error('头像大小不能大于 100KB')
        return false
    }
    // 通过：el-upload 会带着 headers（accessHeader）把文件 POST 到 action 指定的地址
    return true
}

/**
 * 头像上传成功的回调。
 * <p>el-upload 不走 axios 封装，所以 response 是后端原始的 RestBean，
 * 头像路径在 response.data 里（形如 /avatar/xxx），不是 axios 那种已解包的结果。
 *
 * @param {Object} response 后端返回的 {code, data, message}
 * @returns {void} 无返回值
 */
function uploadSuccess(response) {
    // 注意这里没有判 response.code：被后端拒绝时 data 为 undefined，头像会保持不变（getter 兜底占位图）
    ElMessage.success('头像上传成功')
    // 写回 store 后，所有用 store.avatarUrl 的地方（本页头像、顶栏、帖子卡片）会一起更新
    store.user.avatar = response.data
}

</script>

<template>
    <!-- 左右两栏：左栏 flex:1 自适应，右栏固定 300px 展示头像与简介，整块限宽 950 居中 -->
    <div style="display: flex;max-width: 950px;margin: auto">

        <div class="settings-left">
            <!-- v-loading 绑 loading.form：首次回填完成前盖住表单，防止用户在空表单上误保存把资料清空 -->
            <Card v-loading="loading.form" :icon="User"
                  desc="在这里编辑您的个人信息，您可以在隐私设置中选择是否展示这些信息"
                  title="账号信息设置">
                <!-- label-position="top"：标签放输入框上方，左栏较窄时不会挤压输入区 -->
                <el-form ref="baseFormRef" :model="baseForm" :rules="rules" label-position="top"
                         style="margin: 0 10px 10px 10px">
                    <el-form-item label="用户名" prop="username">
                        <!-- maxlength=10 与 rules.username 的 max 一致；用户名可改，但重名会被后端拒绝 -->
                        <el-input v-model="baseForm.username" maxlength="10"/>
                    </el-form-item>
                    <el-form-item label="性别">
                        <!-- 这一项没有 prop：性别不需要校验，任何值都合法，所以不参与 validate -->
                        <el-radio-group v-model="baseForm.gender">
                            <!-- value 用数字 0/1，与后端 int 字段直接对应，避免提交时再转换（saveDetails 里仍做了一次 Number） -->
                            <el-radio :value="0">男</el-radio>
                            <el-radio :value="1">女</el-radio>
                        </el-radio-group>
                    </el-form-item>
                    <el-form-item label="手机号" prop="phone">
                        <!-- maxlength=11 正好是大陆手机号位数；格式由 rules.phone 的正则把关 -->
                        <el-input v-model="baseForm.phone" maxlength="11"/>
                    </el-form-item>
                    <el-form-item label="QQ号" prop="qq">
                        <!-- maxlength=13 只防手滑粘一大串，真实格式由 rules.qq 的 5 位以上规则判断 -->
                        <el-input v-model="baseForm.qq" maxlength="13"/>
                    </el-form-item>
                    <el-form-item label="微信号" prop="wx">
                        <!-- 微信号允许下划线/减号，所以这里不做字符正则，只限长度（rules.wx 5~20） -->
                        <el-input v-model="baseForm.wx" maxlength="20"/>
                    </el-form-item>
                    <el-form-item label="个人简介" prop="desc">
                        <!-- rows=6 固定高度、maxlength=200 与 rules.desc 一致；换行会原样入库，详情页按纯文本展示 -->
                        <el-input v-model="baseForm.desc" :rows="6" maxlength="200" type="textarea"/>
                    </el-form-item>
                    <!-- loading 绑 loading.base：保存请求在途时按钮转圈并禁用，杜绝重复提交 -->
                    <el-button :icon="Select" :loading="loading.base" type="success" @click="saveDetails">保存用户信息
                    </el-button>
                </el-form>
            </Card>
            <!-- 第二张卡片：邮箱。与资料卡片分属不同接口，所以保存按钮各自独立 -->
            <Card :icon="Message" desc="您可以在这里修改默认绑定等等电子邮件地址" style="margin-top: 10px"
                  title="电子邮件设置">

                <!-- 这里同样用 rules，但只有 email 一条规则命中，code 没有规则（空验证码会直接提交给后端） -->
                <el-form ref="emailFormRef" :model="emailForm" :rules="rules" label-position="top"
                         style="margin: 0 10px 10px 10px" @validate="onValidate">
                    <el-form-item label="电子邮件" prop="email">
                        <!-- 回填的是当前绑定邮箱；格式一变，onValidate 就把「获取验证码」按钮置灰 -->
                        <el-input v-model="emailForm.email"/>
                    </el-form-item>
                    <el-form-item prop="code">
                        <!-- 用栅格把「验证码输入框 18/24 + 按钮 6/24」排成一行，gutter=10 控制中间间距 -->
                        <el-row :gutter="10" style="width: 100%">
                            <el-col :span="18">
                                <!-- 验证码是 6 位数字，这里不设 maxlength：后端比对字符串，前端多限制只会添麻烦 -->
                                <el-input v-model="emailForm.code" placeholder="请获取验证码"/>
                            </el-col>
                            <el-col :span="6">
                                <!-- 双重禁用条件：邮箱格式不合法，或倒计时未到 0（后端还有一重 60 秒限流） -->
                                <el-button :disabled="!isEmailValid || coldTime > 0" plain style="width: 100%"
                                           type="success"
                                           @click="sendEmailCode">
                                    {{ coldTime > 0 ? `请稍后 ${coldTime} 秒` : `获取验证码` }}
                                </el-button>
                                <!--                {{coldTime >0 `请稍后 ${coldTime} 秒:` `获取验证码`}}-->
                            </el-col>
                        </el-row>
                    </el-form-item>
                    <!-- 更新邮箱没有 loading 态，也不清空表单错误：成功后只清 code，email 保留为新地址 -->
                    <el-button :icon="Refresh" type="success" @click="modifyEmail">更新电子邮件</el-button>

                </el-form>
            </Card>

        </div>
        <div class="settings-right">
            <!-- sticky + top:20px：左栏表单很长，滚动时头像/简介卡片跟着停在可视区顶部 -->
            <div style="position: sticky;top: 20px">
                <Card>
                    <div style="text-align: center;padding: 5px 15px 0 30px">
                        <div>
                            <!-- 头像用的是 store 的 getter：有 avatar 拼 baseURL + /images，没有则落默认占位图 -->
                            <el-avatar :size="70" :src="store.avatarUrl"/>
                            <div style="margin: 5px 0">
                                <!-- el-upload 直传不走 axios：action 要自己拼 baseURL，headers 必须手动带 Bearer -->
                                <el-upload
                                    :action="axios.defaults.baseURL + '/api/image/avatar'"
                                    :before-upload="beforeAvatarUpload"
                                    :headers="accessHeader()"
                                    :on-success="uploadSuccess"
                                    :show-file-list="false"
                                >
                                    <!-- 上传成功后后端返回新路径，store 一更新这里立刻换图，无需刷新 -->
                                    <el-button size="small">修改头像</el-button>
                                </el-upload>
                            </div>

                            <!-- 用户名读 store：保存资料成功后 saveDetails 会把新值写回，这里同步变化 -->
                            <div style="font-weight: bold">你好，{{ store.user.username }}</div>
                        </div>
                    </div>
                    <el-divider style="margin: 10px 0"/>
                    <div style="font-size: 14px;color: grey;padding: 10px">
                        <!-- 简介为空（含 null/''）时给一句友好文案，避免卡片出现大片空白 -->
                        {{ desc || '这个用户很懒没有填写个人简介~' }}
                    </div>
                </Card>
                <!-- 注册时间来自 /api/user/info，第一次进页面若 store 还没填充会短暂显示 Invalid Date -->
                <card style="margin-top: 10px;font-size: 14px">
                    <div>账号注册时间：{{ registerTime }}</div>
                    <div style="color: grey">欢迎加入我们的学习论坛!</div>
                </card>
            </div>

        </div>


    </div>
</template>

<style scoped>
/* 左栏吃满剩余宽度（资料表单需要横向空间），min-width 未设，窗口过窄时靠 el-form 自身换行 */
.settings-left {
    flex: 1;
    margin: 20px;
}

/* 右栏固定 300px：够放 70px 头像与两三行简介，再宽会挤掉左栏的输入框 */
.settings-right {
    width: 300px;
    margin: 20px 30px 20px 0;
}
</style>
