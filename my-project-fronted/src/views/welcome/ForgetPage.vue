<!--
  找回密码页：两步骤（el-steps 顶部指示）。
  第 0 步：输入邮箱 + 验证码，POST /api/auth/reset-confirm（只校验验证码，不发密码）；
  第 1 步：输入新密码，POST /api/auth/reset-password（邮箱 + 验证码 + 新密码一起提交）。
  两个接口都要带验证码，所以 verify code 在两步之间靠 form 里的状态沿用，
  刷新页面就回到第 0 步 —— 这是有意的，避免验证码状态停留在内存里被复用。
-->
<template>
    <div>
        <div style="margin: 30px 20px">
            <el-steps :active="active" align-center finish-status="success">
                <el-step title="验证电子邮件"/>
                <el-step title="重新设定密码"/>
            </el-steps>
        </div>
        <!-- 第 0 步：验证邮箱 -->
        <transition mode="out-in" name="el-fade-in-linear">
            <div v-if="active === 0" style="text-align: center;margin: 0 20px;height: 100%">
                <div style="margin-top: 80px">
                    <div style="font-size: 25px;font-weight: bold">重置密码</div>
                    <div style="font-size: 14px;color: grey">请输入需要重置密码的电子邮件地址</div>
                </div>
                <div style="margin-top: 50px">
                    <el-form ref="formRef" :model="form" :rules="rules" @validate="onValidate">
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
                                    <el-button :disabled="!isEmailValid || coldTime > 0" type="success"
                                               @click="validateEmail">
                                        {{ coldTime > 0 ? '请稍后 ' + coldTime + ' 秒' : '获取验证码' }}
                                    </el-button>
                                </el-col>
                            </el-row>
                        </el-form-item>
                    </el-form>
                </div>
                <div style="margin-top: 70px">
                    <el-button plain style="width: 270px;" type="danger" @click="confirmReset()">开始重置密码
                    </el-button>
                </div>
            </div>
        </transition>
        <!-- 第 1 步：设定新密码 -->
        <transition mode="out-in" name="el-fade-in-linear">
            <div v-if="active === 1" style="text-align: center;margin: 0 20px;height: 100%">
                <div style="margin-top: 80px">
                    <div style="font-size: 25px;font-weight: bold">重置密码</div>
                    <div style="font-size: 14px;color: grey">请填写您的新密码，务必牢记，防止丢失</div>
                </div>
                <div style="margin-top: 50px">
                    <el-form ref="formRef" :model="form" :rules="rules" @validate="onValidate">
                        <el-form-item prop="password">
                            <el-input v-model="form.password" :maxlength="16" placeholder="新密码" type="password">
                                <template #prefix>
                                    <el-icon>
                                        <Lock/>
                                    </el-icon>
                                </template>
                            </el-input>
                        </el-form-item>
                        <el-form-item prop="password_repeat">
                            <el-input v-model="form.password_repeat" :maxlength="16" placeholder="重复新密码"
                                      type="password">
                                <template #prefix>
                                    <el-icon>
                                        <Lock/>
                                    </el-icon>
                                </template>
                            </el-input>
                        </el-form-item>
                    </el-form>
                </div>
                <div style="margin-top: 70px">
                    <el-button plain style="width: 270px;" type="danger" @click="doReset()">立即重置密码</el-button>
                </div>
            </div>
        </transition>
    </div>
</template>

<script setup>
import {reactive, ref} from "vue";
import {EditPen, Lock, Message} from "@element-plus/icons-vue";
import {apiAuthAskCode, apiAuthResetConfirm, apiAuthResetPassword} from "@/net/api";
import {ElMessage} from "element-plus";
import router from "@/router";

// 当前步骤：0 = 验证邮箱，1 = 重设密码（同时驱动 el-steps 的高亮）
const active = ref(0)

// 邮箱/验证码用完后不清空：第 1 步的 reset-password 还要带它们
const form = reactive({
    email: '',
    code: '',
    password: '',
    password_repeat: '',
})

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
    email: [
        {required: true, message: '请输入邮件地址', trigger: 'blur'},
        {type: 'email', message: '请输入合法的电子邮件地址', trigger: ['blur', 'change']}
    ],
    code: [
        {required: true, message: '请输入获取的验证码', trigger: 'blur'},
    ],
    password: [
        {required: true, message: '请输入密码', trigger: 'blur'},
        {min: 6, max: 16, message: '密码的长度必须在6-16个字符之间', trigger: ['blur']}
    ],
    password_repeat: [
        {validator: validatePassword, trigger: ['blur', 'change']},
    ],
}

const formRef = ref()
const isEmailValid = ref(false)
const coldTime = ref(0)

const onValidate = (prop, isValid) => {
    if (prop === 'email')
        isEmailValid.value = isValid
}

/** 发送找回密码验证码（type=reset）；这里把失败回调放在第 4 参数，成功回调第 3 个 */
const validateEmail = () => {
    coldTime.value = 60
    apiAuthAskCode(form.email, 'reset', () => {
        ElMessage.success(`验证码已发送到邮箱: ${form.email}，请注意查收`)
        const handle = setInterval(() => {
            coldTime.value--
            if (coldTime.value === 0) {
                clearInterval(handle)
            }
        }, 1000)
    }, (message) => {
        ElMessage.warning(message)
        coldTime.value = 0
    })
}

/** 第 0 步提交：验证码正确才推进到第 1 步（错误提示由 api 层统一 toast） */
const confirmReset = () => {
    formRef.value.validate((isValid) => {
        if (isValid) {
            apiAuthResetConfirm({
                email: form.email,
                code: form.code
            }, () => active.value++)
        }
    })
}

/** 第 1 步提交：成功即回登录页，旧 token 不保留（用户需重新登录） */
const doReset = () => {
    formRef.value.validate((isValid) => {
        if (isValid) {
            apiAuthResetPassword({
                email: form.email,
                code: form.code,
                password: form.password
            }, () => {
                ElMessage.success('密码重置成功，请重新登录')
                router.push('/')
            })
        }
    })
}

</script>

<style scoped>

</style>
