package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.StoreImage;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.OutputStream;


/**
 * 图片业务的接口：上传到 MinIO + 记录元数据 + 反向读取。
 *
 * <p>bucket 固定 {@code study}：头像存 {@code /avatar/<uuid>}，
 * 帖子／评论里的插图存 {@code /cache/yyyyMMdd/<uuid>}（按天分目录便于清理）。
 * 数据库 {@code db_image_store} 只记 uid、对象名和上传时间。
 */
public interface ImageService extends IService<StoreImage> {

    /**
     * 上传头像，限制 100KB（硬编码在 Controller 侧）。
     *
     * @param file 上传的文件
     * @param id   上传者 uid
     * @return 可直接拼在 {@code /images} 后面的相对路径，同时会更新 {@code db_account.avatar}
     * @throws IOException 读文件或写 MinIO 失败
     */
    String uploadAvatar(MultipartFile file, int id) throws IOException;

    /**
     * 上传普通图片（帖子/评论插图），限制 5MB。
     *
     * @param file 上传的文件
     * @param id   上传者 uid
     * @return MinIO 相对路径；前端需拼上 {@code axios.defaults.baseURL + '/images'} 才能显示
     * @throws IOException 读文件或写 MinIO 失败
     */
    String uploadImage(MultipartFile file, int id) throws IOException;

    /**
     * 从 MinIO 读对象并写入输出流（{@code /images/**} 静态访问走这里）。
     *
     * <p>不缓存文件到本地磁盘，直接流式转发，避免图片占满服务器空间。
     *
     * @param stream 响应输出流
     * @param image  MinIO 中的对象名
     * @throws Exception 对象不存在或网络异常
     */
    void fetchImageFromMinio(OutputStream stream, String image) throws Exception;
}
