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

export const useStore = defineStore('general', {
    state: () => {
        return {
            // 未登录时是全空对象，路由守卫用 id === 0 判断「还没拉过 / 没登录」
            user: {
                id: 0,
                username: '',
                email: '',
                role: '',
                avatar: '',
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
            if (this.user.avatar)
                return `${axios.defaults.baseURL}/images${this.user.avatar}`
            else
                return 'https://cube.elemecdn.com/0/88/03b0d39583f48206768a7534e55bcpng.png'
        }
    },
    actions: {
        /** 按 id 找分类；找不到返回 null（分类被删后旧帖子会出现这种情况） */
        findTypeById(id) {
            return this.forum.types.find(type => type.id === id) || null
        },
        /** 把任意用户的头像相对路径拼成可访问 URL（评论、帖子作者都用它） */
        avatarUserUrl(avatar) {
            if (avatar)
                return `${axios.defaults.baseURL}/images${avatar}`
            else
                return 'https://cube.elemecdn.com/0/88/03b0d39583f48206768a7534e55bcpng.png'
        }
    }
})
