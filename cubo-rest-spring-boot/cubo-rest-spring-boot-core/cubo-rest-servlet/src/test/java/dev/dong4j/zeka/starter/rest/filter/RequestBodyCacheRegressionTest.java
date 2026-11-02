package dev.dong4j.zeka.starter.rest.filter;

import dev.dong4j.zeka.kernel.web.filter.ServletGlobalCacheFilter;
import dev.dong4j.zeka.kernel.auth.CurrentUser;
import dev.dong4j.zeka.kernel.auth.entity.AuthorizationUser;
import dev.dong4j.zeka.kernel.common.exception.LowestException;
import dev.dong4j.zeka.starter.rest.support.CurrentUserService;
import dev.dong4j.zeka.starter.rest.xss.XssFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 请求体缓存回归：从 Servlet 过滤器入口验证内存边界和业务请求可读性。 */
class RequestBodyCacheRegressionTest {
    /** 默认上限为 1 MiB，已知超限请求在进入业务链之前返回 413。 */
    @Test
    void rejectsBodyOverDefaultLimit() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/cache");
        request.setContentType("application/json");
        request.setContent(new byte[1024 * 1024 + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean invoked = new AtomicBoolean();
        new ServletGlobalCacheFilter(null).doFilter(request, response, (req, res) -> invoked.set(true));
        assertEquals(413, response.getStatus());
        assertFalse(invoked.get());
    }

    /** 临界大小允许正常读取，两次读取内容必须完全相同。 */
    @Test
    void exactLimitRemainsRepeatable() throws Exception {
        byte[] body = "a".repeat(1024 * 1024).getBytes(StandardCharsets.UTF_8);
        CountingRequest request = new CountingRequest(body, body.length);
        new ServletGlobalCacheFilter(null).doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            assertArrayEquals(body, req.getInputStream().readAllBytes());
            assertArrayEquals(body, req.getInputStream().readAllBytes());
        });
        assertEquals(body.length, request.bytesRead);
    }

    /** chunked 或低报长度不能绕过实际字节限制，也不应读完超大正文。 */
    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 8})
    void boundsActualReadsEvenWhenLengthIsUnknownOrUnderreported(int declaredLength) throws Exception {
        CountingRequest request = new CountingRequest(new byte[4096], declaredLength);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean invoked = new AtomicBoolean();
        new ServletGlobalCacheFilter(null, 16).doFilter(request, response, (req, res) -> invoked.set(true));
        assertEquals(413, response.getStatus());
        assertFalse(invoked.get());
        assertTrue(request.bytesRead <= 17, "Only the configured limit plus one detection byte may be read");
    }

    /** multipart 和表单必须保留容器的解析入口，参数及 XSS 装饰不能偷偷缓存正文。 */
    @ParameterizedTest
    @ValueSource(strings = {"multipart/form-data; boundary=test", "application/x-www-form-urlencoded"})
    void uploadsAndFormsAreNotPreReadByTheFilterChain(String contentType) throws Exception {
        CountingRequest request = new CountingRequest("original-body".getBytes(StandardCharsets.UTF_8), 13);
        request.setContentType(contentType);
        runDecorators(request, new ServletGlobalCacheFilter(null, 4), (req, res) -> {
            assertEquals(0, request.bytesRead);
            assertEquals(0, request.streamAccesses);
            assertEquals("42", req.getParameter("currentUserId"));
            assertEquals("original-body", new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        });
    }

    /** 关闭缓存与排除路径都应传递原流，避免后续过滤器重新施加隐藏缓存。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void disabledOrExcludedCacheIsNotReintroduced(boolean excluded) throws Exception {
        CountingRequest request = new CountingRequest("original-body".getBytes(StandardCharsets.UTF_8), 13);
        runDecorators(request, excluded ? new ServletGlobalCacheFilter("/cache", 4) : null, (req, res) -> {
            assertEquals(0, request.bytesRead);
            assertEquals("42", req.getParameter("currentUserId"));
            assertEquals("original-body", new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        });
    }

    /** XSS 在身份参数包装器外层时，不能拆掉已验证身份或把正文读空。 */
    @Test
    void cachedJsonKeepsTrustedIdentityAndXssBehavior() throws Exception {
        byte[] body = "{\"name\":\"<script>alert(1)</script>中文\"}".getBytes(StandardCharsets.UTF_8);
        CountingRequest request = new CountingRequest(body, body.length);
        request.setParameter("currentUserId", "999");
        request.setParameter("currentTenantId", "999");
        runDecorators(request, new ServletGlobalCacheFilter(null), (req, res) -> {
            assertEquals("42", req.getParameter("currentUserId"));
            assertArrayEquals(new String[]{"7"}, req.getParameterValues("currentTenantId"));
            assertEquals("42", req.getParameterMap().get("currentUserId")[0]);
            assertEquals(1, Collections.frequency(Collections.list(req.getParameterNames()), "currentUserId"));
            String sanitized = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertFalse(sanitized.contains("<script>"));
            assertTrue(sanitized.contains("中文"));
            assertEquals(sanitized, req.getReader().readLine());
        });
        assertEquals(body.length, request.bytesRead);
    }

    /** 外层 XSS 包装不能让匿名请求重新读取客户端提交的保留身份字段。 */
    @Test
    void anonymousIdentityRemainsRejectedAfterXss() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/cache");
        request.setParameter("currentUserId", "999");
        new GlobalParameterFilter().doFilter(request, new MockHttpServletResponse(), (req, res) ->
            new XssFilter(List.of()).doFilter(req, res, (wrapped, response) -> {
                assertThrows(LowestException.class, () -> wrapped.getParameter("currentUserId"));
                assertThrows(LowestException.class, wrapped::getParameterMap);
            }));
    }

    /** 使用生产顺序连接真实过滤器，业务身份来自明确的测试身份服务。 */
    private void runDecorators(CountingRequest request, ServletGlobalCacheFilter cache, FilterChain endpoint) throws Exception {
        CurrentUserService identity = new CurrentUserService() {
            @Override
            public CurrentUser getCurrentUser(HttpServletRequest req) {
                return AuthorizationUser.builder().id(42L).tenantId(7L).build();
            }
        };
        GlobalParameterFilter parameters = new GlobalParameterFilter(identity);
        XssFilter xss = new XssFilter(List.of());
        FilterChain decorated = (req, res) -> parameters.doFilter(req, res,
            (userRequest, userResponse) -> xss.doFilter(userRequest, userResponse, endpoint));
        if (cache == null) {
            decorated.doFilter(request, new MockHttpServletResponse());
        } else {
            cache.doFilter(request, new MockHttpServletResponse(), decorated);
        }
    }

    /** 只观测 Servlet 输入流边界的实际读取量，不依赖缓存器的私有字段。 */
    private static class CountingRequest extends MockHttpServletRequest {
        private final int declaredLength;
        private int bytesRead;
        private int streamAccesses;

        /** 用独立的实际正文和声明长度模拟 chunked 及低报长度请求。 */
        CountingRequest(byte[] body, int declaredLength) {
            super("POST", "/cache");
            setContentType("application/json");
            setContent(body);
            this.declaredLength = declaredLength;
        }

        @Override
        public int getContentLength() {
            return declaredLength;
        }

        @Override
        public long getContentLengthLong() {
            return declaredLength;
        }

        @Override
        public ServletInputStream getInputStream() {
            streamAccesses++;
            ServletInputStream delegate = super.getInputStream();
            return new ServletInputStream() {
                @Override
                public int read() throws IOException {
                    int value = delegate.read();
                    if (value != -1) {
                        bytesRead++;
                    }
                    return value;
                }

                @Override
                public int read(byte[] buffer, int offset, int length) throws IOException {
                    int count = delegate.read(buffer, offset, length);
                    if (count > 0) {
                        bytesRead += count;
                    }
                    return count;
                }

                @Override
                public boolean isFinished() {
                    return delegate.isFinished();
                }

                @Override
                public boolean isReady() {
                    return delegate.isReady();
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    delegate.setReadListener(listener);
                }
            };
        }
    }
}
