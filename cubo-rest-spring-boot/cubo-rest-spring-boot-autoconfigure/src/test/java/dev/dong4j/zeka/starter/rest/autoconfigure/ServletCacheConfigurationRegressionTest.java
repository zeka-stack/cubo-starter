package dev.dong4j.zeka.starter.rest.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dong4j.zeka.kernel.web.filter.ServletGlobalCacheFilter;
import dev.dong4j.zeka.starter.rest.autoconfigure.servlet.ServletAutoConfiguration;
import dev.dong4j.zeka.starter.rest.autoconfigure.servlet.ServletWebAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/** 缓存配置回归：使用真实自动配置验证默认值、容量绑定、排除路径及过滤器顺序。 */
class ServletCacheConfigurationRegressionTest {
    private static final String CACHE = "servletGlobalCacheFilterFilterRegistrationBean";
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ServletAutoConfiguration.class, ServletWebAutoConfiguration.class))
        .withBean(ObjectMapper.class, ObjectMapper::new)
        .withPropertyValues("spring.profiles.active=prod");

    /** 默认 1 MiB 上限必须真正传入注册的过滤器，不能只停留在属性声明中。 */
    @Test
    void defaultLimitAndFilterOrderApply() {
        runner.withPropertyValues("zeka-stack.rest.enable-global-parameter-filter=true").run(context -> {
            assertThat(context).hasNotFailed();
            FilterRegistrationBean<?> cache = context.getBean(CACHE, FilterRegistrationBean.class);
            MockHttpServletResponse response = new MockHttpServletResponse();
            cache.getFilter().doFilter(request("/cache", 1024 * 1024 + 1), response,
                (req, res) -> { throw new AssertionError("Oversized body reached business code"); });
            assertEquals(413, response.getStatus());
            FilterRegistrationBean<?> parameters = context.getBean("globalParameterFilterFilterRegistrationBean", FilterRegistrationBean.class);
            FilterRegistrationBean<?> xss = context.getBean("xssFilterFilterRegistrationBean", FilterRegistrationBean.class);
            FilterRegistrationBean<?> errors = context.getBean("exceptionFilterFilterRegistrationBean", FilterRegistrationBean.class);
            assertThat(cache.getOrder()).isLessThan(errors.getOrder());
            assertThat(errors.getOrder()).isLessThan(parameters.getOrder());
            assertThat(parameters.getOrder()).isLessThan(xss.getOrder());
        });
    }

    /** 使用方配置的 DataSize 在临界值和超限两侧均生效。 */
    @Test
    void configuredLimitReachesFilter() {
        runner.withPropertyValues("zeka-stack.web.max-cached-body-size=32B").run(context -> {
            assertThat(context).hasNotFailed();
            FilterRegistrationBean<?> cache = context.getBean(CACHE, FilterRegistrationBean.class);
            MockHttpServletResponse accepted = new MockHttpServletResponse();
            cache.getFilter().doFilter(request("/cache", 32), accepted,
                (req, res) -> assertArrayEquals(new byte[32], req.getInputStream().readAllBytes()));
            assertEquals(200, accepted.getStatus());
            MockHttpServletResponse rejected = new MockHttpServletResponse();
            cache.getFilter().doFilter(request("/cache", 33), rejected,
                (req, res) -> { throw new AssertionError("Configured limit was ignored"); });
            assertEquals(413, rejected.getStatus());
        });
    }

    /** 关闭缓存不注册入口过滤器。 */
    @Test
    void explicitFalseDisablesCache() {
        runner.withPropertyValues("zeka-stack.web.enable-global-cache-filter=false")
            .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(CACHE));
    }

    /** 大报文接口可以显式排除，原始流不会被截断。 */
    @Test
    void excludedPathRetainsOriginalStream() {
        runner.withPropertyValues("zeka-stack.web.max-cached-body-size=4B", "zeka-stack.web.ignore-cache-request-url=/large/**")
            .run(context -> {
                assertThat(context).hasNotFailed();
                FilterRegistrationBean<?> cache = context.getBean(CACHE, FilterRegistrationBean.class);
                MockHttpServletRequest request = request("/large/import", 32);
                cache.getFilter().doFilter(request, new MockHttpServletResponse(), (req, res) -> {
                    assertThat(req).isSameAs(request);
                    assertArrayEquals(new byte[32], req.getInputStream().readAllBytes());
                });
            });
    }

    /** 无效上限不能退化成无限缓存，启动失败应明确给出配置名。 */
    @ParameterizedTest
    @ValueSource(strings = {"0B", "-1B", "2147483647B", "2GB"})
    void invalidCapacityFailsStartup(String size) {
        runner.withPropertyValues("zeka-stack.web.max-cached-body-size=" + size).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("zeka-stack.web.max-cached-body-size");
        });
    }

    /** 业务自定义过滤器仍优先，不额外注册一套缓存。 */
    @Test
    void customFilterOverridesDefaultRegistration() {
        runner.withBean(ServletGlobalCacheFilter.class, () -> new ServletGlobalCacheFilter(null, 64))
            .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(CACHE));
    }

    /** 测试请求只承载人工数据，不读取外部服务。 */
    private static MockHttpServletRequest request(String uri, int bytes) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setContentType("application/json");
        request.setContent(new byte[bytes]);
        return request;
    }
}
