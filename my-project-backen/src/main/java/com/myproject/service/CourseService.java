package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.Course;
import com.myproject.entity.vo.request.CourseSaveVO;
import com.myproject.entity.vo.response.CourseVO;
import com.myproject.entity.vo.response.PageVO;

import java.util.List;

/**
 * 个人课程表的业务接口（校园服务，数据由用户自己维护）。
 *
 * <p>学校没有开放教务接口，课表完全靠用户手工录入：普通用户只能增删改查自己的课，
 * 管理员只能查看和删除（不能替别人排课）。
 */
public interface CourseService extends IService<Course> {

    /**
     * 查自己的全部课程，前端按 weekday 分组渲染周视图。
     *
     * @param uid 账号 uid
     * @return 课程列表，按星期与起始节次升序
     */
    List<CourseVO> listMine(int uid);

    /**
     * 新增或修改自己的课程（{@code vo.id} 为空是新增）。
     *
     * <p>会校验该课程是否属于当前用户，避免改别人的课表。
     *
     * @param uid 账号 uid
     * @param vo  课程信息：名称、教师、地点、星期(1-7)、起止节次(1-12)、周次文本、颜色、备注
     * @return 成功返回 {@code null}，失败返回错误提示
     */
    String saveCourse(int uid, CourseSaveVO vo);

    /**
     * 删除自己的一门课。
     *
     * @param uid 账号 uid
     * @param id  课程 id
     * @return 成功返回 {@code null}，失败返回错误提示（课程不存在／不属于当前用户）
     */
    String deleteCourse(int uid, int id);

    /**
     * 管理端分页查看所有人的课程。
     *
     * @param page    页码
     * @param size    每页条数（上限由分页插件限制为 50）
     * @param keyword 可选，按课程名／教师／地点模糊搜索
     * @param uid     可选，只看某个用户的课程
     * @return 分页结果
     */
    PageVO<CourseVO> listAdmin(int page, int size, String keyword, Integer uid);

    /**
     * 管理端删除任意课程。
     *
     * @param id 课程 id
     * @return 成功返回 {@code null}，失败返回错误提示
     */
    String adminDelete(int id);
}
