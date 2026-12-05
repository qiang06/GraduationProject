package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.LibraryResource;
import com.myproject.entity.vo.request.LibraryProgressSaveVO;
import com.myproject.entity.vo.request.LibrarySaveVO;
import com.myproject.entity.vo.response.LibraryFileVO;
import com.myproject.entity.vo.response.LibraryResourceVO;
import com.myproject.entity.vo.response.PageVO;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;

/**
 * 在线图书馆服务（校园服务 · 图书馆模块）。
 * <p>
 * 书目存 {@code db_library_resource}，管理员在 {@code /admin/campus} 维护；站内阅读文件存 MinIO
 * （{@code library/} 前缀，PDF 或 EPUB），阅读进度存 {@code db_library_progress}，
 * 按 {@code (uid, rid)} 唯一键 upsert（见 {@code LibraryProgressMapper.upsert}，AGENTS.md 坑 27）。
 * <p>
 * 「在线阅读」只在 {@code fileUrl} 非空时可用，仅有外链（{@code url}）的资源只做跳转；
 * 阅读文件不走 {@code /images/**}，必须走带登录校验与 {@code Range} 分段的文件端点（坑 26）。
 * <p>
 * 调用方只有两个 Controller：用户端 {@code CampusController}（列表 / 详情 / 继续阅读 / 存进度 / 取文件流），
 * 管理端 {@code CampusAdminController}（列表 / 新增修改 / 删除 / 上传电子书）。本层不做权限判断，
 * 谁能调由 {@code /api/campus/**} 需登录、{@code /api/admin/**} 需 {@code ROLE_admin} 决定。
 * <p>
 * 事务与缓存边界：本层刻意不加 {@code @Transactional}。写操作要么是单表单行（save / updateById / removeById），
 * 要么是「删行 → 删 MinIO 对象 → 删该资源的阅读进度」这种跨存储的顺序补偿——对象存储本来就不在数据库事务里，
 * 加注解也回滚不了已经删掉的文件，只会多占一次连接；删对象失败只记 warn，不影响已成功的数据库写。
 * 也刻意没有缓存：书目由管理员偶尔维护，读量远小于帖子列表，加缓存的失效成本大于收益。
 * <p>
 * 错误约定与全项目一致：返回 {@code String} 的方法用 {@code null} 表示成功、中文文案表示失败
 * （由 {@code ControllerUtils.messageHandle} 包成 400）；返回 VO 的方法用 {@code null} 表示「不存在」。
 */
public interface LibraryService extends IService<LibraryResource> {

    /**
     * 用户端书目分页：分类精确匹配，关键词同时匹配标题与作者，按更新时间倒序。
     * <p>调用方 {@code GET /api/campus/library}。列表不带阅读进度——进度是「某人对某本」维度的，
     * 只有 {@link #getDetail(int, int)} 才查。
     *
     * @param page     页码，从 1 开始（Controller 上已有 {@code @Min(1)} 与默认值 1）
     * @param size     每页条数，Controller 限制在 1..50，默认 12 对应前端三列卡片布局
     * @param category 分类，空或 null 表示不筛选
     * @param keyword  标题/作者关键词，Service 内部会 trim；空或 null 表示不筛选
     * @return 分页结果，永不为 null；没有数据时 {@code list} 是空集合、{@code total} 为 0
     */
    PageVO<LibraryResourceVO> list(int page, int size, String category, String keyword);

    /**
     * 详情带上当前用户的阅读进度
     * <p>调用方 {@code GET /api/campus/library/{id}}。进度按 {@code (uid, rid)} 单独查一次再塞进 VO，
     * 它不属于资源本身，所以列表接口不带。
     *
     * @param uid 当前登录用户 id（JWT 解析后写进 request attribute），只用于查此人自己的进度
     * @param id  资源 id
     * @return 资源 VO，没读过时 {@code progress} 为 null；资源已被管理员删除时返回 null，
     *         由 Controller 转成 400「资源不存在」
     */
    LibraryResourceVO getDetail(int uid, int id);

    /**
     * 管理端书目分页：查询条件与 {@link #list(int, int, String, String)} 完全一致，目前没有差异。
     * <p>保留独立方法是为了将来管理端要「连下架的也查」时不必改用户端签名。调用方
     * {@code GET /api/admin/campus/library}，返回的 VO 含 {@code fileUrl/fileSize/fileType}，
     * 编辑表单据此判断「是否已上传站内电子书」。
     *
     * @param page     页码，从 1 开始
     * @param size     每页条数，Controller 限制在 1..50，管理端默认 10
     * @param category 分类，空或 null 表示不筛选
     * @param keyword  标题/作者关键词，空或 null 表示不筛选
     * @return 分页结果，永不为 null
     */
    PageVO<LibraryResourceVO> listAdmin(int page, int size, String category, String keyword);

    /**
     * 最近一次阅读，用于列表页「继续阅读」卡片；没有记录返回 null
     * <p>调用方 {@code GET /api/campus/library/continue-reading}。取 {@code db_library_progress} 里
     * {@code update_time} 最新的一条再回查资源——进度表没有「最近阅读」标记字段，只能用更新时间近似。
     * 资源已被删、或只剩外链没有站内文件时同样返回 null（前端据此隐藏卡片，不当成错误）。
     *
     * @param uid 当前登录用户 id
     * @return 带该条进度的资源 VO；没有可继续阅读的书时返回 null（Controller 原样下发 {@code data:null}）
     */
    LibraryResourceVO continueReading(int uid);

    /**
     * 新增 / 修改书目（管理端 {@code POST /api/admin/campus/library/save}，{@code id} 空为新增）。
     * <p>只校验两处外部可控的路径字段：外链 {@code url} 必须是 http/https——库里这个值会被前端直接渲染成
     * {@code a href}，放过 {@code javascript:} 就是 XSS；站内文件 {@code fileUrl} 必须是本模块上传出来的
     * {@code /library/xxx.pdf|epub} 且不含 {@code ..}，否则管理员能借这个字段把任意对象当书流出。
     * {@code fileType} 以文件后缀为准，不信任前端传值。
     * <p>换文件时会在写库成功后删掉 MinIO 上的旧对象：顺序不能反，反了就会出现「删完文件但保存失败」。
     * 这一组操作没有事务，删对象失败只记 warn，不影响本次保存结果（坑 29）。
     *
     * @param vo 表单元数据；{@code fileUrl/fileSize/fileType} 来自 {@link #uploadFile(MultipartFile)} 的返回值
     * @return null 表示成功；否则是可直接展示给管理员的中文文案
     *         （链接协议不合法 / 文件路径不合法 / 资源不存在 / 保存失败）
     */
    String saveResource(LibrarySaveVO vo);

    /**
     * 删除书目（管理端 {@code POST /api/admin/campus/library/delete}）。
     * <p>顺序固定为「删数据库行 → 删 MinIO 对象 → 删该资源的所有阅读进度」：先删行再删对象，
     * 失败时最多留下一个没人引用的对象文件；反过来先删对象，一旦删行失败，页面上这本书就永远打不开了。
     * 删进度是为了让「继续阅读」不指向已删资源。
     *
     * @param id 资源 id
     * @return null 表示成功；资源不存在时返回「资源不存在」（并发下被别的管理员抢先删掉也走这条）
     */
    String deleteResource(int id);

    /**
     * 保存当前用户的阅读进度（{@code POST /api/campus/library/progress}，body {@code {rid,page,totalPages}}）。
     * <p>{@code page} / {@code totalPages} 都在 Service 里夹到合法区间，{@code percent} 由服务端算
     * （前端只报位置，不报百分比）；落库走 {@code LibraryProgressMapper.upsert}
     * （{@code INSERT ... ON DUPLICATE KEY UPDATE}），快速翻页的并发请求不会撞 {@code (uid, rid)} 唯一键（坑 27）。
     * <p>只允许「有站内文件」的资源存进度：纯外链书没有页码概念，存了也没法恢复。前端翻页后是防抖 1 秒
     * 静默上报，所以成功不弹提示、失败才用返回的文案提示。
     *
     * @param uid 当前登录用户 id（前端无法伪造），与 {@code rid} 一起构成唯一键
     * @param vo  阅读位置；{@code page} 会夹到 {@code [1, totalPages]}，{@code totalPages} 至少按 1 处理
     * @return null 表示成功；资源不存在、或该资源没有站内文件时返回「资源不存在或没有阅读文件」
     */
    String saveProgress(int uid, LibraryProgressSaveVO vo);

    /**
     * 管理员上传站内阅读文件（PDF / EPUB，≤50MB），返回 MinIO 路径/大小/类型。
     * PDF 校验 {@code %PDF-} 魔数，EPUB 校验 zip 的 mimetype 与内嵌 XML 良构性（EpubValidator）；
     * 不合法时抛 IllegalArgumentException，由 Controller 转成 400。
     * <p>
     * 调用方 {@code POST /api/admin/campus/library/file}（表单字段 {@code file}）。对象写到 MinIO 的
     * {@code study/library/} 下，返回的是相对路径，保存资源时由前端原样带回 {@code fileUrl}。
     * 注意上传成功但管理员随后点「取消」不会删对象，会在 MinIO 里留下孤儿文件（当前接受，坑 29）。
     *
     * @param file 上传的电子书，不能为 null 或空文件
     * @return {@code {path, size, type}}，{@code type} 为 {@code pdf} 或 {@code epub}
     * @throws IllegalArgumentException 文件为空 / 超过 50MB / 后缀不是 pdf、epub / 文件头或 EPUB 结构不合法；
     *                                 消息里带具体原因（坏书会带文件名与行号），Controller 转 400
     * @throws IOException              写 MinIO 失败（服务不可达、网络中断等），Controller 转 500
     */
    LibraryFileVO uploadFile(MultipartFile file) throws IOException;

    /**
     * 阅读文件总字节数（用于 Range 与 Content-Length）；资源不存在或没有文件返回 null
     * <p>调用方 {@code GET /api/campus/library/{id}/file}：先拿总长判断 {@code Range} 是否越界、
     * 再决定回 200 还是 206。这里用 {@code statObject} 现查 MinIO，而不是读库里可能已过期的
     * {@code file_size}——库里那份只是上传时记下的快照。查不到时返回 null 而不抛异常，
     * 避免阅读器收到 500 直接白屏。
     *
     * @param id 资源 id
     * @return 字节数；资源不存在、或只有外链没有站内文件、或 MinIO 上对象已丢失时为 null
     */
    Long fileSize(int id);

    /**
     * 阅读文件的 MIME：application/pdf 或 application/epub+zip；没有文件返回 null
     * <p>先看库里的 {@code file_type}，为空再退回后缀判断（历史数据可能没有 fileType），
     * 不做内容嗅探——类型在 {@link #uploadFile(MultipartFile)} 时已按后缀定死。
     *
     * @param id 资源 id
     * @return MIME 字符串；资源不存在或没有站内文件时为 null（Controller 按 404 处理）
     */
    String fileContentType(int id);

    /**
     * 按区间读取阅读文件（支持 Range 分段）；资源不存在或没有文件返回 null
     * <p>调用方是文件端点，{@code offset/length} 由 Controller 从 {@code Range: bytes=start-end} 解析
     * 并夹在文件长度内（PDF.js 需要 206 分段加载，坑 26；删掉 {@code Range} 相关响应头 PDF.js 会加载失败）。
     * 不支持分段的客户端退化成「offset=0 + 全长」，即整文件一次读。
     *
     * @param id     资源 id
     * @param offset 起始字节偏移（从 0 开始）
     * @param length 本次要读取的字节数
     * @return MinIO 对象流，交给 Controller 用 {@code InputStreamResource} 直接写响应；
     *         本层只建流不缓冲整个文件，读取与关闭由调用方负责
     * @throws Exception MinIO 不可达或对象已被外部删除（例如手工清过 bucket），由 Controller 转 500
     */
    InputStream openFile(int id, long offset, long length) throws Exception;
}
