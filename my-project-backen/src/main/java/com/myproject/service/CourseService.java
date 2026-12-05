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
 *
 * <p>调用方：用户端 {@code CampusController}（{@code /api/campus/course*}，需登录），
 * 管理端 {@code CampusAdminController}（{@code /api/admin/campus/course*}，需 {@code ROLE_admin}）。
 * {@code uid} 一律由 Controller 从 JWT 解析后传入，Service 不接受前端给的 uid。
 *
 * <p>事务与缓存边界：本层不加 {@code @Transactional}——每条写操作都是单表单行
 * （{@code save} / {@code updateById} / {@code removeById}），没有跨表或不一致风险；
 * 也不做缓存，课表数据量小（一人几十行）且必须实时反映用户刚才的编辑，缓存只会带来「改了看不见」。
 *
 * <p>字段取值范围在写库前夹紧：{@code weekday} 1-7、节次 1-12、结束节次不得早于开始节次、
 * 颜色只接受 {@code #RRGGBB}（防止把任意字符串拼进前端 style）。约定用返回错误文案而不是抛异常，
 * 由 {@code ControllerUtils.messageHandle} 包成 400 交给前端 toast。
 */
public interface CourseService extends IService<Course> {

    /**
     * 查自己的全部课程，前端按 weekday 分组渲染周视图。
     *
     * <p>调用方 {@code GET /api/campus/course}。只查传入的 {@code uid}，前端拿不到别人的课表；
     * 排序在 SQL 里做（先星期后起始节次，坑 24），不要在 Controller 或前端二次排序——
     * 前端只按 weekday 分桶，桶内顺序直接沿用接口返回的顺序。
     *
     * @param uid 账号 uid
     * @return 课程列表，按星期与起始节次升序；没有课程时返回空集合而不是 null
     */
    List<CourseVO> listMine(int uid);

    /**
     * 新增或修改自己的课程（{@code vo.id} 为空是新增）。
     *
     * <p>会校验该课程是否属于当前用户，避免改别人的课表。
     *
     * <p>编辑时先按 id 回查原记录：查不到返回「课程不存在」，{@code uid} 对不上返回「无权修改别人的课程」——
     * 两步都必须做，只判 id 存在等于把任意用户的行交给任何人改。新增时不校验归属，{@code uid} 直接取入参。
     *
     * @param uid 账号 uid
     * @param vo  课程信息：名称、教师、地点、星期(1-7)、起止节次(1-12)、周次文本、颜色、备注
     * @return 成功返回 {@code null}，失败返回错误提示
     */
    String saveCourse(int uid, CourseSaveVO vo);

    /**
     * 删除自己的一门课。
     *
     * <p>和管理端的 {@link #adminDelete(int)} 不能互相替代：这里必须先回查再比对 {@code uid}，
     * 否则任何人都能凭一个自增 id 删掉别人的课（id 很容易猜）。
     *
     * @param uid 账号 uid
     * @param id  课程 id
     * @return 成功返回 {@code null}，失败返回错误提示（课程不存在／不属于当前用户）
     */
    String deleteCourse(int uid, int id);

    /**
     * 管理端分页查看所有人的课程。
     *
     * <p>调用方 {@code GET /api/admin/campus/course}。{@code keyword} 是一个关键词同时模糊匹配
     * 课程名／教师／地点（不是三个独立条件），首尾空格会先 trim；空串或 null 视为不过滤。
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
     * <p>刻意不做归属校验：能调到这里说明已经过了 {@code /api/admin/**} 的 {@code ROLE_admin} 鉴权，
     * 而管理员本来就要能清理违规课表。删除是单行 {@code removeById}，影响 0 行即视为「不存在」，
     * 不再区分「id 不存在」与「被别人抢先删掉」。
     *
     * @param id 课程 id
     * @return 成功返回 {@code null}，失败返回错误提示
     */
    String adminDelete(int id);
}
