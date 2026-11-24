package com.myproject.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.Account;
import com.myproject.entity.dto.Course;
import com.myproject.entity.vo.request.CourseSaveVO;
import com.myproject.entity.vo.response.CourseVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.mapper.AccountMapper;
import com.myproject.mapper.CourseMapper;
import com.myproject.service.CourseService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 个人课程表实现。
 *
 * <p>「我的课表」只按 {@code uid} 过滤，用户之间互不可见；
 * 管理端列表需要额外显示用户名，所以先按 uid 批量查一次账号，避免 N+1 查询。
 *
 * <p>写操作的返回约定由 {@link com.myproject.utils.ControllerUtils} 统一包装：
 * 成功 {@code null}，失败返回中文提示（code 恒为 400）。
 */
@Service
public class CourseServiceImpl extends ServiceImpl<CourseMapper, Course> implements CourseService {

    /** 课程卡片默认颜色（Element Plus 主色），前端传了非法颜色时用它兜底 */
    private static final String DEFAULT_COLOR = "#409EFF";

    @Resource
    AccountMapper accountMapper;

    /**
     * 我的课程：按星期、起始节次升序，前端周视图直接按顺序铺格子。
     */
    @Override
    public List<CourseVO> listMine(int uid) {
        return this.list(new LambdaQueryWrapper<Course>()
                .eq(Course::getUid, uid)
                .orderByAsc(Course::getWeekday)
                .orderByAsc(Course::getStartSection)).stream()
                .map(this::toVO)
                .toList();
    }

    /**
     * 新增/修改课程。
     *
     * <p>三道校验：结束节次不能早于开始节次；改已有课程时必须存在且属于当前用户
     * （否则可以用别人的 id 越权改课）；颜色只接受 {@code #RRGGBB}，防止往 CSS 里注入任意值。
     */
    @Override
    public String saveCourse(int uid, CourseSaveVO vo) {
        if (vo.getEndSection() < vo.getStartSection()) {
            return "结束节次不能早于开始节次";
        }
        Course course;
        if (vo.getId() != null) {
            // 带 id = 修改：先取出原行，顺便做归属校验
            course = this.getById(vo.getId());
            if (course == null) return "课程不存在";
            if (!course.getUid().equals(uid)) return "无权修改别人的课程";
        } else {
            // 不带 id = 新增，uid 一律取当前登录用户，不信任前端传值
            course = new Course();
            course.setUid(uid);
        }
        course.setName(vo.getName().trim());
        course.setTeacher(trim(vo.getTeacher()));
        course.setLocation(trim(vo.getLocation()));
        course.setWeekday(vo.getWeekday());
        course.setStartSection(vo.getStartSection());
        course.setEndSection(vo.getEndSection());
        course.setWeeks(trim(vo.getWeeks()));
        course.setColor(validColor(vo.getColor()) ? vo.getColor() : DEFAULT_COLOR);
        course.setNote(trim(vo.getNote()));
        boolean ok = vo.getId() == null ? this.save(course) : this.updateById(course);
        return ok ? null : "保存失败，请联系管理员";
    }

    /**
     * 删除自己的课程（同样校验归属，防止删别人的课）。
     */
    @Override
    public String deleteCourse(int uid, int id) {
        Course course = this.getById(id);
        if (course == null) return "课程不存在";
        if (!course.getUid().equals(uid)) return "无权删除别人的课程";
        return this.removeById(id) ? null : "删除失败，请联系管理员";
    }

    /**
     * 管理端分页列表：可只看某个用户，关键字匹配课程名/教师/地点。
     *
     * <p>用户名用 {@code selectBatchIds} 一次查回（当前页涉及的 uid 去重），
     * 而不是循环里逐条查。
     */
    @Override
    public PageVO<CourseVO> listAdmin(int page, int size, String keyword, Integer uid) {
        Page<Course> result = this.page(new Page<>(page, size), new LambdaQueryWrapper<Course>()
                .eq(uid != null, Course::getUid, uid)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(Course::getName, keyword)
                        .or().like(Course::getTeacher, keyword)
                        .or().like(Course::getLocation, keyword))
                .orderByAsc(Course::getUid)
                .orderByAsc(Course::getWeekday)
                .orderByAsc(Course::getStartSection));
        Map<Integer, Account> users = new HashMap<>();
        if (!result.getRecords().isEmpty()) {
            accountMapper.selectBatchIds(result.getRecords().stream().map(Course::getUid).distinct().toList())
                    .forEach(a -> users.put(a.getId(), a));
        }
        List<CourseVO> items = result.getRecords().stream().map(course -> {
            CourseVO vo = toVO(course);
            Account account = users.get(course.getUid());
            // 账号被删但课程行还在时会走到这里，给个占位而不是 null
            vo.setUsername(account != null ? account.getUsername() : "未知用户");
            return vo;
        }).toList();
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /**
     * 管理端删除任意课程（不做归属校验，权限由 {@code /api/admin/**} 的 ROLE_admin 保证）。
     */
    @Override
    public String adminDelete(int id) {
        return this.removeById(id) ? null : "课程不存在";
    }

    /** 实体转 VO：{@code asViewObject} 只按同名字段反射拷贝 */
    private CourseVO toVO(Course course) {
        return course.asViewObject(CourseVO.class);
    }

    /** 可选字段统一转成空串，避免库里出现 null 与 '' 两种「空」 */
    private String trim(String value) {
        return value == null ? "" : value.trim();
    }

    /** 只接受 6 位十六进制颜色，防止把任意字符串写进 style */
    private boolean validColor(String color) {
        return color != null && color.matches("^#[0-9a-fA-F]{6}$");
    }
}
