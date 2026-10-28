package dev.dong4j.zeka.starter.rest.support;

import dev.dong4j.zeka.kernel.auth.entity.AuthorizationUser;
import dev.dong4j.zeka.kernel.auth.entity.ZekaClaims;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.system.CapturedOutput;
import dev.dong4j.zeka.kernel.auth.util.JwtUtils;

import static org.junit.jupiter.api.Assertions.*;

/** 内置身份验证回归，所有令牌在测试内构造，不依赖过期的固定样本。 */
class JwtCurrentUserServiceRegressionTest {
    private static final String KEY = "test-only-signing-key-012345678901234567890123456789";
    private final JwtCurrentUserService service = new JwtCurrentUserService(KEY, "issuer", "audience");

    /** 构造满足签发者和接收方约束的用户声明。 */
    private JwtBuilder claims() {
        return Jwts.builder().issuer("issuer").audience().add("audience").and()
            .expiration(new Date(System.currentTimeMillis() + 60000))
            .claim(ZekaClaims.USER, Map.of("id", 42, "tenantId", 7, "username", "user"));
    }

    /** 使用测试专用密钥签名，避免输出完整令牌。 */
    private String sign(JwtBuilder builder) {
        return builder.signWith(Keys.hmacShaKeyFor(KEY.getBytes(StandardCharsets.UTF_8))).compact();
    }

    /** 有效的结构化用户声明可以建立身份。 */
    @Test
    void acceptsValidToken() {
        assertEquals(42L, this.service.getCurrentUser(sign(claims())).getId());
    }

    /** 兼容现有 OAuth 将用户对象存成 JSON 字符串的格式。 */
    @Test
    void acceptsJsonUserClaim() {
        String token = sign(claims().claim(ZekaClaims.USER, "{\"id\":42,\"tenantId\":7}"));
        assertEquals(7L, this.service.getCurrentUser(token).getTenantId());
    }

    /** 篡改 payload 后继续使用原签名必须被拒绝。 */
    @Test
    void rejectsTamperedPayload() {
        String token = sign(claims());
        String[] parts = token.split("\\.");
        String payload = new String(java.util.Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        parts[1] = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.replace("42", "99").getBytes(StandardCharsets.UTF_8));
        assertNull(this.service.getCurrentUser(String.join(".", parts)));
    }

    /** 使用错误密钥签发的令牌不能建立身份。 */
    @Test
    void rejectsWrongSignature() {
        String token = claims().signWith(Jwts.SIG.HS384.key().build()).compact();
        assertNull(this.service.getCurrentUser(token));
    }

    /** 配置的是 HMAC 密钥时不能接受改为非对称算法的令牌。 */
    @Test
    void rejectsAsymmetricAlgorithm() {
        String token = claims().signWith(Jwts.SIG.RS256.keyPair().build().getPrivate()).compact();
        assertNull(this.service.getCurrentUser(token));
    }

    /** 过期令牌及无有效期令牌均无效。 */
    @Test
    void rejectsExpiredOrMissingExpiration() {
        assertNull(this.service.getCurrentUser(sign(claims().expiration(new Date(1000)))));
        assertNull(this.service.getCurrentUser(sign(claims().expiration(null))));
    }

    /** 签名正确也不能跳过配置的 issuer/audience 约束。 */
    @Test
    void rejectsWrongIssuerOrAudience() {
        assertNull(this.service.getCurrentUser(sign(claims().issuer("other"))));
        assertNull(this.service.getCurrentUser(sign(claims().audience().clear().add("other").and())));
    }

    /** 未到生效时间的令牌不能提前使用。 */
    @Test
    void rejectsFutureNotBefore() {
        assertNull(this.service.getCurrentUser(sign(claims().notBefore(new Date(System.currentTimeMillis() + 60000)))));
    }

    /** 公开接口占位令牌、空值和畸形内容不会被授予身份。 */
    @Test
    void rejectsUnsignedAndMalformedTokens() {
        assertNull(this.service.getCurrentUser(claims().compact()));
        assertNull(this.service.getCurrentUser(AuthorizationUser.NOT_REQUIRED_ORIZATION));
        assertNull(this.service.getCurrentUser("invalid"));
        assertNull(this.service.getCurrentUser((String) null));
        assertNull(new CurrentUserService() { }.getCurrentUser(sign(claims())));
    }

    /** 缺少有效密钥时在创建服务阶段失败，而非无验证回退。 */
    @Test
    void rejectsMissingOrWeakKey() {
        assertThrows(IllegalArgumentException.class, () -> new JwtCurrentUserService(null, null, null));
        assertThrows(io.jsonwebtoken.security.WeakKeyException.class, () -> new JwtCurrentUserService("short", null, null));
    }

    /** 异常日志只允许记录异常类型，不输出令牌或携带令牌内容的异常消息。 */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void decodeFailureNeverLogsRawToken(CapturedOutput output) {
        String invalidToken = "header.invalid-payload-regression.signature";
        assertNull(JwtUtils.PlayGround.getUser(invalidToken));
        assertTrue(output.getAll().contains("解析 token 失败"));
        assertFalse(output.getAll().contains(invalidToken));
    }
}
