package dev.dong4j.zeka.starter.endpoint.autoconfigure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dong4j.zeka.starter.endpoint.ServletEndpointLauncherInitiation;
import dev.dong4j.zeka.starter.endpoint.ReactiveEndpointLauncherInitiation;
import dev.dong4j.zeka.starter.endpoint.spi.EndpointLauncherInitiation;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.security.Principal;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.actuate.autoconfigure.beans.BeansEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.endpoint.web.WebEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.env.EnvironmentEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.health.HealthEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.info.InfoEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.info.InfoContributorAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.web.mappings.MappingsEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.web.server.ManagementContextAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.web.servlet.ServletManagementContextAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.web.reactive.ReactiveManagementContextAutoConfiguration;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.http.codec.CodecsAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.autoconfigure.web.reactive.ReactiveWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.reactive.HttpHandlerAutoConfiguration;
import org.springframework.boot.autoconfigure.web.reactive.WebFluxAutoConfiguration;
import org.springframework.boot.autoconfigure.web.reactive.error.ErrorWebFluxAutoConfiguration;
import org.springframework.boot.info.GitProperties;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.boot.web.reactive.context.AnnotationConfigReactiveWebServerApplicationContext;
import org.springframework.boot.web.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.server.WebFilter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Endpoint 默认配置回归：从真实 HTTP 入口验证暴露范围和健康详情，不只检查属性 Map。 */
class ActuatorExposureRegressionTest {
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** 两种 Web 技术栈、所有部署环境都只默认暴露 health，匿名调用不取得内部详情。 */
    @ParameterizedTest
    @MethodSource("deploymentProfiles")
    void defaultsAreMinimal(boolean reactive, String profiles) throws Exception {
        try (GenericApplicationContext context = start(reactive, profiles, Map.of())) {
            String base = baseUrl(context);
            HttpResponse<String> health = get(base, "/actuator/health");
            assertEquals(200, health.statusCode(), health.body());
            JsonNode body = new ObjectMapper().readTree(health.body());
            assertEquals("UP", body.path("status").asText(), health.body());
            assertThat(health.body()).doesNotContain("health-internal-marker", "components", "details");
            for (String endpoint : new String[] {"env", "beans", "mappings", "info"}) {
                assertEquals(404, get(base, "/actuator/" + endpoint).statusCode(), endpoint);
            }
        }
    }

    /** 显式配置暴露列表、路径、健康详情和 Git 完整模式时，组件不覆盖业务选择。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void applicationOverridesDefaults(boolean reactive) throws Exception {
        try (GenericApplicationContext context = start(reactive, "prod,mysql", Map.of(
            "management.endpoints.web.base-path", "/manage",
            "management.endpoints.web.exposure.include", "health,info,env",
            "management.endpoint.env.enabled", "true",
            "management.endpoint.health.show-details", "always",
            "management.info.git.mode", "full"))) {
            String base = baseUrl(context);
            HttpResponse<String> health = get(base, "/manage/health");
            assertEquals(200, health.statusCode(), health.body());
            assertThat(health.body()).contains("health-internal-marker");
            assertEquals(200, get(base, "/manage/env").statusCode());
            HttpResponse<String> info = get(base, "/manage/info");
            assertEquals(200, info.statusCode(), info.body());
            assertThat(info.body()).contains("git-user-internal-marker");
            assertEquals(404, get(base, "/actuator/health").statusCode());
            assertEquals(404, get(base, "/manage/beans").statusCode());
        }
    }

    /** 仅选择 info 不应隐式切换成完整 Git 信息输出。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void optingIntoInfoKeepsGitMetadataMinimal(boolean reactive) throws Exception {
        try (GenericApplicationContext context = start(reactive, "production", Map.of(
            "management.endpoints.web.exposure.include", "health,info"))) {
            HttpResponse<String> info = get(baseUrl(context), "/actuator/info");
            assertEquals(200, info.statusCode(), info.body());
            assertThat(info.body()).contains("regression-branch").doesNotContain("git-user-internal-marker");
            assertEquals(404, get(baseUrl(context), "/actuator/env").statusCode());
        }
    }

    /** when-authorized 使用两种技术栈的原生认证上下文，不要求组件创建自己的认证实现。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void upstreamAuthenticationCanReadHealthDetails(boolean reactive) throws Exception {
        try (GenericApplicationContext context = start(reactive, "prod", Map.of("regression.authenticated", "true"))) {
            HttpResponse<String> health = get(baseUrl(context), "/actuator/health");
            assertEquals(200, health.statusCode(), health.body());
            assertThat(health.body()).contains("health-internal-marker");
        }
    }

    /** 覆盖默认、开发、测试、预演、生产、组合、别名与未知环境。 */
    private static Stream<Arguments> deploymentProfiles() {
        return Stream.of(false, true).flatMap(reactive -> Stream.of(
            "", "local", "dev", "test", "staging", "prod", "prod,mysql", "production", "unknown")
            .map(profiles -> Arguments.of(reactive, profiles)));
    }

    /** 加载真实 Servlet/Reactive SPI 默认值，显式配置置于更高优先级。 */
    private static GenericApplicationContext start(boolean reactive, String profiles, Map<String, Object> overrides) {
        GenericApplicationContext context;
        if (reactive) {
            AnnotationConfigReactiveWebServerApplicationContext web = new AnnotationConfigReactiveWebServerApplicationContext();
            web.register(ReactiveConfiguration.class);
            context = web;
        } else {
            AnnotationConfigServletWebServerApplicationContext web = new AnnotationConfigServletWebServerApplicationContext();
            web.register(ServletConfiguration.class);
            context = web;
        }
        context.getEnvironment().setActiveProfiles(profiles.isEmpty() ? new String[0] : profiles.split(","));
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("application-overrides", overrides));
        context.getEnvironment().getPropertySources().addLast(new MapPropertySource("test-server", Map.of(
            "server.port", "0", "server.address", "127.0.0.1", "spring.web.resources.add-mappings", "false")));
        EndpointLauncherInitiation initiation = reactive ? new ReactiveEndpointLauncherInitiation() : new ServletEndpointLauncherInitiation();
        Map<String, Object> defaults = initiation.setDefaultProperties(context.getEnvironment(), "regression", false);
        assertThat(defaults).doesNotContainKey("management.endpoint.env.enabled");
        context.getEnvironment().getPropertySources().addLast(new MapPropertySource("endpoint-defaults", defaults));
        try {
            context.refresh();
            return context;
        } catch (RuntimeException | Error failure) {
            context.close();
            throw failure;
        }
    }

    /** 每次请求都有超时，服务只监听本机随机端口并在测试结束后关闭。 */
    private static HttpResponse<String> get(String base, String path) throws Exception {
        return CLIENT.send(HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(5))
            .header("Accept", "application/json").GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    /** 从实际服务器获取随机端口，不依赖固定测试端口。 */
    private static String baseUrl(GenericApplicationContext context) {
        return "http://127.0.0.1:" + ((WebServerApplicationContext) context).getWebServer().getPort();
    }

    /** 只加载管理端点与 Servlet 所需配置，避免应用启动监听器和外部依赖。 */
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
        JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, WebMvcAutoConfiguration.class,
        org.springframework.boot.actuate.autoconfigure.endpoint.EndpointAutoConfiguration.class,
        WebEndpointAutoConfiguration.class, HealthEndpointAutoConfiguration.class, InfoEndpointAutoConfiguration.class,
        InfoContributorAutoConfiguration.class,
        EnvironmentEndpointAutoConfiguration.class, BeansEndpointAutoConfiguration.class, MappingsEndpointAutoConfiguration.class,
        ServletManagementContextAutoConfiguration.class, ManagementContextAutoConfiguration.class})
    @Import(HealthConfiguration.class)
    static class ServletConfiguration {
        /** 仅在此测试显式模拟已认证上游时，向容器提供 Principal。 */
        @Bean
        @ConditionalOnProperty(name = "regression.authenticated", havingValue = "true")
        Filter authenticatedRequest() {
            return (request, response, chain) -> chain.doFilter(new HttpServletRequestWrapper((HttpServletRequest) request) {
                @Override
                public Principal getUserPrincipal() {
                    return () -> "regression-operator";
                }
            }, response);
        }
    }

    /** Reactive 使用真实 Undertow HTTP 服务，不启动 Servlet MVC 自动配置。 */
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({ReactiveWebServerFactoryAutoConfiguration.class, WebFluxAutoConfiguration.class,
        HttpHandlerAutoConfiguration.class,
        JacksonAutoConfiguration.class, CodecsAutoConfiguration.class, ErrorWebFluxAutoConfiguration.class,
        org.springframework.boot.actuate.autoconfigure.endpoint.EndpointAutoConfiguration.class,
        WebEndpointAutoConfiguration.class, HealthEndpointAutoConfiguration.class, InfoEndpointAutoConfiguration.class,
        InfoContributorAutoConfiguration.class, EnvironmentEndpointAutoConfiguration.class,
        BeansEndpointAutoConfiguration.class, MappingsEndpointAutoConfiguration.class,
        ReactiveManagementContextAutoConfiguration.class, ManagementContextAutoConfiguration.class})
    @Import(HealthConfiguration.class)
    static class ReactiveConfiguration {
        /** WebFlux Actuator 读取原生 ReactiveSecurityContext，不读取普通 exchange Principal。 */
        @Bean
        @ConditionalOnProperty(name = "regression.authenticated", havingValue = "true")
        WebFilter authenticatedExchange() {
            return (exchange, chain) -> chain.filter(exchange).contextWrite(ReactiveSecurityContextHolder.withAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("regression-operator", "unused", java.util.List.of())));
        }
    }

    /** 两种 Web 技术栈共用人工健康数据与 Git 元数据，不探测外部系统。 */
    @Configuration(proxyBeanMethods = false)
    static class HealthConfiguration {
        /** 人工健康详情标记用于证明响应经过了详情策略，不依赖外部健康检查。 */
        @Bean
        HealthIndicator internalHealth() {
            return () -> Health.up().withDetail("internal", "health-internal-marker").build();
        }

        /** 区分 simple 和 full 输出，所有字段均为人工标记。 */
        @Bean
        GitProperties gitProperties() {
            Properties properties = new Properties();
            properties.setProperty("branch", "regression-branch");
            properties.setProperty("commit.id", "0123456789abcdef");
            properties.setProperty("commit.time", "2026-01-01T00:00:00Z");
            properties.setProperty("commit.user.name", "git-user-internal-marker");
            return new GitProperties(properties);
        }
    }
}
