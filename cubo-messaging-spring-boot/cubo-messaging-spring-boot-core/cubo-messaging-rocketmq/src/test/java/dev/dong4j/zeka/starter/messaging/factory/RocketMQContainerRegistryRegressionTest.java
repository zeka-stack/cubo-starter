package dev.dong4j.zeka.starter.messaging.factory;

import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.env.MapPropertySource;
import dev.dong4j.zeka.starter.messaging.adapter.RocketMQMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.annotation.MessagingListener;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 在不连接 broker 的条件下验证组件持有的原生容器能被 Spring 正确释放。 */
class RocketMQContainerRegistryRegressionTest {
    /** 只初始化原生 consumer，不启动网络连接，检查缺省、原生哨兵值、零次和两次重投。 */
    @ParameterizedTest
    @NullSource
    @ValueSource(ints = {-1, 0, 2})
    void passesRetryLimitBeforeConsumerStarts(Integer limit) throws Exception {
        int nativeDefault = (int) RocketMQMessageListener.class.getMethod("maxReconsumeTimes").getDefaultValue();
        try (var app = new AnnotationConfigApplicationContext()) {
            app.getEnvironment().getPropertySources().addFirst(new MapPropertySource("unit", Map.of("rocketmq.name-server", "127.0.0.1:9876")));
            app.refresh();
            RocketMQContainerFactoryProxy.RocketMQContainerRegistry inspect = container -> {
                assertThat(container.isRunning()).isFalse();
                assertThat(container.getConsumer().getMaxReconsumeTimes()).isEqualTo(limit == null ? nativeDefault : limit);
            };
            var factory = limit == null ? new RocketMQContainerFactoryProxy(inspect, app) : new RocketMQContainerFactoryProxy(inspect, app, limit);
            var annotation = AnnotationUtils.synthesizeAnnotation(Map.of("topic", "unit", "groupId", "unit-group"), MessagingListener.class, null);
            factory.registerContainer(new RocketMQMessagingListenerAdapter(null, null, null), annotation);
        }
    }

    /** 注册表启动原生容器，关闭 Spring 上下文必须执行容器销毁。 */
    @Test
    void closesRegisteredContainerWithApplicationContext() {
        DefaultRocketMQListenerContainer container = container();
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(DefaultRocketMQContainerRegistry.class);
            context.refresh();
            context.getBean(DefaultRocketMQContainerRegistry.class).registerContainer(container);
            verify(container).start();
        }
        verify(container).destroy();
    }

    /** 启动失败也释放初始化资源，并从注册表移除以避免关闭时再次处理失败容器。 */
    @Test
    void destroysAndRemovesContainerWhenStartFails() {
        DefaultRocketMQListenerContainer container = container();
        IllegalStateException failure = new IllegalStateException("broker unavailable");
        doThrow(failure).when(container).start();
        DefaultRocketMQContainerRegistry registry = new DefaultRocketMQContainerRegistry();

        assertThatThrownBy(() -> registry.registerContainer(container)).isSameAs(failure);
        registry.destroy();
        verify(container).destroy();
    }

    /** 仅替换外部容器，注册表及 Spring 生命周期使用真实实现。 */
    private DefaultRocketMQListenerContainer container() {
        DefaultRocketMQListenerContainer container = mock(DefaultRocketMQListenerContainer.class);
        when(container.getConsumerGroup()).thenReturn("registry-group");
        when(container.getTopic()).thenReturn("registry-topic");
        return container;
    }
}
