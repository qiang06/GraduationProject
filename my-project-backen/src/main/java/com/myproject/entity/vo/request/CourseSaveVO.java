package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 新增/修改自己课程的请求体。
 *
 * <p>{@code id} 为空表示新增、非空表示修改，Service 会校验这门课确实属于当前用户（防越权改别人的课表）。
 * 节次上限 12 与前端周视图的行数一致；结束节次 ≥ 起始节次这条跨字段规则也在 Service 里判断。
 *
 * <p>架构位置：{@code POST /api/campus/course/save} 的唯一入参，Controller 用 {@code @Validated} 触发校验，
 * 通过后由 Service 转成 Course 实体落库 —— 也就是说它不是实体，没有 @TableName，
 * 额外字段（如 color 的合法取值）也只能在这里或 Service 里管。
 *
 * <p>关键设计与坑：① {@code id} 完全不加校验注解：null 与正整数都合法，语义在 Service 里分流；
 * 但它绝不能由前端顺带传入别人的 id，归属校验必须靠 uid，不能只信这个 id；<br>
 * ② 跨字段规则（endSection ≥ startSection）用注解表达不了（需要类级自定义校验器），
 * 所以放在 Service 里判，报错是业务码而非参数校验码；<br>
 * ③ 所有 {@code @Length} 只设 max：教师、地点、备注都允许留空，
 * 加 {@code @NotBlank} 会逼用户填没意义的内容。
 */
@Data
public class CourseSaveVO {
    /** 课程 id：null = 新增，非 null = 修改 */
    // 不加注解：null 是合法的新增语义；修改时会按 (id, 当前 uid) 查一次，查不到就报权限错误
    Integer id;

    /** 课程名称 */
    // 唯一必填的文本字段：没有课名的卡片在周视图里无法辨认
    @NotBlank
    // 80 字足够放下「马克思主义基本原理概论（含实践）」这类长课名
    @Length(max = 80)
    String name;

    /** 任课教师 */
    // 允许为空（用户可能不记老师），所以只有长度上限没有 @NotBlank
    @Length(max = 50)
    String teacher;

    /** 上课地点 */
    // 自由文本，80 字足以容纳「东区三教 401（多媒体）」这类描述
    @Length(max = 80)
    String location;

    /** 星期几：1~7（周一到周日） */
    // @NotNull 必须加：null 会让前端把它当成「网格外」而静默丢弃这张卡片
    @NotNull
    // 下界 1（周一），与网格第一列对齐
    @Min(1)
    // 上界 7（周日）；超出范围不会报错但会渲染到网格外，所以必须在入口挡住
    @Max(7)
    Integer weekday;

    /** 起始节次：1~12 */
    // @NotNull：缺起始节次无法算出卡片占几行
    @NotNull
    // 1 表示第一节
    @Min(1)
    // 12 是前端周视图的行数上限，改这里必须同步改前端网格
    @Max(12)
    Integer startSection;

    /** 结束节次（含）：1~12 */
    // @NotNull：缺结束节次同样无法定位卡片高度
    @NotNull
    // 下界 1 只是注解能表达的范围，真正「≥ 起始节次」的判断在 Service
    @Min(1)
    // 上界与 startSection 保持一致，避免出现跨 12 行、超出网格的卡片
    @Max(12)
    Integer endSection;

    /** 周次描述，自由文本，如「1-16周」「单周」 */
    // 不做结构化解析，因此只有长度限制；40 字足够写「1-8周,10-16周」
    @Length(max = 40)
    String weeks;

    /** 课程卡片颜色 */
    // 只限长度不限取值：色板定义在前端，后端多一道白名单只会增加两边同步成本
    @Length(max = 20)
    String color;

    /** 备注，如考试周、教室变更 */
    // 200 字上限防止有人拿备注当正文塞大段文字，撑坏周视图卡片
    @Length(max = 200)
    String note;
}
