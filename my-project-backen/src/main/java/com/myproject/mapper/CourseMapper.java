package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Course;
import org.apache.ibatis.annotations.Mapper;

/**
 * 课程表 {@code db_course} 的数据访问层。
 *
 * <p>查课表只需按 uid 条件查询 + 按 weekday/section 排序，用 {@link BaseMapper} 即可；
 * 前端渲染网格时再按 weekday 分组。
 *
 * <p>调用方：{@code CampusController} 经 {@code CourseServiceImpl} 提供的
 * {@code /api/campus/courses}（个人课表增删改查），以及 {@code CampusAdminController}
 * 的 {@code /api/admin/campus/courses}（管理员只读 + 删除）。
 *
 * <p>权限边界在 Service：普通用户只能操作 {@code uid = 自己} 的行（改/删前先按 uid 校验归属），
 * 管理员只查不增改。所以这里不需要把 uid 拼进 SQL，但也不能在 Service 里把这条校验省掉 ——
 * 它是唯一的越权防线。
 *
 * <p>课程没有唯一约束：同一天同一节允许排多门（实验课/网课冲突是真实情况），
 * 不要为了「去重」加 unique key。
 */
@Mapper
public interface CourseMapper extends BaseMapper<Course> {
}
