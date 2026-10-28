package dev.dong4j.zeka.starter.messaging.factory;

import dev.dong4j.zeka.starter.messaging.adapter.KafkaMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.annotation.MessagingListener;
import dev.dong4j.zeka.starter.messaging.enums.MessagingType;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;
import org.springframework.kafka.test.utils.KafkaTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Kafka 注册回归，真实工厂、监听容器和嵌入式 broker 共同验证消费路径。 */
class KafkaContainerRegistrationRegressionTest {
    /** 注解样本用于真实端点注册，避免 mock 丢失 topic/group 配置。 */
    @MessagingListener(topic = "registration-regression", groupId = "registration-regression", type = MessagingType.KAFKA)
    public void listener() { }

    /** 获取本测试声明的监听配置。 */
    private MessagingListener annotation() throws Exception {
        return getClass().getMethod("listener").getAnnotation(MessagingListener.class);
    }

    /** 未提供原生工厂时给出可行动的错误，不能再把 null 传入注册表。 */
    @Test
    void missingFactoryFailsClearly() throws Exception {
        KafkaContainerFactoryProxy proxy = new KafkaContainerFactoryProxy(new KafkaListenerEndpointRegistry(), () -> null);
        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> proxy.registerContainer(mock(KafkaMessagingListenerAdapter.class), annotation()));
        assertTrue(error.getMessage().contains("kafkaListenerContainerFactory"));
    }

    /** 使用现有工厂配置注册端点，完成一次真实消费并停止容器。 */
    @Test
    @Timeout(60)
    void registersConsumesAndStopsWithConfiguredFactory() throws Exception {
        EmbeddedKafkaKraftBroker broker = new EmbeddedKafkaKraftBroker(1, 1, "registration-regression");
        KafkaListenerEndpointRegistry registry = new KafkaListenerEndpointRegistry();
        try {
            broker.afterPropertiesSet();
            Map<String, Object> properties = KafkaTestUtils.consumerProps("registration-regression", "false", broker);
            ConcurrentKafkaListenerContainerFactory<String, String> factory = new ConcurrentKafkaListenerContainerFactory<>();
            factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(properties, new StringDeserializer(), new StringDeserializer()));
            factory.setConcurrency(1);
            factory.setAutoStartup(false);
            factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
            KafkaMessagingListenerAdapter adapter = mock(KafkaMessagingListenerAdapter.class);
            new KafkaContainerFactoryProxy(registry, () -> factory).registerContainer(adapter, annotation());
            MessageListenerContainer container = registry.getListenerContainer("registration-regression");
            assertNotNull(container);
            assertFalse(container.isRunning());
            assertEquals(ContainerProperties.AckMode.RECORD, container.getContainerProperties().getAckMode());
            container.start();
            assertTrue(container.isRunning());
            try (KafkaProducer<String, String> producer = new KafkaProducer<>(KafkaTestUtils.producerProps(broker),
                new StringSerializer(), new StringSerializer())) {
                producer.send(new ProducerRecord<>("registration-regression", "payload")).get(10, TimeUnit.SECONDS);
            }
            verify(adapter, timeout(20000)).onMessage(argThat(record -> "payload".equals(record.value())));
            container.stop();
            assertFalse(container.isRunning());
        } finally {
            registry.destroy();
            broker.destroy();
        }
    }
}
