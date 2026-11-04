package dev.dong4j.zeka.starter.rest.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dong4j.zeka.starter.rest.autoconfigure.servlet.ServletAutoConfiguration;
import dev.dong4j.zeka.starter.rest.autoconfigure.servlet.ServletWebAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** REST 跨域回归：验证显式开关与实际请求处理，不从私有配置方法推断行为。 */
class ServletCorsConfigurationRegressionTest {
    private static final String REGISTRATION = "corsFilterFilterRegistrationBean";
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ServletAutoConfiguration.class, ServletWebAutoConfiguration.class))
        .withBean(ObjectMapper.class, ObjectMapper::new);

    /** 所有环境均需显式开启，不能因未知 profile 或生产别名获得宽松跨域。 */
    @ParameterizedTest
    @ValueSource(strings = {"", "local", "dev", "test", "staging", "prod", "prod,mysql", "production", "unknown"})
    void corsIsDisabledByDefault(String profiles) {
        runner.withPropertyValues("spring.profiles.active=" + profiles)
            .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(REGISTRATION));
    }

    /** 生产显式开启后应只放行白名单来源，默认不附带凭据授权。 */
    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod", "prod,mysql", "production", "unknown"})
    void explicitWhitelistAppliesInEveryEnvironment(String profiles) {
        runner.withPropertyValues("spring.profiles.active=" + profiles, "zeka-stack.web.cors.enabled=true",
            "zeka-stack.web.cors.allowed-origins=https://console.example.test").run(context -> {
                assertThat(context).hasNotFailed().hasBean(REGISTRATION);
                FilterRegistrationBean<?> registration = context.getBean(REGISTRATION, FilterRegistrationBean.class);
                MockHttpServletResponse allowed = new MockHttpServletResponse();
                AtomicBoolean reached = new AtomicBoolean();
                registration.getFilter().doFilter(request("https://console.example.test"), allowed,
                    (request, response) -> reached.set(true));
                assertThat(reached).isTrue();
                assertThat(allowed.getHeader("Access-Control-Allow-Origin")).isEqualTo("https://console.example.test");
                assertThat(allowed.getHeader("Access-Control-Allow-Credentials")).isNull();

                MockHttpServletResponse denied = new MockHttpServletResponse();
                registration.getFilter().doFilter(request("https://untrusted.example.test"), denied,
                    (request, response) -> { throw new AssertionError("Untrusted CORS origin reached business code"); });
                assertThat(denied.getStatus()).isEqualTo(403);
                assertThat(denied.getHeader("Access-Control-Allow-Origin")).isNull();
            });
    }

    /** 显式 false 优先，未生效的来源和凭据配置不阻断应用启动。 */
    @Test
    void explicitFalseIgnoresUnusedCorsConfiguration() {
        runner.withPropertyValues("zeka-stack.web.cors.enabled=false", "zeka-stack.web.cors.allowed-origins=*",
            "zeka-stack.web.cors.allow-credentials=true")
            .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(REGISTRATION));
    }

    /** 凭据只在显式选择后对所列来源授权，支持多个业务前端。 */
    @ParameterizedTest
    @ValueSource(strings = {"https://console.example.test", "https://admin.example.test"})
    void credentialsRequireExplicitOptInAndWhitelistedOrigin(String origin) {
        runner.withPropertyValues("zeka-stack.web.cors.enabled=true", "zeka-stack.web.cors.allow-credentials=true",
            "zeka-stack.web.cors.allowed-origins=https://console.example.test,https://admin.example.test").run(context -> {
                assertThat(context).hasNotFailed();
                FilterRegistrationBean<?> registration = context.getBean(REGISTRATION, FilterRegistrationBean.class);
                MockHttpServletResponse response = new MockHttpServletResponse();
                AtomicBoolean reached = new AtomicBoolean();
                registration.getFilter().doFilter(request(origin), response, (req, res) -> reached.set(true));
                assertThat(reached).isTrue();
                assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo(origin);
                assertThat(response.getHeader("Access-Control-Allow-Credentials")).isEqualTo("true");
            });
    }

    /** 合法 OPTIONS 预检由 CORS 完成，不执行后续业务，保留现有方法、请求头及缓存策略。 */
    @Test
    void preflightCompletesBeforeBusinessFilters() {
        runner.withPropertyValues("zeka-stack.web.cors.enabled=true",
            "zeka-stack.web.cors.allowed-origins=https://console.example.test").run(context -> {
                MockHttpServletRequest request = request("https://console.example.test");
                request.setMethod("OPTIONS");
                request.addHeader("Access-Control-Request-Method", "POST");
                request.addHeader("Access-Control-Request-Headers", "Content-Type,X-Trace-Id");
                MockHttpServletResponse response = new MockHttpServletResponse();
                FilterRegistrationBean<?> registration = context.getBean(REGISTRATION, FilterRegistrationBean.class);
                registration.getFilter().doFilter(request, response,
                    (req, res) -> { throw new AssertionError("Preflight reached business code"); });
                assertThat(response.getStatus()).isEqualTo(200);
                assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo("https://console.example.test");
                assertThat(response.getHeader("Access-Control-Allow-Methods")).contains("POST");
                assertThat(response.getHeader("Access-Control-Allow-Headers")).contains("Content-Type", "X-Trace-Id");
                assertThat(response.getHeader("Access-Control-Allow-Credentials")).isNull();
                assertThat(response.getHeader("Access-Control-Max-Age")).isEqualTo("18000");
            });
    }

    /** 开启却没有声明来源时直接拒绝启动，不能退回任意来源。 */
    @Test
    void enablingCorsRequiresOrigins() {
        runner.withPropertyValues("zeka-stack.web.cors.enabled=true").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("zeka-stack.web.cors.allowed-origins");
        });
    }

    /** 空白来源同样属于缺失配置，错误必须指向具体配置项。 */
    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void blankOriginsFailStartup(String origins) {
        runner.withPropertyValues("zeka-stack.web.cors.enabled=true", "zeka-stack.web.cors.allowed-origins=" + origins)
            .run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasStackTraceContaining("zeka-stack.web.cors.allowed-origins");
            });
    }

    /** 任意来源与凭据的危险组合必须在启动时失败，包含混合列表和空白输入。 */
    @ParameterizedTest
    @ValueSource(strings = {"*", "https://console.example.test,*", " * "})
    void wildcardWithCredentialsFailsStartup(String origins) {
        runner.withPropertyValues("zeka-stack.web.cors.enabled=true", "zeka-stack.web.cors.allow-credentials=true",
            "zeka-stack.web.cors.allowed-origins=" + origins).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasStackTraceContaining("zeka-stack.web.cors.allow-credentials");
            });
    }

    /** 公开无凭据接口可以显式选择任意来源，不会隐式附加凭据授权。 */
    @Test
    void wildcardWithoutCredentialsIsAnExplicitChoice() {
        runner.withPropertyValues("zeka-stack.web.cors.enabled=true", "zeka-stack.web.cors.allowed-origins=*")
            .run(context -> {
                FilterRegistrationBean<?> registration = context.getBean(REGISTRATION, FilterRegistrationBean.class);
                MockHttpServletResponse response = new MockHttpServletResponse();
                registration.getFilter().doFilter(request("https://public.example.test"), response, (req, res) -> { });
                assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo("*");
                assertThat(response.getHeader("Access-Control-Allow-Credentials")).isNull();
            });
    }

    /** 非跨域请求继续执行，来源白名单不承担业务鉴权。 */
    @Test
    void requestsWithoutOriginRemainUnaffected() {
        runner.withPropertyValues("zeka-stack.web.cors.enabled=true",
            "zeka-stack.web.cors.allowed-origins=https://console.example.test").run(context -> {
                MockHttpServletRequest request = request("https://console.example.test");
                request.removeHeader("Origin");
                AtomicBoolean reached = new AtomicBoolean();
                MockHttpServletResponse response = new MockHttpServletResponse();
                context.getBean(REGISTRATION, FilterRegistrationBean.class).getFilter()
                    .doFilter(request, response, (req, res) -> reached.set(true));
                assertThat(reached).isTrue();
                assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull();
            });
    }

    /** 业务直接提供 CorsFilter 时，不再创建框架默认过滤器或校验未使用的属性。 */
    @Test
    void customFilterTakesPrecedence() {
        runner.withPropertyValues("zeka-stack.web.cors.enabled=true")
            .withBean(CorsFilter.class, ServletCorsConfigurationRegressionTest::businessCorsFilter).run(context -> {
                assertThat(context).hasNotFailed().doesNotHaveBean(REGISTRATION);
                assertBusinessOriginAllowed(context.getBean(CorsFilter.class));
            });
    }

    /** 业务通过注册 Bean 指定过滤器顺序时，也不能再创建第二套框架跨域策略。 */
    @Test
    void customFilterRegistrationTakesPrecedence() {
        runner.withPropertyValues("zeka-stack.web.cors.enabled=true").withUserConfiguration(BusinessCorsConfiguration.class)
            .run(context -> {
                assertThat(context).hasNotFailed().doesNotHaveBean(REGISTRATION);
                FilterRegistrationBean<?> custom = context.getBean("businessCorsRegistration", FilterRegistrationBean.class);
                assertBusinessOriginAllowed((CorsFilter) custom.getFilter());
            });
    }

    /** 验证业务自定义配置真的处理请求，而不只断言 Bean 名称存在。 */
    private static void assertBusinessOriginAllowed(CorsFilter filter) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reached = new AtomicBoolean();
        filter.doFilter(request("https://business.example.test"), response, (req, res) -> reached.set(true));
        assertThat(reached).isTrue();
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo("https://business.example.test");
    }

    /** 构造业务已有的原生过滤器，刻意不使用框架的 allowed-origins 属性。 */
    private static CorsFilter businessCorsFilter() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(List.of("https://business.example.test"));
        configuration.addAllowedMethod("POST");
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return new CorsFilter(source);
    }

    /** 模拟业务通过 FilterRegistrationBean 定制顺序的常见接入方式。 */
    @Configuration(proxyBeanMethods = false)
    static class BusinessCorsConfiguration {
        /** 保留泛型返回类型，验证自动配置可识别容器内已有的 CorsFilter。 */
        @Bean
        FilterRegistrationBean<CorsFilter> businessCorsRegistration() {
            return new FilterRegistrationBean<>(businessCorsFilter());
        }
    }

    /** 人工请求的 API 主机与浏览器 Origin 不同，不访问任何外部地址。 */
    private static MockHttpServletRequest request(String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/example");
        request.setServerName("api.example.test");
        request.addHeader("Origin", origin);
        return request;
    }
}
