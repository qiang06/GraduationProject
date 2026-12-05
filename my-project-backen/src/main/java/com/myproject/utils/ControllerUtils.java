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
 *
 * <p>为什么用 {@link Supplier} 而不是直接传一个 String：业务代码可能带副作用（写库、发通知、清缓存），
 * 必须在方法内部执行，而不是在调用处先算好再传进来；用 lambda 还顺带把「成功/失败」
 * 的判定集中到一处，避免各 Controller 自己写 {@code if (msg != null)} 时漏判。
 *
 * <p>注意：失败码固定 400。401/403/429 这类需要额外语义的错误由过滤器与异常处理器直接写响应，
 * 不经过本类；所以这里不提供自定义 code 的重载，免得调用方随手传 500 破坏前端约定。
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
        // 在这里真正执行业务（lambda 里的写库、发通知都在这一步发生），拿到错误消息
        String message = action.get();
        // 约定 null 代表成功：Service 只有在全部流程无异常且校验通过时才返回 null
        if(message == null)
            // 成功时没有数据体，直接给空的 200 响应，前端只看 code
            return RestBean.success();
        else
            // 失败时把中文提示原样透传，前端 defaultFailure 会直接 toast 出来
            return RestBean.failure(400, message);
    }
}
