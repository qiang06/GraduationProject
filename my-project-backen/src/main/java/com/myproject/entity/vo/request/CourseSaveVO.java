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
 */
@Data
public class CourseSaveVO {
    /** 课程 id：null = 新增，非 null = 修改 */
    Integer id;

    /** 课程名称 */
    @NotBlank
    @Length(max = 80)
    String name;

    /** 任课教师 */
    @Length(max = 50)
    String teacher;

    /** 上课地点 */
    @Length(max = 80)
    String location;

    /** 星期几：1~7（周一到周日） */
    @NotNull
    @Min(1)
    @Max(7)
    Integer weekday;

    /** 起始节次：1~12 */
    @NotNull
    @Min(1)
    @Max(12)
    Integer startSection;

    /** 结束节次（含）：1~12 */
    @NotNull
    @Min(1)
    @Max(12)
    Integer endSection;

    /** 周次描述，自由文本，如「1-16周」「单周」 */
    @Length(max = 40)
    String weeks;

    /** 课程卡片颜色 */
    @Length(max = 20)
    String color;

    /** 备注，如考试周、教室变更 */
    @Length(max = 200)
    String note;
}
