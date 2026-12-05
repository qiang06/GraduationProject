package com.myproject.utils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 限流通用工具
 * 针对于不同的情况进行限流操作，支持限流升级
 *
 * <p>在架构中的位置：这是「业务级」限流，和 {@code FlowLimitingFilter}（网关级、每个请求都计数）
 * 是两套东西。它被 Service 层主动调用，用来约束具体动作——发帖 10 秒一次、评论 3 秒一次、
 * 上传图片每小时 20 次、发验证码邮件 60 秒一次（见 AGENTS.md 3.6）。
 *
 * <p>三种模式的差别只在于「超额之后做什么」：{@code limitOnceCheck} 与
 * {@code limitPeriodCounterCheck} 只是拒绝本次请求，{@code limitPeriodCheck} 会额外写一个封禁键，
 * 让调用方在封禁期内直接短路（连计数都不用做）。
 *
 * <p>关键设计：计数器用 Redis 的 INCR 返回值判定是否超额，而不是 hasKey + set 两步，
 * 因此天然具备原子性。坑在过期时间——只在 INCR 返回 1（键刚被创建）时设置，
 * 如果进程恰好在 INCR 与 EXPIRE 之间崩掉，会留下一个永不过期的计数器把用户永久封死；
 * 对毕业设计这种单机场景可接受，生产环境应改用 Lua 脚本保证原子性。
 */
@Slf4j
@Component
public class FlowUtils {

    /** Redis 操作入口，只用到字符串类型；键名由调用方按业务拼好（如 {@code forum:topic:create:}） */
    @Resource
    StringRedisTemplate template;

    /**
     * 默认限流行为：超额就拒绝。
     * <p>入参是「是否超额」，返回「是否放行」，取反即可；写成 lambda 常量是为了让三个对外方法
     * 共用同一条 {@link #internalCheck} 主流程，避免复制粘贴出错。
     */
    private static final LimitAction defaultAction = overclock -> !overclock;

    /**
     * 针对于单次频率限制，请求成功后，在冷却时间内不得再次进行请求，如3秒内不能再次发起请求
     * @param key 键
     * @param blockTime 限制时间
     * @return 是否通过限流检查
     */
    public boolean limitOnceCheck(String key, int blockTime){
        // frequency 传 1：第一次请求时计数器为 1，不超额；冷却期内再来就是 2，被拒
        // period 复用 blockTime：计数器窗口与冷却时间一致，窗口一过自动可再次请求
        return this.internalCheck(key, 1, blockTime, defaultAction);
    }
    
    /**
     * 针对于在时间段内多次请求限制，如3秒内限制请求20次，超出频率则封禁一段时间
     * @param counterKey 计数键
     * @param blockKey 封禁键
     * @param blockTime 封禁时间
     * @param frequency 请求频率
     * @param period 计数周期
     * @return 是否通过限流检查
     */
    public boolean limitPeriodCheck(String counterKey, String blockKey, int blockTime, int frequency, int period){
        // 自定义策略：超额时顺手写一个空值封禁键，调用方（如 JwtAuthorizeFilter）只需 hasKey 就能快速短路
        return this.internalCheck(counterKey, frequency, period, (overclock) -> {
                    // 只有超额才封禁；没超额时绝不能碰 blockKey，否则正常用户会被误封
                    if (overclock)
                        // 值为空串（只关心「键在不在」）；TTL 取 blockTime 秒，过期即自动解封，不需要人工干预
                        template.opsForValue().set(blockKey, "", blockTime, TimeUnit.SECONDS);
                    // 无论是否封禁，本次超额请求本身一律拒绝
                    return !overclock;
                });
    }

    /**
     * 针对于在时间段内多次请求限制，如3秒内20次请求
     * @param counterKey 计数键
     * @param frequency 请求频率
     * @param period 计数周期
     * @return 是否通过限流检查
     */
    public boolean limitPeriodCounterCheck(String counterKey, int frequency, int period){
        // 与上一个方法的区别：不写封禁键，只对超额的这一条请求返回 false，适合「滑动窗口内限量」类场景
        return this.internalCheck(counterKey, frequency, period, defaultAction);
    }

    /**
     * 内部使用请求限制主要逻辑
     * @param key 计数键
     * @param frequency 请求频率
     * @param period 计数周期
     * @param action 限制行为与策略
     * @return 是否通过限流检查
     */
    private boolean internalCheck(String key, int frequency, int period, LimitAction action){
        // 直接用 INCR 的返回值判定，避免 hasKey + set 的检查-设置竞态导致计数被重置
        Long value = template.opsForValue().increment(key);
        // Redis 没配好/断连时 increment 会返回 null（或直接抛异常被上层兜住）
        if (value == null) {
            // 限流是保护手段而非业务功能：缓存挂了应当放行而不是让全站不可用（fail-open）
            log.warn("限流计数失败，Redis 不可用，本次请求放行: {}", key);
            // 传 false 表示「没超额」，与正常放行路径完全一致，策略里也就不会去写封禁键
            return action.run(false);
        }
        // 只有第一次自增（计数器刚创建）才设过期：每次请求都 expire 会变成滑动窗口，窗口永远不结束
        if (value == 1L) {
            // 仅在计数器首次创建时设置过期时间
            template.expire(key, period, TimeUnit.SECONDS);
        }
        // 严格大于才算超额：frequency=20 时第 20 次仍放行，第 21 次才拒，符合「3 秒 20 次」的直觉
        return action.run(value > frequency);
    }

    /**
     * 内部使用，限制行为与策略
     */
    private interface LimitAction {
        /**
         * 根据计数结果决定是否放行。
         *
         * @param overclock 本次计数是否已超出阈值
         * @return true 放行，false 拒绝本次请求
         */
        boolean run(boolean overclock);
    }
}
