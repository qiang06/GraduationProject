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
 *
 * <p>另一个坑：对象名里带时间戳目录（{@code cache/20261022/uuid}），
 * 所以不能用固定的 {@code substring} 之后再做白名单匹配，只能「原样交给 MinIO」，
 * 由 MinIO 自己判断这个 key 是否存在。
 */
@Slf4j
@RestController
public class ObjectController {

    /** 图片服务：负责把 MinIO 对象流式写进响应，以及上传时的 bucket 选择 */
    @Resource
    ImageService service;

    /**
     * 通配路径统一入口。
     */
    @GetMapping("/images/**")
    public void imageFetch(HttpServletRequest request, HttpServletResponse response) throws Exception {
        // 真正逻辑在私有方法里；这里保持方法本身只有一行，方便以后给不同前缀加差异化处理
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
        // 去掉 "/images" 这 7 个字符，剩下的就是 MinIO 里的对象 key；getServletPath 不含 query string，正好
        String imagePath = request.getServletPath().substring(7);
        // 先拿输出流：后面的正常/404/异常分支都要往里写，提前取出来可以少一次调用
        ServletOutputStream stream = response.getOutputStream();
        // 长度门槛当「粗筛」用：不查 MinIO 就能挡掉 /images/、/images/a 这类无效请求，省一次网络往返
        if(imagePath.length() <= 13) {
            // 用 setStatus 而不是 sendError，避免容器再渲染一页 HTML 错误页覆盖自定义 JSON
            response.setStatus(404);
            // 与项目其他接口一致的 RestBean 结构，方便前端统一处理
            stream.println(RestBean.failure(404, "Not found").toString());
        } else {
            try {
                // 核心：把对象字节流式写进 response；MinIO 侧不存在时抛 ErrorResponseException
                service.fetchImageFromMinio(stream, imagePath);
                // Content-Type 必须在写流之后设置也无妨（只要没 flush 就还能改），按后缀推断
                response.setContentType(getContentType(imagePath));
                // 30 天强缓存：对象名含 UUID，内容不会变，改图必然换 key，不存在缓存失效问题
                response.setHeader("Cache-Control", "max-age=2592000");
            } catch (ErrorResponseException e) {
                // MinIO 用 NoSuchKey 表示对象不存在，这里只区分 404，其他错误记日志
                if(e.response().code() == 404) {
                    // 对象确实不存在：对外统一 404，不泄漏 MinIO 的错误原文
                    response.setStatus(404);
                    // 同样返回 JSON，前端 <img> 会显示裂图，但接口调试时能看出原因
                    stream.println(RestBean.failure(404, "Not found").toString());
                } else {
                    // 非 404（鉴权失败、bucket 不存在、MinIO 宕机）属于服务端问题：只记日志，不回显细节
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
        // 先转小写再用 endsWith 判断，避免 ".PNG" 这类大写后缀漏判
        String lower = imagePath.toLowerCase();
        // png：浏览器能直接按 image/png 解码，透明通道不会丢
        if (lower.endsWith(".png")) return "image/png";
        // gif：动图必须给 image/gif，给 jpeg 会只显示首帧
        if (lower.endsWith(".gif")) return "image/gif";
        // webp：本项目前端上传允许 webp，但占用很小，保留判断以防历史数据
        if (lower.endsWith(".webp")) return "image/webp";
        // 兜底 image/jpeg：无后缀的 UUID 对象是绝大多数情况，上传时前端只允许 jpg/png/gif/webp
        return "image/jpeg";
    }
}
