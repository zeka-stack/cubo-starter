package dev.dong4j.zeka.starter.rest.autoconfigure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dong4j.zeka.kernel.web.handler.ServletErrorController;
import dev.dong4j.zeka.starter.rest.autoconfigure.servlet.ServletGlobalExceptionAutoConfiguration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.error.ErrorMvcAutoConfiguration;
import org.springframework.boot.web.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * REST 自动配置的真实 Servlet ERROR 分派回归。
 * MockMvc 不执行容器错误页跳转，因此使用随机本地端口验证 Jakarta 属性及 HTTP 状态。
 */
class ServletErrorDispatchRegressionTest {

    /** 默认和自定义错误路径都应保留 404/405/500，HTML 请求继续返回 JSON。 */
    @ParameterizedTest
    @ValueSource(strings = {"/error", "/failure"})
    void containerErrorsPreserveStatusAndOriginalPath(String errorPath) throws Exception {
        try (AnnotationConfigServletWebServerApplicationContext context =
                 new AnnotationConfigServletWebServerApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("regression", Map.of(
                "server.port", "0",
                "server.address", "127.0.0.1",
                "server.error.path", errorPath,
                "server.error.include-message", "always",
                "spring.profiles.active", "dev",
                "zeka-stack.web.error.include-details", "true",
                "spring.web.resources.add-mappings", "false")));
            context.register(TestConfiguration.class);
            context.refresh();
            assertInstanceOf(ServletErrorController.class, context.getBean(ErrorController.class));
            String base = "http://127.0.0.1:" + context.getWebServer().getPort();
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            assertAll(
                () -> assertError(client, base, "/missing", "GET", "application/json", 404, "Not Found"),
                () -> assertError(client, base, "/only-get", "POST", "application/json", 405, "Method Not Allowed"),
                () -> assertError(client, base, "/explode", "GET", "application/json", 500, "Internal Server Error"),
                () -> assertError(client, base, "/missing", "GET", "text/html", 404, "Not Found"),
                () -> assertError(client, base, "/only-get", "POST", "text/html", 405, "Method Not Allowed"),
                () -> assertError(client, base, "/explode", "GET", "text/html", 500, "Internal Server Error"));
        }
    }

    /** 验证真实响应，避免仅测试属性工具类而漏掉错误控制器或容器映射回归。 */
    private static void assertError(HttpClient client, String base, String path, String method, String accept,
                                    int status, String message) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + path))
            .timeout(Duration.ofSeconds(5)).header("Accept", accept)
            .method(method, HttpRequest.BodyPublishers.noBody()).build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), path + " " + accept);
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"), response.body());
        JsonNode body = new ObjectMapper().readTree(response.body());
        assertEquals(status, body.path("code").asInt(), response.body());
        assertEquals(message, body.path("message").asText(), response.body());
        assertEquals(path, body.path("data").path("path").asText(), response.body());
    }

    /** 仅启动错误分派需要的自动配置，避免引入数据库、消息系统及应用启动监听器。 */
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
        JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, WebMvcAutoConfiguration.class,
        ServletGlobalExceptionAutoConfiguration.class, ErrorMvcAutoConfiguration.class})
    static class TestConfiguration {
        /** 提供正常路由和未处理异常，交由真实容器触发错误分派。 */
        @Bean
        TestController testController() {
            return new TestController();
        }
    }

    /** 无异常 advice 的测试端点，确保 405 和 500 会进入容器错误页。 */
    @RestController
    static class TestController {
        /** POST 此路径触发 MVC 的方法不支持处理。 */
        @GetMapping("/only-get")
        String onlyGet() {
            return "ok";
        }

        /** 未处理异常必须经容器 ERROR 分派返回标准 500。 */
        @GetMapping("/explode")
        String explode() {
            throw new IllegalStateException("error-dispatch-regression");
        }
    }
}
