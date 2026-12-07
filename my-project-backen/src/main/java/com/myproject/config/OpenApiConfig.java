package com.myproject.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 接口文档（OpenAPI 3 / Swagger UI）配置。
 *
 * <p>只做三件事：给文档一个中文标题和说明、声明 JWT 的 Bearer 认证方式、把认证方式设为全局默认。
 * <b>不</b>在这里列举接口 —— 接口清单由 springdoc 扫描 {@code @RestController} 自动生成，
 * 所以新增 Controller 不用回来改这个类。
 *
 * <p>访问方式（后端起来之后）：
 * <ul>
 *   <li>{@code http://localhost:8080/swagger-ui/index.html} —— 可点的文档界面</li>
 *   <li>{@code http://localhost:8080/v3/api-docs} —— 原始 OpenAPI JSON，可导入 Apifox / Postman</li>
 * </ul>
 * 这两个路径在 {@link SecurityConfiguration} 里放行了，不会返回 401。
 *
 * <p>坑一：本项目全部接口都要带 {@code Authorization: Bearer <token>}，所以必须声明 securityScheme，
 * 否则 Swagger UI 里点「Try it out」永远是 401 —— 界面右上角的「Authorize」按钮就是靠这里出现的。
 * <p>坑二：token 从哪来？先调 {@code POST /api/auth/login}（表单参数 {@code username}、{@code password}），
 * 响应体 {@code data.token} 就是要粘进「Authorize」的值，<b>不要</b>自己加 {@code Bearer } 前缀，
 * Swagger UI 会按 scheme 自动补。
 * <p>坑三：这里只管「文档长什么样」，不改变任何接口行为；即使 springdoc 依赖被移除，
 * 业务也照常运行，只是这几个路径回到 404。
 */
@Configuration
public class OpenApiConfig {

    /** 认证方案在本文档内的名字，下面定义方案和引用方案两处必须一致，写错会导致「Authorize」按钮不出现 */
    private static final String SECURITY_SCHEME_NAME = "BearerToken";

    /**
     * 注册唯一的 {@link OpenAPI} Bean：springdoc 启动时取它作为文档的骨架，其余内容自己扫描补全。
     *
     * @return 带标题、版本、联系人和全局 JWT 认证要求的文档定义
     */
    @Bean
    public OpenAPI campusForumOpenAPI() {
        // Info 是文档首页那块「标题 + 版本 + 描述」，答辩演示时对方第一眼看到的就是它
        Info info = new Info()
                // 标题用项目全名，和论文题目保持一致
                .title("校园论坛系统 API")
                // 版本号跟 git 的发布节奏走，先在 1.0；接口有破坏性变更时再改这里
                .version("1.0")
                // 描述支持 Markdown，这里写清三件最容易踩的事：统一响应格式、认证方式、错误码含义
                .description("""
                        基于 Spring Boot 3 + Vue 3 的校园论坛系统接口文档。

                        **统一响应格式**：所有接口都返回 `{ code, data, message }`，HTTP 状态码恒为 200，
                        业务结果看 `code`：200 成功、400 参数或业务错误、401 未认证、403 无权限、429 触发限流。

                        **认证方式**：先调 `POST /api/auth/login` 拿 token，再点右上角 Authorize 填入。
                        除 `/api/auth/**`、`/images/**` 和本文档路径外，其余接口都需要登录；
                        `/api/admin/**` 还要求账号角色是 admin。
                        """)
                // 联系人信息：公开仓库里只放占位值，别填真实姓名 / 学号 / 邮箱
                .contact(new Contact()
                        // 作者（占位）
                        .name("Developer")
                        // 联系方式（占位）
                        .email("dev@example.com"));

        // 认证方案：告诉文档「怎么在请求头里带凭证」，方案名要和上面的常量一致
        SecurityScheme bearerScheme = new SecurityScheme()
                // 类型选 HTTP：表示走标准的 Authorization 头，而不是 API Key 或 OAuth2 流程
                .type(SecurityScheme.Type.HTTP)
                // 具体方案是 bearer，Swagger UI 会自动加「Bearer 」前缀
                .scheme("bearer")
                // 令牌格式标注成 JWT，纯粹是给人看的提示，不影响请求
                .bearerFormat("JWT")
                // 一句说明，悬停在 Authorize 对话框上时显示
                .description("把登录接口返回的 token 原样粘进来即可，不用自己加 Bearer 前缀");

        // 组装：文档信息 + 一个可复用的认证方案
        return new OpenAPI()
                // 基本信息
                .info(info)
                // components 里放可被引用的公共定义，目前只有认证方案一项
                .components(new Components()
                        // 注册方案，第一个参数就是上面那个常量名
                        .addSecuritySchemes(SECURITY_SCHEME_NAME, bearerScheme))
                // 全局默认要求认证：这样每个接口都会出现小锁图标，不必逐个接口标注
                .addSecurityItem(new SecurityRequirement()
                        // 引用上面注册的方案；公开接口（登录、注册）在界面上照样可以直接调用，
                        // 不带 token 时服务端按放行规则处理，这里只是「建议带」
                        .addList(SECURITY_SCHEME_NAME));
    }
}
