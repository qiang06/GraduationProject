package com.myproject.service.impl;

// MyBatis-Plus 两件套：Wrappers 用来拼「按 id 改 avatar 一列」的 update 条件，ServiceImpl 提供 save/update 模板方法；
// 紧随其后的实体与 Mapper 是成对的 —— Account/AccountMapper 管头像回写，StoreImage/ImageServiceMapper 管贴图记账。
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.Account;
import com.myproject.entity.dto.StoreImage;
import com.myproject.mapper.AccountMapper;
import com.myproject.mapper.ImageServiceMapper;
// 本类要实现的接口，以及两个工具：Const 提供限流 key 前缀，FlowUtils 提供 Redis 小时级计数器。
import com.myproject.service.ImageService;
import com.myproject.utils.Const;
import com.myproject.utils.FlowUtils;
// MinIO 官方 SDK，用 * 整包引入：putObject/getObject/removeObject 的 Args 与 Builder 落在好几个子包里。
import io.minio.*;
import jakarta.annotation.Resource;
import org.apache.commons.compress.utils.IOUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

// java.* 一组：IOException 是三个方法签名里唯一要声明的受检异常，其余是输出流、日期格式化与 uuid。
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
 *
 * <p>架构位置：Controller 只做大小校验（头像 100KB、贴图 5MB 硬编码在 {@code ImageController}），
 * 落盘/删旧/记账都在本类；读取走 {@link #fetchImageFromMinio}，
 * 由 {@code GET /images/**} 的控制器把流写进响应，因此本类不关心 HTTP 状态码与缓存头。
 *
 * <p>已知坑：MinIO 侧成功、数据库侧失败会留下无人引用的「孤儿对象」——
 * 这里刻意不做回滚删除，因为回滚本身也可能失败，宁可留下垃圾也不要让调用方拿到半个结果。
 */
@Service
public class ImageServiceImpl extends ServiceImpl<ImageServiceMapper,StoreImage> implements ImageService {


    /** MinIO 客户端，见 {@code MinioConfiguration} */
    @Resource
    MinioClient client;

    /** 账号表 Mapper：头像上传成功后要把新对象名回写到 db_account.avatar，旧值也从这里读 */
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
        // 去掉 uuid 里的横线，得到 32 位纯十六进制串，避免文件名里出现容易被截断的连字符
        String imageName = UUID.randomUUID().toString().replace("-", "");
        // 头像统一放 /avatar 前缀下，与贴图的 /cache 前缀区分，便于按前缀做生命周期管理
        imageName = "/avatar/" + imageName;
        PutObjectArgs args = PutObjectArgs.builder()
                .bucket("study")
                // 第三个参数 -1 表示未知分片大小，MinIO SDK 会自动选用合适的 partSize
                .stream(file.getInputStream(), file.getSize(), -1)
                .object(imageName)
                .build();
        try {
            // 第一步：新图先写进 MinIO，此时旧头像仍可用，用户不会看到破图
            client.putObject(args);
            // 第二步：读当前头像路径；账号不存在时这里会抛 NPE，被下面的 catch 统一吞成 null
            String avatar = mapper.selectById(id).getAvatar();
            // 第三步：删旧对象。放数据库更新之前，避免更新成功后删旧图失败再回头补救
            this.deleteOldAvatar(avatar);
            // 第四步：只更新 avatar 一列；update 返回受影响行数，>0 才算真的落库成功
            if(mapper.update(null, Wrappers.<Account>update()
                    .eq("id", id).set("avatar", imageName)) > 0) {
                // 落库成功才把路径交给调用方，前端立即能拼出可访问的 URL
                return imageName;
            } else
                // 影响行数为 0：账号行已被删，返回 null 让 Controller 报错，新对象成为孤儿
                return null;
        } catch (Exception e) {
            // MinIO 不可用 / 网络超时 / 账号被删都在这里收口：只记日志，不向 Controller 抛异常
            log.error("图片上传出现问题: "+ e.getMessage(), e);
            // 统一用 null 表示失败，Controller 据此返回「上传失败」而不是 500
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
        // 限流 key 按用户区分：每个用户独立计数，互不影响
        String key = Const.FORUM_IMAGE_COUNTER + id;
        // 1 小时（3600 秒）窗口内最多 20 张；超限直接退出，连 MinIO 都不碰，省带宽也防刷
        if(!flowUtils.limitPeriodCounterCheck(key, 20, 3600))
            return null;
        // 同头像：32 位无横线 uuid，保证对象名全局唯一、不可枚举
        String imageName = UUID.randomUUID().toString().replace("-", "");
        // 记下本次时间，既用于目录命名，也作为 db_image_store.time 入库，两处必须一致
        Date date = new Date();
        // 按天分目录（/cache/yyyyMMdd/）：将来按日期整目录清理最省事
        imageName = "/cache/" + format.format(date) + "/" + imageName;
        // 与头像用同一套写法（bucket 固定 study、流式上传、对象名就是路径），分片大小也交给 SDK 自己算
        PutObjectArgs args = PutObjectArgs.builder()
                .bucket("study")
                .stream(file.getInputStream(), file.getSize(), -1)
                .object(imageName)
                .build();
        try {
            // 先把字节写进 MinIO，再记元数据；反过来的话会出现「有记录没文件」的脏数据
            client.putObject(args);
            // 元数据入库成功才算完成；save 失败说明库不可用，返回 null 但不回删对象
            if(this.save(new StoreImage(id, imageName, date))) {
                // 返回相对路径，前端要自己拼 baseURL + /images 才能访问（见 utils/quillSetup.js）
                return imageName;
            } else {
                // 入库失败：没有元数据就查不到归属人，清不了账，只能返回 null
                return null;
            }
        } catch (Exception e) {
            // 与头像一致：底层异常不外抛，避免把 MinIO 的内部报错暴露到接口响应里
            log.error("图片上传出现问题: "+ e.getMessage(), e);
            // null = 失败信号，由 Controller 转成业务错误提示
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
                // image 是库里存的相对路径（如 /avatar/xxx），去掉前导斜杠后正好是 MinIO 的对象名
                .object(image)
                .build();
        // 拿到的是流式响应，不会把整张图读进内存，大图也不会把堆撑爆
        GetObjectResponse response = client.getObject(args);
        // 直接边读边写进 HTTP 响应；注意此处不关闭 stream，交给 Servlet 容器在请求结束时关
        IOUtils.copy(response, stream);

    }

    /** 删除旧头像对象；旧值为空（首次上传）时直接跳过 */
    private void deleteOldAvatar(String avatar) throws Exception {
        // 首次上传的用户 avatar 为 null 或空串，此时没有任何对象要删，直接返回避免 MinIO 报错
        if(avatar == null || avatar.isEmpty()) return;
        // 组装删除参数：object 原样传库里的相对路径（带前导斜杠），与 putObject 时写入的名字逐字一致，不能自行拼路径
        RemoveObjectArgs remove = RemoveObjectArgs.builder()
                .bucket("study")
                .object(avatar)
                .build();
        // 删除是幂等的：对象不存在时 MinIO 也返回成功，所以不必先判断存在性
        client.removeObject(remove);
    }
}
