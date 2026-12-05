package com.myproject.entity.vo.response;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 管理员上传电子书后返回给前端的元数据，保存资源时原样带回。
 *
 * <p>职责与位置：实体层 vo.response 的上传结果对象，由 {@code LibraryServiceImpl#uploadFile}
 * 用全参构造 {@code new LibraryFileVO(path, size, type)} 生成，
 * {@code CampusAdminController#uploadLibraryFile} 包进 {@code RestBean} 下发；
 * 管理端拿到后把三个字段原样填进「保存资源」的请求（对应 {@code LibrarySaveVO} 的
 * {@code fileUrl}/{@code fileSize}/{@code fileType}），因此两边字段必须同名同义。
 * <p>设计要点：上传与落库是**两步**——这一步只把文件写进 MinIO 并返回路径，不写数据库，
 * 管理员再点保存才落库；所以上传后点「取消」会在 MinIO 留孤儿对象（当前接受，见坑 29）。
 * <p>已知坑：{@code @AllArgsConstructor} 是全参构造，新增字段必须同步改
 * {@code LibraryServiceImpl} 里那一处 {@code new LibraryFileVO(...)}，否则编译直接失败（有意为之的强约束）。
 */
@Data
@AllArgsConstructor
public class LibraryFileVO {
    /** MinIO 内路径，形如 /library/xxx.pdf；库里存的就是这个相对路径，读文件时再拼 bucket 名 */
    String path;
    /** 文件字节数：取 {@code MultipartFile.getSize()} 而非回读 MinIO 的大小，前端用它算「0.4 MB」 */
    Long size;
    /** 文件类型：pdf / epub；按原始文件名后缀判定（浏览器给的 Content-Type 不可靠，不参与判断） */
    String type;
}
