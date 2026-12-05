package com.myproject.entity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * 用于DTO快速转换VO实现，只需将DTO类继承此类即可使用
 *
 * <p>转换规则：只按「字段同名」逐字段拷贝原值，不做类型转换、不做字段改名。
 * 所以 VO 必须有无参构造函数，且源/目标两边都要有同名字段，缺的那一侧会被静默跳过（见 {@link #convert}）。
 * <p>这一设计让 DTO 里多出来的敏感字段（如 Account.password）只要 VO 不声明就不会外泄，
 * 比「拷贝全部再手动删字段」更不容易出错；代价是新增字段要记得两边都加（AGENTS.md 坑 6）。
 */
public interface BaseData {
    /**
     * 创建指定的VO类并将当前DTO对象中的所有成员变量值直接复制到VO对象中
     * @param clazz 指定VO类型
     * @param consumer 返回VO对象之前可以使用Lambda进行额外处理
     * @return 指定VO对象
     * @param <V> 指定VO类型
     */
    default <V> V asViewObject(Class<V> clazz, Consumer<V> consumer) {
        // 先走无 consumer 的重载把同名字段拷完，复用同一套反射逻辑
        V v = this.asViewObject(clazz);
        // 再交给调用方补齐反射拷不过去的字段（类型不一致的 extra、按隐私过滤后的 null 等）
        consumer.accept(v);
        // 返回加工后的对象；consumer 抛异常会直接冒泡，不做兜底
        return v;
    }

    /**
     * 创建指定的VO类并将当前DTO对象中的所有成员变量值直接复制到VO对象中
     * @param clazz 指定VO类型
     * @return 指定VO对象
     * @param <V> 指定VO类型
     */
    default <V> V asViewObject(Class<V> clazz) {
        try {
            // 以「目标 VO 的字段列表」为驱动：VO 有哪些字段就拷哪些，DTO 多出来的字段天然被忽略
            Field[] fields = clazz.getDeclaredFields();
            // 必须是 public 无参构造：getConstructor() 只找 public 的，私有构造会在这里抛异常
            Constructor<V> constructor = clazz.getConstructor();
            // 每个 VO 都新建实例，避免复用同一个对象导致并发请求串数据
            V v = constructor.newInstance();
            // 逐个字段拷贝；convert 内部吞掉「字段缺失/类型不符」，所以单个字段失败不影响其它字段
            Arrays.asList(fields).forEach(field -> convert(field, v));
            // 全部字段处理完才返回，调用方拿到的就是一个可用的 VO
            return v;
        } catch (ReflectiveOperationException exception) {
            // 走到这里说明 VO 类本身有问题（没有无参构造、构造抛异常），属于代码缺陷而非业务错误
            Logger logger = LoggerFactory.getLogger(BaseData.class);
            // 记完整堆栈：反射异常的原始原因藏在 cause 里，不打出来很难定位是哪个 VO
            logger.error("在VO与DTO转换时出现了一些错误", exception);
            // 转成 RuntimeException 抛出：接口的 default 方法不能声明受检异常，只能包装成非受检
            throw new RuntimeException(exception.getMessage());
        }
    }

    /**
     * 内部使用，快速将当前类中目标对象字段同名字段的值复制到目标对象字段上
     * @param field 目标对象字段
     * @param target 目标对象
     */
    private void convert(Field field, Object target){
        try {
            // 用字段名在源对象（this）里找同名字段；找不到直接抛 NoSuchFieldException，被下面当作「跳过」
            Field source = this.getClass().getDeclaredField(field.getName());
            // 目标字段可能是 private，不开权限 set 会抛 IllegalAccessException
            field.setAccessible(true);
            // 源字段同理；这里只读不写，但同样要求可访问
            source.setAccessible(true);
            // 真正赋值：类型不一致（如 DTO 的 String 对 VO 的 JSONObject）会抛 IllegalArgumentException
            field.set(target, source.get(this));
        } catch (IllegalAccessException | NoSuchFieldException | IllegalArgumentException ignored) {
            // 字段类型不一致（如 DTO 的 String extra 对应 VO 的 JSONObject extra）时跳过，
            // 由业务层在转换后手动赋值，避免整个转换流程抛异常
        }
    }
}
