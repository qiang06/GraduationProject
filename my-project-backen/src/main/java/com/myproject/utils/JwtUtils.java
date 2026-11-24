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
 */
@Component
public class JwtUtils {

    @Value("${spring.security.jwt.key}")
    String key;

    @Value("${spring.security.jwt.expire}")
    int expire;

    @Resource
    StringRedisTemplate stringRedisTemplate;


    public boolean invalidateJwt(String headerToken) {
        String token = this.converseToken(headerToken);
        if (token == null) return false;
        Algorithm algorithm = Algorithm.HMAC256(key);
        JWTVerifier jwtVerifier = JWT.require(algorithm).build();
        try {
            DecodedJWT jwt = jwtVerifier.verify(token);
            String id = jwt.getId();
            return decodeToken(id,jwt.getExpiresAt());
        } catch (JWTVerificationException e) {
            return false;
        }
    }


    private boolean decodeToken(String uuid, Date expireTime) {
        if (this.isInvalidToken(uuid))
            return false;
        Date now = new Date();
        long expire = Math.max(expireTime.getTime() - now.getTime(), 0);
        stringRedisTemplate.opsForValue().set(Const.JWT_BLACK_LIST + uuid, "", expire, TimeUnit.MILLISECONDS);
        return true;
    }

    private boolean isInvalidToken(String uuid) {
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

        Algorithm algorithm = Algorithm.HMAC256(key);

        Date expireTime = this.expireTime();

        return JWT.create()
                .withJWTId(UUID.randomUUID().toString())
                .withClaim("id", id)
                .withClaim("name", username)
                .withClaim("authorities", details.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList())
                .withExpiresAt(expireTime)
                .withIssuedAt(new Date())
                .sign(algorithm);

    }

    /**
     * 获取 JWT 令牌过期时间
     *
     * @return 返回一个token的过期时间(Date)
     */
    public Date expireTime() {
        Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.HOUR, expire * 24);
        return calendar.getTime();
    }

    /**
     * 验证token的格式以及是否过期
     * @param headerToken 请求头中的token
     * @return 通过验证符合要求的token
     */
    public DecodedJWT resolveJwt(String headerToken) {
        String token = converseToken(headerToken);
        if (token == null) return null;
        Algorithm algorithm = Algorithm.HMAC256(key);
        JWTVerifier jwtVerifier = JWT.require(algorithm).build();
        try {
            DecodedJWT verify = jwtVerifier.verify(token);
            if (this.isInvalidToken(verify.getId()))
                return null;
            Date expiresAt = verify.getExpiresAt();
            return new Date().after(expiresAt) ? null : verify;
        }catch (JWTVerificationException e) {
            return null;
        }


    }

    /**
     * 验证 JWT 令牌
     * @param headerToken 请求头中的token
     * @return 返回一个干净的token
     */
    private String converseToken(String headerToken) {
        if (headerToken == null || !headerToken.startsWith("Bearer "))
            return null;
        return headerToken.substring(7);

    }

    /**
     * 把 token 还原成 UserDetails。
     *
     * role 传数据库里的最新角色：管理员在后台改过角色后立即生效，不用等用户重新登录。
     * role 为 null（账号已被删除）时退回 token 里自带的 authorities，后续接口会自然 401/403。
     */
    public UserDetails toUser(DecodedJWT jwt, String role) {
        Map<String, Claim> claims = jwt.getClaims();
        String[] authorities;
        if (role == null) {
            authorities = claims.get("authorities").asArray(String.class);
        } else if (Const.ROLE_ADMIN.equals(role)) {
            // 管理员同时拥有普通用户权限（见 SecurityConfiguration 的 hasAnyRole）
            authorities = new String[]{"ROLE_" + Const.ROLE_ADMIN, "ROLE_" + Const.ROLE_DEFAULT};
        } else {
            authorities = new String[]{"ROLE_" + Const.ROLE_DEFAULT};
        }
        return User
                .withUsername(claims.get("name").asString())
                .password("*********")
                .authorities(authorities)
                .build();
    }

    public Integer toId(DecodedJWT jwt) {
        Map<String, Claim> claims = jwt.getClaims();
        return claims.get("id").asInt();
    }

}
