package com.myproject.controller;

import com.myproject.entity.RestBean;
import com.myproject.service.ImageService;
import com.myproject.utils.Const;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * 图片上传接口（前缀 {@code /api/image}，需要登录）。
 *
 * <p>两个入口的差别只在大小上限与落库位置：
 * <ul>
 *   <li>{@code /cache}：帖子/评论/公告正文里的图，≤5MB，存 {@code /cache/yyyyMMdd/<uuid>}，
 *       另外写一条 {@code db_image_store} 元数据，并按用户每小时 20 次限流；</li>
 *   <li>{@code /avatar}：头像，≤100KB，存 {@code /avatar/<uuid>}，替换时删旧对象。</li>
 * </ul>
 *
 * <p>大小是**代码里硬编码**的（不是 {@code spring.servlet.multipart} 的 50MB 配置，见坑 8/28）；
 * 返回的是 MinIO 相对路径，前端必须拼上 {@code axios.defaults.baseURL + '/images'} 才能显示。
 */
@RestController
@RequestMapping("/api/image")
@Slf4j
public class ImageController {


    // 图片业务：与 MinIO 交互、写 db_image_store 元数据、覆盖头像时删旧对象，本类只做大小校验
    @Resource
    ImageService service;

    /**
     * 上传正文图片。
     *
     * @param file 表单字段名必须是 {@code file}
     * @return 成功时 data 为相对路径（形如 {@code /cache/20261022/xxx}）
     *
     * 大小上限 5MB 是代码里硬编码的（不走 multipart 的 50MB 配置，坑 8）；同一用户每小时最多 20 次，
     * 超限或写入失败时 Service 返回 null。
     */
    @PostMapping("/cache")
    public RestBean<String> uploadImage(@RequestParam("file") MultipartFile file,
                                        @RequestAttribute(Const.ATTR_USER_ID) int id,
                                        HttpServletResponse response) throws IOException {
        // 先按 5MB 挡掉超大文件：在进 Service、占 MinIO 空间之前就返回，避免白传一遍
        if(file.getSize() > 1024 * 1024 * 5)
            return RestBean.failure(400, "图片不能大于5MB");
        // 日志打在调用之前：上传要几百毫秒到几秒，出问题时靠「有开始没成功」这一对日志定位
        log.info("正在进行图片上传操作...");
        // 返回 MinIO 相对路径；IO 异常在 Service 里已捕获并转成 null，所以这里只需判 null
        String url = service.uploadImage(file, id);
        // url 非 null 说明对象已写入 MinIO 且元数据已落库，可以回给前端
        if(url != null) {
            // 只记大小不记文件名：文件名由用户提供，可能带隐私和奇怪字符，日志里没必要
            log.info("图片上传成功，大小: {}", file.getSize());
            // data 是相对路径（/cache/yyyyMMdd/xxx），前端必须拼 baseURL + '/images' 才是可访问 URL（坑 35）
            return RestBean.success(url);
        } else {
            // 这里顺手把 HTTP 状态也置 400（另一个上传接口没这么做），前端只看 code，不影响功能
            // 顺手把 HTTP 状态置 400 是历史遗留（/avatar 没这么做），前端 defaultFailure 只看 body 里的 code
            response.setStatus(400);
            // 提示语不暴露 MinIO、桶名、异常栈等内部信息，统一引导「联系管理员」
            return RestBean.failure(400, "图片上传失败，请联系管理员！");
        }
    }

    /**
     * 上传头像：写 MinIO 成功后回写 {@code db_account.avatar}，并删除旧头像对象。
     *
     * @param file   表单字段名必须是 file，大小 ≤100KB
     * @return 成功时 data 是新头像的相对路径（形如 /avatar/xxx）
     */
    @PostMapping("/avatar")
    public RestBean<String> uploadAvatar(@RequestParam("file") MultipartFile file,
                                         @RequestAttribute(Const.ATTR_USER_ID) int id) throws IOException {
        
        // 头像上限 100KB，同样硬编码；手机直出的照片必须先在前端裁剪压缩，否则一定超限
        if(file.getSize() > 1024 * 100)
            return RestBean.failure(400, "头像图片不能大于100KB");
        // 日志前缀与 /cache 区分开，排查时能一眼看出是哪条上传链路
        log.info("正在进行头像上传操作...");
        // 覆盖式更新：Service 写完新对象会回写 db_account.avatar 并删掉旧对象，这里不用管清理
        String url = service.uploadAvatar(file, id);
        // 新头像已写入 MinIO 且账号记录已更新，可以回路径给前端刷新
        if(url != null) {
            // 头像只有几十 KB，这条日志主要用于确认「同一个人反复换头像」时是否真的覆盖成功
            log.info("头像上传成功，大小: {}", file.getSize());
            // 前端拿到后要拼 baseURL + '/images' 才能显示，直接拿去当 img.src 会按 5173 端口解析成 404
            return RestBean.success(url);
        } else {
            // 注意这里没有像 /cache 那样 setStatus(400)，HTTP 仍是 200，只靠 body 的 code 区分成功与失败
            return RestBean.failure(400, "头像上传失败，请联系管理员！");
        }
    }
}
