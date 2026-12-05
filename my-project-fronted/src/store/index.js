/**
 * 全局状态（Pinia）。
 *
 * 只放「跨页面共享且改动不频繁」的东西：
 * - user：当前登录用户，路由守卫（router/index.js）与顶栏都读它；
 * - forum.types：帖子分类元数据，TopicTag 每次渲染都要用，所以只拉一次。
 *
 * 具体业务数据（帖子列表、评论、通知）不进 store，各自页面按需请求，
 * 免得出现「返回列表仍显示旧数据」的缓存问题。
 */
import { defineStore } from "pinia";
import axios from "axios";

// 全应用唯一的通用 store：id 固定为 'general'，各组件一律 useStore() 取同一份，
// 改这个 id 会让 IndexView 与 AdminView 拿到两份互不相干的状态（头像/角色对不上）
export const useStore = defineStore('general', {
    /**
     * 初始状态工厂。
     * <p>写成函数而不是直接给对象字面量，是为了每个应用实例（含单元测试）各拿一份新对象，
     * 避免多个实例共享同一个引用导致状态串味。
     */
    state: () => {
        return {
            // 未登录时是全空对象，路由守卫用 id === 0 判断「还没拉过 / 没登录」
            user: {
                // 账号主键，0 是哨兵值；IndexView 拉完 /api/user/info 才变成真实 id
                id: 0,
                // 登录名，顶栏与左侧菜单下方展示；后端还会返回最新值覆盖这里
                username: '',
                // 邮箱，个人设置页回填用；隐私开关关闭时后端返回 null
                email: '',
                // 角色字符串，只有 'admin' / 'user' 两种，管理端守卫直接比较它
                role: '',
                // MinIO 相对路径（形如 /avatar/xxx），由 avatarUrl getter 拼成完整地址
                avatar: '',
                // 注册时间，后端给的 'YYYY-MM-DD HH:mm:ss' 字符串，未拉取时为 null
                registerTime: null
            },
            forum: {
                // 分类元数据在应用内只拉一次，TopicTag / 编辑器共用
                types: []
            }
        }
    },
    getters: {
        /** 当前用户头像的完整 URL（后端存的是 MinIO 相对路径，如 /avatar/xxx） */
        avatarUrl() {
            // 有头像才拼地址：/images 前缀由后端从 MinIO 读取并带 30 天缓存，baseURL 由 main.js 按环境注入
            if (this.user.avatar)
                return `${axios.defaults.baseURL}/images${this.user.avatar}`
            // 没有头像就退回占位图，避免 <img src=""> 触发浏览器重新请求当前页面
            else
                return 'https://cube.elemecdn.com/0/88/03b0d39583f48206768a7534e55bcpng.png'
        }
    },
    actions: {
        /** 按 id 找分类；找不到返回 null（分类被删后旧帖子会出现这种情况） */
        findTypeById(id) {
            // 分类只有十几个，直接线性扫内存数组比再发一次接口便宜，调用方须自行处理 null
            return this.forum.types.find(type => type.id === id) || null
        },
        /** 把任意用户的头像相对路径拼成可访问 URL（评论、帖子作者都用它） */
        avatarUserUrl(avatar) {
            // 入参是「别人的」头像路径，不能复用 avatarUrl getter（那个只认 this.user.avatar）
            if (avatar)
                return `${axios.defaults.baseURL}/images${avatar}`
            // 缺头像时同样落占位图，保证评论列表左侧不会出现空框
            else
                return 'https://cube.elemecdn.com/0/88/03b0d39583f48206768a7534e55bcpng.png'
        }
    }
})
