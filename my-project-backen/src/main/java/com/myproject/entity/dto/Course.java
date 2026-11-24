package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.myproject.entity.BaseData;
import lombok.Data;

import java.util.Date;

/**
 * 个人课程表 {@code db_course}，一门课一行。
 *
 * <p>只属于创建者本人：用户只能增删改查自己的课；管理端只读 + 删除。
 * 周视图按 {@code weekday} × ({@code startSection}~{@code endSection}) 用 CSS Grid 定位，
 * 时间范围不参与计算，只做展示。
 */
@Data
@TableName("db_course")
public class Course implements BaseData {
    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 课程所属账号 id（归属校验用） */
    Integer uid;
    /** 课程名称 */
    String name;
    /** 任课教师 */
    String teacher;
    /** 上课地点 */
    String location;
    /** 星期几：1~7（周一到周日） */
    Integer weekday;
    /** 起始节次（第几节课开始，1 起） */
    @TableField("start_section")
    Integer startSection;
    /** 结束节次（含） */
    @TableField("end_section")
    Integer endSection;
    /** 周次描述，自由文本，如「1-16周」「单周」 */
    String weeks;
    /** 课程卡片颜色（前端色板里的色值） */
    String color;
    /** 备注，如考试周、教室变更 */
    String note;
    /** 创建时间 */
    @TableField("create_time")
    Date createTime;
    /** 最后修改时间 */
    @TableField("update_time")
    Date updateTime;
}
