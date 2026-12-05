package com.myproject.utils;

/**
 * 一些常量字符串整合
 *
 * <p>把散落在 Spring Security 配置、过滤器、监听器、Service 里的字面量集中到这里，
 * 主要是为了「同一份约定只写一遍」：Redis key 前缀、过滤器顺序号、请求属性名、
 * 角色字符串、队列名、以及几处需要前后端一致的中文提示语。
 *
 * <p>几条必须遵守的约定：
 * <ul>
 *   <li>Redis key 前缀统一以 {@code :} 结尾，拼上 id 或 uuid 就是完整 key，
 *       形如 {@code jwt:blacklist:<uuid>}、{@code weather:cache:101010100}，
 *       好处是运维可以直接 {@code KEYS <前缀>*} 批量排查或清理；</li>
 *   <li>过滤器顺序号必须是负数才能排在 Spring Security 过滤链之前（数值越小越靠前），
 *       改动会直接影响「CORS 先于限流、限流先于鉴权」这一执行顺序，别随手调；</li>
 *   <li>类被声明为 {@code final} 且只有常量、没有构造方法私有化，
 *       属于「工具常量类」，不允许实例化后承载状态。</li>
 * </ul>
 *
 * <p>注意：本类里只有编译期常量与固定前缀，不含业务可调参数（如缓存时长、限流阈值），
 * 那些写在 {@code application.yml} 里，方便不改代码就调整。
 */
public final class Const {
    //JWT令牌
    /** JWT 黑名单前缀：登出时把 token 的 JTI 按剩余有效期写进来，鉴权过滤器命中即视为已失效 */
    public final static String JWT_BLACK_LIST = "jwt:blacklist:";
    /** JWT 签发频率限制前缀：同一账号短时间内反复登录时用于计数，防止登录接口被刷 */
    public final static String JWT_FREQUENCY = "jwt:frequency:";
    //请求频率限制
    /** 限流计数器前缀：按「客户端 IP + 请求路径」累加，到达阈值后转成下面的封禁 key */
    public final static String FLOW_LIMIT_COUNTER = "flow:counter:";
    /** 限流封禁标记前缀：命中后 30 秒内该 IP 的请求一律直接返回 429，不再计数 */
    public final static String FLOW_LIMIT_BLOCK = "flow:block:";
    //邮件验证码
    /** 验证码发送间隔限制前缀：带 TTL 的占位 key，存在即表示 60 秒内已发过，用来拦截重复请求 */
    public final static String VERIFY_EMAIL_LIMIT = "verify:email:limit:";
    /** 验证码内容前缀：存注册/重置/改邮箱三类验证码，值带过期时间，校验成功后需要主动删除 */
    public final static String VERIFY_EMAIL_DATA = "verify:email:data:";
    //过滤器优先级
    /** 业务限流过滤器顺序号：比 CORS 靠后、比 JWT 鉴权靠前，保证被限流的请求不再查库验 token */
    public final static int ORDER_FLOW_LIMIT = -101;
    /** CORS 过滤器顺序号：最小（最靠前），跨域预检必须在鉴权与限流之前放行，否则浏览器只看到 CORS 报错 */
    public final static int ORDER_CORS = -102;
    //请求自定义属性
    /** 请求属性名：JwtAuthorizeFilter 校验通过后把当前用户 id 塞进 request，Controller 从这里取，不用再解析 token */
    public final static String ATTR_USER_ID = "userId";
    //消息队列
    /** 邮件队列名：RabbitMQ 里注册的队列与交换机都用它，生产者（Service）与消费者（MailQueueListener）必须一致 */
    public final static String MQ_MAIL = "mail";
    //用户角色
    /** 默认角色：注册即普通用户；注意 Spring Security 里的权限名要拼成 {@code ROLE_user} */
    public final static String ROLE_DEFAULT = "user";
    /** 管理员角色：拼成 {@code ROLE_admin}，仅 {@code /api/admin/**} 需要，管理员同时也拥有普通用户权限 */
    public final static String ROLE_ADMIN = "admin";
    //用户名已被使用
    /** 注册时的用户名冲突提示：直接回给前端展示，属于用户可见文案，改动要考虑前端是否按文案做判断 */
    public final static String USERNAME_HAS_BEEN_USED = "此用户名已被其他用户使用，请重新更换！";
    //论坛相关
    /** 天气缓存前缀：拼城市 id，TTL 1 小时；和风临时不可用时靠它兜底显示 */
    public final static String FORUM_WEATHER_CACHE = "weather:cache:";
    /** 图片上传计数前缀：拼用户 id，每小时上限 20 次，超限返回 400 而不是 429（业务级限制） */
    public final static String FORUM_IMAGE_COUNTER = "forum:image:";
    /** 发帖频率限制前缀：拼用户 id，TTL 10 秒，存在即说明刚发过，防止刷屏 */
    public final static String FORUM_TOPIC_CREATE_COUNTER = "forum:topic:create:";
    /** 评论频率限制前缀：拼用户 id，TTL 3 秒，比发帖更宽松但仍然拦得住连点提交 */
    public final static String FORUM_TOPIC_COMMENT_COUNTER = "forum:topic:comment:";
    /** 帖子列表预览缓存前缀：拼分页/筛选条件，TTL 2 分钟；改状态、编辑、删帖时必须主动清掉对应 key */
    public final static String FORUM_TOPIC_PREVIEW_CACHE = "topic:preview:";
}
