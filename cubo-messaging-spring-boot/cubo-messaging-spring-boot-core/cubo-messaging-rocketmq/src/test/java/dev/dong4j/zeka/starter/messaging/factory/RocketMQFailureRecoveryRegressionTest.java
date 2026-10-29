package dev.dong4j.zeka.starter.messaging.factory;

import dev.dong4j.zeka.starter.messaging.adapter.RocketMQMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.annotation.MessagingListener;
import dev.dong4j.zeka.starter.messaging.context.MessagingContext;
import dev.dong4j.zeka.starter.messaging.enums.MessagingType;
import dev.dong4j.zeka.starter.messaging.model.UnifiedMessage;
import dev.dong4j.zeka.starter.messaging.support.MessagingHandlerMethod;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.rocketmq.client.consumer.DefaultMQPullConsumer;
import org.apache.rocketmq.client.consumer.PullStatus;
import org.apache.rocketmq.client.consumer.store.ReadOffsetType;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 真实 broker 回归：原生重投、死信、后续消费和 broker 中保存的消费进度。 */
@EnabledIfEnvironmentVariable(named = "ZEKA_TEST_ROCKETMQ_NAME_SERVER", matches = ".+")
class RocketMQFailureRecoveryRegressionTest {
    /** 统一适配器必须把失败交给原生容器，同时在每次重投中保留关联元数据。 */
    @Test
    @Timeout(120)
    void retriesDeadLettersAndCommitsOffsets() throws Exception {
        String nameServer = System.getenv("ZEKA_TEST_ROCKETMQ_NAME_SERVER");
        String suffix = UUID.randomUUID().toString();
        String topic = "zeka-recovery-" + suffix;
        String group = "zeka-recovery-group-" + suffix;
        DefaultMQProducer producer = new DefaultMQProducer("zeka-recovery-producer-" + suffix);
        producer.setNamesrvAddr(nameServer);
        DefaultMQPullConsumer observer = new DefaultMQPullConsumer("zeka-recovery-observer-" + suffix);
        observer.setNamesrvAddr(nameServer);
        try (AnnotationConfigApplicationContext application = new AnnotationConfigApplicationContext()) {
            application.getEnvironment().getPropertySources().addFirst(
                new MapPropertySource("recoveryTest", Map.of("rocketmq.name-server", nameServer)));
            application.registerBean(DefaultRocketMQContainerRegistry.class);
            application.refresh();
            DefaultRocketMQContainerRegistry registry = application.getBean(DefaultRocketMQContainerRegistry.class);
            AtomicReference<DefaultRocketMQListenerContainer> container = new AtomicReference<>();
            RocketMQContainerFactoryProxy factory = new RocketMQContainerFactoryProxy(created -> {
                // 只在测试中缩短原生重试窗口，生产工厂继续遵循原生默认策略。
                created.getConsumer().setMaxReconsumeTimes(2);
                created.getConsumer().setConsumeThreadMin(1);
                created.getConsumer().setConsumeThreadMax(1);
                created.setDelayLevelWhenNextConsume(1);
                container.set(created);
                registry.registerContainer(created);
            }, application);
            Business business = new Business();
            ObservingResolver resolver = new ObservingResolver();
            Method method = Business.class.getMethod("consume", UnifiedMessage.class);
            MessagingContext context = new MessagingContext(MessagingType.ROCKETMQ);
            context.setTopic(topic);
            context.setGroupId(group);
            MessagingListener annotation = AnnotationUtils.synthesizeAnnotation(
                Map.of("topic", topic, "groupId", group, "type", MessagingType.ROCKETMQ), MessagingListener.class, null);
            factory.registerContainer(new RocketMQMessagingListenerAdapter(
                new MessagingHandlerMethod(business, method, resolver), context, method), annotation);
            producer.start();
            observer.start();

            var firstSend = producer.send(message(topic, "retry"));
            assertThat(business.retried.get(35, TimeUnit.SECONDS).getPayload()).isEqualTo("retry");
            assertThat(business.messages.get("retry")).hasSize(3);

            // 同一队列后续消息仍要被消费；失败消息由 broker 转投重试主题。
            producer.send(message(topic, "poison"), firstSend.getMessageQueue());
            var goodSend = producer.send(message(topic, "good"), firstSend.getMessageQueue());
            assertThat(business.continued.get(20, TimeUnit.SECONDS).getPayload()).isEqualTo("good");
            AtomicReference<MessageExt> deadLetter = new AtomicReference<>();
            String deadLetterTopic = "%DLQ%" + group;
            await().atMost(Duration.ofSeconds(35)).pollInterval(Duration.ofMillis(200))
                .ignoreExceptionsInstanceOf(MQClientException.class).until(() -> {
                    for (var queue : observer.fetchSubscribeMessageQueues(deadLetterTopic)) {
                        var result = observer.pull(queue, "*", 0, 10);
                        if (result.getPullStatus() == PullStatus.FOUND) {
                            deadLetter.set(result.getMsgFoundList().get(0));
                            return true;
                        }
                    }
                    return false;
                });
            assertThat(new String(deadLetter.get().getBody(), StandardCharsets.UTF_8)).isEqualTo("poison");
            assertThat(deadLetter.get().getKeys()).isEqualTo("key-poison");
            assertThat(deadLetter.get().getUserProperty("traceId")).isEqualTo("trace-poison");
            assertThat(business.messages.get("poison")).hasSize(3);
            assertThat(resolver.failures).hasSize(5);
            business.messages.forEach((payload, deliveries) -> deliveries.forEach(delivery -> {
                assertThat(delivery.getMessageKey().getKey()).isEqualTo("key-" + payload);
                assertThat(delivery.getHeaders()).containsEntry("traceId", "trace-" + payload);
                assertThat(delivery.getPayload()).isInstanceOf(String.class);
            }));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(container.get().getConsumer().getDefaultMQPushConsumerImpl().getOffsetStore()
                    .readOffset(goodSend.getMessageQueue(), ReadOffsetType.READ_FROM_STORE))
                    .isGreaterThanOrEqualTo(goodSend.getQueueOffset() + 1));
        } finally {
            observer.shutdown();
            producer.shutdown();
        }
    }

    /** 原生 producer 避免模板 mock 代替真实的 broker 投递、属性保存和重投。 */
    private Message message(String topic, String payload) {
        Message message = new Message(topic, payload.getBytes(StandardCharsets.UTF_8));
        message.setKeys("key-" + payload);
        message.putUserProperty("traceId", "trace-" + payload);
        return message;
    }

    /** 记录实际投递次数，业务行为分别模拟短暂失败、永久失败和后续成功。 */
    public static class Business {
        private final Map<String, List<UnifiedMessage>> messages = new ConcurrentHashMap<>();
        private final CompletableFuture<UnifiedMessage> retried = new CompletableFuture<>();
        private final CompletableFuture<UnifiedMessage> continued = new CompletableFuture<>();

        /** 原始业务失败始终抛出，由 broker 决定是否再次投递。 */
        public void consume(UnifiedMessage message) {
            String payload = (String) message.getPayload();
            List<UnifiedMessage> deliveries = messages.computeIfAbsent(payload, ignored -> new CopyOnWriteArrayList<>());
            deliveries.add(message);
            if ("poison".equals(payload) || ("retry".equals(payload) && deliveries.size() < 3)) {
                throw new IllegalStateException("business failure");
            }
            if ("retry".equals(payload)) {
                retried.complete(message);
            } else {
                continued.complete(message);
            }
        }
    }

    /** 诊断回调正常返回，确保重试来自容器接收到业务失败，而非回调主动抛错。 */
    private static class ObservingResolver implements MessagingHandlerMethod.UnifiedMessageResolver {
        private final List<Throwable> failures = new CopyOnWriteArrayList<>();

        /** UnifiedMessage 参数由生产处理器直接解析。 */
        @Override
        public ArgumentResolverConfig getResolverConfig(Method method, MethodParameter parameter) {
            return null;
        }

        /** 保留失败计数供主测试线程在 broker 恢复完成后验证。 */
        @Override
        public void onError(Throwable ex, MessagingContext context) {
            failures.add(ex);
        }
    }
}
