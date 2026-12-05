<!--
  注册页。
  流程：填用户名/密码/邮箱 → 点「获取验证码」（POST /api/auth/ask-code，type=register，
  后端 60 秒一次、经 RabbitMQ 异步发信）→ 输入邮箱里的 6 位码 → 提交注册。
  前端校验只管格式（用户名 2-8 位中英数字、密码 6-16 位），长度上限同时和后端 VO 的
  @Size 对齐，避免提交后才报错。
-->
<template>
    <!-- 整页居中，宽度由 WelcomeView 右侧卡片控制 -->
    <div style="text-align: center;margin: 0 20px">
        <!-- 标题区：比登录页少 50px 上边距，因为注册表单更长 -->
        <div style="margin-top: 100px">
            <!-- 主标题 -->
            <div style="font-size: 25px;font-weight: bold">注册新用户</div>
            <!-- 副标题：说明下面要填的是账号基本资料 -->
            <div style="font-size: 14px;color: grey">欢迎注册我们的学习平台，请在下方填写相关信息</div>
        </div>
        <!-- 表单区：@validate 用于在邮箱校验通过时解锁发码按钮 -->
        <div style="margin-top: 50px">
            <el-form ref="formRef" :model="form" :rules="rules" @validate="onValidate">
                <!-- 用户名：:maxlength 8 是后端 @Size(max=8) 的同一上限，先在前端挡住 -->
                <el-form-item prop="username">
                    <el-input v-model="form.username" :maxlength="8" placeholder="用户名" type="text">
                        <template #prefix>
                            <el-icon>
                                <!-- 人形图标，纯装饰 -->
                                <User/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <!-- 密码：type=password 打码；上限 16，与 rules 里的 6-16 一致 -->
                <el-form-item prop="password">
                    <el-input v-model="form.password" :maxlength="16" placeholder="密码" type="password">
                        <template #prefix>
                            <el-icon>
                                <!-- 锁图标表示敏感字段 -->
                                <Lock/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <!-- 确认密码：唯一目的是防手抖输错，不会提交给后端 -->
                <el-form-item prop="password_repeat">
                    <el-input v-model="form.password_repeat" :maxlength="16" placeholder="重复密码" type="password">
                        <template #prefix>
                            <el-icon>
                                <!-- 同样的锁图标，强调它与上一格成对 -->
                                <Lock/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <!-- 邮箱：验证码的收件地址，也是日后找回密码的唯一凭据 -->
                <el-form-item prop="email">
                    <el-input v-model="form.email" placeholder="电子邮件地址" type="email">
                        <template #prefix>
                            <el-icon>
                                <!-- 信封图标 -->
                                <Message/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <!-- 验证码：输入框与按钮同一行，17:5 分配宽度 -->
                <el-form-item prop="code">
                    <el-row :gutter="10" style="width: 100%">
                        <!-- 左：6 位验证码，:maxlength 直接限制位数，无需再写正则 -->
                        <el-col :span="17">
                            <el-input v-model="form.code" :maxlength="6" placeholder="请输入验证码" type="text">
                                <template #prefix>
                                    <el-icon>
                                        <!-- 笔形图标暗示这里填收到的验证码 -->
                                        <EditPen/>
                                    </el-icon>
                                </template>
                            </el-input>
                        </el-col>
                        <!-- 右：发码按钮 -->
                        <el-col :span="5">
                            <!-- 邮箱格式不合法或还在倒计时时禁用，避免无效请求打到后端 -->
                            <el-button :disabled="!isEmailValid || coldTime > 0" type="success"
                                       @click="validateEmail">
                                {{ coldTime > 0 ? '请稍后 ' + coldTime + ' 秒' : '获取验证码' }}
                            </el-button>
                        </el-col>
                        <!-- 栅格只服务于这一行：左边输入框 17 列、右边按钮 5 列，其余字段都是整行的 el-input -->
                    </el-row>
                </el-form-item>
            </el-form>
        </div>
        <!-- 提交按钮：这里用橙色（warning）与登录页的绿色主按钮区分 -->
        <div style="margin-top: 80px">
            <el-button plain style="width: 270px" type="warning" @click="register">立即注册</el-button>
        </div>
        <!-- 底部回登录入口：translate 让链接与左侧文字基线对齐得更好看 -->
        <div style="margin-top: 20px">
            <span style="font-size: 14px;line-height: 15px;color: grey">已有账号? </span>
            <el-link style="translate: 0 -2px" type="primary" @click="router.push('/')">立即登录</el-link>
            <!-- 回登录页只做路由跳转：已填内容随组件卸载丢弃，不会被带回登录表单 -->
        </div>
    </div>
</template>

<script setup>
// 接口全部走 @/net/api 的封装：URL 与失败提示都收在 net 层，页面里不出现裸 axios 调用
import {EditPen, Lock, Message, User} from "@element-plus/icons-vue";
import router from "@/router";
import {reactive, ref} from "vue";
import {ElMessage} from "element-plus";
import {apiAuthAskCode, apiAuthRegister} from "@/net/api";

// 注册表单的单一数据源：五个字段全部受控于 v-model，校验规则按字段名一一对应
const form = reactive({
    // key 与后端 RegisterVO 的字段名逐字对应：Spring 按名字绑定，多出来的 password_repeat 会被忽略
    username: '', // 登录名，2-8 位中/英/数字，注册后不可重复
    password: '', // 明文密码，6-16 位，提交后由后端 BCrypt 加盐存储
    password_repeat: '', // 只在本页做一致性比对，不进入请求体
    email: '', // 收验证码 + 后续找回密码用，后端要求唯一
    code: '' // 邮件里收到的 6 位数字验证码
})

// 用户名只允许中文/英文/数字（2-8 位），因为登录时它和邮箱共用一个输入框
const validateUsername = (rule, value, callback) => {
    // 空值先单独提示：否则正则会对空串报「不能包含特殊字符」，让人莫名其妙
    if (value === '') {
        callback(new Error('请输入用户名'))
        // 用整串匹配（^ $）而不是 search：避免「a b」这类中间带空格的值通过
    } else if (!/^[a-zA-Z0-9\u4e00-\u9fa5]+$/.test(value)) {
        callback(new Error('用户名不能包含特殊字符，只能是中文/英文'))
    } else {
        // 通过：必须无参调用 callback，传 Error 会被判为校验失败
        callback()
    }
}

// 「重复密码」校验：直接和 form.password 比对，不依赖 rule 里传来的 value
const validatePassword = (rule, value, callback) => {
    // 空值单独提示，区分「没填」与「填了但不一致」
    if (value === '') {
        callback(new Error('请再次输入密码'))
    } else if (value !== form.password) {
        // 直接读另一格的最新值：用户改第一格时本格的 change 也会触发，能及时纠正
        callback(new Error("两次输入的密码不一致"))
    } else {
        // 一致，校验通过
        callback()
    }
}

// 五个字段的校验规则；min/max 与后端 RegisterVO 的 @Size 一一对应
const rules = {
    username: [
        // 自定义校验在前：先挡特殊字符，再判长度，提示语才不会互相打架
        {validator: validateUsername, trigger: ['blur', 'change']},
        // 长度 2-8：与 :maxlength="8" 配合，下限只能靠这条兜住
        {min: 2, max: 8, message: '用户名的长度必须在2-8个字符之间', trigger: ['blur', 'change']},
    ],
    password: [
        // required 与 min/max 分开：空值时提示「请输入密码」而不是「长度不足」
        {required: true, message: '请输入密码', trigger: 'blur'},
        // 6-16 位，上限与输入框 maxlength 相同，下限由这条规则拦
        {min: 6, max: 16, message: '密码的长度必须在6-16个字符之间', trigger: ['blur', 'change']}
    ],
    password_repeat: [
        // 只用自定义校验器（内部已含判空），再叠 required 会出现两条重复提示
        {validator: validatePassword, trigger: ['blur', 'change']},
    ],
    email: [
        // 必填：没有邮箱就收不到验证码，注册流程走不下去
        {required: true, message: '请输入邮件地址', trigger: 'blur'},
        // 格式校验加 change：粘贴邮箱不经过 blur，只听 blur 会漏掉
        {type: 'email', message: '请输入合法的电子邮件地址', trigger: ['blur', 'change']}
    ],
    code: [
        // 只判非空：验证码是否正确只有服务端知道，前端不做格式猜测
        {required: true, message: '请输入获取的验证码', trigger: 'blur'},
    ]
}

// el-form 实例：register 里用它触发整表校验
const formRef = ref()
// 邮箱格式是否已通过校验 —— 决定「获取验证码」按钮能否点
const isEmailValid = ref(false)
// 发送冷却剩余秒数，>0 时按钮禁用并显示倒计时
const coldTime = ref(0)

// 表单项校验结果变化时同步 isEmailValid（只关心 email 这一项）
const onValidate = (prop, isValid) => {
    // 其他字段的校验结果与发码按钮无关，直接忽略以免状态被误改
    if (prop === 'email')
        isEmailValid.value = isValid   // 邮箱通过才解锁按钮，防止把验证码发到写错的地址
}

/** 提交注册：成功后回登录页，让用户用新账号登录一次 */
const register = () => {
    // 异步校验：只有五个字段全部通过才会进回调，减少一次必然失败的请求
    formRef.value.validate((isValid) => {
        // 通过：四个字段直接拼成后端 RegisterVO 的形状提交
        if (isValid) {
            // password_repeat 不提交 —— 后端只需要一份密码
            apiAuthRegister({
                username: form.username,
                password: form.password,
                email: form.email,
                code: form.code
            }, () => {
                // 注册成功：提示一句然后回登录页，不自动登录（避免用户以为已经进系统）
                ElMessage.success('注册成功，欢迎加入我们')
                // 跳回欢迎页的登录卡片
                router.push("/")
            })
        } else {
            // 失败：el-form 只在字段下逐条标红，整体不显眼，这里再补一条汇总提示
            ElMessage.warning('请完整填写注册表单内容！')
        }
    })
}

/**
 * 发送注册验证码。
 * 先把倒计时置 60 秒再发请求：失败时在 onFailure 里清零，让用户可以立刻重试；
 * 成功则每秒递减到 0 后 clearInterval（组件卸载时的残留 interval 生命周期很短，未做额外清理）。
 */
const validateEmail = () => {
    // 先锁按钮再发请求，避免用户在响应回来前连点造成重复发信
    coldTime.value = 60
    // type=register 决定后端用注册模板发信，与找回密码的 reset 模板区分
    apiAuthAskCode(form.email, 'register', () => {
        // 成功回调：明确告诉用户去哪个邮箱收信，减少「码没到」的疑惑
        ElMessage.success(`验证码已发送到邮箱: ${form.email}，请注意查收`)
        // 每秒自减，按钮文案随之更新，归零后自动恢复可点
        const handle = setInterval(() => {
            // 递减到 0 是唯一的停止条件
            coldTime.value--
            // 必须显式 clearInterval，否则定时器会一直空转
            if (coldTime.value === 0) {
                clearInterval(handle)
            }
        }, 1000)
    }, undefined, (message) => {
        // 第 4 个参数占位（该接口没有「成功但带提示」的场景），第 5 个才是失败回调
        ElMessage.warning(message)
        // 失败清零：后端 60 秒限流或邮件服务异常时，不能让按钮白锁 60 秒
        coldTime.value = 0
    })
}
</script>

<style scoped>

/* 主题色与间距都写在行内 style（卡片尺寸由 WelcomeView 决定），这里不再添加规则 */
</style>
