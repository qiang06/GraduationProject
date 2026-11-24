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
 */
public interface LibraryService extends IService<LibraryResource> {
    PageVO<LibraryResourceVO> list(int page, int size, String category, String keyword);

    /** 详情带上当前用户的阅读进度 */
    LibraryResourceVO getDetail(int uid, int id);

    PageVO<LibraryResourceVO> listAdmin(int page, int size, String category, String keyword);

    /** 最近一次阅读，用于列表页「继续阅读」卡片；没有记录返回 null */
    LibraryResourceVO continueReading(int uid);

    String saveResource(LibrarySaveVO vo);

    String deleteResource(int id);

    String saveProgress(int uid, LibraryProgressSaveVO vo);

    /**
     * 管理员上传站内阅读文件（PDF / EPUB，≤50MB），返回 MinIO 路径/大小/类型。
     * PDF 校验 {@code %PDF-} 魔数，EPUB 校验 zip 的 mimetype 与内嵌 XML 良构性（EpubValidator）；
     * 不合法时抛 IllegalArgumentException，由 Controller 转成 400。
     */
    LibraryFileVO uploadFile(MultipartFile file) throws IOException;

    /** 阅读文件总字节数（用于 Range 与 Content-Length）；资源不存在或没有文件返回 null */
    Long fileSize(int id);

    /** 阅读文件的 MIME：application/pdf 或 application/epub+zip；没有文件返回 null */
    String fileContentType(int id);

    /** 按区间读取阅读文件（支持 Range 分段）；资源不存在或没有文件返回 null */
    InputStream openFile(int id, long offset, long length) throws Exception;
}
