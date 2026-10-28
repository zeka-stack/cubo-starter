package dev.dong4j.zeka.starter.messaging.support;

import dev.dong4j.zeka.starter.messaging.context.MessagingContext;
import dev.dong4j.zeka.starter.messaging.enums.MessagingType;
import dev.dong4j.zeka.starter.messaging.model.UnifiedMessage;
import java.lang.reflect.Method;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 消息调用边界回归：错误回调负责观察失败，不能把业务失败变成消费成功。 */
class MessagingHandlerFailureRegressionTest {
    /** 两种容器都必须收到原始业务异常，即使错误回调正常返回。 */
    @ParameterizedTest
    @EnumSource(value = MessagingType.class, names = {"KAFKA", "ROCKETMQ"})
    void propagatesFailureAfterErrorCallback(MessagingType type) throws Exception {
        FailingHandler bean = new FailingHandler();
        Method method = FailingHandler.class.getMethod("consume", UnifiedMessage.class);
        ObservingResolver resolver = new ObservingResolver();
        MessagingContext context = new MessagingContext(type);
        context.setMessage(new UnifiedMessage("failure-topic", "payload"));

        RuntimeException actual = assertThrows(RuntimeException.class,
            () -> new MessagingHandlerMethod(bean, method, resolver).invoke(context));

        assertSame(bean.failure, actual);
        assertSame(bean.failure, resolver.failure);
        assertSame(context, resolver.context);
    }

    /** 诊断回调自身失败时，容器仍按原始业务异常分类，并保留回调失败信息。 */
    @Test
    void callbackFailureDoesNotReplaceBusinessFailure() throws Exception {
        FailingHandler bean = new FailingHandler();
        Method method = FailingHandler.class.getMethod("consume", UnifiedMessage.class);
        RuntimeException diagnostic = new IllegalArgumentException("diagnostic failed");
        ObservingResolver resolver = new ObservingResolver() {
            @Override
            public void onError(Throwable ex, MessagingContext context) {
                throw diagnostic;
            }
        };
        MessagingContext context = new MessagingContext(MessagingType.KAFKA);
        context.setMessage(new UnifiedMessage("failure-topic", "payload"));

        RuntimeException actual = assertThrows(RuntimeException.class,
            () -> new MessagingHandlerMethod(bean, method, resolver).invoke(context));

        assertSame(bean.failure, actual);
        assertSame(diagnostic, actual.getSuppressed()[0]);
    }

    /** 公开业务方法用于真实反射调用，避免 mock 绕过异常解包路径。 */
    public static class FailingHandler {
        final RuntimeException failure = new IllegalStateException("business failed");

        /** 模拟业务消费失败。 */
        public void consume(UnifiedMessage message) {
            throw failure;
        }
    }

    /** 错误回调只记录输入，以验证回调返回后仍会传播失败。 */
    private static class ObservingResolver implements MessagingHandlerMethod.UnifiedMessageResolver {
        private Throwable failure;
        private MessagingContext context;

        /** 本测试直接传递统一消息，不使用表达式参数。 */
        @Override
        public ArgumentResolverConfig getResolverConfig(Method method, MethodParameter parameter) {
            return null;
        }

        /** 观察异常和对应的消息上下文。 */
        @Override
        public void onError(Throwable ex, MessagingContext messageContext) {
            failure = ex;
            context = messageContext;
        }
    }
}
