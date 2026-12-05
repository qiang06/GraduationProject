package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.myproject.entity.BaseData;
import lombok.Data;

import java.lang.reflect.Field;
import java.util.LinkedList;
import java.util.List;

/**
 * 字段级隐私开关表 {@code db_account_privacy}，一个账号一行。
 *
 * <p>每个 boolean 对应「是否公开展示」：{@code true} 公开、{@code false} 隐藏。
 * 查询他人资料时，Service 先调用 {@link #hiddenFields()} 拿到需要抹掉的字段名，
 * 再把对应 VO 字段置为 {@code null}。
 *
 * <p>字段名就是「公开约定的 key」：{@code hiddenFields()} 返回的字符串要和 VO 里的字段名逐字一致，
 * 所以新增一个隐私项必须同时改三处——本类的 boolean、{@code PrivacySaveVO} 的可选项、前端隐私设置页，
 * 漏一处就会出现「能保存但页面不生效」。
 */
@Data
@TableName("db_account_privacy")
public class AccountPrivacy implements BaseData {
    /** 主键，等同账号 id */
    // 声明成 final：主键与账号绑定，创建后不存在「改 id」的业务，避免误写更新语句把主键覆盖掉
    @TableId(type = IdType.AUTO)
    final Integer id;
    /** 是否公开手机号 */
    // 默认 true：注册时资料本来就是空的，先「全部公开」比先「全部隐藏」更符合直觉
    boolean phone = true;
    /** 是否公开邮箱 */
    // 邮箱同时是登录名，很多用户会主动关掉这一项
    boolean email = true;
    /** 是否公开微信 */
    // 微信是联系他人的主要方式，默认公开
    boolean wx = true;
    /** 是否公开 QQ */
    // 同上
    boolean qq = true;
    /** 是否公开性别 */
    // 性别不敏感，默认公开
    boolean gender = true;

    /**
     * 反射收集所有值为 {@code false} 的 boolean 字段名，即「需要隐藏」的字段。
     *
     * <p>用反射而不是手写 switch，是为了新增隐私项时只改字段声明这一处；
     * 非 boolean 字段（如 id）会被自动跳过。
     *
     * @return 需要隐藏的字段名数组，顺序与字段声明顺序一致；全部公开时是空数组
     */
    public String[] hiddenFields(){
        // 用 LinkedList 而不是 ArrayList：只是逐个 add 后转数组，不需要随机访问
        List<String> strings = new LinkedList<>();
        // getDeclaredFields 只取本类声明的字段（不含继承来的），本类没有父类字段，正合适
        Field[] fields = this.getClass().getDeclaredFields();
        // 逐个判断：类型是 boolean 且当前值为 false 的，就是用户主动关掉的项
        for (Field field : fields) {
            // try/catch 只保护单个字段：getBoolean 对非 boolean 字段会抛 IllegalArgumentException，
            // 吞掉后继续检查下一个，绝不因为一个字段异常就丢掉整份隐私设置
            try {
                 if(field.getType().equals(boolean.class) && !field.getBoolean(this))
                     // 记录字段名（phone/email/wx/qq/gender），调用方拿它去 VO 里找同名字段置空
                     strings.add(field.getName());
            } catch (Exception ignored) {}
        }
        // 转成数组返回：调用方一般写成 contains 判断，数组比再包一层 List 更省事
        return strings.toArray(String[]::new);
    }
}
