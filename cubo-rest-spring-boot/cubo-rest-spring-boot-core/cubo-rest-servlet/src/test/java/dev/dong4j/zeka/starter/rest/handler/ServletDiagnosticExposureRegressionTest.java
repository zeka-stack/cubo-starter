package dev.dong4j.zeka.starter.rest.handler;

import dev.dong4j.zeka.kernel.common.exception.LowestException;
import dev.dong4j.zeka.kernel.common.context.Trace;
import dev.dong4j.zeka.kernel.common.util.ConfigKit;
import dev.dong4j.zeka.kernel.web.exception.ServletGlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.converter.HttpMessageNotReadableException;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

/** MVC 异常响应回归：保留业务错误码，同时默认禁止整包回显请求与异常详情。 */
class ServletDiagnosticExposureRegressionTest {

    /** 静态配置工具不应把本用例的环境留给后续测试。 */
    @AfterEach
    void resetEnvironment() {
        ConfigKit.init(new StandardEnvironment());
        Trace.context().remove();
    }

    /** 即使是开发环境，诊断也必须显式开启。 */
    @ParameterizedTest
    @ValueSource(strings = {"prod", "prod,mysql", "production", "unknown", "default", "local", "dev"})
    void businessErrorsDoNotExposeDetailsByDefault(String profiles) throws Exception {
        MockMvc mvc = mvc(profiles, false);
        mvc.perform(get("/business-error").header("Authorization", "test-token")
                .header("Cookie", "session=test-session").param("password", "test-password"))
            .andExpect(jsonPath("$.code").value(4999))
            .andExpect(jsonPath("$.message").value("business-error"))
            .andExpect(jsonPath("$.extend").doesNotExist());
    }

    /** 配置项不能让生产、测试、默认或未知环境获得开发详情。 */
    @ParameterizedTest
    @ValueSource(strings = {"prod", "prod,mysql", "production", "unknown", "default", "test", "prev"})
    void optInIsIgnoredOutsideDevelopment(String profiles) throws Exception {
        mvc(profiles, true).perform(get("/business-error")).andExpect(jsonPath("$.code").value(4999))
            .andExpect(jsonPath("$.extend").doesNotExist());
    }

    /** 开发诊断仍保留堆栈与 traceId，但不整包复制请求头或参数。 */
    @ParameterizedTest
    @ValueSource(strings = {"local", "dev", "dev,mysql"})
    void explicitDevelopmentDetailsOmitRequestSecrets(String profiles) throws Exception {
        Trace.context().set("diagnostic-trace");
        mvc(profiles, true).perform(get("/business-error").header("Authorization", "token-marker")
                .header("Cookie", "session=cookie-marker").param("password", "password-marker"))
            .andExpect(jsonPath("$.code").value(4999))
            .andExpect(jsonPath("$.extend.stackTrace").isNotEmpty())
            .andExpect(jsonPath("$.extend.traceId").value("diagnostic-trace"))
            .andExpect(content().string(not(containsString("token-marker"))))
            .andExpect(content().string(not(containsString("cookie-marker"))))
            .andExpect(content().string(not(containsString("password-marker"))));
    }

    /** 内部异常正文默认不可见，防止只给业务异常加了开关。 */
    @ParameterizedTest
    @ValueSource(strings = {"prod,mysql", "unknown", "dev"})
    void internalExceptionMessagesAreHiddenByDefault(String profiles) throws Exception {
        mvc(profiles, false).perform(get("/internal-error"))
            .andExpect(jsonPath("$.extend").doesNotExist())
            .andExpect(content().string(not(containsString("server-only-marker"))));
    }

    /** 通过公开环境配置与真实 MVC 分派观察响应，不测试私有辅助方法。 */
    private static MockMvc mvc(String profiles, boolean details) {
        MockEnvironment environment = new MockEnvironment().withProperty("zeka-stack.web.error.include-details", Boolean.toString(details));
        environment.setActiveProfiles(profiles.split(","));
        ConfigKit.init(environment);
        return MockMvcBuilders.standaloneSetup(new BusinessController())
            .setControllerAdvice(new ServletGlobalExceptionHandler()).build();
    }

    /** 业务可公开错误不受内部异常详情开关影响。 */
    @RestController
    static class BusinessController {
        /** 模拟框架业务异常，通过真实 MVC advice 返回。 */
        @GetMapping("/business-error")
        String fail() {
            throw new LowestException(4999, "business-error");
        }

        /** 模拟带内部诊断正文的 Servlet 异常。 */
        @GetMapping("/internal-error")
        String internalFailure() {
            throw new HttpMessageNotReadableException("server-only-marker");
        }
    }
}
