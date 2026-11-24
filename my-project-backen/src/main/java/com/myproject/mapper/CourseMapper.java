package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Course;
import org.apache.ibatis.annotations.Mapper;

/**
 * 课程表 {@code db_course} 的数据访问层。
 *
 * <p>查课表只需按 uid 条件查询 + 按 weekday/section 排序，用 {@link BaseMapper} 即可；
 * 前端渲染网格时再按 weekday 分组。
 */
@Mapper
public interface CourseMapper extends BaseMapper<Course> {
}
