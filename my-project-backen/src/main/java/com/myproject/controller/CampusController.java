package com.myproject.controller;

import com.myproject.entity.RestBean;
import com.myproject.entity.vo.request.CourseSaveVO;
import com.myproject.entity.vo.request.LibraryProgressSaveVO;
import com.myproject.entity.vo.response.CourseVO;
import com.myproject.entity.vo.response.LibraryResourceVO;
import com.myproject.entity.vo.response.NoticePreviewVO;
import com.myproject.entity.vo.response.NoticeVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.service.CourseService;
import com.myproject.service.LibraryService;
import com.myproject.service.NoticeService;
import com.myproject.utils.Const;
import com.myproject.utils.ControllerUtils;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.InputStream;
import java.util.List;

/**
 * 校园服务用户端接口（{@code /api/campus/**}，需登录）。
 * <p>
 * 三块内容：教务通知（只读）、我的课程表（只能动自己的）、在线图书馆（书目 + 阅读进度 + 文件流）。
 * 数据全部由管理员在 {@code /admin/campus} 本地维护，**没有对接学校系统**（AGENTS.md 坑 23）。
 */
@Validated
@RestController
@RequestMapping("/api/campus")
public class CampusController {

    @Resource
    NoticeService noticeService;

    @Resource
    CourseService courseService;

    @Resource
    LibraryService libraryService;

    @Resource
    ControllerUtils utils;

    /** 教务通知列表：置顶优先，返回摘要（列表页不返回全文） */
    @GetMapping("/notices")
    public RestBean<PageVO<NoticePreviewVO>> notices(@RequestParam(defaultValue = "1") @Min(1) int page,
                                                     @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
                                                     @RequestParam(required = false) String category,
                                                     @RequestParam(required = false) String keyword) {
        return RestBean.success(noticeService.listPublished(page, size, category, keyword));
    }

    /** 通知详情：正文是入库时 sanitize 过的 HTML，前端 v-html 渲染 */
    @GetMapping("/notices/{id}")
    public RestBean<NoticeVO> noticeDetail(@PathVariable @Min(1) int id) {
        NoticeVO vo = noticeService.getDetail(id);
        return vo == null ? RestBean.failure(400, "通知不存在") : RestBean.success(vo);
    }

    /** 我的课程表：uid 来自 JWT 过滤器写入的 request attribute，不接受前端传 uid */
    @GetMapping("/courses")
    public RestBean<List<CourseVO>> myCourses(@RequestAttribute(Const.ATTR_USER_ID) int uid) {
        return RestBean.success(courseService.listMine(uid));
    }

    /** 新增/修改自己的课程：{@code id} 为空是新增；Service 会校验归属（坑 24） */
    @PostMapping("/courses/save")
    public RestBean<Void> saveCourse(@RequestBody @Valid CourseSaveVO vo,
                                     @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        return utils.messageHandle(() -> courseService.saveCourse(uid, vo));
    }

    /** 删除自己的课程：同样校验归属，别人的课程 id 会被拒 */
    @PostMapping("/courses/delete")
    public RestBean<Void> deleteCourse(@RequestBody @Valid IdRequest body,
                                       @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        return utils.messageHandle(() -> courseService.deleteCourse(uid, body.id()));
    }

    /** 图书馆书目分页：分类 + 关键词（标题或作者），默认每页 12 条（卡片布局） */
    @GetMapping("/library")
    public RestBean<PageVO<LibraryResourceVO>> library(@RequestParam(defaultValue = "1") @Min(1) int page,
                                                       @RequestParam(defaultValue = "12") @Min(1) @Max(50) int size,
                                                       @RequestParam(required = false) String category,
                                                       @RequestParam(required = false) String keyword) {
        return RestBean.success(libraryService.list(page, size, category, keyword));
    }

    /** 「继续阅读」卡片：最近一次有阅读记录的资源的进度；没有记录时 data 为 null（前端隐藏卡片） */
    @GetMapping("/library/continue-reading")
    public RestBean<LibraryResourceVO> continueReading(@RequestAttribute(Const.ATTR_USER_ID) int uid) {
        return RestBean.success(libraryService.continueReading(uid));
    }

    /** 资源详情：附带当前用户对这一本的阅读进度 */
    @GetMapping("/library/{id}")
    public RestBean<LibraryResourceVO> libraryDetail(@PathVariable @Min(1) int id,
                                                     @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        LibraryResourceVO vo = libraryService.getDetail(uid, id);
        return vo == null ? RestBean.failure(400, "资源不存在") : RestBean.success(vo);
    }

    /** 保存阅读进度：{@code {rid,page,totalPages}}，按 (uid,rid) upsert，percent 由服务端算（坑 27） */
    @PostMapping("/library/progress")
    public RestBean<Void> saveProgress(@RequestBody @Valid LibraryProgressSaveVO body,
                                       @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        return utils.messageHandle(() -> libraryService.saveProgress(uid, body));
    }

    /**
     * 站内阅读的电子书文件流（PDF / EPUB）。走登录校验，支持 Range；PDF.js 分段加载，EPUB 整包下载。
     * <p>
     * 必须走这个端点而不是 {@code /images/**}：这里带登录校验和 Range 支持，
     * 并且返回 {@code Accept-Ranges / Content-Range}（CorsFilter 已暴露这几个头，删了 PDF.js 会加载失败，坑 26）。
     */
    @GetMapping("/library/{id}/file")
    public ResponseEntity<InputStreamResource> libraryFile(@PathVariable @Min(1) int id,
                                                @RequestHeader(value = HttpHeaders.RANGE, required = false) String range) throws Exception {
        Long size = libraryService.fileSize(id);
        if (size == null || size <= 0) return ResponseEntity.notFound().build();
        String contentType = libraryService.fileContentType(id);
        if (contentType == null) return ResponseEntity.notFound().build();

        long start = 0;
        long end = size - 1;
        boolean partial = false;
        // 解析 Range 头：支持 "bytes=start-end"、"bytes=start-"、"bytes=-suffix" 三种写法，多段只取第一段
        if (range != null && range.startsWith("bytes=")) {
            String spec = range.substring(6).split(",")[0].trim();
            String[] parts = spec.split("-", -1);
            try {
                if (parts[0].isEmpty()) {
                    long suffix = Long.parseLong(parts[1]);
                    if (suffix <= 0) return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE).build();
                    start = Math.max(size - suffix, 0);
                } else {
                    start = Long.parseLong(parts[0]);
                    if (parts.length > 1 && !parts[1].isEmpty()) end = Long.parseLong(parts[1]);
                }
            } catch (NumberFormatException e) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE).build();
            }
            // 越界或 end < start 一律 416，交给浏览器重新发起整段请求
            if (start < 0 || start >= size || end < start) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE).build();
            }
            end = Math.min(end, size - 1);
            partial = true;
        }

        long length = end - start + 1;
        InputStream stream = libraryService.openFile(id, start, length);
        if (stream == null) return ResponseEntity.notFound().build();

        ResponseEntity.BodyBuilder builder = ResponseEntity
                .status(partial ? HttpStatus.PARTIAL_CONTENT : HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, contentType)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CONTENT_LENGTH, String.valueOf(length))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline");
        if (partial) {
            builder.header(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + size);
        }
        return builder.body(new InputStreamResource(stream));
    }

    public record IdRequest(@NotNull @Min(1) Integer id) {
    }
}
