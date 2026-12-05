<!--
  登录页（右卡片内容）。
  后端是 Spring Security 的表单登录：POST /api/auth/login 提交 username+password，
  成功后返回 JWT，存 localStorage（勾「记住我」）或 sessionStorage（不勾，关浏览器即失效）。
  「用户名/邮箱」二选一由后端 loadUserByUsername → findAccountByNameOrEmail 支持。
-->
<template>
    <!-- 整页居中：上下留白靠 margin-top 撑开，宽度由 WelcomeView 的右侧卡片限制 -->
    <div style="text-align: center;margin: 0 20px">
        <!-- 标题区 -->
        <div style="margin-top: 150px">
            <!-- 主标题 -->
            <div style="font-size: 25px;font-weight: bold">登录</div>
            <!-- 副标题：一句话说明为什么还没进系统 -->
            <div style="font-size: 14px;color: grey">在进入系统之前请先输入用户名和密码进行登录</div>
        </div>
        <!-- 表单区：ref 供 userLogin 触发校验，:rules 绑定下方 rules -->
        <div style="margin-top: 50px">
            <el-form ref="formRef" :model="form" :rules="rules">
                <!-- 用户名项：prop 与 form.username 同名，错误才能定位到这一格 -->
                <el-form-item prop="username">
                    <!-- maxlength 20 与后端 Account 的列宽/校验一致，超长在输入阶段就挡住 -->
                    <el-input v-model="form.username" maxlength="20" placeholder="用户名/邮箱" type="text">
                        <template #prefix>
                            <el-icon>
                                <!-- 人形图标，纯装饰 -->
                                <User/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <!-- 密码项：type=password 让浏览器打码，同时提示密码管理器可以保存 -->
                <el-form-item prop="password">
                    <el-input v-model="form.password" maxlength="20" placeholder="密码" style="margin-top: 10px"
                              type="password">
                        <template #prefix>
                            <el-icon>
                                <!-- 锁图标暗示这是敏感输入 -->
                                <Lock/>
                            </el-icon>
                        </template>
                    </el-input>
                </el-form-item>
                <!-- 第二行：左「记住我」右「忘记密码」，各占 12 列 -->
                <el-row style="margin-top: 5px">
                    <!-- 左侧复选框：它的值只影响 token 存到哪个 storage，不影响登录本身 -->
                    <el-col :span="12" style="text-align: left">
                        <!-- 勾选 = token 写 localStorage（长期），不勾 = 写 sessionStorage（关标签页失效） -->
                        <el-form-item prop="remember">
                            <el-checkbox v-model="form.remember" label="记住我"/>
                        </el-form-item>
                    </el-col>
                    <!-- 右侧链接：直接跳路由 /forget，本身不发请求 -->
                    <el-col :span="12" style="text-align: right">
                        <el-link @click="router.push('/forget')">忘记密码？</el-link>
                    </el-col>
                </el-row>
            </el-form>
        </div>
        <!-- 主按钮：plain 空心 + 绿色，与下方橙色的「注册账号」区分主次 -->
        <div style="margin-top: 40px">
            <el-button plain style="width: 270px" type="success" @click="userLogin()">立即登录</el-button>
        </div>
        <!-- 分割线上的文字：提示下面是「没有账号」的人才需要的入口 -->
        <el-divider>
            <span style="color: grey;font-size: 13px">没有账号</span>
        </el-divider>
        <!-- 次按钮：只做路由跳转，不预填任何表单 -->
        <div>
            <!-- 270px 与上面「立即登录」同宽，两处要一起改；这里不写 margin-top，间距靠上面的 el-divider 自带留白 -->
            <el-button plain style="width: 270px" type="warning" @click="router.push('/register')">注册账号</el-button>
        </div>
        <!-- 注册入口排在最底部：次要路径，滚到底才看到，不与「立即登录」抢同一屏的主视线 -->
    </div>
    <!-- 排版全部落在行内 style 上，文件末尾那个 <style scoped> 是空壳：调间距别往那里加规则 -->
</template>

<script setup>
import {User, Lock} from '@element-plus/icons-vue'
import router from "@/router";
import {reactive, ref} from "vue";
import {apiAuthLogin} from '@/net/api'

// el-form 实例：userLogin 里靠它做一次整表校验
const formRef = ref()
// 登录表单的状态容器：三个字段都是受控的，改值只通过 v-model
const form = reactive({
    username: '', // 用户名或邮箱，两者后端都能定位账号
    password: '', // 明文密码，HTTPS/dev 代理下直接进请求体，由后端 BCrypt 比对
    remember: false // 是否勾选「记住我」：true 存 localStorage，false 存 sessionStorage
})

// 前端只校验非空：密码规则、账号是否存在、是否被封禁都交给后端判断，
// 这样「用户名不存在」与「密码错误」返回同一条提示，避免账号枚举。

// 只有 required 两条：登录不做格式校验，否则用户会以为「邮箱格式不对」是登录失败原因
const rules = {
    username: [
        // trigger 用 blur：切到密码框时才提示「请输入用户名」，输入过程中不打扰
        {required: true, message: '请输入用户名'}
    ],
    password: [
        // 同样只判空：复杂度规则属于注册/改密，登录时校验反而会挡住老密码
        {required: true, message: '请输入密码'}
    ]
}

/**
 * 登录：校验通过后调 apiAuthLogin。
 * 成功/失败提示与 token 落地都在 net/index.js 的 login() 里统一处理，
 * 这里的回调只负责跳转主界面（失败时 apiAuthLogin 内部已弹 toast，不会走到这里）。
 */
function userLogin() {
    // validate 是异步的：只有用户名/密码都非空才进回调，省掉一次必然 400 的请求
    formRef.value.validate((isValid) => {
        // 校验不通过时 el-form 已在字段下显示红色提示，这里直接返回
        if (isValid) {
            // 三个参数依次是：用户名/邮箱、密码、是否记住我；回调里只做跳转，不碰 token
            apiAuthLogin(form.username, form.password, form.remember, () => router.push("/index"))
        }
    });
}
</script>

<style scoped>
/* 样式全部写在行内 style（尺寸由 WelcomeView 右侧卡片决定），这里留空 */
</style>
