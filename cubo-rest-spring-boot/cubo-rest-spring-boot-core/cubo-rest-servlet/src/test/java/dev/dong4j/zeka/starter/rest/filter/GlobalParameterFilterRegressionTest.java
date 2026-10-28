package dev.dong4j.zeka.starter.rest.filter;

import dev.dong4j.zeka.kernel.auth.CurrentUser;
import dev.dong4j.zeka.kernel.auth.entity.AuthorizationUser;
import dev.dong4j.zeka.kernel.common.exception.LowestException;
import dev.dong4j.zeka.starter.rest.annotation.TokenRequired;
import dev.dong4j.zeka.starter.rest.interceptor.AuthenticationInterceptor;
import dev.dong4j.zeka.starter.rest.support.CurrentUserService;
import dev.dong4j.zeka.starter.rest.support.JwtCurrentUserService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import java.util.Date;
import java.util.Map;
import dev.dong4j.zeka.kernel.auth.entity.ZekaClaims;

import static org.junit.jupiter.api.Assertions.*;

/** 参数注入回归：覆盖自定义身份服务、Servlet 参数入口与匿名请求隔离。 */
class GlobalParameterFilterRegressionTest {
    /** 模拟受保护的控制器方法。 */
    @TokenRequired
    public void protectedEndpoint() { }

    /** 自定义网关身份服务无需携带 JWT，所有参数入口必须使用它的结果。 */
    @Test
    void usesCustomIdentityAndOverridesSpoofedParameters() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CurrentUserService service = new CurrentUserService() {
            @Override
            public CurrentUser getCurrentUser(HttpServletRequest request) {
                calls.incrementAndGet();
                return AuthorizationUser.builder().id(42L).tenantId(7L).build();
            }
        };
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setParameter("currentUserId", "999");
        request.setParameter("currentTenantId", "999");
        request.setParameter("normal", "value");
        GlobalParameterFilter filter = new GlobalParameterFilter(service);
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            HttpServletRequest wrapped = (HttpServletRequest) req;
            assertEquals("42", wrapped.getParameter("currentUserId"));
            assertArrayEquals(new String[] {"7"}, wrapped.getParameterValues("currentTenantId"));
            assertEquals("42", wrapped.getParameterMap().get("currentUserId")[0]);
            assertEquals(1, Collections.frequency(Collections.list(wrapped.getParameterNames()), "currentUserId"));
            assertEquals("value", wrapped.getParameter("normal"));
        });
        assertEquals(1, calls.get());
        assertTrue(new AuthenticationInterceptor(service).preHandle(request, new MockHttpServletResponse(),
            new HandlerMethod(this, getClass().getMethod("protectedEndpoint"))));
    }

    /** 无可信身份的普通请求继续执行，不能读取虚构的身份字段。 */
    @Test
    void anonymousRequestHasNoInjectedIdentity() throws Exception {
        new GlobalParameterFilter().doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (req, res) -> {
            assertFalse(req.getParameterMap().containsKey("currentUserId"));
            assertThrows(LowestException.class, () -> req.getParameter("currentUserId"));
        });
    }

    /** 无效令牌不能借客户端参数或 payload 给绑定对象注入身份。 */
    @Test
    void forgedTokenCannotInjectIdentity() throws Exception {
        CurrentUserService service = new JwtCurrentUserService("test-only-key-012345678901234567890123456789", null, null);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + AuthorizationUser.NOT_REQUIRED_ORIZATION);
        request.setParameter("currentUserId", "999");
        new GlobalParameterFilter(service).doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            assertThrows(LowestException.class, req::getParameterMap);
            assertThrows(LowestException.class, () -> req.getParameterValues("currentUserId"));
        });
    }

    /** 同一合法 JWT 在过滤器与 TokenRequired 拦截器中必须得到相同身份。 */
    @Test
    void validJwtFeedsFilterAndAuthentication() throws Exception {
        String key = "k".repeat(64);
        String token = dev.dong4j.zeka.kernel.auth.util.JwtUtils.generateToken(
            Map.of(ZekaClaims.USER, Map.of("id", 42, "tenantId", 7)), key,
            new Date(System.currentTimeMillis() + 60000));
        CurrentUserService service = new JwtCurrentUserService(key, null, null);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        new GlobalParameterFilter(service).doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            assertEquals("42", req.getParameter("currentUserId"));
            assertEquals("7", req.getParameter("currentTenantId"));
        });
        assertTrue(new AuthenticationInterceptor(service).preHandle(request, new MockHttpServletResponse(),
            new HandlerMethod(this, getClass().getMethod("protectedEndpoint"))));
    }
}
