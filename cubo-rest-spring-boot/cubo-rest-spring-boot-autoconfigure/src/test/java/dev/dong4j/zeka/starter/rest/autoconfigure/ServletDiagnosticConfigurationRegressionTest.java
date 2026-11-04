package dev.dong4j.zeka.starter.rest.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dong4j.zeka.kernel.common.api.R;
import dev.dong4j.zeka.kernel.common.exception.ExceptionInfo;
import dev.dong4j.zeka.kernel.common.util.Jsons;
import dev.dong4j.zeka.starter.rest.autoconfigure.servlet.ServletGlobalExceptionAutoConfiguration;
import jakarta.servlet.RequestDispatcher;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.servlet.error.ErrorAttributes;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** Servlet 自动配置诊断回归：所属上下文决定开关，不依赖全局静态环境的初始化时机。 */
class ServletDiagnosticConfigurationRegressionTest {
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ServletGlobalExceptionAutoConfiguration.class))
        .withBean(ObjectMapper.class, ObjectMapper::new);

    /** 默认响应不包含内部异常消息、请求头、参数或堆栈。 */
    @ParameterizedTest
    @ValueSource(strings = {"prod", "prod,mysql", "production", "unknown", "default", "local", "dev"})
    void detailsAreDisabledByDefault(String profiles) {
        runner.withPropertyValues("spring.profiles.active=" + profiles).run(context -> {
            assertThat(context).hasNotFailed();
            assertSafe(response(context.getBean(ErrorAttributes.class)));
        });
    }

    /** 生产、测试和未知环境不能用 include-details=true 绕过安全边界。 */
    @ParameterizedTest
    @ValueSource(strings = {"prod", "prod,mysql", "production", "unknown", "default", "test", "prev"})
    void unsafeEnvironmentCannotEnableDetails(String profiles) {
        runner.withPropertyValues("spring.profiles.active=" + profiles, "zeka-stack.web.error.include-details=true")
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertSafe(response(context.getBean(ErrorAttributes.class)));
            });
    }

    /** 显式开发诊断保留定位信息，但原始请求头和参数始终不复制进响应。 */
    @ParameterizedTest
    @ValueSource(strings = {"local", "dev"})
    void explicitDevelopmentDetailsAreSanitized(String profiles) {
        runner.withPropertyValues("spring.profiles.active=" + profiles, "zeka-stack.web.error.include-details=true")
            .run(context -> {
                assertThat(context).hasNotFailed();
                Map<String, Object> result = response(context.getBean(ErrorAttributes.class));
                ExceptionInfo details = (ExceptionInfo) result.get(R.DATA);
                assertThat(details.getStackTrace()).contains("server-only-marker");
                assertThat(Jsons.toJson(result)).doesNotContain("token-marker", "cookie-marker", "password-marker");
            });
    }

    /** 冲突部署环境必须在创建异常组件时明确报错。 */
    @ParameterizedTest
    @ValueSource(strings = {"prod,dev", "local,test"})
    void conflictingEnvironmentsFailStartup(String profiles) {
        runner.withPropertyValues("spring.profiles.active=" + profiles)
            .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("多个部署环境"));
    }

    /** 构造容器错误请求，通过公开 ErrorAttributes 接口获取响应。 */
    private static Map<String, Object> response(ErrorAttributes attributes) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/failure");
        request.addHeader("Authorization", "token-marker");
        request.addHeader("Cookie", "session=cookie-marker");
        request.setParameter("password", "password-marker");
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("server-only-marker"));
        return attributes.getErrorAttributes(new ServletWebRequest(request),
            ErrorAttributeOptions.of(ErrorAttributeOptions.Include.MESSAGE, ErrorAttributeOptions.Include.STACK_TRACE));
    }

    /** 使用独立标记检查整个可序列化响应，避免只断言某个字段缺失。 */
    private static void assertSafe(Map<String, Object> response) {
        assertThat(Jsons.toJson(response)).doesNotContain("server-only-marker", "token-marker", "cookie-marker", "password-marker", "stackTrace");
    }
}
