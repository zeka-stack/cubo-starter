package dev.dong4j.zeka.starter.messaging.factory;

import dev.dong4j.zeka.starter.messaging.adapter.KafkaMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.annotation.MessagingListener;
import dev.dong4j.zeka.starter.messaging.context.MessagingContext;
import dev.dong4j.zeka.starter.messaging.enums.MessagingType;
import dev.dong4j.zeka.starter.messaging.model.UnifiedMessage;
import dev.dong4j.zeka.starter.messaging.support.MessagingHandlerMethod;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.core.MethodParameter;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.util.backoff.FixedBackOff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.awaitility.Awaitility.await;

/** 使用真实 adapter 和 broker 验证异常传递、重试、死信以及恢复后的 offset 提交。 */
class KafkaFailureRecoveryRegressionTest {
    /** 短暂失败应由原生错误处理器重试，成功后无需进入恢复分支。 */
    @Test
    @Timeout(60)
    void retriesUntilBusinessSucceeds() throws Exception {
        exercise(false);
    }

    /** 重试耗尽后进入原生死信策略，后续消息仍可消费并提交 offset。 */
    @Test
    @Timeout(60)
    void sendsExhaustedMessageToDeadLetterAndContinues() throws Exception {
        exercise(true);
    }

    /** 两种业务结果走同一条工厂注册路径，差异仅在业务是否持续失败。 */
    private void exercise(boolean exhaustRetries) throws Exception {
        String topic = exhaustRetries ? "failure-dlt" : "failure-retry";
        EmbeddedKafkaKraftBroker broker = new EmbeddedKafkaKraftBroker(1, 1, topic, topic + ".DLT");
        KafkaListenerEndpointRegistry registry = new KafkaListenerEndpointRegistry();
        DefaultKafkaProducerFactory<String, String> producerFactory = null;
        try {
            broker.afterPropertiesSet();
            producerFactory = new DefaultKafkaProducerFactory<>(KafkaTestUtils.producerProps(broker),
                new StringSerializer(), new StringSerializer());
            KafkaTemplate<String, String> template = new KafkaTemplate<>(producerFactory);
            AtomicInteger recovered = new AtomicInteger();
            DeadLetterPublishingRecoverer deadLetter = new DeadLetterPublishingRecoverer(template,
                (record, failure) -> new TopicPartition(record.topic() + ".DLT", record.partition()));
            DefaultErrorHandler errors = new DefaultErrorHandler((record, failure) -> {
                recovered.incrementAndGet();
                deadLetter.accept(record, failure);
            }, new FixedBackOff(0L, 2L));
            Map<String, Object> props = KafkaTestUtils.consumerProps(topic, "false", broker);
            ConcurrentKafkaListenerContainerFactory<String, String> factory = new ConcurrentKafkaListenerContainerFactory<>();
            factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(props, new StringDeserializer(), new StringDeserializer()));
            factory.setCommonErrorHandler(errors);
            factory.setAutoStartup(false);
            factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
            BusinessListener business = new BusinessListener(exhaustRetries);
            Method method = BusinessListener.class.getMethod(exhaustRetries ? "exhausted" : "retry", UnifiedMessage.class);
            MessagingContext context = new MessagingContext(MessagingType.KAFKA);
            context.setTopic(topic);
            context.setGroupId(topic);
            KafkaMessagingListenerAdapter adapter = new KafkaMessagingListenerAdapter(
                new MessagingHandlerMethod(business, method, new ObservingResolver()), context, method);
            new KafkaContainerFactoryProxy(registry, () -> factory)
                .registerContainer(adapter, method.getAnnotation(MessagingListener.class));
            registry.getListenerContainer(topic).start();
            template.send(new ProducerRecord<>(topic, 0, "key", "bad")).get(10, TimeUnit.SECONDS);
            if (exhaustRetries) {
                template.send(new ProducerRecord<>(topic, 0, "key", "good")).get(10, TimeUnit.SECONDS);
            }
            assertEquals(exhaustRetries ? "good" : "bad", business.success.get(25, TimeUnit.SECONDS));
            assertEquals(3, business.attempts.get());
            assertEquals(exhaustRetries ? 1 : 0, recovered.get());
            try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(
                KafkaTestUtils.consumerProps(topic + "-observer", "false", broker),
                new StringDeserializer(), new StringDeserializer())) {
                if (exhaustRetries) {
                    broker.consumeFromAnEmbeddedTopic(consumer, topic + ".DLT");
                    ConsumerRecord<String, String> record = KafkaTestUtils.getSingleRecord(consumer, topic + ".DLT",
                        Duration.ofSeconds(10));
                    assertEquals("bad", record.value());
                }
            }
            try (KafkaConsumer<String, String> offsetReader = new KafkaConsumer<>(props,
                new StringDeserializer(), new StringDeserializer())) {
                await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                    TopicPartition partition = new TopicPartition(topic, 0);
                    var offset = offsetReader.committed(java.util.Set.of(partition)).get(partition);
                    assertNotNull(offset);
                    assertEquals(exhaustRetries ? 2L : 1L, offset.offset());
                });
            }
            assertTrue(registry.getListenerContainer(topic).isRunning());
        } finally {
            registry.destroy();
            if (producerFactory != null) {
                producerFactory.destroy();
            }
            broker.destroy();
        }
    }

    /** 真实业务方法模拟短暂故障与永久故障，避免 mock 监听器绕过反射调用。 */
    public static class BusinessListener {
        private final boolean alwaysFail;
        private final AtomicInteger attempts = new AtomicInteger();
        private final CompletableFuture<String> success = new CompletableFuture<>();

        /** 选择失败是否可在本次重试窗口内恢复。 */
        BusinessListener(boolean alwaysFail) {
            this.alwaysFail = alwaysFail;
        }

        /** 前两次失败，第三次消费成功。 */
        @MessagingListener(topic = "failure-retry", groupId = "failure-retry", type = MessagingType.KAFKA)
        public void retry(UnifiedMessage message) {
            consume(message);
        }

        /** bad 消息持续失败，good 消息证明容器在恢复后继续工作。 */
        @MessagingListener(topic = "failure-dlt", groupId = "failure-dlt", type = MessagingType.KAFKA)
        public void exhausted(UnifiedMessage message) {
            consume(message);
        }

        /** 按业务条件产生故障，不在测试端重算容器的重试行为。 */
        private void consume(UnifiedMessage message) {
            if ("bad".equals(message.getPayload()) && (attempts.incrementAndGet() < 3 || alwaysFail)) {
                throw new IllegalStateException("transient business failure");
            }
            success.complete((String) message.getPayload());
        }
    }

    /** 回调只观察失败，不负责中间件重试。 */
    private static class ObservingResolver implements MessagingHandlerMethod.UnifiedMessageResolver {
        /** 统一消息参数无需表达式解析。 */
        @Override
        public ArgumentResolverConfig getResolverConfig(Method method, MethodParameter parameter) {
            return null;
        }

        /** 容器应在此方法正常返回后仍收到业务失败。 */
        @Override
        public void onError(Throwable ex, MessagingContext context) { }
    }
}
