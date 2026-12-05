package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 课程表条目。
 *
 * <p>{@code uid}/{@code username} 只在管理端的全量课程列表里有意义，
 * 普通用户查自己的课表时同一份 VO 也会被返回。
 *
 * <p>职责与位置：实体层 vo.response 的视图对象，对应 DTO {@code entity/dto/Course}；
 * 由 {@code CampusController}（我的课表）与 {@code CampusAdminController}（全量课表）下发，
 * 组装统一走 {@code BaseData.asViewObject()}，只按同名字段反射拷贝，故这里的字段名必须与 DTO 逐字对齐。
 * <p>设计要点：课程表是管理员/用户本地维护的数据，**不对接学校教务系统**；前端周视图靠
 * {@code weekday} 定位列、{@code startSection}~{@code endSection} 决定跨几行（CSS Grid 显式定位），
 * 所以这三个数字必须成对下发，前端不做任何时间段解析。
 * <p>已知坑：字段全部是包装类型，库里没填的列会原样下发 null，前端定位格子前要先判空；
 * {@code username} 不是 Course 表里的列，是 Service 按 uid 批量查账号后回填的（查不到时给「未知用户」）。
 */
@Data
public class CourseVO {
    /** 课程 id；新增时不传，修改/删除时必传并据此做归属校验 */
    Integer id;
    /** 所属用户 id；普通用户接口由服务端用 token 里的 uid 回填，管理端用它区分这门课是谁的 */
    Integer uid;
    /** 所属用户名（管理端展示用）；普通用户查自己的课表时该字段为 null，前端不要依赖它 */
    String username;
    /** 课程名称，如「数据结构」 */
    String name;
    /** 任课教师，纯展示文本，可为空串（库里存 '' 而不是 null） */
    String teacher;
    /** 上课地点，如「教三 402」，纯展示文本，可为空串 */
    String location;
    /** 星期几：1~7 对应周一到周日；超出范围的值前端会落在网格外，写入时由请求 VO 卡区间 */
    Integer weekday;
    /** 起始节次：1~12 */
    Integer startSection;
    /** 结束节次（含）：1~12；等于 startSection 时是单节课，保存时校验不能早于起始节次 */
    Integer endSection;
    /** 周次描述，如「1-16周」「单周」；刻意存字符串而不拆成数字区间，以兼容单双周这类非连续写法 */
    String weeks;
    /** 卡片颜色；DTO 里存的是 #RRGGBB，合法性在 Service 保存时校验，非法值回落默认色 #409EFF */
    String color;
    /** 备注，如「带电脑」；可为空串 */
    String note;
}
