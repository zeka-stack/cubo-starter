package dev.dong4j.zeka.starter.messaging.autoconfigure;

import dev.dong4j.zeka.starter.messaging.adapter.RocketMQMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.annotation.MessagingListener;
import dev.dong4j.zeka.starter.messaging.context.MessagingContext;
import dev.dong4j.zeka.starter.messaging.enums.MessagingType;
import dev.dong4j.zeka.starter.messaging.model.UnifiedMessage;
import dev.dong4j.zeka.starter.messaging.registry.MessagingRegistrationHandler;
import dev.dong4j.zeka.starter.messaging.support.MessagingHandlerMethod;
import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.MethodParameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 在真实自动配置入口验证 RocketMQ 必需配置只约束实际注册的 RocketMQ 监听器。 */
class RocketMQFactoryWiringRegressionTest {
    /** 无 NameServer 的普通应用能启动，但实际注册 RocketMQ 时必须给出明确配置错误。 */
    @Test
    void missingNameServerFailsAtRocketRegistration() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessagingContainerConfiguration.class))
            .run(context -> {
                assertThat(context).hasNotFailed();
                BusinessListener bean = new BusinessListener();
                Method method = BusinessListener.class.getMethod("consume", UnifiedMessage.class);
                MessagingContext registration = new MessagingContext(MessagingType.ROCKETMQ);
                registration.setTopic("rocket-wiring");
                registration.setGroupId("rocket-wiring");
                RocketMQMessagingListenerAdapter adapter = new RocketMQMessagingListenerAdapter(
                    new MessagingHandlerMethod(bean, method, new ObservingResolver()), registration, method);

                IllegalStateException failure = assertThrows(IllegalStateException.class,
                    () -> context.getBean(MessagingRegistrationHandler.class)
                        .registerAdapter(adapter, method.getAnnotation(MessagingListener.class)));
                assertThat(failure).hasMessageContaining("rocketmq.name-server");
            });
    }

    /** 空白地址也必须视为缺少配置，不能尝试连接固定的本机服务。 */
    @Test
    void blankNameServerFailsAtRocketRegistration() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessagingContainerConfiguration.class))
            .withPropertyValues("rocketmq.name-server=   ")
            .run(context -> {
                assertThat(context).hasNotFailed();
                BusinessListener bean = new BusinessListener();
                Method method = BusinessListener.class.getMethod("consume", UnifiedMessage.class);
                MessagingContext registration = new MessagingContext(MessagingType.ROCKETMQ);
                RocketMQMessagingListenerAdapter adapter = new RocketMQMessagingListenerAdapter(
                    new MessagingHandlerMethod(bean, method, new ObservingResolver()), registration, method);
                assertThat(assertThrows(IllegalStateException.class,
                    () -> context.getBean(MessagingRegistrationHandler.class)
                        .registerAdapter(adapter, method.getAnnotation(MessagingListener.class))))
                    .hasMessageContaining("rocketmq.name-server");
            });
    }

    /** 注解和反射调用都使用真实业务方法，避免绕过容器创建路径。 */
    public static class BusinessListener {
        /** 本测试只注册端点，业务方法不需要执行。 */
        @MessagingListener(topic = "rocket-wiring", groupId = "rocket-wiring", type = MessagingType.ROCKETMQ)
        public void consume(UnifiedMessage message) { }
    }

    /** 保持消息参数解析与实际监听器一致。 */
    private static class ObservingResolver implements MessagingHandlerMethod.UnifiedMessageResolver {
        /** 统一消息参数不使用表达式。 */
        @Override
        public ArgumentResolverConfig getResolverConfig(Method method, MethodParameter parameter) {
            return null;
        }

        /** 本组测试不执行消费。 */
        @Override
        public void onError(Throwable ex, MessagingContext context) { }
    }
}
