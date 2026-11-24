package com.myproject.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.LibraryProgress;
import com.myproject.entity.dto.LibraryResource;
import com.myproject.entity.vo.request.LibraryProgressSaveVO;
import com.myproject.entity.vo.request.LibrarySaveVO;
import com.myproject.entity.vo.response.LibraryFileVO;
import com.myproject.entity.vo.response.LibraryResourceVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.mapper.LibraryProgressMapper;
import com.myproject.mapper.LibraryResourceMapper;
import com.myproject.service.LibraryService;
import com.myproject.utils.EpubValidator;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 在线图书馆实现。
 * <p>
 * 资源本体存在 {@code db_library_resource}，站内阅读文件存在 MinIO 的 {@code study} bucket 下、路径前缀
 * {@code /library/}；阅读进度单独一张 {@code db_library_progress}，按 {@code (uid, rid)} 唯一。
 * 学校没有开放图书馆接口，书目全部由管理员在 {@code /admin/campus} 维护（AGENTS.md 坑 23、坑 25）。
 * <p>
 * 接口约定：写操作（保存/删除/保存进度/上传）统一返回 {@code null} 表示成功，返回字符串就是给前端看的错误文案，
 * 由 Controller 转成 {@code RestBean.failure(400, msg)}，这样校验信息只有一份。
 */
@Slf4j
@Service
public class LibraryServiceImpl extends ServiceImpl<LibraryResourceMapper, LibraryResource> implements LibraryService {

    /** 和图片共用 study bucket，站内阅读文件单独放 /library/ 前缀 */
    private static final String BUCKET = "study";
    /** 只有这个前缀下的对象才归本模块管，删除时会校验，避免误删图片 */
    private static final String FILE_PREFIX = "/library/";
    /** 与 spring.servlet.multipart.max-file-size=50MB 对应（AGENTS.md 坑 28） */
    private static final long MAX_FILE_SIZE = 50L * 1024 * 1024;

    /** 阅读进度表（不是本 Service 的实体，所以不通过 ServiceImpl 访问） */
    @Resource
    LibraryProgressMapper progressMapper;

    @Resource
    MinioClient client;

    /** 用户端书目分页：分类 + 关键词（标题或作者），按更新时间倒序 */
    @Override
    public PageVO<LibraryResourceVO> list(int page, int size, String category, String keyword) {
        return pageResult(page, size, category, keyword);
    }

    /** 资源详情：在 VO 上附带当前用户对这一本的阅读进度（没有就 null） */
    @Override
    public LibraryResourceVO getDetail(int uid, int id) {
        LibraryResource resource = this.getById(id);
        if (resource == null) return null;
        LibraryResourceVO vo = resource.asViewObject(LibraryResourceVO.class);
        vo.setProgress(loadProgress(uid, id));
        return vo;
    }

    /** 管理端列表：和用户端用同一套查询，目前没有「不看屏蔽」之类的差异，保留独立方法方便以后分化 */
    @Override
    public PageVO<LibraryResourceVO> listAdmin(int page, int size, String category, String keyword) {
        return pageResult(page, size, category, keyword);
    }

    /**
     * 「继续阅读」：取当前用户更新最晚的一条进度，再带出对应资源。
     * 资源已被删或没有站内文件时返回 null（前端据此不显示卡片）。
     */
    @Override
    public LibraryResourceVO continueReading(int uid) {
        List<LibraryProgress> rows = progressMapper.selectList(Wrappers.<LibraryProgress>lambdaQuery()
                .eq(LibraryProgress::getUid, uid)
                .orderByDesc(LibraryProgress::getUpdateTime)
                .last("LIMIT 1"));
        if (rows.isEmpty()) return null;
        LibraryProgress progress = rows.get(0);
        LibraryResource resource = this.getById(progress.getRid());
        if (resource == null || !StringUtils.hasText(resource.getFileUrl())) return null;
        LibraryResourceVO vo = resource.asViewObject(LibraryResourceVO.class);
        vo.setProgress(toProgress(progress));
        return vo;
    }

    /**
     * 新增/修改资源。
     * <p>
     * 校验分两步：{@code url} 只允许 http/https（外部链接），{@code fileUrl} 必须是本模块上传出来的
     * {@code /library/xxx.pdf|epub} 且不含 {@code ..}（防路径穿越）。{@code fileType} 以文件后缀为准，
     * 不信任前端传值。换文件时删掉 MinIO 上的旧对象，避免孤儿文件（坑 29）。
     *
     * @return null 表示成功
     */
    @Override
    public String saveResource(LibrarySaveVO vo) {
        String url = trim(vo.getUrl());
        if (!url.isEmpty() && !safeUrl(url)) {
            return "阅读链接必须以 http:// 或 https:// 开头";
        }
        String fileUrl = trim(vo.getFileUrl());
        if (!fileUrl.isEmpty() && !safeFileUrl(fileUrl)) {
            return "阅读文件路径不合法，请重新上传 PDF 或 EPUB";
        }
        LibraryResource resource;
        String oldFileUrl = null;
        if (vo.getId() != null) {
            resource = this.getById(vo.getId());
            if (resource == null) return "资源不存在";
            oldFileUrl = resource.getFileUrl();
        } else {
            resource = new LibraryResource();
        }
        resource.setTitle(vo.getTitle().trim());
        resource.setAuthor(trim(vo.getAuthor()));
        resource.setCategory(vo.getCategory().trim());
        resource.setCover(trim(vo.getCover()));
        resource.setDescription(trim(vo.getDescription()));
        resource.setUrl(url);
        resource.setFileUrl(fileUrl);
        // MyBatis-Plus 默认忽略 null 字段，移除文件时用 0 覆盖，避免留下旧的大小
        resource.setFileSize(fileUrl.isEmpty() ? 0L : vo.getFileSize());
        // 类型以文件后缀为准，不信任前端传值
        resource.setFileType(fileUrl.isEmpty() ? ""
                : (fileUrl.toLowerCase(Locale.ROOT).endsWith(".epub") ? "epub" : "pdf"));
        boolean ok = vo.getId() == null ? this.save(resource) : this.updateById(resource);
        if (!ok) return "保存失败，请联系管理员";
        // 换了一本 PDF：旧文件从 MinIO 删掉，避免孤儿文件
        if (StringUtils.hasText(oldFileUrl) && !oldFileUrl.equals(fileUrl)) {
            deleteObject(oldFileUrl);
        }
        return null;
    }

    /** 删除资源：连 MinIO 文件与所有用户的阅读进度一起清掉（不留孤儿数据） */
    @Override
    public String deleteResource(int id) {
        LibraryResource resource = this.getById(id);
        if (resource == null) return "资源不存在";
        if (!this.removeById(id)) return "资源不存在";
        deleteObject(resource.getFileUrl());
        progressMapper.delete(Wrappers.<LibraryProgress>lambdaQuery().eq(LibraryProgress::getRid, id));
        return null;
    }

    /**
     * 保存阅读进度。
     * <p>
     * page / totalPages 都在这里夹到合法区间，percent 由服务端算（前端只报位置，不报百分比），
     * 落库走 {@code upsert}（{@code INSERT ... ON DUPLICATE KEY UPDATE}），快速翻页并发不会撞唯一键（坑 27）。
     * 只有带站内文件的资源才允许存进度。
     */
    @Override
    public String saveProgress(int uid, LibraryProgressSaveVO vo) {
        LibraryResource resource = this.getById(vo.getRid());
        if (resource == null || !StringUtils.hasText(resource.getFileUrl())) {
            return "资源不存在或没有阅读文件";
        }
        int total = Math.max(vo.getTotalPages(), 1);
        int page = Math.min(Math.max(vo.getPage(), 1), total);
        LibraryProgress progress = new LibraryProgress();
        progress.setUid(uid);
        progress.setRid(vo.getRid());
        progress.setPage(page);
        progress.setTotalPages(total);
        progress.setPercent((int) Math.round(page * 100.0 / total));
        progressMapper.upsert(progress);
        return null;
    }

    /**
     * 上传站内阅读文件（管理端，{@code POST /api/admin/campus/library/file}）。
     * <p>
     * 校验顺序：大小 ≤50MB → 后缀必须是 .pdf/.epub → 内容校验（PDF 看前 5 字节 {@code %PDF-}，
     * EPUB 交给 {@link EpubValidator} 验 zip mimetype 与内嵌 XML 良构性，见坑 28、坑 33）。
     * 全部通过才写 MinIO，返回 {@code {path,size,type}} 给前端保存资源时带回。
     * <p>
     * 注意：这一步只上传、不落库；管理员上传后点「取消」会在 MinIO 留下孤儿对象（当前接受，坑 29）。
     *
     * @throws IllegalArgumentException 校验不通过（文案直接展示给管理员）
     * @throws IOException              MinIO 写入失败
     */
    @Override
    public LibraryFileVO uploadFile(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("请选择要上传的 PDF 或 EPUB 文件");
        if (file.getSize() > MAX_FILE_SIZE) throw new IllegalArgumentException("文件不能大于 50MB");
        String name = file.getOriginalFilename();
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        boolean pdf = lower.endsWith(".pdf");
        boolean epub = lower.endsWith(".epub");
        if (!pdf && !epub) throw new IllegalArgumentException("只支持 PDF 或 EPUB 文件");

        if (pdf) {
            try (InputStream in = file.getInputStream()) {
                byte[] head = in.readNBytes(5);
                if (head.length < 5 || !"%PDF-".equals(new String(head, StandardCharsets.ISO_8859_1))) {
                    throw new IllegalArgumentException("文件内容不是有效的 PDF");
                }
            }
        } else {
            String problem;
            try (InputStream in = file.getInputStream()) {
                problem = EpubValidator.validate(in);
            } catch (IOException e) {
                throw new IllegalArgumentException("文件内容不是有效的 EPUB");
            }
            if (problem != null) throw new IllegalArgumentException(problem);
        }

        String ext = epub ? ".epub" : ".pdf";
        String contentType = epub ? "application/epub+zip" : "application/pdf";
        String path = FILE_PREFIX + UUID.randomUUID().toString().replace("-", "") + ext;
        PutObjectArgs args = PutObjectArgs.builder()
                .bucket(BUCKET)
                .object(path)
                .stream(file.getInputStream(), file.getSize(), -1)
                .contentType(contentType)
                .build();
        try {
            client.putObject(args);
        } catch (Exception e) {
            log.error("电子书上传到 MinIO 失败: {}", e.getMessage(), e);
            throw new IOException("文件上传失败，请检查 MinIO 服务", e);
        }
        return new LibraryFileVO(path, file.getSize(), epub ? "epub" : "pdf");
    }

    /** EPUB 的 zip/mimetype/内嵌 XML 校验抽到 EpubValidator，便于单测 */

    /**
     * 站内阅读流的 Content-Type：有 fileType 就信它，否则退回后缀判断。
     * 返回 null 表示这本没有可读文件（Controller 直接 404）。
     */
    @Override
    public String fileContentType(int id) {
        LibraryResource resource = this.getById(id);
        if (resource == null || !StringUtils.hasText(resource.getFileUrl())) return null;
        return "epub".equalsIgnoreCase(resource.getFileType())
                || resource.getFileUrl().toLowerCase(Locale.ROOT).endsWith(".epub")
                ? "application/epub+zip" : "application/pdf";
    }

    /**
     * 文件真实大小：用 {@code statObject} 现查 MinIO，不依赖库里可能已过期的 fileSize。
     * 查不到返回 null（Controller 按无文件处理），不抛异常，避免前端播放器拿到 500。
     */
    @Override
    public Long fileSize(int id) {
        LibraryResource resource = this.getById(id);
        if (resource == null || !StringUtils.hasText(resource.getFileUrl())) return null;
        try {
            StatObjectResponse stat = client.statObject(StatObjectArgs.builder()
                    .bucket(BUCKET)
                    .object(resource.getFileUrl())
                    .build());
            return stat.size();
        } catch (Exception e) {
            log.warn("读取电子书元数据失败: {}", resource.getFileUrl(), e);
            return null;
        }
    }

    /**
     * 按 Range 打开文件流：offset/length 来自请求头 {@code Range: bytes=start-end}，
     * 由 Controller 解析（PDF.js 需要 206 分段加载，见坑 26）。
     *
     * @return null 表示资源或文件不存在
     */
    @Override
    public InputStream openFile(int id, long offset, long length) throws Exception {
        LibraryResource resource = this.getById(id);
        if (resource == null || !StringUtils.hasText(resource.getFileUrl())) return null;
        return client.getObject(GetObjectArgs.builder()
                .bucket(BUCKET)
                .object(resource.getFileUrl())
                .offset(offset)
                .length(length)
                .build());
    }

    /** 查单个用户对单个资源的进度，没有记录返回 null（前端显示「在线阅读」而不是「继续阅读」） */
    private LibraryResourceVO.Progress loadProgress(int uid, int rid) {
        LibraryProgress progress = progressMapper.selectOne(Wrappers.<LibraryProgress>lambdaQuery()
                .eq(LibraryProgress::getUid, uid)
                .eq(LibraryProgress::getRid, rid));
        return progress == null ? null : toProgress(progress);
    }

    /** 进度实体 → 详情页内嵌的 VO（字段名与前端 progress 对象一一对应） */
    private LibraryResourceVO.Progress toProgress(LibraryProgress progress) {
        LibraryResourceVO.Progress vo = new LibraryResourceVO.Progress();
        vo.setPage(progress.getPage());
        vo.setTotalPages(progress.getTotalPages());
        vo.setPercent(progress.getPercent());
        vo.setUpdateTime(progress.getUpdateTime());
        return vo;
    }

    /**
     * 尽力删除 MinIO 对象：只删 {@code /library/} 前缀下的（防止误删图片），
     * 失败只记 warn——文件删不掉不该让业务回滚。
     */
    private void deleteObject(String path) {
        if (!StringUtils.hasText(path) || !path.startsWith(FILE_PREFIX)) return;
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(BUCKET).object(path).build());
        } catch (Exception e) {
            log.warn("删除阅读文件失败: {}", path, e);
        }
    }

    /**
     * 用户端/管理端共用的分页查询：分类精确匹配，关键词模糊匹配标题或作者，按更新时间倒序（同时间再按 id 倒序保证稳定）。
     * 实体 → VO 走 {@code asViewObject}（同名反射拷贝，见坑 6）。
     */
    private PageVO<LibraryResourceVO> pageResult(int page, int size, String category, String keyword) {
        Page<LibraryResource> result = this.page(new Page<>(page, size), new LambdaQueryWrapper<LibraryResource>()
                .eq(StringUtils.hasText(category), LibraryResource::getCategory, category)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(LibraryResource::getTitle, keyword)
                        .or().like(LibraryResource::getAuthor, keyword))
                .orderByDesc(LibraryResource::getUpdateTime)
                .orderByDesc(LibraryResource::getId));
        List<LibraryResourceVO> items = result.getRecords().stream()
                .map(resource -> resource.asViewObject(LibraryResourceVO.class))
                .toList();
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /** 可选文本字段统一归一成「空串而不是 null」，省掉后面一堆判空 */
    private String trim(String value) {
        return value == null ? "" : value.trim();
    }

    /** 外链必须是 http/https：库里存的是要直接渲染成 {@code <a href>} 的地址，防 {@code javascript:} 注入 */
    private boolean safeUrl(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    /** 站内文件路径白名单：本模块前缀 + pdf/epub 后缀 + 不含 {@code ..}（防路径穿越） */
    private boolean safeFileUrl(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        return url.startsWith(FILE_PREFIX)
                && (lower.endsWith(".pdf") || lower.endsWith(".epub"))
                && !url.contains("..");
    }
}
