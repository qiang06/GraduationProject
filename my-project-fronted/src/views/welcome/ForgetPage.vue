<!--
  找回密码页：两步骤（el-steps 顶部指示）。
  第 0 步：输入邮箱 + 验证码，POST /api/auth/reset-confirm（只校验验证码，不发密码）；
  第 1 步：输入新密码，POST /api/auth/reset-password（邮箱 + 验证码 + 新密码一起提交）。
  两个接口都要带验证码，所以 verify code 在两步之间靠 form 里的状态沿用，
  刷新页面就回到第 0 步 —— 这是有意的，避免验证码状态停留在内存里被复用。
-->
<template>
    <div>
        <!-- 顶部步骤指示条：:active 直接绑 active，两步共用一条 el-steps，不需要手动切换 -->
        <div style="margin: 30px 20px">
            <el-steps :active="active" align-center finish-status="success">
                <!-- 第 0 步标题；完成时变绿色勾，对应 finish-status="success" -->
                <el-step title="验证电子邮件"/>
                <!-- 第 1 步标题；放在数组里由 el-steps 自动按顺序编号 1、2 -->
                <el-step title="重新设定密码"/>
            </el-steps>
        </div>
        <!-- 第 0 步：验证邮箱 -->
        <transition mode="out-in" name="el-fade-in-linear">
            <!-- v-if 与下一步的 v-if 互斥（active 只会是 0 或 1），淡入淡出因此看起来像同一个表单在切换 -->
            <div v-if="active === 0" style="text-align: center;margin: 0 20px;height: 100%">
                <!-- 标题区：两行文案写死在模板里，不做 i18n -->
                <div style="margin-top: 80px">
                    <!-- 主标题 -->
                    <div style="font-size: 25px;font-weight: bold">重置密码</div>
                    <!-- 副标题：明确提示这一步只要邮箱，避免用户在这里找密码输入框 -->
                    <div style="font-size: 14px;color: grey">请输入需要重置密码的电子邮件地址</div>
                </div>
                <!-- 表单区：ref 给 confirmReset 用，:rules 绑定下面声明的校验规则 -->
                <div style="margin-top: 50px">
                    <el-form ref="formRef" :model="form" :rules="rules" @validate="onValidate">
                        <!-- 邮箱项：prop 必须与 form.email 同名，el-form 才能把错误挂到这一格 -->
                        <el-form-item prop="email">
                            <!-- type=email 只影响移动端键盘布局，格式校验仍靠 rules 里的 type:'email' -->
                            <el-input v-model="form.email" placeholder="电子邮件地址" type="email">
                                <template #prefix>
                                    <el-icon>
                                        <!-- 信封图标，纯装饰，不影响交互 -->
                                        <Message/>
                                    </el-icon>
                                </template>
                            </el-input>
                        </el-form-item>
                        <!-- 验证码项：输入框与「获取验证码」按钮同一行，用栅格 17:5 分配宽度 -->
                        <el-form-item prop="code">
                            <el-row :gutter="10" style="width: 100%">
                                <!-- 左侧输入框占 17 列：验证码固定 6 位，:maxlength 直接限制输入长度 -->
                                <el-col :span="17">
                                    <el-input v-model="form.code" :maxlength="6" placeholder="请输入验证码" type="text">
                                        <template #prefix>
                                            <el-icon>
                                                <!-- 笔形图标，暗示这一格是填验证码 -->
                                                <EditPen/>
                                            </el-icon>
                                        </template>
                                    </el-input>
                                </el-col>
                                <!-- 右侧按钮占 5 列；:disabled 两个条件任一成立就禁用：
                                     !isEmailValid —— 邮箱还没通过格式校验，发信必然失败；
                                     coldTime > 0 —— 后端 60 秒限流期内重复点也只会报错 -->
                                <el-col :span="5">
                                    <el-button :disabled="!isEmailValid || coldTime > 0" type="success"
                                               @click="validateEmail">
                                        {{ coldTime > 0 ? '请稍后 ' + coldTime + ' 秒' : '获取验证码' }}
                                    </el-button>
                                </el-col>
                                <!-- 栅格只用于这一行：左边填验证码、右边发码按钮，下面的表单项都是整行 -->
                            </el-row>
                        </el-form-item>
                    </el-form>
                </div>
                <!-- 主操作：plain 空心样式与后面的危险色区分，点击不是直接改密码，而是先校验验证码 -->
                <div style="margin-top: 70px">
                    <el-button plain style="width: 270px;" type="danger" @click="confirmReset()">开始重置密码
                    </el-button>
                </div>
            </div>
        </transition>
        <!-- 第 1 步：设定新密码 -->
        <transition mode="out-in" name="el-fade-in-linear">
            <!-- active 变成 1 后渲染这一块；此时 form.email / form.code 仍是第 0 步填的值 -->
            <div v-if="active === 1" style="text-align: center;margin: 0 20px;height: 100%">
                <!-- 标题区：文案提醒用户记牢新密码，系统不做找回历史密码的功能 -->
                <div style="margin-top: 80px">
                    <!-- 主标题：与第 0 步保持一致，让用户知道还在同一条流程里 -->
                    <div style="font-size: 25px;font-weight: bold">重置密码</div>
                    <!-- 副标题 -->
                    <div style="font-size: 14px;color: grey">请填写您的新密码，务必牢记，防止丢失</div>
                </div>
                <!-- 表单区：复用同一个 rules，但只用到 password / password_repeat 两条 -->
                <div style="margin-top: 50px">
                    <el-form ref="formRef" :model="form" :rules="rules" @validate="onValidate">
                        <!-- 新密码：:maxlength 16 与 rules 里的 6~16 上限对齐，先挡住超长输入 -->
                        <el-form-item prop="password">
                            <el-input v-model="form.password" :maxlength="16" placeholder="新密码" type="password">
                                <template #prefix>
                                    <el-icon>
                                        <!-- 锁图标表示密码类字段 -->
                                        <Lock/>
                                    </el-icon>
                                </template>
                            </el-input>
                        </el-form-item>
                        <!-- 确认密码：只用自定义 validator 校验，不重复写 required，避免两条规则相互覆盖提示 -->
                        <el-form-item prop="password_repeat">
                            <el-input v-model="form.password_repeat" :maxlength="16" placeholder="重复新密码"
                                      type="password">
                                <template #prefix>
                                    <el-icon>
                                        <!-- 同样的锁图标，视觉上强调两格是一对 -->
                                        <Lock/>
                                    </el-icon>
                                </template>
                            </el-input>
                        </el-form-item>
                        <!-- 两格密码到此结束：它们只在前端比对一致性，真正的改库动作在下一块的按钮里 -->
                    </el-form>
                </div>
                <!-- 最终提交：这一步才会真正改库里的密码 -->
                <div style="margin-top: 70px">
                    <el-button plain style="width: 270px;" type="danger" @click="doReset()">立即重置密码</el-button>
                    <!-- 点击后 doReset 会再跑一次整表校验：带着两次不一致的密码不应发出请求 -->
                </div>
            </div>
        </transition>
    </div>
</template>

<script setup>
// 三个接口各管一段：ask-code 只发码，reset-confirm 只校验码，reset-password 才真正写库
import {reactive, ref} from "vue";
import {EditPen, Lock, Message} from "@element-plus/icons-vue";
import {apiAuthAskCode, apiAuthResetConfirm, apiAuthResetPassword} from "@/net/api";
import {ElMessage} from "element-plus";
import router from "@/router";

// 当前步骤：0 = 验证邮箱，1 = 重设密码（同时驱动 el-steps 的高亮）
const active = ref(0)

// 邮箱/验证码用完后不清空：第 1 步的 reset-password 还要带它们
/**
 * 两步共用的表单对象。
 * 设计要点：email 与 code 从第 0 步沿用到第 1 步，所以确认成功时不能清空；
 * 密码两格只在这里暂存，提交后由后端 BCrypt 加盐入库，前端不做任何加密。
 */
const form = reactive({
    email: '', // 找回目标邮箱：后端按 email 定位账号，也决定验证码发到哪个信箱
    code: '', // 6 位邮箱验证码：reset-confirm 与 reset-password 两个接口都要校验
    password: '', // 新密码，明文只在这一次请求体里出现，长度 6~16 字符
    password_repeat: '', // 再次输入的新密码，仅前端比对用，不会发给后端
})

/**
 * 确认密码的自定义校验器。
 * <p>用 validator 而不是再写一条 required：既能判空也能与 password 实时比对。
 * 坑：三条分支都必须显式调用 callback，少调用一次 el-form 就永远处于校验中，
 * 提交按钮回调不会触发，表现为「点了没反应」。
 */
const validatePassword = (rule, value, callback) => {
    // 空值单独提示：用户多半只是漏填第二格，直接说「不一致」容易误导
    if (value === '') {
        callback(new Error('请再次输入密码'))
        // 非空但与第一格不同：这是最常见的输错场景，提示语要说清是「两次不一致」
    } else if (value !== form.password) {
        callback(new Error("两次输入的密码不一致"))
    } else {
        // 通过：必须无参调用，传 Error 反而会被当成校验失败
        callback()
    }
}

/**
 * el-form 校验规则集合。
 * <p>与后端 VO 上的注解保持同一套约束（邮箱格式、验证码必填、密码 6~16），
 * 前端拦截只是为了少一次往返请求，真正的合法性仍以后端为准，别把这里当唯一防线。
 */
const rules = {
    email: [
        // 必填与格式拆成两条，才能分别给出「没填」和「格式不对」两种不同提示
        {required: true, message: '请输入邮件地址', trigger: 'blur'},
        // trigger 加 change：自动填充或粘贴的邮箱不经过 blur，只听 blur 会漏校验
        {type: 'email', message: '请输入合法的电子邮件地址', trigger: ['blur', 'change']}
    ],
    code: [
        // 只要求非空：位数由输入框 maxlength 控制，正确与否必须等服务端比对结果
        {required: true, message: '请输入获取的验证码', trigger: 'blur'},
    ],
    password: [
        // 先判空，再判长度，两条顺序影响提示优先级：空值时先提示「请输入密码」
        {required: true, message: '请输入密码', trigger: 'blur'},
        // 上限 16 与 :maxlength 一致，下限 6 是后端 ChangePasswordVO 的同一约束
        {min: 6, max: 16, message: '密码的长度必须在6-16个字符之间', trigger: ['blur']}
    ],
    password_repeat: [
        // 只用自定义校验器：它内部已包含判空逻辑，再叠 required 会弹出两条重复提示
        {validator: validatePassword, trigger: ['blur', 'change']},
    ],
}

// el-form 组件实例：提交前统一调一次 validate，拿到「整表是否通过」的布尔结果
const formRef = ref()
// 邮箱是否已通过校验：为 false 时「获取验证码」按钮禁用，避免给写错的邮箱发信
const isEmailValid = ref(false)
// 验证码倒计时秒数：>0 时按钮禁用，与服务端 60 秒的 verify:email:limit 限流对齐
const coldTime = ref(0)

/**
 * el-form 的 validate 事件回调（模板里的 @validate="onValidate"）。
 * <p>每次任一字段校验完都会回调，这里只关心邮箱：只有它通过才允许发验证码。
 *
 * @param prop 本次被校验的字段名，如 'email'
 * @param isValid 本次校验是否通过
 */
const onValidate = (prop, isValid) => {
    // 验证码/密码字段的校验结果不影响发信按钮，直接忽略，避免无谓的状态抖动
    if (prop === 'email')
        isEmailValid.value = isValid   // 邮箱格式正确才解锁按钮，防止验证码发到错地址
}

/** 发送找回密码验证码（type=reset）；这里把失败回调放在第 4 参数，成功回调第 3 个 */
const validateEmail = () => {
    // 先置 60 再发请求：请求未返回时按钮就已禁用，用户连点不会重复发信
    coldTime.value = 60
    // 第 2 个参数 'reset' 决定后端用「找回密码」模板发信，而不是注册/换绑模板
    apiAuthAskCode(form.email, 'reset', () => {
        // 只有接口返回成功才提示已发送；邮箱不存在时后端也走成功分支，防止账号枚举
        ElMessage.success(`验证码已发送到邮箱: ${form.email}，请注意查收`)
        // 每秒自减：按钮文案随 coldTime 实时变化，用户能看到还要等多久
        const handle = setInterval(() => {
            // 递减到 0 时按钮自动恢复可点，不需要额外标志位
            coldTime.value--
            // 归零必须 clearInterval，否则定时器会一直跑下去（页面切走后仍在执行）
            if (coldTime.value === 0) {
                clearInterval(handle)
            }
        }, 1000)
    }, (message) => {
        // 失败分支：60 秒内重复申请、邮件服务异常等，后端把原因放在 message 里
        ElMessage.warning(message)
        // 失败要把倒计时清零，否则按钮被锁 60 秒，用户会误以为页面卡死
        coldTime.value = 0
    })
}

/** 第 0 步提交：验证码正确才推进到第 1 步（错误提示由 api 层统一 toast） */
const confirmReset = () => {
    // validate 是异步的：邮箱格式 + 验证码非空全部通过才会进回调
    formRef.value.validate((isValid) => {
        // 校验不通过时 el-form 已在字段下方标红，这里不需要再做提示
        if (isValid) {
            // 只提交 email + code：这一步还没有新密码，密码字段此时是空串
            apiAuthResetConfirm({
                // 只带邮箱和验证码：这一步还不存在新密码，后端凭这两个值定位账号并比对 Redis 里的码
                email: form.email,
                code: form.code
            }, () => active.value++)   // 服务端确认验证码有效才 +1 进入第 1 步，失败则停在原地
        }
    })
}

/** 第 1 步提交：成功即回登录页，旧 token 不保留（用户需重新登录） */
const doReset = () => {
    // 同样先整表校验：两次密码不一致会在这一步被拦下，不会发出请求
    formRef.value.validate((isValid) => {
        // 校验失败就结束，用户改完再点
        if (isValid) {
            // 三个字段一起提交：后端会用 code 再校验一次，防止绕过第 0 步直接改密
            apiAuthResetPassword({
                email: form.email,
                code: form.code,
                password: form.password
            }, () => {
                // 明确提示「请重新登录」：重置密码不会自动签发新 token
                ElMessage.success('密码重置成功，请重新登录')
                // 跳回欢迎页（登录页宿主 WelcomeView），由用户手动用新密码登录
                router.push('/')
                // 用 push 保留历史：退回表单页看到的是旧状态，旧 token 已失效，重新提交仍要再登一次
            })
        }
    })
}

</script>

<style scoped>
/* 本页所有样式都写成行内 style（尺寸由 WelcomeView 的卡片统一定义），这里刻意留空 */
</style>
