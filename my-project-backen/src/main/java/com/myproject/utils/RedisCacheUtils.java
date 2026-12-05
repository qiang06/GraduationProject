package com.myproject.utils;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Redis 缓存工具类。
 *
 * <p>把「JSON 序列化、设置过期时间、按前缀清理」这些重复动作收在一处，
 * 业务代码只需要关心「缓存什么、缓存多久」，不必关心底层怎么转、怎么扫。
 *
 * <p>序列化统一使用 fastjson2，与项目中已有做法保持一致（参见天气缓存）。
 *
 * <p><b>为什么用 SCAN 而不是 KEYS</b>：KEYS 会一次遍历并阻塞整个 Redis 实例，
 * 在线上几十万 key 的场景足以把服务拖死；SCAN 是游标式渐进遍历，不会长时间阻塞。
 *
 * <p><b>失败策略</b>：所有方法在 Redis 异常时只记日志、不抛异常。
 * 缓存属于「加速手段」，不能因为缓存挂了就让发帖、看帖这些主流程失败。
 *
 * <p>在架构中的位置：Service 层的可选加速件，目前主要给帖子列表（{@code topic:preview:}，2 分钟）
 * 和详情页用。它不负责生成键名，也不管缓存一致性——什么时候失效由调用方（如发帖/改状态后
 * 调 {@link #deleteByPrefix}）决定，这也是全项目「改数据必须清对应前缀缓存」这条约定的落点。
 */
@Slf4j
@Component
public class RedisCacheUtils {

    /** Redis 字符串模板；缓存值统一序列化成 JSON 文本存放，所以不需要额外的序列化器配置 */
    @Resource
    StringRedisTemplate template;

    /**
     * 读取并反序列化为指定类型。
     *
     * @return key 不存在、已过期、或内容损坏时返回 null（调用方按未命中处理）
     */
    public <T> T get(String key, Class<T> type) {
        // 先拿原始 JSON 文本；Redis 异常已在 read 内部吞掉并返回 null
        String json = this.read(key);
        // 未命中：直接返回 null，让调用方走回源查询
        if (json == null) {
            return null;
        }
        try {
            // 按目标 Class 反序列化；简单类型（String/数字）也能处理
            return JSON.parseObject(json, type);
        } catch (Exception e) {
            // 缓存里躺着上个版本类结构写的旧数据时必然解析失败，这种情况按未命中处理即可自愈
            log.warn("缓存反序列化失败，按未命中处理: {} ({})", key, e.getMessage());
            // 返回 null 而不是抛异常：调用方会重新查库并覆盖掉这条坏缓存
            return null;
        }
    }

    /**
     * 读取并反序列化泛型结构，例如 {@code PageVO<TopicPreviewVO>}。
     * 用法：{@code cache.get(key, new TypeReference<PageVO<TopicPreviewVO>>(){})}
     */
    public <T> T get(String key, TypeReference<T> type) {
        // 泛型版本必须靠 TypeReference 携带类型信息，否则 JSON 库只能还原成 Map/List 原始类型
        String json = this.read(key);
        // 未命中同上一个重载
        if (json == null) {
            return null;
        }
        try {
            // TypeReference 里带着完整的泛型签名，能正确还原出 List<TopicPreviewVO> 这类嵌套结构
            return JSON.parseObject(json, type);
        } catch (Exception e) {
            // 同样按未命中处理，宁可多查一次库也不要让页面报 500
            log.warn("缓存反序列化失败，按未命中处理: {} ({})", key, e.getMessage());
            // 交回 null 触发回源
            return null;
        }
    }

    /** 写入并设置过期时间 */
    // value 为 null 时直接跳过：null 无法被 JSON 忠实还原（会变成 "null" 字符串或缺失），
    // 更重要的是「查不到」属于临时状态，缓存成空值反而会把错误结果固化一段时间。
    // 参数：key 缓存键；value 待缓存的任意对象（内部转 JSON 文本）；timeout + unit 决定 TTL。
    public void set(String key, Object value, long timeout, TimeUnit unit) {
        // 空值不落缓存，见方法注释
        if (value == null) {
            return;
        }
        try {
            // 序列化 + 写值 + 设 TTL 一步完成；TTL 是必须的，否则数据变了却没人清就会一直读到旧值
            template.opsForValue().set(key, JSON.toJSONString(value), timeout, unit);
        } catch (Exception e) {
            // 写缓存失败只是少了一次加速，不影响业务结果，吞掉即可
            log.warn("写入缓存失败，忽略: {} ({})", key, e.getMessage());
        }
    }

    /** 删除单个 key，返回是否真的删掉了 */
    // 注意返回 false 有两种可能：key 本来就不存在，或 Redis 异常——调用方一般不需要区分，
    // 因为删缓存本身就是「尽力而为」的失效动作。
    public boolean delete(String key) {
        try {
            // delete 返回 Boolean 且可能为 null，用 TRUE.equals 包一层避免拆箱 NPE
            return Boolean.TRUE.equals(template.delete(key));
        } catch (Exception e) {
            // 删除失败也吞掉：最坏结果是脏缓存多留一段时间（有 TTL 兜底）
            log.warn("删除缓存失败: {} ({})", key, e.getMessage());
            // 明确告知没删掉，便于上层做「下次再试」或只打日志
            return false;
        }
    }

    /**
     * 按前缀批量删除，返回删除的 key 数量。
     * 用于「数据一变就要让某一类缓存全部失效」的场景，例如帖子列表缓存。
     */
    public long deleteByPrefix(String prefix) {
        // 累计已删除数量，最后返回给调用方打日志/断言
        long removed = 0;
        // 暂存当前批次的键；凑够一批再一次性 DEL，减少往返次数
        List<String> batch = new ArrayList<>();
        // cursor 用完自动关闭，避免连接泄漏；match 用通配符，count 只是给 Redis 的扫描提示（不保证精确）
        try (Cursor<String> cursor = template.scan(
                ScanOptions.scanOptions().match(prefix + "*").count(200).build())) {
            // hasNext 内部会自动触发下一次 SCAN，调用方不需要关心游标值
            while (cursor.hasNext()) {
                // 取出一个匹配的键放入批次
                batch.add(cursor.next());
                // 分批删除，避免一次堆积过多命令
                if (batch.size() >= 200) {
                    // 一次 DEL 多个键，比逐个删快得多；返回值是实际删掉的个数
                    removed += template.delete(batch);
                    // 清空批次，复用同一个 List 对象避免频繁创建
                    batch.clear();
                }
            }
        } catch (Exception e) {
            // 扫描中途失败（如 Redis 断连）：已删的保留，剩下的靠 TTL 自然过期，不让异常冒到业务层
            log.warn("按前缀清理缓存失败: {} ({})", prefix, e.getMessage());
        }
        // 收尾：不足 200 的最后一批还没删
        if (!batch.isEmpty()) {
            try {
                // 单独 try：即使这里失败也不能影响已经删掉的部分，更不能把异常抛出去
                removed += template.delete(batch);
            } catch (Exception e) {
                // 同上，只记日志
                log.warn("按前缀清理缓存失败: {} ({})", prefix, e.getMessage());
            }
        }
        // 只有真的删了东西才打日志，避免高频调用时刷屏
        if (removed > 0) {
            // debug 级别：清理是正常路径，不该出现在生产 info 日志里
            log.debug("已清理前缀为 {} 的缓存 {} 个", prefix, removed);
        }
        // 返回总数，调用方可用于验证「确实清掉了」
        return removed;
    }

    /**
     * 缓存旁路（cache-aside）：命中直接返回；未命中则执行 loader 并把结果写入缓存。
     *
     * <p>loader 返回 null 时不写缓存 —— 避免把「查不到」这种临时状态缓存成一段时间的空值。
     */
    public <T> T getOrLoad(String key, TypeReference<T> type, long timeout, TimeUnit unit, Supplier<T> loader) {
        // 先查缓存，命中就直接返回，省掉一次数据库查询
        T cached = this.get(key, type);
        if (cached != null) {
            // 注意这里用 != null 判命中：所以「缓存里存的就是 null」这种语义在本类里不存在
            return cached;
        }
        // 未命中才真正回源；loader 是 Supplier，业务侧通常写成 () -> service.query(...)
        T loaded = loader.get();
        // set 内部对 null 有短路，所以查不到时不会写入空值（见 set 的注释）
        this.set(key, loaded, timeout, unit);
        // 无论是否写进缓存，都返回本次回源结果
        return loaded;
    }

    /**
     * 底层读字符串。
     * <p>单独抽出来的原因：两个 get 重载都要用，且异常兜底逻辑只应写一份。
     * Redis 不可用时返回 null，等价于「缓存未命中」，业务会自然回源。
     */
    private String read(String key) {
        try {
            // 直接取字符串值；键不存在返回 null，不会抛异常
            return template.opsForValue().get(key);
        } catch (Exception e) {
            // 连接失败/超时：降级为未命中，保证主流程可用
            log.warn("读取缓存失败，按未命中处理: {} ({})", key, e.getMessage());
            // 交给调用方按未命中继续走
            return null;
        }
    }
}
