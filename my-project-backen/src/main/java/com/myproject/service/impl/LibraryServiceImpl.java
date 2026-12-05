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
 * <p>
 * 架构位置：用户端 {@code CampusController} 与管理端 {@code CampusAdminController} 共用本类，
 * 差异只在「谁能调用」（管理端接口要求 ROLE_admin），业务规则完全一致。
 * 本类同时扮演「书目元数据服务」和「电子书文件存取」两个角色：文件不走 {@code /images/**}，
 * 而是由 Controller 经 {@link #openFile} 以 {@code Range} 分段流出（AGENTS.md 坑 26）。
 */
// @Slf4j 由 Lombok 生成 log 字段（MinIO 异常只记日志，不回滚业务）；@Service 注册为 Bean，Controller 按 LibraryService 接口注入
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

    /** MinIO 客户端：电子书的写入/读取/删除/查大小全部经它 */
    @Resource
    MinioClient client;

    /** 用户端书目分页：分类 + 关键词（标题或作者），按更新时间倒序 */
    @Override
    public PageVO<LibraryResourceVO> list(int page, int size, String category, String keyword) {
        // 用户端与管理端查询逻辑一致，直接复用 pageResult，避免两处 where 条件写法漂移
        return pageResult(page, size, category, keyword);
    }

    /** 资源详情：在 VO 上附带当前用户对这一本的阅读进度（没有就 null） */
    @Override
    public LibraryResourceVO getDetail(int uid, int id) {
        // 先取实体；不存在返回 null，由 Controller 转「资源不存在」
        LibraryResource resource = this.getById(id);
        // 资源被管理员删掉后，前端可能还留着旧链接，这里必须兜住
        if (resource == null) return null;
        // 反射按同名字段拷贝成 VO（AGENTS.md 坑 6：字段名两边必须一致）
        LibraryResourceVO vo = resource.asViewObject(LibraryResourceVO.class);
        // 进度是「当前用户」维度的，不属于资源本身，所以只能在这里单独查一次再塞进去
        vo.setProgress(loadProgress(uid, id));
        // 返回带进度的 VO；前端据 progress 是否为空决定按钮文案「在线阅读 / 继续阅读」
        return vo;
    }

    /** 管理端列表：和用户端用同一套查询，目前没有「不看屏蔽」之类的差异，保留独立方法方便以后分化 */
    @Override
    public PageVO<LibraryResourceVO> listAdmin(int page, int size, String category, String keyword) {
        // 同样走 pageResult；独立方法只是为了将来管理端要加「含下架资源」时不必改用户端签名
        return pageResult(page, size, category, keyword);
    }

    /**
     * 「继续阅读」：取当前用户更新最晚的一条进度，再带出对应资源。
     * 资源已被删或没有站内文件时返回 null（前端据此不显示卡片）。
     */
    @Override
    public LibraryResourceVO continueReading(int uid) {
        // 按更新时间倒序取 1 条：进度表没有「最近阅读」标记字段，用 update_time 近似即可
        List<LibraryProgress> rows = progressMapper.selectList(Wrappers.<LibraryProgress>lambdaQuery()
                .eq(LibraryProgress::getUid, uid)
                .orderByDesc(LibraryProgress::getUpdateTime)
                // last 是原样拼到 SQL 末尾的裸字符串：这里只放常量，绝不把前端参数拼进来
                .last("LIMIT 1"));
        // 该用户从没读过任何书：直接返回 null，卡片不显示
        if (rows.isEmpty()) return null;
        // LIMIT 1 保证只有一行，取首个即最新的那条进度
        LibraryProgress progress = rows.get(0);
        // 用 rid 回查资源：资源可能已被管理员删除，这里必须判空
        LibraryResource resource = this.getById(progress.getRid());
        // 资源没了、或者只剩外链没有站内文件时，继续阅读没意义，返回 null
        if (resource == null || !StringUtils.hasText(resource.getFileUrl())) return null;
        // 复制成 VO，前端卡片要展示标题/作者/封面
        LibraryResourceVO vo = resource.asViewObject(LibraryResourceVO.class);
        // 附上刚才那条进度，卡片上直接显示「已读 x%」
        vo.setProgress(toProgress(progress));
        // 返回可继续阅读的那一本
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
        // 外链归一成空串（而不是 null），后面判断只需看 isEmpty
        String url = trim(vo.getUrl());
        // 外链非空就校验协议：库里这个值会被前端直接渲染成 a href，放过 javascript: 就是 XSS
        if (!url.isEmpty() && !safeUrl(url)) {
            // 返回文案而不是抛异常，由 Controller 包成 400，前端 toast 直接显示这句话
            return "阅读链接必须以 http:// 或 https:// 开头";
        }
        // 站内文件路径同样归一成空串
        String fileUrl = trim(vo.getFileUrl());
        // 文件路径必须落在 /library/ 下且后缀合法：否则管理员可借这个字段把图片甚至任意对象当书流出
        if (!fileUrl.isEmpty() && !safeFileUrl(fileUrl)) {
            // 提示重新上传，而不是静默丢弃，避免管理员以为保存成功但文件没了
            return "阅读文件路径不合法，请重新上传 PDF 或 EPUB";
        }
        // 待保存的实体：新增时 new，修改时按 id 取出原记录
        LibraryResource resource;
        // 记录修改前的文件路径，保存成功后用来删旧对象；新增场景保持 null
        String oldFileUrl = null;
        // id 非空视为「编辑已有资源」
        if (vo.getId() != null) {
            // 取原记录：既用于覆盖字段，也用于拿旧 fileUrl
            resource = this.getById(vo.getId());
            // 记录已被删（比如另一个管理员抢先删掉）：直接报错，避免 updateById 影响 0 行却返回成功
            if (resource == null) return "资源不存在";
            // 暂存旧文件路径，等数据库写成功后才能真正删，否则删完发现保存失败就丢文件了
            oldFileUrl = resource.getFileUrl();
        } else {
            // 新增：空实体，主键由数据库自增
            resource = new LibraryResource();
        }
        // 标题是必填项，VO 上已有 @NotBlank，这里再 trim 掉首尾空格
        resource.setTitle(vo.getTitle().trim());
        // 作者可空，统一存空串而不是 null，前端渲染不用判空
        resource.setAuthor(trim(vo.getAuthor()));
        // 分类必填，用于列表的精确筛选
        resource.setCategory(vo.getCategory().trim());
        // 封面是图片上传接口返回的相对路径，可空
        resource.setCover(trim(vo.getCover()));
        // 简介可空，纯文本（前端按纯文本展示，不做 HTML 解析）
        resource.setDescription(trim(vo.getDescription()));
        // 写入已校验过的外链
        resource.setUrl(url);
        // 写入已校验过的站内文件路径
        resource.setFileUrl(fileUrl);
        // MyBatis-Plus 默认忽略 null 字段，移除文件时用 0 覆盖，避免留下旧的大小
        resource.setFileSize(fileUrl.isEmpty() ? 0L : vo.getFileSize());
        // 类型以文件后缀为准，不信任前端传值
        resource.setFileType(fileUrl.isEmpty() ? ""
                : (fileUrl.toLowerCase(Locale.ROOT).endsWith(".epub") ? "epub" : "pdf"));
        // 新增调 save、编辑调 updateById；只有一条 SQL，不需要事务包起来
        boolean ok = vo.getId() == null ? this.save(resource) : this.updateById(resource);
        // 写库失败：此时绝不能去删旧文件，否则资源记录还指向旧文件但对象已消失
        if (!ok) return "保存失败，请联系管理员";
        // 换了一本 PDF：旧文件从 MinIO 删掉，避免孤儿文件
        if (StringUtils.hasText(oldFileUrl) && !oldFileUrl.equals(fileUrl)) {
            // 删除失败只记 warn（见 deleteObject），不影响本次保存结果
            deleteObject(oldFileUrl);
        }
        // null = 成功约定，Controller 据此返回 RestBean.success()
        return null;
    }

    /** 删除资源：连 MinIO 文件与所有用户的阅读进度一起清掉（不留孤儿数据） */
    @Override
    public String deleteResource(int id) {
        // 先取记录：一是判存在，二是拿 fileUrl 才能删对象
        LibraryResource resource = this.getById(id);
        // 已经不存在就报错，避免前端以为删成功了
        if (resource == null) return "资源不存在";
        // 先删数据库行；失败说明并发已被删，同样报不存在
        if (!this.removeById(id)) return "资源不存在";
        // 行删掉后再删 MinIO 对象：顺序反了的话，删对象成功但删行失败会留下指向空文件的记录
        deleteObject(resource.getFileUrl());
        // 本方法刻意不加 @Transactional：DB 行、MinIO 对象、进度行三者无法两阶段提交，加了只会掩盖
        // 「DB 回滚但文件已删」的真相；万一残留进度行，continueReading 里 resource == null 的分支会兜住
        // 顺手清掉所有用户对这本书的阅读进度，否则「继续阅读」会指向已删资源
        progressMapper.delete(Wrappers.<LibraryProgress>lambdaQuery().eq(LibraryProgress::getRid, id));
        // null = 成功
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
        // 回查资源：一是防伪造 rid，二是确认这本书确实有站内文件（纯外链书没有页码概念）
        LibraryResource resource = this.getById(vo.getRid());
        // 资源不存在或只有外链：拒绝，避免进度表里堆无意义的行
        if (resource == null || !StringUtils.hasText(resource.getFileUrl())) {
            // 文案合并了两种情况，前端直接展示即可
            return "资源不存在或没有阅读文件";
        }
        // 总页数兜底为 1：EPUB 刚打开时 locations 还没算完，前端可能传 0，做除数会除零
        int total = Math.max(vo.getTotalPages(), 1);
        // 当前页夹在 [1, total] 内：防止前端传 0、负数或超过总页数导致百分比越界
        int page = Math.min(Math.max(vo.getPage(), 1), total);
        // 组装进度实体，(uid, rid) 共同构成唯一键
        LibraryProgress progress = new LibraryProgress();
        // 归属用户来自 SecurityContext 解析出的 userId，前端无法伪造
        progress.setUid(uid);
        // 归属资源
        progress.setRid(vo.getRid());
        // 夹紧后的页码
        progress.setPage(page);
        // 夹紧后的总页数（至少 1）
        progress.setTotalPages(total);
        // 百分比由服务端算：四舍五入取整，total 已保证 ≥1 不会除零
        progress.setPercent((int) Math.round(page * 100.0 / total));
        // 唯一键冲突时更新而非报错，快速翻页的并发请求不会撞 Duplicate entry（坑 27）
        progressMapper.upsert(progress);
        // null = 成功；翻页时前端是防抖后静默上报，不弹提示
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
        // 空表单：前端没选文件就提交，先挡掉，避免后面 getOriginalFilename 返回 null
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("请选择要上传的 PDF 或 EPUB 文件");
        // 第一道：大小。与 application.yml 的 max-file-size 一致，双层限制互不替代
        if (file.getSize() > MAX_FILE_SIZE) throw new IllegalArgumentException("文件不能大于 50MB");
        // 浏览器给的原始文件名可能为 null（某些客户端不带 filename），下面统一兜成空串
        String name = file.getOriginalFilename();
        // 后缀判断一律用小写：Windows 上常见 .PDF / .EPUB
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        // 只认这两个后缀，其它格式（docx/zip）不允许上传
        // 拆成两个布尔量而不是直接 if：PDF 走前 5 字节魔数、EPUB 交给 EpubValidator，两条校验路径完全不同
        boolean pdf = lower.endsWith(".pdf");
        boolean epub = lower.endsWith(".epub");
        // 后缀白名单不通过：直接拒绝，连内容都不读
        if (!pdf && !epub) throw new IllegalArgumentException("只支持 PDF 或 EPUB 文件");

        // PDF：只做「魔数」校验（%PDF-），不解析页面结构，便宜且能挡住把图片改名成 pdf
        if (pdf) {
            // try-with-resources 保证流被关闭，避免 Tomcat 连接池的临时文件句柄泄漏
            try (InputStream in = file.getInputStream()) {
                // 只读前 5 字节，不把整本 PDF 载入内存（最大 50MB）
                byte[] head = in.readNBytes(5);
                // 长度不足 5 或魔数不符：说明不是 PDF，可能是伪造后缀或文件已损坏
                if (head.length < 5 || !"%PDF-".equals(new String(head, StandardCharsets.ISO_8859_1))) {
                    // 抛 IllegalArgumentException，Controller 转 400 并把文案原样给管理员
                    throw new IllegalArgumentException("文件内容不是有效的 PDF");
                }
            }
        } else {
            // EPUB 校验结果：null 表示合格，非 null 是带文件名/行号的具体问题描述
            String problem;
            // 同样用 try-with-resources，EpubValidator 内部会读 zip 中央目录
            try (InputStream in = file.getInputStream()) {
                // 交给独立工具类：zip mimetype + .xhtml/.opf/.ncx 严格 XML 良构性（坑 33）
                problem = EpubValidator.validate(in);
            } catch (IOException e) {
                // 不是合法 zip（连中央目录都读不出来）：统一报「不是有效的 EPUB」，细节不上抛
                throw new IllegalArgumentException("文件内容不是有效的 EPUB");
            }
            // 有具体问题（比如「titlepage.xhtml 第 20 行」）就直接展示给管理员，便于自己修书
            if (problem != null) throw new IllegalArgumentException(problem);
        }

        // 对象名后缀沿用原后缀，MinIO 控制台里一眼能分辨格式
        String ext = epub ? ".epub" : ".pdf";
        // Content-Type 写进对象元数据：下载时若走别的通道也能拿到正确类型
        String contentType = epub ? "application/epub+zip" : "application/pdf";
        // 对象名用 uuid 而不是原文件名：避免中文/空格/特殊字符，也避免同名覆盖别人上传的书
        String path = FILE_PREFIX + UUID.randomUUID().toString().replace("-", "") + ext;
        // 组装 PUT 参数：object 是扁平路径（不带子目录），必须与之后读/删时用的 fileUrl 逐字一致
        // stream 直接给文件流 + 精确字节数，服务端按需分片，不必先把 50MB 读进堆
        PutObjectArgs args = PutObjectArgs.builder()
                .bucket(BUCKET)
                .object(path)
                // partSize 传 -1 表示由 SDK 按 objectSize 自行推算分片大小；前提是 size 必须准确，否则对象会被截断
                .stream(file.getInputStream(), file.getSize(), -1)
                .contentType(contentType)
                .build();
        // try 只包住 putObject：前面的后缀/内容校验异常要原样上抛，不能被这里统一翻译成「上传失败」
        try {
            // 校验全部通过后才真正落盘，MinIO 里不会出现「上传了但打不开」的文件
            client.putObject(args);
        } catch (Exception e) {
            // MinIO 不可用 / 超时：记日志后转成 IOException，Controller 会返回「文件上传失败」
            log.error("电子书上传到 MinIO 失败: {}", e.getMessage(), e);
            // 把原因包在 cause 里保留现场，同时给前端一句人话
            throw new IOException("文件上传失败，请检查 MinIO 服务", e);
        }
        // 返回 path/size/type 三件套，前端保存资源时原样带回 fileUrl/fileSize
        return new LibraryFileVO(path, file.getSize(), epub ? "epub" : "pdf");
    }

    /** EPUB 的 zip/mimetype/内嵌 XML 校验抽到 EpubValidator，便于单测 */

    /**
     * 站内阅读流的 Content-Type：有 fileType 就信它，否则退回后缀判断。
     * 返回 null 表示这本没有可读文件（Controller 直接 404）。
     */
    @Override
    public String fileContentType(int id) {
        // 查资源：不存在或没上传文件时无法给出类型
        LibraryResource resource = this.getById(id);
        // 两种情况都返回 null，让 Controller 直接 404，而不是返回一个空流的 200
        if (resource == null || !StringUtils.hasText(resource.getFileUrl())) return null;
        // 双保险：先看库里记的 fileType，再退一步看后缀（历史数据 fileType 可能为空）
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
        // 先取资源，确认有站内文件
        LibraryResource resource = this.getById(id);
        // 没有文件就直接返回 null，省一次 MinIO 往返
        if (resource == null || !StringUtils.hasText(resource.getFileUrl())) return null;
        try {
            // HEAD 对象元数据：只取 size，不下载内容
            StatObjectResponse stat = client.statObject(StatObjectArgs.builder()
                    .bucket(BUCKET)
                    // object 必须与写入时的 path 逐字一致（含 /library/ 前缀）：statObject 不做路径规整，少个斜杠就是 404
                    .object(resource.getFileUrl())
                    .build());
            // 返回 MinIO 上的真实字节数，用于生成 Content-Range / Content-Length
            return stat.size();
        } catch (Exception e) {
            // 对象已被外部删除或 MinIO 抖动：记 warn 后返回 null，让 Controller 当「无文件」处理
            log.warn("读取电子书元数据失败: {}", resource.getFileUrl(), e);
            // 返回 null 而不是抛异常，避免阅读器收到 500 后彻底白屏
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
        // 查资源，确认这本书确实有站内文件
        LibraryResource resource = this.getById(id);
        // 没有文件返回 null，Controller 转 404（此时前端应提示去外部链接阅读）
        if (resource == null || !StringUtils.hasText(resource.getFileUrl())) return null;
        // 带 offset/length 的 GET：MinIO 只回这一段字节，大文件不必整本下载
        return client.getObject(GetObjectArgs.builder()
                .bucket(BUCKET)
                .object(resource.getFileUrl())
                // offset/length 由 Controller 从 Range 头解析后原样透传，这里不做夹取：MinIO 越界会直接抛异常
                .offset(offset)
                .length(length)
                .build());
    }

    /** 查单个用户对单个资源的进度，没有记录返回 null（前端显示「在线阅读」而不是「继续阅读」） */
    private LibraryResourceVO.Progress loadProgress(int uid, int rid) {
        // (uid, rid) 唯一索引保证最多一行，selectOne 不会抛 TooManyResults
        LibraryProgress progress = progressMapper.selectOne(Wrappers.<LibraryProgress>lambdaQuery()
                .eq(LibraryProgress::getUid, uid)
                .eq(LibraryProgress::getRid, rid));
        // 没读过返回 null：详情页据 null 显示「在线阅读」，有值则显示「继续阅读 + 百分比」
        return progress == null ? null : toProgress(progress);
    }

    /** 进度实体 → 详情页内嵌的 VO（字段名与前端 progress 对象一一对应） */
    private LibraryResourceVO.Progress toProgress(LibraryProgress progress) {
        // 内嵌类没有继承 BaseData，只能手工逐个字段搬，改字段时两边都要动
        LibraryResourceVO.Progress vo = new LibraryResourceVO.Progress();
        // 当前页码（EPUB 是 locations 位置索引，不是纸书页码）
        vo.setPage(progress.getPage());
        // 总页数 / 总位置数
        vo.setTotalPages(progress.getTotalPages());
        // 百分比由服务端算好，前端直接画进度条
        vo.setPercent(progress.getPercent());
        // 最后阅读时间，可用于卡片上显示「3 天前」
        vo.setUpdateTime(progress.getUpdateTime());
        // 返回组装好的进度对象
        return vo;
    }

    /**
     * 尽力删除 MinIO 对象：只删 {@code /library/} 前缀下的（防止误删图片），
     * 失败只记 warn——文件删不掉不该让业务回滚。
     */
    private void deleteObject(String path) {
        // 双重防护：路径为空（纯外链书）或不在 /library/ 前缀下（比如 /cache/ 贴图）一律不删
        if (!StringUtils.hasText(path) || !path.startsWith(FILE_PREFIX)) return;
        try {
            // 删除对象；MinIO 对不存在的 key 也返回成功，天然幂等
            client.removeObject(RemoveObjectArgs.builder().bucket(BUCKET).object(path).build());
        } catch (Exception e) {
            // 删除失败只记日志：数据库那边已经改完，为了一个垃圾对象回滚业务不值得
            log.warn("删除阅读文件失败: {}", path, e);
        }
    }

    /**
     * 用户端/管理端共用的分页查询：分类精确匹配，关键词模糊匹配标题或作者，按更新时间倒序（同时间再按 id 倒序保证稳定）。
     * 实体 → VO 走 {@code asViewObject}（同名反射拷贝，见坑 6）。
     */
    private PageVO<LibraryResourceVO> pageResult(int page, int size, String category, String keyword) {
        // 条件都带「有值才拼」的开关：空串时不生成 where，避免 category = '' 过滤掉全部数据
        Page<LibraryResource> result = this.page(new Page<>(page, size), new LambdaQueryWrapper<LibraryResource>()
                .eq(StringUtils.hasText(category), LibraryResource::getCategory, category)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(LibraryResource::getTitle, keyword)
                        .or().like(LibraryResource::getAuthor, keyword))
                .orderByDesc(LibraryResource::getUpdateTime)
                // update_time 只精确到秒：同一秒写入的多条靠 id 倒序兜底，翻页时不会重复或漏项
                .orderByDesc(LibraryResource::getId));
        // 关键词那段用 and(...) 包起来，保证生成的是 AND (title LIKE ? OR author LIKE ?)，不会把分类条件一起 OR 掉
        List<LibraryResourceVO> items = result.getRecords().stream()
                .map(resource -> resource.asViewObject(LibraryResourceVO.class))
                .toList();
        // PageVO.of 统一封装总数/当前页/每页条数/总页数，前端分页组件直接消费
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /** 可选文本字段统一归一成「空串而不是 null」，省掉后面一堆判空 */
    private String trim(String value) {
        // null → 空串；有值则去掉首尾空格，防止「标题只输空格」绕过 @NotBlank
        return value == null ? "" : value.trim();
    }

    /** 外链必须是 http/https：库里存的是要直接渲染成 {@code <a href>} 的地址，防 {@code javascript:} 注入 */
    private boolean safeUrl(String url) {
        // 转小写再比前缀，避免 HTTPS:// 这类大写写法被误拒
        String lower = url.toLowerCase(Locale.ROOT);
        // 只放行这两种协议；javascript:/data:/file: 一律拒绝
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    /** 站内文件路径白名单：本模块前缀 + pdf/epub 后缀 + 不含 {@code ..}（防路径穿越） */
    private boolean safeFileUrl(String url) {
        // 小写副本只用于后缀判断
        String lower = url.toLowerCase(Locale.ROOT);
        // 三个条件同时成立：前缀 /library/、后缀 .pdf/.epub、路径里没有 ..
        return url.startsWith(FILE_PREFIX)
                && (lower.endsWith(".pdf") || lower.endsWith(".epub"))
                // .. 只按字面量拦：MinIO 的 object 是扁平 key、没有目录层级，%2e%2e 这类编码不会被还原成穿越路径
                && !url.contains("..");
    }
}
