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
 *
 * <p>架构位置：属于「校园服务」扩展模块的持久化实体，没有对应的外部教务接口，
 * 数据完全由用户自己录入（管理端只能看和删），论文里必须写清是本地维护而非实时对接。
 *
 * <p>关键设计与坑：① {@code uid} 是归属校验的唯一依据，服务层每次改／删都要拿它跟当前登录用户比对，
 * 否则知道 id 就能改别人的课表；<br>
 * ② 节次只存「第几节」的序号，不存具体时钟时间，所以不同学校的作息差异由前端展示时决定，
 * 后端不做换算；<br>
 * ③ 该表没有逻辑删除列，删除是真删。
 */
@Data
@TableName("db_course")
public class Course implements BaseData {
    /** 主键，自增 */
    // AUTO_INCREMENT 生成；前端新增课程时 id 为空、修改时带 id，Service 据此区分 insert 与 update
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 课程所属账号 id（归属校验用） */
    // 由服务端从登录态写入，绝不接受前端传值，否则可伪造 uid 给别人的课表加课
    Integer uid;
    /** 课程名称 */
    // 列名同为 name，无需 @TableField；前端周视图格子里显示的就是它
    String name;
    /** 任课教师 */
    // 允许为空（用户可能不记老师），保存时不校验必填
    String teacher;
    /** 上课地点 */
    // 自由文本而非固定教室表，避免为演示项目额外维护一套楼宇数据
    String location;
    /** 星期几：1~7（周一到周日） */
    // 前端用它决定放在网格第几列，超出 1~7 的脏数据会渲染到网格外，所以保存时要校验范围
    Integer weekday;
    /** 起始节次（第几节课开始，1 起） */
    // 列名是下划线风格，必须显式映射；与 endSection 一起决定卡片跨几行
    @TableField("start_section")
    Integer startSection;
    /** 结束节次（含） */
    // 注意是闭区间：1~2 表示占第 1、2 节，网格里占 2 行，不是 1 行
    @TableField("end_section")
    Integer endSection;
    /** 周次描述，自由文本，如「1-16周」「单周」 */
    // 刻意不做结构化（周次区间／单双周），因为前端只把它当标签展示，解析反而增加录入负担
    String weeks;
    /** 课程卡片颜色（前端色板里的色值） */
    // 只存色值字符串，色板定义在前端；后端不校验，脏值最多让卡片变透明
    String color;
    /** 备注，如考试周、教室变更 */
    // 与 location 分开存，避免把「第 3 周改到实验楼」这类临时信息写进地点字段污染展示
    String note;
    /** 创建时间 */
    // 服务端写当前时间，前端不传；排课冲突时用来判断哪条是后加的（目前不做冲突检测）
    @TableField("create_time")
    Date createTime;
    /** 最后修改时间 */
    // 每次 update 都要刷新，排障时靠它区分「用户录错」和「前端回填错」
    @TableField("update_time")
    Date updateTime;
}
