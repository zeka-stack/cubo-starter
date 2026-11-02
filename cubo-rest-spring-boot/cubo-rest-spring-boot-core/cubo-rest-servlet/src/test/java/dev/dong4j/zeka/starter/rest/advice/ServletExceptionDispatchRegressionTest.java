package dev.dong4j.zeka.starter.rest.advice;

import dev.dong4j.zeka.kernel.web.exception.ServletGlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/** Servlet 异常分派回归：通过 MVC 解析真实异常参数，避免直接调用方法掩盖签名错误。 */
@ExtendWith(OutputCaptureExtension.class)
class ServletExceptionDispatchRegressionTest {
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new FailureController())
        .setControllerAdvice(new ServletGlobalExceptionHandler(), new ServletExtendExceptionHandler()).build();

    /** 错误 HTTP 方法必须进入指定处理器并保留诊断日志。 */
    @Test
    void unsupportedMethodUsesDeclaredHandler(CapturedOutput output) throws Exception {
        mvc.perform(post("/method"))
            .andExpect(jsonPath("$.code").value(4000))
            .andExpect(jsonPath("$.message").value("操作失败: [请求方式不对！请检查请求方式！]"));
        assertThat(output).contains("请求方式错误的异常");
    }

    /** 控制器抛出的类型转换、数据库锁异常均必须进入各自处理器。 */
    @ParameterizedTest
    @CsvSource({
        "/cast, 类型转换异常！请检查传参的数据类型！, 类型转换异常",
        "/lock, 锁表异常！请检查管理员处理！, 死锁异常"
    })
    void businessExceptionsUseDeclaredHandlers(String path, String message, String logMessage, CapturedOutput output) throws Exception {
        mvc.perform(get(path))
            .andExpect(jsonPath("$.code").value(4000))
            .andExpect(jsonPath("$.message").value("操作失败: [" + message + "]"));
        assertThat(output).contains(logMessage);
    }

    /** 仅供 MVC 分派使用，不直接调用异常处理器。 */
    @RestController
    static class FailureController {
        /** 正常 GET 端点用于触发真实的 method-not-supported 异常。 */
        @GetMapping("/method")
        String method() {
            return "ok";
        }

        /** 模拟业务代码的类型转换失败。 */
        @GetMapping("/cast")
        String cast() {
            throw new ClassCastException("test cast failure");
        }

        /** 模拟持久层锁异常，不需要连接外部数据库。 */
        @GetMapping("/lock")
        String lock() {
            throw new CannotAcquireLockException("test lock failure");
        }
    }
}
