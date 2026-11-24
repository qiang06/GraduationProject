package com.myproject.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.Account;
import com.myproject.entity.dto.StoreImage;
import com.myproject.mapper.AccountMapper;
import com.myproject.mapper.ImageServiceMapper;
import com.myproject.service.ImageService;
import com.myproject.utils.Const;
import com.myproject.utils.FlowUtils;
import io.minio.*;
import jakarta.annotation.Resource;
import org.apache.commons.compress.utils.IOUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.UUID;

/**
 * 图片上传实现：真正的文件写进 MinIO，数据库只存对象名。
 *
 * <p>对象命名规则：
 * <ul>
 *   <li>头像 {@code /avatar/<32 位 uuid>}，替换时删掉旧对象；</li>
 *   <li>贴图 {@code /cache/yyyyMMdd/<32 位 uuid>}，按天分目录便于按日期清理。</li>
 * </ul>
 *
 * <p>上传失败（MinIO 不可用、账号行已被删等）统一返回 {@code null}，
 * 由 Controller 转成错误响应，不向上抛异常。
 */
@Service
public class ImageServiceImpl extends ServiceImpl<ImageServiceMapper,StoreImage> implements ImageService {


    /** MinIO 客户端，见 {@code MinioConfiguration} */
    @Resource
    MinioClient client;

    @Resource
    AccountMapper mapper;

    /** 用于贴图上传的小时级限流计数 */
    @Resource
    FlowUtils flowUtils;

    /** 注意：{@code SimpleDateFormat} 非线程安全，此处只作为单例复用格式化对象 */
    private final SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd");


    /**
     * 上传头像并回写 {@code db_account.avatar}。
     *
     * <p>顺序是「先传新图 → 删旧图 → 更新数据库」：先传能保证数据库里不会出现抓不到的对象；
     * 更新失败（账号行不存在）时新对象会成为孤儿文件，属于可接受的代价。
     *
     * @return 新的相对路径；任一步失败返回 {@code null}
     */
    @Override
    public String uploadAvatar(MultipartFile file, int id) throws IOException {
        String imageName = UUID.randomUUID().toString().replace("-", "");
        imageName = "/avatar/" + imageName;
        PutObjectArgs args = PutObjectArgs.builder()
                .bucket("study")
                // 第三个参数 -1 表示未知分片大小，MinIO SDK 会自动选用合适的 partSize
                .stream(file.getInputStream(), file.getSize(), -1)
                .object(imageName)
                .build();
        try {
            client.putObject(args);
            String avatar = mapper.selectById(id).getAvatar();
            this.deleteOldAvatar(avatar);
            if(mapper.update(null, Wrappers.<Account>update()
                    .eq("id", id).set("avatar", imageName)) > 0) {
                return imageName;
            } else
                return null;
        } catch (Exception e) {
            log.error("图片上传出现问题: "+ e.getMessage(), e);
            return null;
        }
    }

    /**
     * 上传贴图（发帖/评论/公告正文里的图片）。
     *
     * <p>先过业务限流：同一用户 1 小时内最多 20 次（Redis 计数器
     * {@code Const.FORUM_IMAGE_COUNTER + uid}），超限直接返回 {@code null}。
     * 成功后往 {@code db_image_store} 记一条元数据（uid、对象名、时间），便于日后清理。
     *
     * @return 相对路径（形如 {@code /cache/20261022/xxx}）；限流或失败返回 {@code null}
     */
    @Override
    public String uploadImage(MultipartFile file, int id) throws IOException {
        String key = Const.FORUM_IMAGE_COUNTER + id;
        if(!flowUtils.limitPeriodCounterCheck(key, 20, 3600))
            return null;
        String imageName = UUID.randomUUID().toString().replace("-", "");
        Date date = new Date();
        imageName = "/cache/" + format.format(date) + "/" + imageName;
        PutObjectArgs args = PutObjectArgs.builder()
                .bucket("study")
                .stream(file.getInputStream(), file.getSize(), -1)
                .object(imageName)
                .build();
        try {
            client.putObject(args);
            if(this.save(new StoreImage(id, imageName, date))) {
                return imageName;
            } else {
                return null;
            }
        } catch (Exception e) {
            log.error("图片上传出现问题: "+ e.getMessage(), e);
            return null;
        }
    }

    /**
     * 把 MinIO 里的对象直接流式拷贝到响应输出流（{@code GET /images/**}）。
     *
     * <p>不落本地磁盘，避免图片占满服务器空间；调用方负责设置
     * {@code Content-Type} 与 30 天 {@code Cache-Control}。
     */
    @Override
    public void fetchImageFromMinio(OutputStream stream, String image) throws Exception {
        GetObjectArgs args = GetObjectArgs.builder()
                .bucket("study")
                .object(image)
                .build();
        GetObjectResponse response = client.getObject(args);
        IOUtils.copy(response, stream);

    }

    /** 删除旧头像对象；旧值为空（首次上传）时直接跳过 */
    private void deleteOldAvatar(String avatar) throws Exception {
        if(avatar == null || avatar.isEmpty()) return;
        RemoveObjectArgs remove = RemoveObjectArgs.builder()
                .bucket("study")
                .object(avatar)
                .build();
        client.removeObject(remove);
    }
}
