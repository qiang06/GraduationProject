package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 课程表条目。
 *
 * <p>{@code uid}/{@code username} 只在管理端的全量课程列表里有意义，
 * 普通用户查自己的课表时同一份 VO 也会被返回。
 */
@Data
public class CourseVO {
    /** 课程 id */
    Integer id;
    /** 所属用户 id */
    Integer uid;
    /** 所属用户名（管理端展示用） */
    String username;
    /** 课程名称 */
    String name;
    /** 任课教师 */
    String teacher;
    /** 上课地点 */
    String location;
    /** 星期几：1~7 */
    Integer weekday;
    /** 起始节次：1~12 */
    Integer startSection;
    /** 结束节次（含）：1~12 */
    Integer endSection;
    /** 周次描述，如「1-16周」 */
    String weeks;
    /** 卡片颜色 */
    String color;
    /** 备注 */
    String note;
}
