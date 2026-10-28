package dev.dong4j.zeka.starter.messaging.factory;

import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 在不连接 broker 的条件下验证组件持有的原生容器能被 Spring 正确释放。 */
class RocketMQContainerRegistryRegressionTest {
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
