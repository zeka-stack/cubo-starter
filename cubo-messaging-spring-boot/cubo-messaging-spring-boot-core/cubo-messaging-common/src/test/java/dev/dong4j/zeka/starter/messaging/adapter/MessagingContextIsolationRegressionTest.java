package dev.dong4j.zeka.starter.messaging.adapter;

import dev.dong4j.zeka.starter.messaging.context.MessagingContext;
import dev.dong4j.zeka.starter.messaging.enums.MessagingType;
import dev.dong4j.zeka.starter.messaging.model.UnifiedMessage;
import dev.dong4j.zeka.starter.messaging.support.MessagingHandlerMethod;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.core.MethodParameter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 通过消费入口固定并发交错，验证业务和错误回调只能访问本次消息的上下文。 */
class MessagingContextIsolationRegressionTest {
    /** 第一条消息处理期间第二条消息到达，第一条仍必须保留自己的消息及监听配置。 */
    @ParameterizedTest
    @EnumSource(value = MessagingType.class, names = {"KAFKA", "ROCKETMQ"})
    void keepsEachConcurrentInvocationIsolated(MessagingType type) throws Exception {
        ConcurrentHandler bean = new ConcurrentHandler();
        Method method = ConcurrentHandler.class.getMethod("consume", UnifiedMessage.class, MessagingContext.class);
        MessagingContext registration = new MessagingContext(type);
        registration.setTopic("isolation-topic");
        registration.setGroupId("isolation-group");
        ObservingResolver resolver = new ObservingResolver();
        TestAdapter adapter = new TestAdapter(new MessagingHandlerMethod(bean, method, resolver), registration, method);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> adapter.receive("first"));
            assertTrue(bean.firstEntered.await(5, TimeUnit.SECONDS));
            var second = executor.submit(() -> adapter.receive("second"));
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
            assertNotSame(bean.firstContext, bean.secondContext);
            assertNotSame(registration, bean.firstContext);
            assertEquals("first", bean.firstContext.getMessage().getPayload());
            assertEquals("second", bean.secondContext.getMessage().getPayload());
            assertEquals(type, bean.firstContext.getMessagingType());
            assertEquals("isolation-topic", bean.firstContext.getTopic());
            assertEquals("isolation-group", bean.firstContext.getGroupId());
            assertSame(bean.secondContext, resolver.failureContext);
            assertNull(registration.getMessage());
        } finally {
            executor.shutdownNow();
        }
    }

    /** 同步屏障保证第一条消息在第二条进入后再次读取上下文，避免依赖调度概率。 */
    public static class ConcurrentHandler {
        private final CountDownLatch firstEntered = new CountDownLatch(1);
        private final CountDownLatch secondEntered = new CountDownLatch(1);
        private MessagingContext firstContext;
        private MessagingContext secondContext;

        /** 第二条消息模拟失败，验证错误回调与业务方法看到同一个独立上下文。 */
        public void consume(UnifiedMessage message, MessagingContext context) throws InterruptedException {
            if ("first".equals(message.getPayload())) {
                firstContext = context;
                firstEntered.countDown();
                assertTrue(secondEntered.await(5, TimeUnit.SECONDS));
                assertSame(message, context.getMessage());
            } else {
                secondContext = context;
                secondEntered.countDown();
                throw new IllegalStateException("second failed");
            }
        }
    }

    /** 仅在中间件格式转换边界替换原始消息，实际调用流程使用生产基类。 */
    private static class TestAdapter extends AbstractMessagingListenerAdapter {
        /** 使用与真实 adapter 相同的注册参数。 */
        TestAdapter(MessagingHandlerMethod handler, MessagingContext context, Method method) {
            super(handler, context, method);
        }

        /** 暴露消费入口，第二条的业务失败由上层容器处理。 */
        void receive(String payload) {
            try {
                handleMessage(payload);
            } catch (IllegalStateException failure) {
                if (!"second failed".equals(failure.getMessage())) {
                    throw failure;
                }
            }
        }

        /** 保留注册 topic，消息 payload 由每次调用独立创建。 */
        @Override
        protected UnifiedMessage createUnifiedMessage(Object rawMessage) {
            return new UnifiedMessage(getContext().getTopic(), rawMessage);
        }
    }

    /** 捕获失败回调对应的上下文，验证并发失败不会串消息。 */
    private static class ObservingResolver implements MessagingHandlerMethod.UnifiedMessageResolver {
        private MessagingContext failureContext;

        /** 本测试仅使用原生支持的消息和上下文参数。 */
        @Override
        public ArgumentResolverConfig getResolverConfig(Method method, MethodParameter parameter) {
            return null;
        }

        /** 记录失败的消息上下文。 */
        @Override
        public void onError(Throwable ex, MessagingContext context) {
            failureContext = context;
        }
    }
}
