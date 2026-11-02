package dev.dong4j.zeka.starter.rest.handler;

import dev.dong4j.zeka.kernel.common.api.BaseCodes;
import dev.dong4j.zeka.kernel.common.api.R;
import dev.dong4j.zeka.kernel.common.constant.BasicConstant;
import dev.dong4j.zeka.kernel.common.exception.ExceptionInfo;
import dev.dong4j.zeka.kernel.common.exception.LowestException;
import dev.dong4j.zeka.kernel.web.exception.ServletGlobalExceptionHandler;
import dev.dong4j.zeka.kernel.web.handler.ServletErrorController;
import jakarta.servlet.RequestDispatcher;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.ErrorProperties;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Servlet 错误属性兼容性回归：验证 Jakarta 属性、缺失回退、生产脱敏与过滤器异常契约。
 */
class ServletErrorAttributesRegressionTest {

    /** 非标准状态码仍应读取 Jakarta message，不应返回空错误信息。 */
    @Test
    void jakartaAttributesPreserveCustomStatusAndMessage() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/failure");
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 599);
        request.setAttribute(RequestDispatcher.ERROR_MESSAGE, "custom-error");
        request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/original");
        Map<String, Object> result = attributes(request, true);
        assertEquals(599, result.get(R.CODE));
        assertEquals("custom-error", result.get(R.MESSAGE));
        assertEquals("/original", ((ExceptionInfo) result.get(R.DATA)).getPath());
    }

    /** 直接访问错误端点时没有容器属性，使用 500 和当前请求路径。 */
    @Test
    void missingAttributesHaveExplicitFallbacks() {
        Map<String, Object> result = attributes(new MockHttpServletRequest("GET", "/failure"), true);
        assertEquals(500, result.get(R.CODE));
        assertEquals("Internal Server Error", result.get(R.MESSAGE));
        assertEquals("/failure", ((ExceptionInfo) result.get(R.DATA)).getPath());
    }

    /** 生产响应保留通用错误契约，禁止因修复属性名回显异常、请求头或路径。 */
    @Test
    void productionResponseDoesNotExposeErrorDetails() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/private");
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
        request.setAttribute(RequestDispatcher.ERROR_MESSAGE, "private-error");
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("private-error"));
        request.addHeader("Authorization", "private-token");
        Map<String, Object> result = attributes(request, false);
        assertEquals(BaseCodes.FAILURE.getCode(), result.get(R.CODE));
        assertEquals(BaseCodes.FAILURE.getMessage(), result.get(R.MESSAGE));
        assertFalse(result.toString().contains("private"));
    }

    /** ExceptionFilter 的自定义转发属性仍交给现有全局异常处理器。 */
    @Test
    void filterExceptionStillUsesRegisteredHandler() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/failure");
        IllegalArgumentException failure = new IllegalArgumentException("filter-error");
        request.setAttribute(BasicConstant.REQUEST_EXCEPTION_INFO_ATTR, failure);
        ServletGlobalExceptionHandler handler = mock(ServletGlobalExceptionHandler.class);
        when(handler.handleError(failure, request)).thenReturn(R.failed());
        ServletErrorController controller = new ServletErrorController(new ZekaServletExceptionErrorAttributes(false),
            new ErrorProperties(), handler);
        assertEquals(500, controller.error(request).getStatusCode().value());
        verify(handler).handleError(failure, request);
    }

    /** 自动配置允许 handler 缺失，此时过滤器转发也必须得到有效错误响应。 */
    @Test
    void filterExceptionWorksWithoutOptionalHandler() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/failure");
        IllegalStateException failure = new IllegalStateException("filter-error");
        request.setAttribute(BasicConstant.REQUEST_EXCEPTION_INFO_ATTR, failure);
        ServletErrorController controller = new ServletErrorController(new ZekaServletExceptionErrorAttributes(false),
            new ErrorProperties(), null);
        assertEquals(500, controller.error(request).getStatusCode().value());
        assertSame(failure, request.getAttribute(RequestDispatcher.ERROR_EXCEPTION));
    }

    /** 框架异常继续抛给 MVC advice，不能被通用错误页吞掉业务错误码。 */
    @Test
    void filterFrameworkExceptionStillPropagates() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/failure");
        LowestException failure = new LowestException(BaseCodes.FAILURE);
        request.setAttribute(BasicConstant.REQUEST_EXCEPTION_INFO_ATTR, failure);
        ServletErrorController controller = new ServletErrorController(new ZekaServletExceptionErrorAttributes(false),
            new ErrorProperties(), null);
        assertSame(failure, assertThrows(LowestException.class, () -> controller.error(request)));
    }

    /** 显式请求 message 以验证公开 ErrorAttributes 接口，不依赖私有实现方法。 */
    private static Map<String, Object> attributes(MockHttpServletRequest request, boolean details) {
        return new ZekaServletExceptionErrorAttributes(details).getErrorAttributes(new ServletWebRequest(request),
            ErrorAttributeOptions.of(ErrorAttributeOptions.Include.MESSAGE));
    }
}
