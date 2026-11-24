package com.myproject.controller;


import com.myproject.entity.RestBean;
import com.myproject.service.ImageService;
import io.minio.errors.ErrorResponseException;
import jakarta.annotation.Resource;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 图片读取接口：{@code GET /images/**} → MinIO。
 *
 * <p>这是**唯一不需要登录**的业务接口（{@code SecurityConfiguration} 里 permitAll），
 * 因为 {@code <img src>} 带不上 Authorization 头。安全边界靠「对象名是随机 UUID」：
 * 知道路径就能看，猜不到别人的路径。
 *
 * <p>为什么不用 MinIO 的预签名 URL：预签名有有效期，帖子正文里存的是相对路径，
 * 每次都重新签很麻烦，所以走应用层转发。
 *
 * <p>注意这里**不支持 {@code Range}**，只适合图片；电子书阅读必须走
 * {@code /api/campus/library/{id}/file}（见坑 26）。
 */
@Slf4j
@RestController
public class ObjectController {

    @Resource
    ImageService service;

    /**
     * 通配路径统一入口。
     */
    @GetMapping("/images/**")
    public void imageFetch(HttpServletRequest request, HttpServletResponse response) throws Exception {
        this.fetchImage(request, response);
    }

    /**
     * 从 MinIO 取对象并写入响应流。
     *
     * <p>{@code request.getServletPath()} 形如 {@code /images/cache/20261022/xxx}，
     * {@code substring(7)} 去掉 {@code /images} 前缀得到对象名；长度 ≤13 的直接判 404
     * （最短的合法路径是 {@code /avatar/32 位 uuid}，比这短的一定是乱敲的）。
     *
     * <p>命中时设置 30 天 {@code Cache-Control}（{@code max-age=2592000}），
     * 对象名带 UUID、内容永不改变，可以放心让浏览器长期缓存。
     */
    private void fetchImage(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String imagePath = request.getServletPath().substring(7);
        ServletOutputStream stream = response.getOutputStream();
        if(imagePath.length() <= 13) {
            response.setStatus(404);
            stream.println(RestBean.failure(404, "Not found").toString());
        } else {
            try {
                service.fetchImageFromMinio(stream, imagePath);
                response.setContentType(getContentType(imagePath));
                response.setHeader("Cache-Control", "max-age=2592000");
            } catch (ErrorResponseException e) {
                // MinIO 用 NoSuchKey 表示对象不存在，这里只区分 404，其他错误记日志
                if(e.response().code() == 404) {
                    response.setStatus(404);
                    stream.println(RestBean.failure(404, "Not found").toString());
                } else {
                    log.error("从Minio获取图片出现异常: {}", e.getMessage(), e);
                }
            }
        }
    }

    /**
     * 按扩展名推断 Content-Type（所有上传的对象都没有后缀，所以默认 image/jpeg）。
     *
     * <p>上传路径是纯 UUID、不带扩展名，实际最常走到的就是最后的 jpeg 分支；
     * 保留后缀判断是为了兼容历史上带后缀的旧对象。
     */
    private String getContentType(String imagePath) {
        String lower = imagePath.toLowerCase();
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }
}
