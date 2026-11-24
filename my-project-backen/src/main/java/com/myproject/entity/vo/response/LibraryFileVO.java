package com.myproject.entity.vo.response;

import lombok.AllArgsConstructor;
import lombok.Data;

/** 管理员上传电子书后返回给前端的元数据，保存资源时原样带回 */
@Data
@AllArgsConstructor
public class LibraryFileVO {
    /** MinIO 内路径，形如 /library/xxx.pdf */
    String path;
    /** 文件字节数 */
    Long size;
    /** 文件类型：pdf / epub */
    String type;
}
