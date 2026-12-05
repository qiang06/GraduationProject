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
 *
 * <p>数据是本地维护的，不是对接学校教务系统（AGENTS.md 坑 23）：用户只能增删改查自己的课，
 * 管理员只读 + 删除。排序固定为「星期 → 起始节次」，前端周视图靠这个顺序直接铺格子，
 * 所以任何一处改动顺序的地方都要连带检查 ScheduleView 的渲染。
 */
@Service
public class CourseServiceImpl extends ServiceImpl<CourseMapper, Course> implements CourseService {

    /** 课程卡片默认颜色（Element Plus 主色），前端传了非法颜色时用它兜底 */
    private static final String DEFAULT_COLOR = "#409EFF";

    /** 账号 Mapper：只用于管理端列表把 uid 换成用户名，用户端接口完全不碰它 */
    @Resource
    AccountMapper accountMapper;

    /**
     * 我的课程：按星期、起始节次升序，前端周视图直接按顺序铺格子。
     */
    @Override
    public List<CourseVO> listMine(int uid) {
        // uid 由 Controller 从 JWT 里取，不接受前端传参，天然隔离了不同用户的数据
        return this.list(new LambdaQueryWrapper<Course>()
                // 只查自己的课，这一句就是全部权限控制
                .eq(Course::getUid, uid)
                // 先按星期排，周视图从左到右铺列时不用再排一次
                .orderByAsc(Course::getWeekday)
                // 同一天内按起始节次从上到下排，节次定位才不会错位（坑 24）
                .orderByAsc(Course::getStartSection)).stream()
                // 逐条转 VO：字段同名，反射拷贝就够
                .map(this::toVO)
                // toList 产出不可变列表，正好符合只读响应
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
        // 节次必须递增：结束早于开始会让周视图的格子高度算成负数
        if (vo.getEndSection() < vo.getStartSection()) {
            return "结束节次不能早于开始节次";
        }
        // 先声明，下面两个分支分别决定是「新建一行」还是「复用库里那行」
        Course course;
        // id 非空说明是编辑已有课程
        if (vo.getId() != null) {
            // 带 id = 修改：先取出原行，顺便做归属校验
            course = this.getById(vo.getId());
            // 行不存在（已被删或 id 是乱值）时必须先挡住，否则下面 set 会 NPE
            if (course == null) return "课程不存在";
            // 归属校验单独判，而不是塞进 SQL 的 where，这样能区分「不存在」和「不是你的」
            if (!course.getUid().equals(uid)) return "无权修改别人的课程";
        } else {
            // 不带 id = 新增，uid 一律取当前登录用户，不信任前端传值
            course = new Course();
            // uid 只认 JWT，忽略前端传的 uid，否则可以往别人的课表里塞课
            course.setUid(uid);
        }
        // 课程名必填（VO 上有 @NotBlank），这里再 trim 一次，防止只输入空格
        course.setName(vo.getName().trim());
        // 教师可空，统一转空串，避免库里同时存在 null 与 '' 两种「空」
        course.setTeacher(trim(vo.getTeacher()));
        // 上课地点同样可空，语义同上
        course.setLocation(trim(vo.getLocation()));
        // 星期几（1-7），范围由 VO 的校验注解保证，这里直接存
        course.setWeekday(vo.getWeekday());
        // 起始节次，与结束节次一起决定周视图格子占几行
        course.setStartSection(vo.getStartSection());
        // 结束节次，必须不小于起始节次，前面已校验
        course.setEndSection(vo.getEndSection());
        // 周次是自由文本（如「1-16周」），不能枚举校验，只能 trim
        course.setWeeks(trim(vo.getWeeks()));
        // 颜色只接受 #RRGGBB，非法值回退主色，防止把任意字符串写进 style 造成样式注入
        course.setColor(validColor(vo.getColor()) ? vo.getColor() : DEFAULT_COLOR);
        // 备注可空，同样归一成空串
        course.setNote(trim(vo.getNote()));
        // 新增走 save（插入全字段），编辑走 updateById（只更新非 null 字段）
        boolean ok = vo.getId() == null ? this.save(course) : this.updateById(course);
        // ok 为 false 说明影响行数为 0，基本只有数据库异常，交给统一文案
        return ok ? null : "保存失败，请联系管理员";
    }

    /**
     * 删除自己的课程（同样校验归属，防止删别人的课）。
     */
    @Override
    public String deleteCourse(int uid, int id) {
        // 先取原行：既判存在，也拿 uid 做归属校验
        Course course = this.getById(id);
        // 已被删掉时给出明确提示，不要静默当作成功
        if (course == null) return "课程不存在";
        // 只允许删自己的课；管理员走 adminDelete，不走这条路径
        if (!course.getUid().equals(uid)) return "无权删除别人的课程";
        // 个人课表没有软删除需求，直接物理删；false 说明并发下已被别人删掉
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
        // 条件式分页：condition 为 false 时该条件不会拼进 SQL，用来做「可选筛选」
        Page<Course> result = this.page(new Page<>(page, size), new LambdaQueryWrapper<Course>()
                // uid 为空表示看全部用户，非空则只看这个人的课表
                .eq(uid != null, Course::getUid, uid)
                // 关键字整体包一层 and，否则里面的 or 会和外层条件串味，变成「任意课 or 含关键字的课」
                .and(StringUtils.hasText(keyword), w -> w
                        // 课程名模糊匹配
                        .like(Course::getName, keyword)
                        // 或者教师名命中（管理端常按老师查课）
                        .or().like(Course::getTeacher, keyword)
                        // 或者上课地点命中
                        .or().like(Course::getLocation, keyword))
                // 先按用户分组，同一个人的课排在一起，方便管理员核对
                .orderByAsc(Course::getUid)
                // 再按星期，与用户端顺序保持一致
                .orderByAsc(Course::getWeekday)
                // 同一天内按起始节次，保证节次顺序直观
                .orderByAsc(Course::getStartSection));
        // uid → 账号，只在本次请求内有效的缓存
        Map<Integer, Account> users = new HashMap<>();
        // 空页时不必查库，也避免 selectBatchIds 收到空集合拼出 in () 语法错误
        if (!result.getRecords().isEmpty()) {
            // 当前页涉及的 uid 去重后一次查回，避免逐条 N+1 查询
            accountMapper.selectBatchIds(result.getRecords().stream().map(Course::getUid).distinct().toList())
                    // 放进缓存，键是账号主键
                    .forEach(a -> users.put(a.getId(), a));
        }
        // 逐条转 VO 并补上用户名
        List<CourseVO> items = result.getRecords().stream().map(course -> {
            // 先做同名字段拷贝，课程本身的字段都在这一步就位
            CourseVO vo = toVO(course);
            // 从刚才的缓存里取作者账号，不再逐条查库
            Account account = users.get(course.getUid());
            // 账号被删但课程行还在时会走到这里，给个占位而不是 null
            vo.setUsername(account != null ? account.getUsername() : "未知用户");
            // 返回补全后的 VO 交给 stream 收集
            return vo;
        }).toList();
        // total/pages 用 SQL 分页的原值，前端分页器直接拿来算页数
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /**
     * 管理端删除任意课程（不做归属校验，权限由 {@code /api/admin/**} 的 ROLE_admin 保证）。
     */
    @Override
    public String adminDelete(int id) {
        // 能走到这里说明已通过 ROLE_admin 鉴权，所以不再判归属；false 表示 id 根本不存在
        return this.removeById(id) ? null : "课程不存在";
    }

    /** 实体转 VO：{@code asViewObject} 只按同名字段反射拷贝 */
    private CourseVO toVO(Course course) {
        // 反射拷贝同名字段，两边字段缺失会静默跳过，所以新增字段要同时改实体和 VO（坑 6）
        return course.asViewObject(CourseVO.class);
    }

    /** 可选字段统一转成空串，避免库里出现 null 与 '' 两种「空」 */
    private String trim(String value) {
        // 三元兜底：null 直接变空串，否则 trim 会 NPE
        return value == null ? "" : value.trim();
    }

    /** 只接受 6 位十六进制颜色，防止把任意字符串写进 style */
    private boolean validColor(String color) {
        // 必须带 # 且正好 6 位，matches 是整串匹配，所以不用加 .*
        return color != null && color.matches("^#[0-9a-fA-F]{6}$");
    }
}
