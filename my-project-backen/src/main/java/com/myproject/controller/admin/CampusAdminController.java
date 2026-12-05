package com.myproject.controller.admin;

import com.myproject.entity.RestBean;
import com.myproject.entity.vo.request.CourseSaveVO;
import com.myproject.entity.vo.request.LibrarySaveVO;
import com.myproject.entity.vo.request.NoticeSaveVO;
// 出参 VO 全是前端表格/表单直接渲染的结构，没有自建的包装类。
import com.myproject.entity.vo.response.CourseVO;
import com.myproject.entity.vo.response.LibraryFileVO;
import com.myproject.entity.vo.response.LibraryResourceVO;
import com.myproject.entity.vo.response.NoticeVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.service.CourseService;
// 业务层三个 Service 各自对应一个 tab，本类只做参数校验与结果包装，不写业务规则。
import com.myproject.service.LibraryService;
import com.myproject.service.NoticeService;
import com.myproject.utils.ControllerUtils;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
// 校验注解全部加在方法参数上，配合类上的 @Validated 才能对 @RequestParam 生效。
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
// 参数来源注解：@RequestParam 取 query，@RequestBody 取 JSON 体，两者在本类里没有混用过。
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
// java.io 只用到 IOException，与上面的 Spring 注解分属不同来源，单独一组。
import java.io.IOException;

/**
 * 管理端「校园服务」维护接口（前缀 {@code /api/admin/campus}，需要 {@code ROLE_admin}）。
 *
 * <p>三个子模块与前端 {@code AdminCampus.vue} 的三个 tab 一一对应：
 * 教务通知、课程表、图书馆。学校没有开放教务/图书馆接口，
 * 这些数据全部由管理员在这里本地维护（见坑 23）。
 *
 * <p>课程表是**个人数据**，管理端只有「查看 + 删除」，没有新增/修改 ——
 * 课程是学生自己加的，管理员不该替学生排课（见坑 24）。
 *
 * <p>唯一的二进制入口是本类末尾的 {@code /library/file}：它绕开了普通 JSON 接口那一套，
 * 直接用 {@code MultipartFile} 接流，由 {@code LibraryService.uploadFile} 负责大小、文件头、
 * EPUB 良构性三重校验，所以这里的 catch 必须区分「用户传错文件」和「服务端 IO 出错」两类。
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/admin/campus")
public class CampusAdminController {

    /** 教务通知业务层（本地维护的 db_notice，不是学校系统的实时数据） */
    @Resource
    NoticeService noticeService;

    /** 课程表业务层：管理端只用 listAdmin / adminDelete 两个方法 */
    @Resource
    CourseService courseService;

    /** 图书馆业务层：资源增删改查 + 电子书上传 + 进度级联清理 */
    @Resource
    LibraryService libraryService;

    /** 把 Service 返回的「null=成功 / 字符串=失败原因」转成 RestBean */
    @Resource
    ControllerUtils utils;

    // ==================== 教务通知 ====================

    /** 通知列表（管理端要正文全文，用于编辑回填，见 {@code NoticeService.listAdmin}） */
    @GetMapping("/notices") // GET 只读，参数全在 query 上，方便前端直接刷新/收藏链接
    public RestBean<PageVO<NoticeVO>> notices(@RequestParam(defaultValue = "1") @Min(1) int page, // 页码，从 1 开始，0 或负数会被 @Min 拦成 400
                                              @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size, // 每页条数，上限 50 防止一次拉全表
                                              @RequestParam(required = false) String category, // 分类过滤，空串/不传表示全部分类
                                              @RequestParam(required = false) String keyword) { // 标题关键字，Service 里拼 LIKE，不传就不加条件
        // 与用户端 /api/campus/notices 的区别：这里不过滤 content，直接返回全部正文，供编辑框回填
        return RestBean.success(noticeService.listAdmin(page, size, category, keyword));
    }

    /** 新增/编辑通知：{@code id} 为空是新增，非空是编辑 */
    @PostMapping("/notices/save") // 新增和编辑共用一个接口，靠 body 里有没有 id 区分
    public RestBean<Void> saveNotice(@RequestBody @Valid NoticeSaveVO vo) {
        // @Valid 先校验必填项（标题/分类/正文），通过后再交给 Service 落库并做 HTML 净化
        return utils.messageHandle(() -> noticeService.saveNotice(vo));
    }

    /** 删除通知 */
    @PostMapping("/notices/delete") // 用 POST 而不是 DELETE：统一走 JSON body，免得 id 拼在 URL 上被日志记下来
    public RestBean<Void> deleteNotice(@RequestBody @Valid IdRequest body) {
        // id 由 IdRequest 的 @Min(1) 拦住 0 与负数，避免生成 "WHERE id<=0" 这种全表条件
        return utils.messageHandle(() -> noticeService.deleteNotice(body.id()));
    }

    /** 置顶/取消置顶（列表排序是置顶优先 + 发布时间倒序） */
    @PostMapping("/notices/top") // 置顶是幂等赋值（set top=?），重复点同状态不会出错
    public RestBean<Void> topNotice(@RequestBody @Valid TopRequest body) {
        // top 用 Boolean 而不是 boolean：前端漏传时要报 400，不能被默认成 false 悄悄取消置顶
        return utils.messageHandle(() -> noticeService.setTop(body.id(), body.top()));
    }

    // ==================== 课程表（只读 + 删除） ====================

    /**
     * 全部用户的课程，可按关键字（课程名/教师/地点）或 {@code uid} 过滤。
     */
    @GetMapping("/courses") // 只读：课程是学生自己的数据，管理端没有对应的新增/修改接口
    public RestBean<PageVO<CourseVO>> courses(@RequestParam(defaultValue = "1") @Min(1) int page, // 页码，同样是 1 基
                                              @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size, // 每页条数，管理端表格默认 10
                                              @RequestParam(required = false) String keyword, // 关键字同时匹配课程名/教师/地点，三选一命中即可
                                              @RequestParam(required = false) Integer uid) { // 只看某个学生的课表；不传则查全部用户
        // uid 为空表示查所有人的课，非空则只看某个学生的课表（排查「学生说课表不对」时用得上）
        return RestBean.success(courseService.listAdmin(page, size, keyword, uid));
    }

    /** 删除任意用户的课程（不做归属校验，权限已由 ROLE_admin 保证） */
    @PostMapping("/courses/delete") // 管理端删除，不校验课程归属
    public RestBean<Void> deleteCourse(@RequestBody @Valid IdRequest body) {
        // 走 adminDelete 而不是用户端的 deleteCourse，后者会带 uid 条件做归属校验
        return utils.messageHandle(() -> courseService.adminDelete(body.id()));
    }

    // ==================== 图书馆 ====================

    /** 资源列表（管理端） */
    @GetMapping("/library") // 与用户端的差别：这里能看到只有外链、没上传文件的资源，也会显示 fileSize
    public RestBean<PageVO<LibraryResourceVO>> library(@RequestParam(defaultValue = "1") @Min(1) int page, // 页码，1 基
                                                       @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size, // 每页条数，上限 50
                                                       @RequestParam(required = false) String category, // 分类过滤（文学/计算机…），空表示全部
                                                       @RequestParam(required = false) String keyword) { // 标题/作者关键字，Service 内拼 LIKE
        // 返回 VO 里含 fileUrl/fileSize/fileType，编辑时据此判断「是否已上传站内电子书」
        return RestBean.success(libraryService.listAdmin(page, size, category, keyword));
    }

    /** 新增/编辑资源；{@code fileUrl/fileSize/fileType} 由下面的上传接口给出，随表单一并带回 */
    @PostMapping("/library/save") // JSON 保存，体积很小；电子书本体走下面的独立上传接口，不塞进这里
    public RestBean<Void> saveLibrary(@RequestBody @Valid LibrarySaveVO vo) {
        // 保存时 Service 会校验外链必须是 http/https，并处理封面相对路径
        return utils.messageHandle(() -> libraryService.saveResource(vo));
    }

    /**
     * 上传站内阅读用的电子书（≤50MB，表单字段 {@code file}）。
     *
     * <p>服务端会校验：PDF 看 {@code %PDF-} 文件头；EPUB 看 zip 里的
     * {@code mimetype} **并且**用 {@code EpubValidator} 检查内嵌 xhtml/opf/ncx 的 XML 良构性
     * （坏书直接 400 并指出文件名与行号，否则会在阅读器里报
     * "Extra content at the end of the document"，见坑 33）。
     *
     * @return {@code {path, size, type}}，保存资源时原样带回 {@code fileUrl/fileSize/fileType}
     */
    @PostMapping("/library/file") // multipart/form-data，字段名固定 file，大小上限由 application.yml 的 multipart 配置兜住
    public RestBean<LibraryFileVO> uploadLibraryFile(@RequestParam("file") MultipartFile file) {
        try { // 校验失败与 IO 失败要给出不同状态码，所以两段 catch 分开写，不合并成 Exception
            // 正常路径：Service 校验通过后写 MinIO study/library/，返回相对路径 + 字节数 + pdf/epub
            return RestBean.success(libraryService.uploadFile(file));
        } catch (IllegalArgumentException e) {
            // 校验类错误（文件头不对、XML 不合法）统一是 400，消息直接给用户看
            return RestBean.failure(400, e.getMessage());
        } catch (IOException e) {
            // IO 异常是 MinIO 不可达/磁盘满之类的服务端问题：先记完整栈，再把消息回给前端便于排查
            log.error("图书馆 PDF 上传失败", e);
            // 这类错误不是用户能改的，仍然返回 500，避免前端误以为是「文件格式不对」
            return RestBean.failure(500, e.getMessage());
        }
    }

    /** 删除资源，同时清掉 MinIO 里的电子书文件与该资源的阅读进度 */
    @PostMapping("/library/delete") // 只传 id，级联清理交给 Service 的事务
    public RestBean<Void> deleteLibrary(@RequestBody @Valid IdRequest body) {
        // 删资源是一组级联操作（文件 + db_library_progress + 资源行），全部在 Service 的事务里做
        return utils.messageHandle(() -> libraryService.deleteResource(body.id()));
    }

    /** 通用请求体：{@code {"id": ...}} */
    // 用包装类型 Integer 而不是 int：漏传 id 时能变成 400「不能为 null」，
    // 而不是被默认成 0 之后执行一条打不中任何行的 UPDATE/DELETE
    public record IdRequest(@NotNull @Min(1) Integer id) { // record 自带全参构造 + getter，Jackson 直接反序列化，不用额外写 bean
    }

    /** 置顶请求体：{@code {"id": ..., "top": true|false}} */
    public record TopRequest(@NotNull @Min(1) Integer id, @NotNull Boolean top) { // top 必填：置顶和取消置顶都是显式动作，不接受「不传就当 false」
    }
}
