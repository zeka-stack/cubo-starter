package dev.dong4j.zeka.starter.rest.handler;

import dev.dong4j.zeka.kernel.common.exception.LowestException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.web.ErrorProperties;
import org.springframework.boot.autoconfigure.web.WebProperties;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.http.codec.ServerCodecConfigurer;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

/** Reactive 错误响应回归：实际执行异常处理器并检查序列化后的响应。 */
class ReactiveDiagnosticExposureRegressionTest {

    /** 默认响应不包含异常正文及请求中的敏感值。 */
    @ParameterizedTest
    @ValueSource(strings = {"prod,mysql", "production", "unknown", "default", "dev"})
    void internalErrorsAreSafeByDefault(String profiles) throws Exception {
        try (GenericApplicationContext context = context(profiles, false)) {
            client(context, new IllegalStateException("server-only-marker")).get()
                .uri("/failure?password=password-marker").header("Authorization", "token-marker")
                .header("Cookie", "session=cookie-marker").exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.extend").doesNotExist()
                .consumeWith(result -> assertThat(new String(result.getResponseBody(), StandardCharsets.UTF_8))
                    .doesNotContain("server-only-marker", "password-marker", "token-marker", "cookie-marker"));
        }
    }

    /** 生产和未知环境不能通过开启开关绕过默认边界。 */
    @ParameterizedTest
    @ValueSource(strings = {"prod,mysql", "unknown", "test"})
    void nonDevelopmentOptInIsIgnored(String profiles) throws Exception {
        try (GenericApplicationContext context = context(profiles, true)) {
            client(context, new IllegalStateException("server-only-marker")).get().uri("/failure").exchange()
                .expectBody().jsonPath("$.extend").doesNotExist()
                .consumeWith(result -> assertThat(new String(result.getResponseBody(), StandardCharsets.UTF_8))
                    .doesNotContain("server-only-marker"));
        }
    }

    /** 业务错误码保留组件已有 S.G- 前缀，不应在生产环境退化为服务器繁忙。 */
    @ParameterizedTest
    @ValueSource(strings = {"prod,mysql", "unknown", "dev"})
    void businessCodesArePreserved(String profiles) throws Exception {
        try (GenericApplicationContext context = context(profiles, false)) {
            client(context, new LowestException(4999, "business-error")).get().uri("/failure").exchange()
                .expectBody().jsonPath("$.code").isEqualTo("S.G-4999")
                .jsonPath("$.message").isEqualTo("business-error");
        }
    }

    /** 开发诊断不能经 headers、params 或错误消息中的完整 URI 回显敏感参数。 */
    @ParameterizedTest
    @ValueSource(strings = {"dev", "local"})
    void developmentDetailsOmitRequestSecrets(String profiles) throws Exception {
        try (GenericApplicationContext context = context(profiles, true)) {
            client(context, new IllegalStateException("server-only-marker")).get()
                .uri("/failure?password=password-marker").header("Authorization", "token-marker")
                .header("Cookie", "session=cookie-marker").exchange().expectBody()
                .jsonPath("$.extend.exceptionClass").isEqualTo("java.lang.IllegalStateException")
                .consumeWith(result -> assertThat(new String(result.getResponseBody(), StandardCharsets.UTF_8))
                    .doesNotContain("password-marker", "token-marker", "cookie-marker"));
        }
    }

    /** 使用独立环境模拟所属应用，不依赖全局静态 ConfigKit。 */
    private static GenericApplicationContext context(String profiles, boolean details) {
        GenericApplicationContext context = new GenericApplicationContext();
        MockEnvironment environment = new MockEnvironment().withProperty("zeka-stack.web.error.include-details", Boolean.toString(details));
        environment.setActiveProfiles(profiles.split(","));
        context.setEnvironment(environment);
        context.refresh();
        return context;
    }

    /** 内存 HTTP 链路执行真实 ErrorWebExceptionHandler，不启动外部服务。 */
    private static WebTestClient client(GenericApplicationContext context, Throwable failure) throws Exception {
        JsonErrorWebExceptionHandler handler = new JsonErrorWebExceptionHandler(new ZekaWebfluxExceptionErrorAttributes(false),
            new WebProperties.Resources(), new ErrorProperties(), context);
        ServerCodecConfigurer codecs = ServerCodecConfigurer.create();
        handler.setMessageReaders(codecs.getReaders());
        handler.setMessageWriters(codecs.getWriters());
        handler.afterPropertiesSet();
        return WebTestClient.bindToWebHandler(exchange -> handler.handle(exchange, failure)).build();
    }
}
