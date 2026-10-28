package dev.dong4j.zeka.starter.messaging.autoconfigure;

import dev.dong4j.zeka.starter.messaging.adapter.KafkaMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.annotation.MessagingListener;
import dev.dong4j.zeka.starter.messaging.enums.MessagingType;
import dev.dong4j.zeka.starter.messaging.registry.MessagingRegistrationHandler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.ContainerProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 验证消息自动配置实际复用 Spring Boot 的 Kafka 工厂及生命周期配置。 */
class KafkaFactoryWiringRegressionTest {
    /** 获取明确使用 Kafka 的监听配置，不在测试中启动业务监听 Bean。 */
    @MessagingListener(topic = "wiring-topic", groupId = "wiring-group", type = MessagingType.KAFKA)
    public void listener() { }

    /** Boot 的 broker、ack 和启动策略必须传递到统一消息框架创建的容器。 */
    @Test
    void usesBootConfiguredFactory() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class, MessagingContainerConfiguration.class))
            .withPropertyValues("spring.kafka.bootstrap-servers=127.0.0.1:19092",
                "spring.kafka.listener.auto-startup=false", "spring.kafka.listener.ack-mode=manual")
            .run(context -> {
                assertThat(context).hasNotFailed().hasBean("kafkaListenerContainerFactory");
                MessagingRegistrationHandler handler = context.getBean(MessagingRegistrationHandler.class);
                handler.registerAdapter(mock(KafkaMessagingListenerAdapter.class),
                    getClass().getMethod("listener").getAnnotation(MessagingListener.class));
                var container = context.getBean(KafkaListenerEndpointRegistry.class).getListenerContainer("wiring-group");
                assertThat(container).isNotNull();
                assertThat(container.getContainerProperties().getAckMode()).isEqualTo(ContainerProperties.AckMode.MANUAL);
                assertThat(container.isAutoStartup()).isFalse();
            });
    }

    /** 自定义原生工厂优先，统一消息框架不能另外创建默认工厂覆盖它。 */
    @Test
    void usesApplicationFactory() {
        ConcurrentKafkaListenerContainerFactory<Object, Object> factory = new ConcurrentKafkaListenerContainerFactory<>();
        new ApplicationContextRunner()
            .withBean("kafkaListenerContainerFactory", ConcurrentKafkaListenerContainerFactory.class, () -> factory)
            .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class, MessagingContainerConfiguration.class))
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean("kafkaListenerContainerFactory")).isSameAs(factory);
            });
    }

    /** 不使用 Kafka 时无须额外配置 Kafka 工厂，获取动作在注册 Kafka 监听器时发生。 */
    @Test
    void unusedKafkaDoesNotRequireFactory() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessagingContainerConfiguration.class))
            .run(context -> assertThat(context).hasNotFailed().hasSingleBean(MessagingRegistrationHandler.class));
    }
}
