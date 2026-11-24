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


    @Resource
    ImageService service;

    /**
     * 上传正文图片。
     *
     * @param file 表单字段名必须是 {@code file}
     * @return 成功时 data 为相对路径（形如 {@code /cache/20261022/xxx}）
     */
    @PostMapping("/cache")
    public RestBean<String> uploadImage(@RequestParam("file") MultipartFile file,
                                        @RequestAttribute(Const.ATTR_USER_ID) int id,
                                        HttpServletResponse response) throws IOException {
        if(file.getSize() > 1024 * 1024 * 5)
            return RestBean.failure(400, "图片不能大于5MB");
        log.info("正在进行图片上传操作...");
        String url = service.uploadImage(file, id);
        if(url != null) {
            log.info("图片上传成功，大小: {}", file.getSize());
            return RestBean.success(url);
        } else {
            // 这里顺手把 HTTP 状态也置 400（另一个上传接口没这么做），前端只看 code，不影响功能
            response.setStatus(400);
            return RestBean.failure(400, "图片上传失败，请联系管理员！");
        }
    }

    /**
     * 上传头像：写 MinIO 成功后回写 {@code db_account.avatar}，并删除旧头像对象。
     */
    @PostMapping("/avatar")
    public RestBean<String> uploadAvatar(@RequestParam("file") MultipartFile file,
                                         @RequestAttribute(Const.ATTR_USER_ID) int id) throws IOException {
        
        if(file.getSize() > 1024 * 100)
            return RestBean.failure(400, "头像图片不能大于100KB");
        log.info("正在进行头像上传操作...");
        String url = service.uploadAvatar(file, id);
        if(url != null) {
            log.info("头像上传成功，大小: {}", file.getSize());
            return RestBean.success(url);
        } else {
            return RestBean.failure(400, "头像上传失败，请联系管理员！");
        }
    }
}
