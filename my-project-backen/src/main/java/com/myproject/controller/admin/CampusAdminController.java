package com.myproject.controller.admin;

import com.myproject.entity.RestBean;
import com.myproject.entity.vo.request.CourseSaveVO;
import com.myproject.entity.vo.request.LibrarySaveVO;
import com.myproject.entity.vo.request.NoticeSaveVO;
import com.myproject.entity.vo.response.CourseVO;
import com.myproject.entity.vo.response.LibraryFileVO;
import com.myproject.entity.vo.response.LibraryResourceVO;
import com.myproject.entity.vo.response.NoticeVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.service.CourseService;
import com.myproject.service.LibraryService;
import com.myproject.service.NoticeService;
import com.myproject.utils.ControllerUtils;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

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
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/admin/campus")
public class CampusAdminController {

    @Resource
    NoticeService noticeService;

    @Resource
    CourseService courseService;

    @Resource
    LibraryService libraryService;

    /** 把 Service 返回的「null=成功 / 字符串=失败原因」转成 RestBean */
    @Resource
    ControllerUtils utils;

    // ==================== 教务通知 ====================

    /** 通知列表（管理端要正文全文，用于编辑回填，见 {@code NoticeService.listAdmin}） */
    @GetMapping("/notices")
    public RestBean<PageVO<NoticeVO>> notices(@RequestParam(defaultValue = "1") @Min(1) int page,
                                              @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
                                              @RequestParam(required = false) String category,
                                              @RequestParam(required = false) String keyword) {
        return RestBean.success(noticeService.listAdmin(page, size, category, keyword));
    }

    /** 新增/编辑通知：{@code id} 为空是新增，非空是编辑 */
    @PostMapping("/notices/save")
    public RestBean<Void> saveNotice(@RequestBody @Valid NoticeSaveVO vo) {
        return utils.messageHandle(() -> noticeService.saveNotice(vo));
    }

    /** 删除通知 */
    @PostMapping("/notices/delete")
    public RestBean<Void> deleteNotice(@RequestBody @Valid IdRequest body) {
        return utils.messageHandle(() -> noticeService.deleteNotice(body.id()));
    }

    /** 置顶/取消置顶（列表排序是置顶优先 + 发布时间倒序） */
    @PostMapping("/notices/top")
    public RestBean<Void> topNotice(@RequestBody @Valid TopRequest body) {
        return utils.messageHandle(() -> noticeService.setTop(body.id(), body.top()));
    }

    // ==================== 课程表（只读 + 删除） ====================

    /**
     * 全部用户的课程，可按关键字（课程名/教师/地点）或 {@code uid} 过滤。
     */
    @GetMapping("/courses")
    public RestBean<PageVO<CourseVO>> courses(@RequestParam(defaultValue = "1") @Min(1) int page,
                                              @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(required = false) Integer uid) {
        return RestBean.success(courseService.listAdmin(page, size, keyword, uid));
    }

    /** 删除任意用户的课程（不做归属校验，权限已由 ROLE_admin 保证） */
    @PostMapping("/courses/delete")
    public RestBean<Void> deleteCourse(@RequestBody @Valid IdRequest body) {
        return utils.messageHandle(() -> courseService.adminDelete(body.id()));
    }

    // ==================== 图书馆 ====================

    /** 资源列表（管理端） */
    @GetMapping("/library")
    public RestBean<PageVO<LibraryResourceVO>> library(@RequestParam(defaultValue = "1") @Min(1) int page,
                                                       @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
                                                       @RequestParam(required = false) String category,
                                                       @RequestParam(required = false) String keyword) {
        return RestBean.success(libraryService.listAdmin(page, size, category, keyword));
    }

    /** 新增/编辑资源；{@code fileUrl/fileSize/fileType} 由下面的上传接口给出，随表单一并带回 */
    @PostMapping("/library/save")
    public RestBean<Void> saveLibrary(@RequestBody @Valid LibrarySaveVO vo) {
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
    @PostMapping("/library/file")
    public RestBean<LibraryFileVO> uploadLibraryFile(@RequestParam("file") MultipartFile file) {
        try {
            return RestBean.success(libraryService.uploadFile(file));
        } catch (IllegalArgumentException e) {
            // 校验类错误（文件头不对、XML 不合法）统一是 400，消息直接给用户看
            return RestBean.failure(400, e.getMessage());
        } catch (IOException e) {
            log.error("图书馆 PDF 上传失败", e);
            return RestBean.failure(500, e.getMessage());
        }
    }

    /** 删除资源，同时清掉 MinIO 里的电子书文件与该资源的阅读进度 */
    @PostMapping("/library/delete")
    public RestBean<Void> deleteLibrary(@RequestBody @Valid IdRequest body) {
        return utils.messageHandle(() -> libraryService.deleteResource(body.id()));
    }

    /** 通用请求体：{@code {"id": ...}} */
    public record IdRequest(@NotNull @Min(1) Integer id) {
    }

    /** 置顶请求体：{@code {"id": ..., "top": true|false}} */
    public record TopRequest(@NotNull @Min(1) Integer id, @NotNull Boolean top) {
    }
}
