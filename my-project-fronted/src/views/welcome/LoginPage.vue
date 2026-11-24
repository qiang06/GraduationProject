<!--
  登录页（右卡片内容）。
  后端是 Spring Security 的表单登录：POST /api/auth/login 提交 username+password，
  成功后返回 JWT，存 localStorage（勾「记住我」）或 sessionStorage（不勾，关浏览器即失效）。
  「用户名/邮箱」二选一由后端 loadUserByUsername → findAccountByNameOrEmail 支持。
-->
<template>
    <div style="text-align: center;margin: 0 20px">
        <div style="margin-top: 150px">
            <div style="font-size: 25px;font-weight: bold">登录</div>
            <div style="font-size: 14px;color: grey">在进入系统之前请先输入用户名和密码进行登录</div>
        </div>
        <div style="margin-top: 50px">
            <el-form ref="formRef" :model="form" :rules="rules">
                <el-form-item prop="username">
                    <el-input v-model="form.username" maxlength="20" placeholder="用户名/邮箱" type="text">
                        <template #prefix>
                            <el-icon>
                                <User/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <el-form-item prop="password">
                    <el-input v-model="form.password" maxlength="20" placeholder="密码" style="margin-top: 10px"
                              type="password">
                        <template #prefix>
                            <el-icon>
                                <Lock/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <el-row style="margin-top: 5px">
                    <el-col :span="12" style="text-align: left">
                        <!-- 勾选 = token 写 localStorage（长期），不勾 = 写 sessionStorage（关标签页失效） -->
                        <el-form-item prop="remember">
                            <el-checkbox v-model="form.remember" label="记住我"/>
                        </el-form-item>
                    </el-col>
                    <el-col :span="12" style="text-align: right">
                        <el-link @click="router.push('/forget')">忘记密码？</el-link>
                    </el-col>
                </el-row>
            </el-form>
        </div>
        <div style="margin-top: 40px">
            <el-button plain style="width: 270px" type="success" @click="userLogin()">立即登录</el-button>
        </div>
        <el-divider>
            <span style="color: grey;font-size: 13px">没有账号</span>
        </el-divider>
        <div>
            <el-button plain style="width: 270px" type="warning" @click="router.push('/register')">注册账号</el-button>
        </div>
    </div>
</template>

<script setup>
import {User, Lock} from '@element-plus/icons-vue'
import router from "@/router";
import {reactive, ref} from "vue";
import {apiAuthLogin} from '@/net/api'

const formRef = ref()
const form = reactive({
    username: '',
    password: '',
    remember: false
})

// 前端只校验非空：密码规则、账号是否存在、是否被封禁都交给后端判断，
// 这样「用户名不存在」与「密码错误」返回同一条提示，避免账号枚举。

const rules = {
    username: [
        {required: true, message: '请输入用户名'}
    ],
    password: [
        {required: true, message: '请输入密码'}
    ]
}

/**
 * 登录：校验通过后调 apiAuthLogin。
 * 成功/失败提示与 token 落地都在 net/index.js 的 login() 里统一处理，
 * 这里的回调只负责跳转主界面（失败时 apiAuthLogin 内部已弹 toast，不会走到这里）。
 */
function userLogin() {
    formRef.value.validate((isValid) => {
        if (isValid) {
            apiAuthLogin(form.username, form.password, form.remember, () => router.push("/index"))
        }
    });
}
</script>

<style scoped>

</style>
