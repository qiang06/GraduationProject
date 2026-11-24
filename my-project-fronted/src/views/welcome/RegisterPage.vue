<!--
  注册页。
  流程：填用户名/密码/邮箱 → 点「获取验证码」（POST /api/auth/ask-code，type=register，
  后端 60 秒一次、经 RabbitMQ 异步发信）→ 输入邮箱里的 6 位码 → 提交注册。
  前端校验只管格式（用户名 2-8 位中英数字、密码 6-16 位），长度上限同时和后端 VO 的
  @Size 对齐，避免提交后才报错。
-->
<template>
    <div style="text-align: center;margin: 0 20px">
        <div style="margin-top: 100px">
            <div style="font-size: 25px;font-weight: bold">注册新用户</div>
            <div style="font-size: 14px;color: grey">欢迎注册我们的学习平台，请在下方填写相关信息</div>
        </div>
        <div style="margin-top: 50px">
            <el-form ref="formRef" :model="form" :rules="rules" @validate="onValidate">
                <el-form-item prop="username">
                    <el-input v-model="form.username" :maxlength="8" placeholder="用户名" type="text">
                        <template #prefix>
                            <el-icon>
                                <User/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <el-form-item prop="password">
                    <el-input v-model="form.password" :maxlength="16" placeholder="密码" type="password">
                        <template #prefix>
                            <el-icon>
                                <Lock/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <el-form-item prop="password_repeat">
                    <el-input v-model="form.password_repeat" :maxlength="16" placeholder="重复密码" type="password">
                        <template #prefix>
                            <el-icon>
                                <Lock/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <el-form-item prop="email">
                    <el-input v-model="form.email" placeholder="电子邮件地址" type="email">
                        <template #prefix>
                            <el-icon>
                                <Message/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <el-form-item prop="code">
                    <el-row :gutter="10" style="width: 100%">
                        <el-col :span="17">
                            <el-input v-model="form.code" :maxlength="6" placeholder="请输入验证码" type="text">
                                <template #prefix>
                                    <el-icon>
                                        <EditPen/>
                                    </el-icon>
                                </template>
                            </el-input>
                        </el-col>
                        <el-col :span="5">
                            <!-- 邮箱格式不合法或还在倒计时时禁用，避免无效请求打到后端 -->
                            <el-button :disabled="!isEmailValid || coldTime > 0" type="success"
                                       @click="validateEmail">
                                {{ coldTime > 0 ? '请稍后 ' + coldTime + ' 秒' : '获取验证码' }}
                            </el-button>
                        </el-col>
                    </el-row>
                </el-form-item>
            </el-form>
        </div>
        <div style="margin-top: 80px">
            <el-button plain style="width: 270px" type="warning" @click="register">立即注册</el-button>
        </div>
        <div style="margin-top: 20px">
            <span style="font-size: 14px;line-height: 15px;color: grey">已有账号? </span>
            <el-link style="translate: 0 -2px" type="primary" @click="router.push('/')">立即登录</el-link>
        </div>
    </div>
</template>

<script setup>
import {EditPen, Lock, Message, User} from "@element-plus/icons-vue";
import router from "@/router";
import {reactive, ref} from "vue";
import {ElMessage} from "element-plus";
import {apiAuthAskCode, apiAuthRegister} from "@/net/api";

const form = reactive({
    username: '',
    password: '',
    password_repeat: '',
    email: '',
    code: ''
})

// 用户名只允许中文/英文/数字（2-8 位），因为登录时它和邮箱共用一个输入框
const validateUsername = (rule, value, callback) => {
    if (value === '') {
        callback(new Error('请输入用户名'))
    } else if (!/^[a-zA-Z0-9\u4e00-\u9fa5]+$/.test(value)) {
        callback(new Error('用户名不能包含特殊字符，只能是中文/英文'))
    } else {
        callback()
    }
}

// 「重复密码」校验：直接和 form.password 比对，不依赖 rule 里传来的 value
const validatePassword = (rule, value, callback) => {
    if (value === '') {
        callback(new Error('请再次输入密码'))
    } else if (value !== form.password) {
        callback(new Error("两次输入的密码不一致"))
    } else {
        callback()
    }
}

const rules = {
    username: [
        {validator: validateUsername, trigger: ['blur', 'change']},
        {min: 2, max: 8, message: '用户名的长度必须在2-8个字符之间', trigger: ['blur', 'change']},
    ],
    password: [
        {required: true, message: '请输入密码', trigger: 'blur'},
        {min: 6, max: 16, message: '密码的长度必须在6-16个字符之间', trigger: ['blur', 'change']}
    ],
    password_repeat: [
        {validator: validatePassword, trigger: ['blur', 'change']},
    ],
    email: [
        {required: true, message: '请输入邮件地址', trigger: 'blur'},
        {type: 'email', message: '请输入合法的电子邮件地址', trigger: ['blur', 'change']}
    ],
    code: [
        {required: true, message: '请输入获取的验证码', trigger: 'blur'},
    ]
}

const formRef = ref()
// 邮箱格式是否已通过校验 —— 决定「获取验证码」按钮能否点
const isEmailValid = ref(false)
// 发送冷却剩余秒数，>0 时按钮禁用并显示倒计时
const coldTime = ref(0)

// 表单项校验结果变化时同步 isEmailValid（只关心 email 这一项）
const onValidate = (prop, isValid) => {
    if (prop === 'email')
        isEmailValid.value = isValid
}

/** 提交注册：成功后回登录页，让用户用新账号登录一次 */
const register = () => {
    formRef.value.validate((isValid) => {
        if (isValid) {
            apiAuthRegister({
                username: form.username,
                password: form.password,
                email: form.email,
                code: form.code
            }, () => {
                ElMessage.success('注册成功，欢迎加入我们')
                router.push("/")
            })
        } else {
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
    coldTime.value = 60
    apiAuthAskCode(form.email, 'register', () => {
        ElMessage.success(`验证码已发送到邮箱: ${form.email}，请注意查收`)
        const handle = setInterval(() => {
            coldTime.value--
            if (coldTime.value === 0) {
                clearInterval(handle)
            }
        }, 1000)
    }, undefined, (message) => {
        ElMessage.warning(message)
        coldTime.value = 0
    })
}
</script>

<style scoped>

</style>
