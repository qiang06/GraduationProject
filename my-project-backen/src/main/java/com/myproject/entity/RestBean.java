package com.myproject.entity;

import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;

/**
 * 统一响应体：所有接口（包括认证、限流、异常处理器直接写 response 的地方）都返回这个结构。
 *
 * <pre>{@code { "code": 200, "data": ..., "message": "请求成功" }}</pre>
 *
 * <p>约定：200 成功、400 参数/业务错误、401 未认证、403 无权限、429 限流。
 * 用 record 而不是带 getter 的类，是为了让 fastjson2 直接按组件名序列化。
 *
 * <p>为什么不用 HTTP 状态码而用 body 里的 code：前端 axios 只写一处拦截
 * （{@code net/index.js} 的 {@code onFulfilled}），拿 200 的 body 再判 code，
 * 限流/未认证这些在 Filter 里直接写的响应也能走同一条处理链，不用给每种状态码配错误分支。
 *
 * @param code    状态码，见上面的约定
 * @param data    业务数据，失败时为 {@code null}
 * @param message 给用户看的提示文案（前端 toast 直接用它）
 * @param <T>     业务数据类型
 */
public record RestBean<T>(int code, T data, String message) {

    /** 成功并携带数据 */
    public static <T> RestBean<T> success(T data) {
        // 成功文案固定成一句，前端正常情况下不展示，只在调试和日志里出现
        return new RestBean<>(200, data, "请求成功");
    }

    /** 成功但无数据（如删除、登出） */
    public static <T> RestBean<T> success() {
        // 复用带参版本把 data 置 null，保证两种成功响应的文案/结构完全一致
        return success(null);
    }


    /** 401：未登录或 token 失效，前端拦截后清 token 并跳登录页 */
    public static <T> RestBean<T> onUnauthorized(String message) {
        // 默认 401；重载出带 code 的版本是为了让 403 也能复用同一段构造逻辑
        return onUnauthorized(401, message);
    }
    /** 403：已登录但无权限（或被封禁），前端只弹提示、不踢人 */
    public static <T> RestBean<T> forbidden(String message) {
        // 只换 code 不换结构：前端靠 code 区分「要不要清 token」
        return onUnauthorized(403, message);
    }

    /** 指定 code 的失败响应，主要给 403 复用 */
    public static <T> RestBean<T> onUnauthorized(int code, String message) {
        // 认证类失败一律没有 data，避免前端误用过期的业务数据
        return new RestBean<>(code, null, message);
    }
    /** 通用失败响应，最常用的是 400 */
    public static <T> RestBean<T> failure(int code, String message) {
        // 与 onUnauthorized 结构相同，但语义更泛（业务/参数错误都用它）
        return new RestBean<>(code, null, message);
    }

    /**
     * 序列化成 JSON 字符串，供 Filter/异常处理器直接写进 response。
     *
     * <p>开了 {@code WriteNulls}：字段为 null 也要输出，否则前端拿不到 {@code data:null} 会误判。
     */
    public String asJsonString() {
        // 走 fastjson2 而不是 Jackson：Filter 里拿不到 Spring 配置好的 ObjectMapper，
        // 用静态方法最省事；WriteNulls 保证 data:null 也出现在 JSON 里
        return JSONObject.toJSONString(this, JSONWriter.Feature.WriteNulls);

    }

}
