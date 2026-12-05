package com.myproject.utils;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.Claim;
import com.auth0.jwt.interfaces.DecodedJWT;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

import java.util.Calendar;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * JWT 签发、解析与注销工具（HMAC256）。
 * <p>
 * 令牌放在 {@code Authorization: Bearer <token>} 头里，claims 为 {@code id / name / authorities}
 * 加一个 UUID 作为 JTI。过期时间由 {@code spring.security.jwt.expire} 决定，<b>单位是天</b>
 * （{@link #expireTime()} 里是 {@code HOUR * expire * 24}，AGENTS.md 坑 3）。
 * <p>
 * 「注销」不是改令牌，而是把 JTI 按剩余有效期写进 Redis 黑名单
 * （{@code Const.JWT_BLACK_LIST + uuid}），{@link #resolveJwt} 每次都会查这张表，
 * 因此退出登录后同一令牌立刻失效。
 * <p>
 * 注意：{@link #resolveJwt} 只负责验签/过期/黑名单；权限以数据库为准，
 * 由调用方把最新 {@code db_account.role} 传进 {@link #toUser(DecodedJWT, String)} 重建（坑 15）。
 *
 * <p>在架构中的位置：认证链路上唯一的令牌工具，被 {@code JwtAuthorizeFilter}（每个已登录请求）
 * 和 {@code AuthorizeController}（登录签发、登出注销）使用。它自己不碰数据库、不读 SecurityContext，
 * 只做「字节层面的验签 + Redis 黑名单查询」，因此可以单独单测。
 */
@Component
public class JwtUtils {

    /** 签名密钥，取自 {@code spring.security.jwt.key}（环境变量 JWT_SECRET）；换掉它等于让所有旧令牌立即失效 */
    @Value("${spring.security.jwt.key}")
    String key;

    /** 令牌有效期，单位<b>天</b>（见 {@link #expireTime()}），取自 {@code spring.security.jwt.expire}，默认 7 */
    @Value("${spring.security.jwt.expire}")
    int expire;

    /** Redis 客户端，只用于存放「已注销令牌」的 JTI 黑名单，键前缀 {@code Const.JWT_BLACK_LIST} */
    @Resource
    StringRedisTemplate stringRedisTemplate;


    /**
     * 注销令牌：把它的 JTI 写进 Redis 黑名单，剩余有效期内该令牌一律失效。
     * <p>解析失败（头格式不对、签名不匹配、已过期）都返回 false，调用方据此提示「令牌无效」；
     * 重复注销同一个仍然有效的令牌也返回 false（黑名单里已经存在），不会刷新 TTL。
     *
     * @param headerToken 请求头里原始的值，形如 {@code Bearer eyJ...}
     * @return true 表示本次成功把它拉黑；false 表示令牌本来就不可用或已注销
     */
    public boolean invalidateJwt(String headerToken) {
        // 先去前缀拿纯令牌；格式不对直接 false，不必浪费一次验签
        String token = this.converseToken(headerToken);
        if (token == null) return false;
        // 用与签发相同的密钥构造算法，密钥不一致时验签必然失败
        Algorithm algorithm = Algorithm.HMAC256(key);
        // 校验器只管签名与过期，不校验 claims 内容（JWT.require 默认不要求任何 claim）
        JWTVerifier jwtVerifier = JWT.require(algorithm).build();
        try {
            // 签名错/过期都会在这里抛 JWTVerificationException，落到下面的 catch
            DecodedJWT jwt = jwtVerifier.verify(token);
            // JTI 是签发时随机生成的 UUID，作为黑名单的主键，比用整个 token 当键更短也更安全
            String id = jwt.getId();
            // 交给 decodeToken 真正写 Redis，返回结果直接透传给调用方
            return decodeToken(id,jwt.getExpiresAt());
        } catch (JWTVerificationException e) {
            // 令牌本身无效（伪造、过期、格式破坏），没有拉黑的必要，按「注销失败」处理
            return false;
        }
    }


    /**
     * 把 JTI 写入黑名单。
     * <p>TTL 取「剩余有效期」而不是固定值：令牌自然过期后黑名单条目就没有意义了，
     * 让 Redis 自动回收可以避免黑名单无限增长。
     *
     * @param uuid JWT 的 JTI
     * @param expireTime 令牌自带的过期时刻
     * @return true 写入成功；false 表示该令牌之前已被注销
     */
    private boolean decodeToken(String uuid, Date expireTime) {
        // 已经拉黑过就不要重复写，否则会把 TTL 重置成「当前剩余时间」，等于变相延长黑名单寿命
        if (this.isInvalidToken(uuid))
            return false;
        // 以当前时刻为基准算剩余毫秒数
        Date now = new Date();
        // 用 max(...,0) 兜底：极端情况下（时钟回拨/刚好过期）差值可能为负，负数 TTL 会让 Redis 直接报错
        long expire = Math.max(expireTime.getTime() - now.getTime(), 0);
        // 值存空串，只靠「键是否存在」表示已注销；单位是毫秒，与上面算出的差值对应
        stringRedisTemplate.opsForValue().set(Const.JWT_BLACK_LIST + uuid, "", expire, TimeUnit.MILLISECONDS);
        // 走到这里说明本次是首次注销，返回 true 让 Controller 能区分「刚注销」和「本来就没效」
        return true;
    }

    /**
     * 查该 JTI 是否已在黑名单里。
     * <p>直接用 hasKey，不读值——黑名单的值没有语义。
     * 注意这里没做异常兜底：Redis 挂掉会抛到上层，鉴权链路整体失败（宁可 500 也不放行可疑令牌）。
     */
    private boolean isInvalidToken(String uuid) {
        // 前缀 + JTI 组成最终键名；返回 Boolean，hasKey 理论上不会返回 null
       return stringRedisTemplate.hasKey(Const.JWT_BLACK_LIST + uuid);
    }



    /**
     * 创建 JWT 令牌
     *
     * @param details UserDetails
     * @param id "int"
     * @param username “String”
     * @return 返回一个JWT令牌
     */
    public String creatJwt(UserDetails details, int id, String username) {

        // 与验签侧同一个密钥，改了这里必须同步改配置里的 key，否则所有老令牌失效
        Algorithm algorithm = Algorithm.HMAC256(key);

        // 先算好过期时刻，下面 withExpiresAt 用；这个时刻也决定了登出时黑名单的 TTL
        Date expireTime = this.expireTime();

        // 链式构建令牌：JTI/claims/时间/签名一次写完，避免中间变量拼错
        return JWT.create()
                // 每条令牌一个随机 JTI，既是黑名单主键，也让同一用户多次登录的令牌互不影响
                .withJWTId(UUID.randomUUID().toString())
                // 用户主键，后续请求靠它回查 db_account 拿最新角色（前端不解析，只给服务端用）
                .withClaim("id", id)
                // 用户名，直接放进 token，避免每次请求再查一次用户名
                .withClaim("name", username)
                // 登录那一刻的权限快照；仅作降级兜底，正常路径会被数据库里的最新角色覆盖
                .withClaim("authorities", details.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList())
                // 过期时刻（注意单位是天，见 expireTime）
                .withExpiresAt(expireTime)
                // 签发时刻，排查「令牌什么时候发的」时用
                .withIssuedAt(new Date())
                // 最后签名，前面任何一步失败都不会产出可用令牌
                .sign(algorithm);

    }

    /**
     * 获取 JWT 令牌过期时间
     *
     * @return 返回一个token的过期时间(Date)
     */
    public Date expireTime() {
        // Calendar 默认用 JVM 时区，但只要前后都用同一套换算，得到的时间戳是一致的
        Calendar calendar = Calendar.getInstance();
        // 坑：配置值单位是「天」，这里按 HOUR * expire * 24 换算；直接写 HOUR 会变成 7 小时
        calendar.add(Calendar.HOUR, expire * 24);
        // 转成 Date 交给 withExpiresAt
        return calendar.getTime();
    }

    /**
     * 验证token的格式以及是否过期
     * @param headerToken 请求头中的token
     * @return 通过验证符合要求的token
     */
    public DecodedJWT resolveJwt(String headerToken) {
        // 剥掉 Bearer 前缀；为空说明这个请求根本没带令牌（匿名请求），返回 null 由过滤器放行到后面的权限判断
        String token = converseToken(headerToken);
        if (token == null) return null;
        // 与签发侧相同的 HMAC256 密钥
        Algorithm algorithm = Algorithm.HMAC256(key);
        // 每次新建校验器：JWTVerifier 无可变状态，但这样写最不容易被误改成共享单例
        JWTVerifier jwtVerifier = JWT.require(algorithm).build();
        try {
            // 验签 + 校验 exp，任一不过都抛异常
            DecodedJWT verify = jwtVerifier.verify(token);
            // 主动再查一次黑名单：JWT 本身无法撤销，登出只能靠这一步让旧令牌立刻失效
            if (this.isInvalidToken(verify.getId()))
                return null;
            // 库里的 exp 由 JWTVerifier 已经校验过，这里再比一次是为了防御「库版本不校验 exp」的实现差异
            Date expiresAt = verify.getExpiresAt();
            // 已过期返回 null（等价于未登录）；否则原样返回解码结果供上层构造 UserDetails
            return new Date().after(expiresAt) ? null : verify;
        }catch (JWTVerificationException e) {
            // 签名不符/结构损坏：一律当作未认证，不向调用方泄露具体原因
            return null;
        }


    }

    /**
     * 验证 JWT 令牌
     * @param headerToken 请求头中的token
     * @return 返回一个干净的token
     */
    private String converseToken(String headerToken) {
        // 必须是 "Bearer " 前缀（注意尾部有空格）；缺失或格式不符直接返回 null，避免把整串当令牌去验签
        if (headerToken == null || !headerToken.startsWith("Bearer "))
            return null;
        // 7 就是 "Bearer " 的长度，硬编码在此处，改前缀字符串时记得同步
        return headerToken.substring(7);

    }

    /**
     * 把 token 还原成 UserDetails。
     *
     * role 传数据库里的最新角色：管理员在后台改过角色后立即生效，不用等用户重新登录。
     * role 为 null（账号已被删除）时退回 token 里自带的 authorities，后续接口会自然 401/403。
     */
    public UserDetails toUser(DecodedJWT jwt, String role) {
        // 一次取出全部 claims，下面多处复用，避免反复解析
        Map<String, Claim> claims = jwt.getClaims();
        // 最终生效的权限数组，后面三个分支各填一种
        String[] authorities;
        if (role == null) {
            // 降级路径：账号已不在库里（被删），只能用签发时的快照，让请求在业务层自然失败
            authorities = claims.get("authorities").asArray(String.class);
        } else if (Const.ROLE_ADMIN.equals(role)) {
            // 管理员同时拥有普通用户权限（见 SecurityConfiguration 的 hasAnyRole）
            authorities = new String[]{"ROLE_" + Const.ROLE_ADMIN, "ROLE_" + Const.ROLE_DEFAULT};
        } else {
            // 普通用户：只给默认角色，即使 token 里写着 ROLE_admin 也会被这里降权（坑 15 的即时生效原理）
            authorities = new String[]{"ROLE_" + Const.ROLE_DEFAULT};
        }
        // Spring Security 的 User 构造器要求密码非空，这里给一串占位星号——令牌认证不需要密码
        return User
                .withUsername(claims.get("name").asString())
                .password("*********")
                .authorities(authorities)
                .build();
    }

    /**
     * 从令牌里取用户主键。
     * <p>供 Controller 写 {@code request.attribute("userId")} 用；claims 缺 id 时会 NPE，
     * 但签发侧一定写了 id，正常路径不会走到那一支。
     *
     * @param jwt 已通过 {@link #resolveJwt} 校验的解码结果
     * @return 用户 id
     */
    public Integer toId(DecodedJWT jwt) {
        // 取 claims 后直接读 id，不做 null 判断：能在这一步之前过滤掉的非法令牌已经被 resolveJwt 拦下了
        Map<String, Claim> claims = jwt.getClaims();
        // id 是数字型 claim，用 asInt 而不是 asString，避免类型转换异常
        return claims.get("id").asInt();
    }

}
