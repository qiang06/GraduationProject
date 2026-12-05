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
 *
 * <p>调用方只有两处：{@code ImageController} 负责写（{@code POST /api/image/avatar}、
 * {@code POST /api/image/cache}，字段名都是 {@code file}），{@code ObjectController} 负责读
 * （{@code GET /images/**} → {@link #fetchImageFromMinio(OutputStream, String)}）。
 * 本层不判权限：图片是「谁都能看」的资源，{@code /images/**} 在 Security 里是公开路径。
 *
 * <p>事务与缓存边界：本层不加 {@code @Transactional}。上传是「写 MinIO 对象 → 写一行元数据」两步，
 * 对象存储不在数据库事务里，加注解也回滚不了已经写进去的文件；写库失败时最多留一个没人引用的对象
 * （孤儿文件，当前接受）。读方向也不缓存：{@code /images/**} 的 30 天 {@code Cache-Control}
 * 由 Controller 写在响应头上，让浏览器与 CDN 缓存，服务端不再存副本，避免图片占满磁盘。
 *
 * <p>限额与失败约定：{@code /api/image/*} 有 20 次/小时的上传频率限制（Redis 计数）；
 * 大小上限（头像 100KB、贴图 5MB）硬编码在 Controller，本层只负责写；失败一律抛异常
 * （{@code IOException} 或 {@code IllegalArgumentException}），由 Controller 转成 400/500。
 */
public interface ImageService extends IService<StoreImage> {

    /**
     * 上传头像，限制 100KB（硬编码在 Controller 侧）。
     *
     * <p>成功后会把 {@code db_account.avatar} 改成新的对象名，并删掉 MinIO 里这张旧头像
     * （只改这一列，不走整账号更新，避免覆盖掉并发修改的其他字段）。老用户第一次上传时
     * {@code avatar} 为 null，此时直接跳过删除，不去调 MinIO。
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
     * <p>对象放在 {@code /cache/yyyyMMdd/} 下按天分目录，方便按前缀批量清理；同时受
     * 20 次/小时的上传频率限制（Redis 计数），超限返回失败。路径里带随机 uuid，
     * 同一张图重复上传不会互相覆盖。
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
     * <p>入参 {@code image} 是库里存的相对路径（形如 {@code /avatar/xxx}），实现里会去掉前导斜杠
     * 再当对象名用；路径合法性、长度门槛、30 天 {@code Cache-Control} 都在 {@code ObjectController}
     * 处理，本层只做「读对象 → 拷流」。
     *
     * @param stream 响应输出流
     * @param image  MinIO 中的对象名
     * @throws Exception 对象不存在或网络异常
     */
    void fetchImageFromMinio(OutputStream stream, String image) throws Exception;
}
