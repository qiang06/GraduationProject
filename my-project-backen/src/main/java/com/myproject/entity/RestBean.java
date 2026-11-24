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
 * @param code    状态码，见上面的约定
 * @param data    业务数据，失败时为 {@code null}
 * @param message 给用户看的提示文案（前端 toast 直接用它）
 * @param <T>     业务数据类型
 */
public record RestBean<T>(int code, T data, String message) {

    /** 成功并携带数据 */
    public static <T> RestBean<T> success(T data) {
        return new RestBean<>(200, data, "请求成功");
    }

    /** 成功但无数据（如删除、登出） */
    public static <T> RestBean<T> success() {
        return success(null);
    }


    /** 401：未登录或 token 失效，前端拦截后清 token 并跳登录页 */
    public static <T> RestBean<T> onUnauthorized(String message) {
        return onUnauthorized(401, message);
    }
    /** 403：已登录但无权限（或被封禁），前端只弹提示、不踢人 */
    public static <T> RestBean<T> forbidden(String message) {
        return onUnauthorized(403, message);
    }

    /** 指定 code 的失败响应，主要给 403 复用 */
    public static <T> RestBean<T> onUnauthorized(int code, String message) {
        return new RestBean<>(code, null, message);
    }
    /** 通用失败响应，最常用的是 400 */
    public static <T> RestBean<T> failure(int code, String message) {
        return new RestBean<>(code, null, message);
    }

    /**
     * 序列化成 JSON 字符串，供 Filter/异常处理器直接写进 response。
     *
     * <p>开了 {@code WriteNulls}：字段为 null 也要输出，否则前端拿不到 {@code data:null} 会误判。
     */
    public String asJsonString() {
        return JSONObject.toJSONString(this, JSONWriter.Feature.WriteNulls);

    }

}
