package com.myproject.controller;

// 统一响应壳：本类除文件流外全部返回 RestBean<T>，前端 defaultFailure 只认它的 code / message。
import com.myproject.entity.RestBean;
// 两个入参 VO（都是 @RequestBody 表单）：课程保存、阅读进度保存，字段约束写在 VO 上而不是 Controller 里。
import com.myproject.entity.vo.request.CourseSaveVO;
import com.myproject.entity.vo.request.LibraryProgressSaveVO;
// 五个出参 VO：前四个直接对应用列表/详情卡片，PageVO 是通用分页壳（总数 + 当前页 + 每页条数 + 总页数）。
import com.myproject.entity.vo.response.CourseVO;
import com.myproject.entity.vo.response.LibraryResourceVO;
import com.myproject.entity.vo.response.NoticePreviewVO;
import com.myproject.entity.vo.response.NoticeVO;
import com.myproject.entity.vo.response.PageVO;
// 三块业务的 Service：通知只读、课程按 uid 校验归属、图书馆连带阅读进度与文件流。
import com.myproject.service.CourseService;
import com.myproject.service.LibraryService;
import com.myproject.service.NoticeService;
// 工具：Const 提供 request attribute 的键名（ATTR_USER_ID），ControllerUtils 把「null=成功 / 字符串=失败」转成 RestBean。
import com.myproject.utils.Const;
import com.myproject.utils.ControllerUtils;
// jakarta 注解：@Resource 注入，其余几个是参数校验（分页 size 上限 50 就靠这里的 Max 兜住）。
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
// Spring 的 I/O 与 HTTP 类型：文件流要 InputStreamResource + ResponseEntity，206/416 要用 HttpStatus。
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
// @Validated 只贴在类上，却决定方法参数里的 @Min/@Max 是否生效，所以必须单独 import，不能省。
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
// 剩下四个：@RequestHeader 取 Range 头，@RequestParam 收查询参数，@RequestMapping/@RestController 定路径与 JSON 序列化。
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// java.* 单独一组：InputStream 是文件流的负载类型，List 只出现在课表与分页出参里。
import java.io.InputStream;
import java.util.List;

/**
 * 校园服务用户端接口（{@code /api/campus/**}，需登录）。
 * <p>
 * 三块内容：教务通知（只读）、我的课程表（只能动自己的）、在线图书馆（书目 + 阅读进度 + 文件流）。
 * 数据全部由管理员在 {@code /admin/campus} 本地维护，**没有对接学校系统**（AGENTS.md 坑 23）。
 * <p>
 * 本类里所有「是谁」都从 {@link RequestAttribute} 的 uid 取（由 {@code JwtAuthorizeFilter} 写入），
 * 绝不从请求体或查询参数收 uid —— 否则改个参数就能操作别人的课表与阅读进度。
 * 分页参数统一用 {@code @Min/@Max} 兜底（size 上限 50），防止前端传 size=100000 把库拖死。
 * 唯一返回 {@link ResponseEntity} 而不是 {@link RestBean} 的是电子书文件流：它要写二进制、要支持 Range 206，
 * 还要带 Content-Range 等响应头，塞进统一 JSON 结构就没法给 PDF.js 分段加载了。
 */
// @Validated 不是可有可无的装饰：只有类上有它，方法参数上的 @Min/@Max 才会在进方法体前被校验，
// 去掉它等于把「每页最多 50 条」这类上限悄悄放开，请求会直接进到 SQL 分页。
@Validated
@RestController
@RequestMapping("/api/campus")
public class CampusController {

    /** 教务通知业务：列表（置顶优先、带摘要）与详情 */
    @Resource
    NoticeService noticeService;

    /** 课程表业务：只读写当前用户自己的 db_course 行 */
    @Resource
    CourseService courseService;

    /** 图书馆业务：书目分页、详情带进度、进度 upsert、MinIO 文件流 */
    @Resource
    LibraryService libraryService;

    /** 通用小工具：把「返回错误信息字符串」的 Service 方法包成 RestBean，与认证接口保持同一套约定 */
    @Resource
    ControllerUtils utils;

    /** 教务通知列表：置顶优先，返回摘要（列表页不返回全文） */
    @GetMapping("/notices")
    public RestBean<PageVO<NoticePreviewVO>> notices(@RequestParam(defaultValue = "1") @Min(1) int page,
                                                     @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
                                                     @RequestParam(required = false) String category,
                                                     @RequestParam(required = false) String keyword) {
        // 参数校验交给 @Validated（页码至少 1、每页 1~50 条），这里直接透传查询条件；
        // category/keyword 为 null 表示不过滤，具体 LIKE 与置顶排序在 Service 里拼
        // 准确地说：category 是自由文本精确匹配（管理员在后台手填，没有枚举可校验），keyword 只 LIKE 标题；
        // 排序是 top 倒序 → publishTime 倒序 → id 倒序，同一秒批量导入时也不会让分页重现或漏行
        return RestBean.success(noticeService.listPublished(page, size, category, keyword));
    }

    /** 通知详情：正文是入库时 sanitize 过的 HTML，前端 v-html 渲染 */
    @GetMapping("/notices/{id}")
    public RestBean<NoticeVO> noticeDetail(@PathVariable @Min(1) int id) {
        // 先查再用，避免「查不到」和「查到空对象」两种情况的语义混在一起
        NoticeVO vo = noticeService.getDetail(id);
        // 查不到时返回 400 而不是 200 + null：前端 defaultFailure 会直接 toast「通知不存在」，
        // 不用在页面里额外判空；这条通知被管理员删掉后旧链接就是走这个分支
        // 正文读出来时 Service 会再过一遍白名单（入库已经洗过一次），这里是交给前端 v-html 渲染前的最后一层
        return vo == null ? RestBean.failure(400, "通知不存在") : RestBean.success(vo);
    }

    /** 我的课程表：uid 来自 JWT 过滤器写入的 request attribute，不接受前端传 uid */
    @GetMapping("/courses")
    public RestBean<List<CourseVO>> myCourses(@RequestAttribute(Const.ATTR_USER_ID) int uid) {
        // 课表数据量小（一门课一行），一次全返回，前端按 weekday/section 自己铺周视图网格，不做分页
        // 顺序（weekday 升序 → startSection 升序）由 Service 的 orderBy 定好，Controller 不再排序
        return RestBean.success(courseService.listMine(uid));
    }

    /** 新增/修改自己的课程：{@code id} 为空是新增；Service 会校验归属（坑 24） */
    @PostMapping("/courses/save")
    public RestBean<Void> saveCourse(@RequestBody @Valid CourseSaveVO vo,
                                     @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        // 新增与修改复用同一个接口：由 vo 里的 id 是否为空决定走 insert 还是 update；
        // 归属校验（这门课是不是当前用户的）必须在 Service 里做，Controller 只负责把 uid 传下去
        // 返回 null 就 200（空 body），返回字符串就 400 + 那句中文提示，具体文案由 Service 决定，这里不重复拼
        return utils.messageHandle(() -> courseService.saveCourse(uid, vo));
    }

    /** 删除自己的课程：同样校验归属，别人的课程 id 会被拒 */
    @PostMapping("/courses/delete")
    public RestBean<Void> deleteCourse(@RequestBody @Valid IdRequest body,
                                       @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        // 单独抽一个 record 装 id，是为了能加 @NotNull/@Min 校验；如果直接用 @RequestParam int id，
        // 少传参数会变成框架层的 400（提示不友好），这里能给出 VO 上的中文校验消息
        // 归属校验同样在 Service：拿别人的课程 id 来删会得到「无权删除别人的课程」，不会静默成功
        return utils.messageHandle(() -> courseService.deleteCourse(uid, body.id()));
    }

    /** 图书馆书目分页：分类 + 关键词（标题或作者），默认每页 12 条（卡片布局） */
    @GetMapping("/library")
    public RestBean<PageVO<LibraryResourceVO>> library(@RequestParam(defaultValue = "1") @Min(1) int page,
                                                       @RequestParam(defaultValue = "12") @Min(1) @Max(50) int size,
                                                       @RequestParam(required = false) String category,
                                                       @RequestParam(required = false) String keyword) {
        // 默认 12 条对应前端三列卡片布局（每行 4 张 × 3 行），不需要前端再传 size
        // 关键词在 Service 里是 AND (title LIKE ? OR author LIKE ?)，再与 category 的 eq 相与，分类条件不会被 OR 掉；
        // 排序 update_time 倒序 + id 倒序，同一秒写入多条时翻页也不会重复或漏项
        return RestBean.success(libraryService.list(page, size, category, keyword));
    }

    /** 「继续阅读」卡片：最近一次有阅读记录的资源的进度；没有记录时 data 为 null（前端隐藏卡片） */
    @GetMapping("/library/continue-reading")
    public RestBean<LibraryResourceVO> continueReading(@RequestAttribute(Const.ATTR_USER_ID) int uid) {
        // 路径写死成 continue-reading 而没跟 {id} 冲突：Spring 的精确路径优先于占位符匹配，
        // 但仍然不要把它挪到 /library/{id} 之后依赖这个规则，容易被后人改坏
        // 没有进度、或那本书只剩外链没有站内文件时 Service 返回 null，data 就是 null，前端据此隐藏卡片而不是报错
        return RestBean.success(libraryService.continueReading(uid));
    }

    /** 资源详情：附带当前用户对这一本的阅读进度 */
    @GetMapping("/library/{id}")
    public RestBean<LibraryResourceVO> libraryDetail(@PathVariable @Min(1) int id,
                                                     @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        // 详情要带上「我读到第几页」，所以必须传 uid 进去让 Service 一起查出 LibraryProgress
        LibraryResourceVO vo = libraryService.getDetail(uid, id);
        // vo 里的 progress 为 null 表示这本还没读过，前端据此把按钮写成「在线阅读」而不是「继续阅读」
        // 资源被管理员删除后旧链接会落到这里，返回 400 让前端提示而不是渲染空白页
        return vo == null ? RestBean.failure(400, "资源不存在") : RestBean.success(vo);
    }

    /** 保存阅读进度：{@code {rid,page,totalPages}}，按 (uid,rid) upsert，percent 由服务端算（坑 27） */
    @PostMapping("/library/progress")
    public RestBean<Void> saveProgress(@RequestBody @Valid LibraryProgressSaveVO body,
                                       @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        // 前端翻页后防抖 1 秒调用一次；Service 用 INSERT ... ON DUPLICATE KEY UPDATE，
        // 所以这里不需要先查询是否已有记录，并发翻页也不会撞唯一键
        // page/totalPages 的夹紧与 percent 计算都在 Service：总页数兜底 1，EPUB 首帧传 0 也不会除零；
        // 只有「有站内文件的书」才收进度，纯外链书会返回「资源不存在或没有阅读文件」
        return utils.messageHandle(() -> libraryService.saveProgress(uid, body));
    }

    /**
     * 站内阅读的电子书文件流（PDF / EPUB）。走登录校验，支持 Range；PDF.js 分段加载，EPUB 整包下载。
     * <p>
     * 必须走这个端点而不是 {@code /images/**}：这里带登录校验和 Range 支持，
     * 并且返回 {@code Accept-Ranges / Content-Range}（CorsFilter 已暴露这几个头，删了 PDF.js 会加载失败，坑 26）。
     *
     * @param id    资源 id，必须指向已上传 file_url 的书目
     * @param range 浏览器/PDF.js 发来的 Range 头，形如 {@code bytes=0-1023}，可为空（整包下载）
     * @return 200 全量、206 部分内容、404 文件不存在、416 Range 不合法
     * @throws Exception MinIO 取流失败时向上抛，由全局异常处理器兜底
     */
    @GetMapping("/library/{id}/file")
    public ResponseEntity<InputStreamResource> libraryFile(@PathVariable @Min(1) int id,
                                                @RequestHeader(value = HttpHeaders.RANGE, required = false) String range) throws Exception {
        // 先只取对象大小（MinIO statObject），避免为了判断存在性把整本书读进内存
        Long size = libraryService.fileSize(id);
        // 资源没上传文件或对象为 0 字节：直接 404，后面的 Range 计算都以 size 为前提
        if (size == null || size <= 0) return ResponseEntity.notFound().build();
        // 内容类型来自库里的 file_type（pdf → application/pdf，epub → application/epub+zip）
        String contentType = libraryService.fileContentType(id);
        // 类型未知说明这条资源本来就不给站内阅读，按「不存在」处理，避免把任意二进制当页面吐出去
        if (contentType == null) return ResponseEntity.notFound().build();

        // 无 Range 请求时的默认区间就是整个对象：start=0、end=size-1
        long start = 0;
        long end = size - 1;
        // 标记是否真的要回 206；只有解析出合法 Range 才置 true，决定最后的状态码与是否带 Content-Range
        boolean partial = false;
        // 解析 Range 头：支持 "bytes=start-end"、"bytes=start-"、"bytes=-suffix" 三种写法，多段只取第一段
        if (range != null && range.startsWith("bytes=")) {
            // 去掉 "bytes=" 前缀；多段区间（逗号分隔）只取第一段，因为视频/PDF 播放器实际只按顺序请求
            String spec = range.substring(6).split(",")[0].trim();
            // limit 传 -1 保留末尾空串，才能区分 "bytes=100-"（parts[1] 为空）和 "bytes=-100"（parts[0] 为空）
            String[] parts = spec.split("-", -1);
            // 数字解析失败要回 416 而不是 500：畸形 Range 是客户端问题，不是服务端异常
            try {
                // parts[0] 为空 = "bytes=-N" 的后缀写法，表示要最后 N 个字节
                if (parts[0].isEmpty()) {
                    // 后缀长度必须为正，0 或负数没有意义
                    long suffix = Long.parseLong(parts[1]);
                    // 后缀为 0 属于不可满足的区间，按 RFC 返回 416
                    if (suffix <= 0) return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE).build();
                    // 用 max(…,0) 兜底：请求的后缀比文件还大时，整本书都给它（等价于 start=0）
                    start = Math.max(size - suffix, 0);
                } else {
                    // 常规写法 "bytes=start-end" 或 "bytes=start-"：起点直接解析
                    start = Long.parseLong(parts[0]);
                    // 只有明确给出了终点才覆盖 end，否则沿用 size-1（表示「一直到文件末尾」）
                    if (parts.length > 1 && !parts[1].isEmpty()) end = Long.parseLong(parts[1]);
                }
            } catch (NumberFormatException e) {
                // "bytes=abc-def" 这类畸形头：同样 416，浏览器会自动退回整段请求
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE).build();
            }
            // 越界或 end < start 一律 416，交给浏览器重新发起整段请求
            if (start < 0 || start >= size || end < start) {
                // 注意 start >= size 也要拒：等于 size 时长度算出来是 0，PDF.js 会卡在「加载中」
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE).build();
            }
            // 终点可能被客户端写成超过文件长度（如 bytes=0-999999），这里夹到最后一个字节，
            // 否则 Content-Length 会大于真实字节数，浏览器会一直等数据直到超时
            end = Math.min(end, size - 1);
            // 区间合法，标记为部分响应，下面据此回 206 并补 Content-Range
            partial = true;
        }

        // 本次要传输的字节数，直接作为 Content-Length；PDF.js 靠它算进度条
        long length = end - start + 1;
        // 从 MinIO 取指定区间（getObject 的 offset/length），不会把整本书读进内存
        InputStream stream = libraryService.openFile(id, start, length);
        // 对象在 stat 之后被删（并发删除）会拿到 null：回 404 比抛 NPE 变 500 更贴近事实
        if (stream == null) return ResponseEntity.notFound().build();

        // 用链式 builder 一次把公共响应头写完：状态码按是否分段决定，其余头两种情况都要带
        ResponseEntity.BodyBuilder builder = ResponseEntity
                // 206 表示部分内容，PDF.js 依赖它确认服务端真的支持 Range
                .status(partial ? HttpStatus.PARTIAL_CONTENT : HttpStatus.OK)
                // 内容类型必须准确，epub.js 会按它决定用哪种解析器（坑 31/33）
                .header(HttpHeaders.CONTENT_TYPE, contentType)
                // 声明支持字节范围，浏览器看到这个头才会发 Range 请求
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                // 显式写长度：MinIO 流是分块传输，不给长度浏览器无法显示下载/阅读进度
                .header(HttpHeaders.CONTENT_LENGTH, String.valueOf(length))
                // inline 让浏览器就地打开（新窗口阅读），而不是弹下载框；文件名走 URL 最后一段
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline");
        // 只有分段响应才需要 Content-Range，全量 200 带上反而不符合规范
        if (partial) {
            // 格式固定为 "bytes 起-止/总长"，PDF.js 用它校验分片是否对齐
            builder.header(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + size);
        }
        // InputStreamResource 边读边写，避免整本书驻留堆内存；流由 Spring 在响应写完后关闭
        return builder.body(new InputStreamResource(stream));
    }

    /**
     * 只带一个 id 的请求体。
     * <p>删课程这类「单个 id」的操作不用查询参数而用 JSON 体，是为了统一前端 post 封装，
     * 同时能用 Bean Validation 给出中文提示（{@code @NotNull} 缺失时不会变成 500）。
     *
     * @param id 目标记录主键，必须为正整数
     */
    public record IdRequest(@NotNull @Min(1) Integer id) {
    }
}
