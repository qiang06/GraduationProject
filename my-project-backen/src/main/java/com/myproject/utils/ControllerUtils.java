package com.myproject.utils;


import com.myproject.entity.RestBean;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * Controller 层的小工具，用来统一「Service 返回错误消息 → RestBean」的写法。
 *
 * <p>项目里的写接口约定：Service 方法返回 {@code String}，
 * 成功返回 {@code null}，失败返回给用户看的中文提示（如「帖子不存在」「禁言中，无法发帖」）。
 * Controller 只要包一层 {@link #messageHandle(Supplier)} 就能得到标准响应，
 * 不必每个接口都写 if/else，也保证失败时的 code 恒为 400。
 */
@Component
public class ControllerUtils {

    /**
     * 执行一段返回错误消息的逻辑，并转成统一的 {@link RestBean}。
     *
     * @param action 真正执行业务的代码，成功时返回 {@code null}，失败时返回错误提示
     * @param <T>    成功时的数据类型；因为成功分支没有数据，实际是空 {@code data}
     * @return 消息为 {@code null} 时返回 200 成功；否则返回 400 + 该消息
     */
    public  <T> RestBean<T> messageHandle(Supplier<String> action){
        String message = action.get();
        if(message == null)
            return RestBean.success();
        else
            return RestBean.failure(400, message);
    }
}
