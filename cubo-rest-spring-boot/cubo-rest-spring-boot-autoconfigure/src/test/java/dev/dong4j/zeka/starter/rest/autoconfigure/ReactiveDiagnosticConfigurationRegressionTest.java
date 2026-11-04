package dev.dong4j.zeka.starter.rest.autoconfigure;

import dev.dong4j.zeka.kernel.common.exception.ExceptionInfo;
import dev.dong4j.zeka.kernel.common.util.Jsons;
import dev.dong4j.zeka.starter.rest.autoconfigure.reactive.WebfluxGlobalExceptionAutoConfiguration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.web.reactive.WebFluxAutoConfiguration;
import org.springframework.boot.autoconfigure.web.reactive.error.ErrorWebFluxAutoConfiguration;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.reactive.error.ErrorAttributes;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.function.server.ServerRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** Reactive 自动配置回归：确保 ErrorAttributes 使用当前上下文的环境和显式开关。 */
class ReactiveDiagnosticConfigurationRegressionTest {

    /** 验证默认关闭、开发显式开启及生产/未知环境禁止开启，兼顾真实装配顺序。 */
    @ParameterizedTest
    @CsvSource({"dev,false,false", "dev,true,true", "'prod,mysql',true,false", "unknown,true,false"})
    void diagnosticPolicyReachesConfiguredErrorAttributes(String profiles, boolean optIn, boolean expected) {
        new ReactiveWebApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                WebFluxAutoConfiguration.class, ErrorWebFluxAutoConfiguration.class, WebfluxGlobalExceptionAutoConfiguration.class))
            .withPropertyValues("spring.profiles.active=" + profiles, "zeka-stack.web.error.include-details=" + optIn)
            .run(context -> {
                assertThat(context).hasNotFailed().hasSingleBean(ErrorAttributes.class);
                ErrorAttributes attributes = context.getBean(ErrorAttributes.class);
                MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/failure?password=password-marker")
                    .header("Authorization", "token-marker").header("Cookie", "session=cookie-marker").build());
                attributes.storeErrorInformation(new IllegalStateException("server-only-marker"), exchange);
                Map<String, Object> result = attributes.getErrorAttributes(ServerRequest.create(exchange, List.of()),
                    ErrorAttributeOptions.of(ErrorAttributeOptions.Include.MESSAGE, ErrorAttributeOptions.Include.STACK_TRACE));
                assertThat(Jsons.toJson(result)).doesNotContain("password-marker", "token-marker", "cookie-marker");
                if (expected) {
                    assertThat(((ExceptionInfo) result.get("data")).getStackTrace()).contains("server-only-marker");
                } else {
                    assertThat(Jsons.toJson(result)).doesNotContain("server-only-marker", "stackTrace");
                }
            });
    }
}
