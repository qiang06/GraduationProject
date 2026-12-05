package com.myproject.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 管理端新增/修改图书馆资源的请求体。
 *
 * <p>{@code id} 为空表示新增；{@code url}（外链）与 {@code fileUrl}（站内阅读文件）
 * 至少有一个才有意义，这条业务规则由 Service 判断。
 *
 * <p>职责与位置：{@code POST /api/admin/campus/library/save} 的请求体，仅管理员可提交，
 * 由 {@code CampusAdminController} 接收、{@code LibraryServiceImpl#saveResource} 转换为
 * {@code LibraryResource} 实体落库（图书是本地维护的数据，不对接学校图书馆系统）。
 * <p>关键设计：这里的校验只是「形状」层（非空、长度），安全相关的判断都放在 Service：
 * {@code url} 协议白名单（挡 {@code javascript:}）、{@code fileUrl} 必须是本模块上传路径（挡路径穿越）、
 * {@code fileType} 以文件后缀为准而不信任前端传值。分两层是因为形状错该返回 400 字段提示，
 * 业务/安全错该返回带原因的业务文案，两者在前端的展示方式不同。
 * <p>已知坑：{@code description} 按纯文本存，前端详情页不能直接 v-html 渲染；
 * 富文本只用于通知与公告（那两处才是 HTML + sanitize）。
 */
@Data
public class LibrarySaveVO {
    /** 资源 id：null = 新增 */
    // 用包装类型 Integer 才有 null 语义：int 一旦默认 0，Service 就无法区分「新增」与「编辑 id=0」
    Integer id;

    /** 书名 */
    @NotBlank
    @Length(max = 120)
    // 书名是列表页唯一的识别信息，允许中文/外文书名，长度 120 足够放完整副标题
    String title;

    /** 作者 */
    @Length(max = 80)
    // 作者可空：公版古籍、汇编资料可能没有明确作者，卡成必填会让管理员只能乱填
    String author;

    /** 分类：专业 / 文学 / 考试 / 其他 */
    @NotBlank
    @Length(max = 20)
    // 分类是前端筛选维度的取值来源，必填；具体取值不在注解里枚举，是为了以后加分类不用改代码（改库即可）
    String category;

    /** 封面图路径（由 /api/image/cache 上传得到） */
    @Length(max = 255)
    // 存的是 MinIO 相对路径（/cache/...），不是完整 URL：换域名/端口时不用洗库
    String cover;

    /** 内容简介，纯文本 */
    @Length(max = 2000)
    // 2000 字上限对应 MySQL TEXT 列，纯文本按字计；不在这里做 HTML 过滤，因为入库前 ContentSanitizer 会统一处理
    String description;

    /** 外部链接，Service 会再校验协议只允许 http/https，防止 javascript: 伪协议 */
    @Length(max = 500)
    // 长度 500 而不是 255：学校图书馆的检索链接常带一长串查询参数，容易超过 255
    String url;

    /** 由 /api/admin/campus/library/file 上传接口返回，不接受任意 URL */
    @Length(max = 255)
    // 只接受上传接口返回的 /library/xxx 相对路径，Service 会再校验前缀与后缀，防止拿别的对象当书流出
    String fileUrl;

    /** 文件字节数，与 fileUrl 一起保存，详情页展示大小 */
    // 没有上限注解：真实大小由上传接口按 50MB 卡死，这里只是回填展示值，不再重复限制
    Long fileSize;

    /** 文件类型：pdf / epub，决定前端用 PDF.js 还是 epub.js */
    @Length(max = 16)
    // 前端传什么都只做长度限制，Service 落库前会用文件后缀覆盖它，避免出现 fileType=pdf 但实际是 epub 的错配
    String fileType;
}
