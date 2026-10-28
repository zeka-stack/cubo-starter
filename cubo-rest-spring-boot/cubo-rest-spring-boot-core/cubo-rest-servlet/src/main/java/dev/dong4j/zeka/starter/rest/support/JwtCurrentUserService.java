package dev.dong4j.zeka.starter.rest.support;

import java.nio.charset.StandardCharsets;

import dev.dong4j.zeka.kernel.auth.CurrentUser;
import dev.dong4j.zeka.kernel.auth.entity.AuthorizationUser;
import dev.dong4j.zeka.kernel.auth.entity.ZekaClaims;
import dev.dong4j.zeka.kernel.auth.util.JwtUtils;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.JwtParserBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * 内置 JWT 身份服务：只接受已验签且有有效期的用户令牌。
 * <p>业务可用自定义 CurrentUserService 替代本服务，密钥不会写入日志。
 *
 * @author dong4j
 */
public class JwtCurrentUserService implements CurrentUserService {
    /** 不可变解析器供请求共享，避免重复构造和验证策略漂移。 */
    private final JwtParser parser;

    /**
     * 创建 HMAC 验证服务；issuer/audience 配置后必须匹配，空值表示不限制该声明。
     *
     * @param signingKey UTF-8 HMAC 密钥，至少 32 字节
     * @param issuer 允许的签发者
     * @param audience 允许的接收方
     */
    public JwtCurrentUserService(String signingKey, String issuer, String audience) {
        Assert.hasText(signingKey, "zeka-stack.rest.jwt.signing-key must be configured when JWT is enabled");
        JwtParserBuilder builder = Jwts.parser()
            .verifyWith(Keys.hmacShaKeyFor(signingKey.getBytes(StandardCharsets.UTF_8)));
        // SecretKey 验证方式限定 HMAC 家族；parseSignedClaims 拒绝无签名令牌。
        if (StringUtils.hasText(issuer)) {
            builder.requireIssuer(issuer);
        }
        if (StringUtils.hasText(audience)) {
            builder.requireAudience(audience);
        }
        this.parser = builder.build();
    }

    /**
     * 验证签名和声明后读取身份，失败统一返回空值，不记录令牌或异常内容。
     */
    @Override
    public CurrentUser getCurrentUser(String token) {
        if (!StringUtils.hasText(token)) {
            return null;
        }
        try {
            Claims claims = this.parser.parseSignedClaims(token).getPayload();
            if (claims.getExpiration() == null) {
                return null;
            }
            Object user = claims.get(ZekaClaims.USER);
            if (user == null) {
                return null;
            }
            return user instanceof String json
                ? JwtUtils.MAPPER.readValue(json, AuthorizationUser.class)
                : JwtUtils.MAPPER.convertValue(user, AuthorizationUser.class);
        } catch (Exception ignored) {
            return null;
        }
    }
}
