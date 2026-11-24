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
 */
@Data
@TableName("db_account_privacy")
public class AccountPrivacy implements BaseData {
    /** 主键，等同账号 id */
    @TableId(type = IdType.AUTO)
    final Integer id;
    /** 是否公开手机号 */
    boolean phone = true;
    /** 是否公开邮箱 */
    boolean email = true;
    /** 是否公开微信 */
    boolean wx = true;
    /** 是否公开 QQ */
    boolean qq = true;
    /** 是否公开性别 */
    boolean gender = true;

    /**
     * 反射收集所有值为 {@code false} 的 boolean 字段名，即「需要隐藏」的字段。
     *
     * <p>用反射而不是手写 switch，是为了新增隐私项时只改字段声明这一处；
     * 非 boolean 字段（如 id）会被自动跳过。
     */
    public String[] hiddenFields(){
        List<String> strings = new LinkedList<>();
        Field[] fields = this.getClass().getDeclaredFields();
        for (Field field : fields) {
            try {
                 if(field.getType().equals(boolean.class) && !field.getBoolean(this))
                     strings.add(field.getName());
            } catch (Exception ignored) {}
        }
        return strings.toArray(String[]::new);
    }
}
