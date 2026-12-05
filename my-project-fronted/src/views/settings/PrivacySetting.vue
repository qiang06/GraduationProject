<!--
  账号安全 / 隐私设置（/index/privacy-setting）。上下两张卡片：
  1) 隐私设置：5 个布尔开关，勾选 = 对他人公开。改动即时保存（每次只提交一项），
     后端 POST /api/user/save-privacy {type, status}；被隐藏的字段在别人看到的
     作者信息里返回 null，前端统一显示「已隐藏或未填写」。
  2) 修改密码：POST /api/user/change-password，需要当前密码 + 两次新密码。
  ！注意勾选框绑定的是「公开」语义，而 db_account_privacy 里存的是同名字段，
    Service 侧按「false = 隐藏」处理，两边含义一致，改字段名时要一起改。

  架构位置：挂在 IndexView 的 router-view 里（左侧菜单「个人设置 → 安全设置」），
  与 UserSetting.vue（资料 / 邮箱 / 头像）是姊妹页；本页只碰隐私开关和密码，
  用户名、邮箱、头像都在 UserSetting.vue，改这两页时注意别把职责搬错。
  设计取舍：隐私卡片是「即时保存」，没有提交按钮，所以用 saving 同时充当首屏遮罩
  与提交遮罩；密码卡片是「显式提交」，失败只靠 net/index.js 的 defaultFailure 弹 toast。
  已知坑：下面调 apiUserSavePrivacy 时没有传 failure 回调，请求失败（如后端 400）
  时 saving 会一直停在 true、遮罩不消失；正常路径只有成功才置回 false。
-->
<script setup>
import Card from "@/components/Card.vue";
import {Setting, Switch, Lock} from "@element-plus/icons-vue";
import {reactive, ref} from "vue";
import {apiUserChangePassword, apiUserPrivacy, apiUserSavePrivacy} from "@/net/api";
import {ElMessage} from "element-plus";

// 修改密码表单：三个字段名与后端 ChangePasswordVO 完全同名，Spring 才能按名字直接绑定
const form = reactive({
    // 当前密码：后端会拿它做一次 BCrypt 比对，错了返回 400「原密码错误」
    password: '',
    // 新密码：长度 6~16 由下面的 rules 与输入框 maxlength 双重限制（后端另有 @NotBlank）
    new_password: '',
    // 重复新密码：纯前端字段，只用于比对，后端 VO 里没有它，提交时会被静默忽略
    new_password_repeat: ''
})
// 两次新密码一致性校验（旧密码是否正确只能由后端判断）
const validatePassword = (rule, value, callback) => {
    // 空值单独提示：比笼统说「不一致」更贴合用户其实忘了填第二次的情况
    if (value === '') {
        callback(new Error('请再次输入密码'))
    } else if (value !== form.new_password) {
        // 直接与另一格的当前值比较；改「新密码」时靠下面 trigger 里的 'change' 才会重跑本校验
        callback(new Error("两次输入的密码不一致"))
    } else {
        // 空参数调用 callback 即「通过」：Element Plus 以是否传 Error 判定结果，不靠返回值
        callback()
    }
}
// 表单校验规则表：key 对应 el-form-item 的 prop，Element Plus 按 prop 名取同名的规则数组
const rules = {
    password: [
        {required: true, message: '请输入原来的密码', trigger: 'blur'}
    ],
    new_password: [
        // 只校验长度不校验复杂度：后端也没有强度规则，前端加严反而会造成两边判断不一致
        {required: true, message: '请输入新的密码', trigger: 'blur'},
        {min: 6, max: 16, message: '密码的长度必须在6-16个字符之间', trigger: ['blur']}
    ],
    new_password_repeat: [
        {required: true, message: '请再次输入新的密码', trigger: 'blur'},
        // 必须带 'change'：否则用户改了「新密码」这格，重复格不会重新校验，不一致也能提交
        {validator: validatePassword, trigger: ['blur', 'change']},
    ]
}
// el-form 组件实例引用：validate() 与 resetFields() 都要通过它调用，对应模板里的 ref="formRef"
const formRef = ref()
// 最近一次 @validate 的结果（true = 该字段当下的校验通过），本页只作预留，提交仍以 validate 回调为准
const valid = ref(false)
// 表单整体是否合法（Element Plus 的 @validate 每次只报一个字段，这里取最后一次结果）
const onValidate = (prop, isValid) => valid.value = isValid

/** 修改密码：成功后清空表单，避免明文密码留在输入框里 */
// 失败路径：后端 400（原密码错误 / 长度不合规）由 net 层 defaultFailure 弹 toast，本函数不再重复提示
// 返回值为空：只做一次请求 + 一次表单重置，无需把结果交给调用方
function resetPassword() {
    // 先过前端校验（必填 + 长度 + 两次一致），任一不过就不发请求，省一次无意义的往返
    formRef.value.validate(valid => {
        if (valid) {
            // 直接把 reactive 的 form 交出去：多带的 new_password_repeat 后端不认识，会被忽略
            apiUserChangePassword(form, () => {
                ElMessage.success('修改密码成功！')
                // 用 resetFields 而不是手工置空：它顺便清掉校验状态，红框不会残留在输入框上
                formRef.value.resetFields();
            })
        }
        // 校验不通过时不另外弹窗：Element Plus 已把出错格子标红并显示 message，再弹一次是噪音
    })
}

// 保存中的遮罩开关；初始为 true —— 首次读取隐私设置返回前先盖住，避免闪一下全 false 的状态
const saving = ref(true)
// 五项隐私开关，true = 对他人公开；这里的 false 只是占位初值，真实值由下面的 apiUserPrivacy 覆盖
const privacy = reactive({
    // 五个 key 必须与 db_account_privacy 的列名一致：后端按 type 拼列名去 update，拼错的那一项会静默不生效
    phone: false,
    wx: false,
    qq: false,
    email: false,
    gender: false
})
// 组件 setup 期间就发请求（不放在 onMounted 里），Open 即开始加载，少一帧空白
apiUserPrivacy(data => {
    // 逐项赋值而不是整体替换：reactive 对象直接换引用会丢掉响应式，模板不会更新
    privacy.phone = data.phone
    privacy.email = data.email
    privacy.wx = data.wx
    privacy.qq = data.qq
    privacy.gender = data.gender
    // 数据到齐才解遮罩，保证用户看到的是真实开关状态而不是占位的全 false
    saving.value = false
})

/**
 * 单项隐私保存：勾选框一改就提交（没有「保存」按钮）。
 * type ∈ phone|email|wx|qq|gender，status 是勾选后的新值；
 * 后端对未知 type / 缺失 type 返回 400，不会静默忽略。
 *
 * @param {string}  type   隐私项名，必须与 db_account_privacy 的列名一致，否则后端 400
 * @param {boolean} status 勾选后的新值，true 表示允许他人看到该字段
 */
function savePrivacy(type, status) {
    // 先盖遮罩：请求返回前挡住后续点击，避免多个单项写请求并发（后端是按字段 update 的）
    saving.value = true
    apiUserSavePrivacy({
        // 字段名就是后端的 type/status，不要顺手改成 typeName/visible，那样后端会报 400
        type: type,
        status: status
    }, () => {
        ElMessage.success('隐私设置修改成功！')
        // 只在这里解遮罩：本调用没传 failure，请求失败时遮罩会一直盖着（见文件头「已知坑」）
        saving.value = false
    })
}
</script>

<template>
    <!-- 整页限宽 600 并居中：隐私开关与密码表单都很窄，宽屏下拉满反而不好读 -->
    <div style="margin: auto;max-width: 600px">
        <div style="margin-top: 20px">
            <!-- v-loading 绑 saving：首屏读配置和每次单项提交都会盖住，用户点不出并发写 -->
            <card v-loading="saving" :icon="Setting"
                  desc="在这里设置哪些内容可以被其他人看到，请各位小伙伴注重自己的隐私"
                  title="隐私设置">
                <!-- 每项 @change 立刻调 savePrivacy，参数是该字段名 + 勾选后的值 -->
                <div class="checkbox-list">
                    <!-- 手机号：对应 db_account_privacy.phone，关闭后详情页作者面板显示「已隐藏或未填写」 -->
                    <el-checkbox v-model="privacy.phone"
                                 @change="savePrivacy('phone', privacy.phone)">公开展示我的手机号
                    </el-checkbox>
                    <!-- 邮箱：注意 @change 触发时 v-model 已先写好，所以这里读到的就是「新」值 -->
                    <el-checkbox v-model="privacy.email"
                                 @change="savePrivacy('email', privacy.email)">公开展示我的电子邮件地址
                    </el-checkbox>
                    <!-- 微信：值本身存在 db_account_details，这里只控制「别人能不能看到」 -->
                    <el-checkbox v-model="privacy.wx"
                                 @change="savePrivacy('wx', privacy.wx)">公开展示我的微信号
                    </el-checkbox>
                    <!-- QQ：与微信同理，开关只影响展示，不影响用户资料里已填的内容 -->
                    <el-checkbox v-model="privacy.qq"
                                 @change="savePrivacy('qq', privacy.qq)">公开展示我的QQ号
                    </el-checkbox>
                    <!-- 性别：列表卡片上的性别图标也受这一项控制，关掉后卡片不再显示性别 -->
                    <el-checkbox v-model="privacy.gender"
                                 @change="savePrivacy('gender', privacy.gender)">公开展示我的性别
                    </el-checkbox>
                </div>
            </card>
            <!-- 第二张卡片：改密码。与上面共用同一份 rules，但靠各自的 ref 独立校验 -->
            <card :icon="Setting" desc="修改密码请在这里进行操作，请务必牢记您的密码"
                  style="margin: 20px 0" title="修改密码">
                <!-- @validate 每次只回调「当前变化的那一格」，本页只在 valid 里留最后一次结果 -->
                <el-form ref="formRef" :model="form" :rules="rules" label-width="100" style="margin: 20px"
                         @validate="onValidate">
                    <el-form-item label="当前密码" prop="password">
                        <!-- maxlength=16 与 rules 的 6~16 对齐，先按字符数挡掉明显非法的输入 -->
                        <el-input v-model="form.password" :prefix-icon="Lock" maxlength="16"
                                  placeholder="当前密码" type="password"/>
                    </el-form-item>
                    <el-form-item label="新密码" prop="new_password">
                        <!-- type=password 只会遮住显示，不代表加密；真正的 BCrypt 加密在后端 AccountServiceImpl -->
                        <el-input v-model="form.new_password" :prefix-icon="Lock" maxlength="16"
                                  placeholder="新密码" type="password"/>
                    </el-form-item>
                    <el-form-item label="重复新密码" prop="new_password_repeat">
                        <!-- 这一格只参与前端一致性校验，提交时后端看不到它 -->
                        <el-input v-model="form.new_password_repeat" :prefix-icon="Lock" maxlength="16"
                                  placeholder="重新输入新密码" type="password"/>
                    </el-form-item>
                    <div style="text-align: center">
                        <!-- 按钮没有 loading 态：重复点击会重复提交，好在后端只做一次更新、幂等 -->
                        <el-button :icon="Switch" type="success" @click="resetPassword">立即重置密码</el-button>
                    </div>
                </el-form>
                <!-- 表单到此结束：这张卡片不再有第二个字段，重置按钮的回调就是上面那个 resetPassword -->
            </card>
        </div>
    </div>
</template>

<style scoped>
/* 五个勾选框纵向排列（默认是 inline，会挤成一行），左边留 10px 与卡片内边距对齐 */
.checkbox-list {
    margin: 10px 0 0 10px;
    display: flex;
    flex-direction: column;
}
</style>
