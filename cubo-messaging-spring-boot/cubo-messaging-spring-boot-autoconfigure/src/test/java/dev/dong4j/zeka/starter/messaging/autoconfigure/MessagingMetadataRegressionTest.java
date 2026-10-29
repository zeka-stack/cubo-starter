package dev.dong4j.zeka.starter.messaging.autoconfigure;

import dev.dong4j.zeka.starter.messaging.adapter.AbstractMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.adapter.KafkaMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.annotation.MessagingListener;
import dev.dong4j.zeka.starter.messaging.enums.MessagingType;
import dev.dong4j.zeka.starter.messaging.model.UnifiedMessage;
import dev.dong4j.zeka.starter.messaging.registry.MessagingListenerRegistry;
import dev.dong4j.zeka.starter.messaging.registry.MessagingRegistrationHandler;
import dev.dong4j.zeka.starter.messaging.template.KafkaMessagingTemplateAdapter;
import dev.dong4j.zeka.starter.messaging.template.RocketMQMessagingTemplateAdapter;
import dev.dong4j.zeka.starter.messaging.template.model.MessageKey;
import dev.dong4j.zeka.starter.messaging.util.MessagingTypeDetector;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.rocketmq.common.message.MessageAccessor;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQMessageConverter;
import org.apache.rocketmq.spring.support.RocketMQUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.messaging.Message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 消息元数据回归：走真实注册器、发送适配器和接收适配器，并捕获组件诊断日志。 */
@ExtendWith(OutputCaptureExtension.class)
class MessagingMetadataRegressionTest {
    /** Kafka 的文本 header 使用 UTF-8，二进制 header 保留原值，业务 payload 不变。 */
    @Test
    @SuppressWarnings("unchecked")
    void kafkaRoundTripPreservesKeyAndHeaders() throws Exception {
        KafkaTemplate<String, Object> template = mock(KafkaTemplate.class);
        when(template.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            ProducerRecord<String, Object> record = invocation.getArgument(0);
            return CompletableFuture.completedFuture(new SendResult<>(record,
                new RecordMetadata(new TopicPartition("metadata", 0), 0, 0, 0, 0, 0)));
        });
        new KafkaMessagingTemplateAdapter(template).sendSync(
            new UnifiedMessage("metadata", "业务内容").withKey(MessageKey.of("order-1"))
                .addHeader("traceId", "trace-1").addHeader("binary", new byte[] {0, -1})
                .addHeader("nullable", null));
        ArgumentCaptor<ProducerRecord<String, Object>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(template).send(sent.capture());
        ProducerRecord<String, Object> record = sent.getValue();
        assertThat(record.headers().lastHeader("traceId")).isNotNull();
        assertThat(record.headers().lastHeader("traceId").value()).isEqualTo(bytes("trace-1"));
        assertThat(record.headers().lastHeader("binary").value()).isEqualTo(new byte[] {0, -1});
        assertThat(record.headers().lastHeader("nullable").value()).isNull();

        Business business = new Business(false);
        ConsumerRecord<String, String> received = new ConsumerRecord<>(record.topic(), 0, 0, record.key(),
            (String) record.value());
        record.headers().forEach(received.headers()::add);
        ((KafkaMessagingListenerAdapter) adapter(MessagingType.KAFKA, business)).onMessage(received);
        UnifiedMessage message = business.messages.get("业务内容");
        assertThat(message.getMessageKey().getKey()).isEqualTo("order-1");
        assertThat(message.getHeaders().get("traceId")).isEqualTo(bytes("trace-1"));
        assertThat(message.getHeaders().get("binary")).isEqualTo(new byte[] {0, -1});
        assertThat(message.getHeaders()).containsEntry("nullable", null);
    }

    /** RocketMQ 采用真实上游消息转换器，验证 KEYS 与自定义属性不会在桥接时丢失。 */
    @Test
    @SuppressWarnings("unchecked")
    void rocketRoundTripPreservesKeyHeadersAndStringPayload() throws Exception {
        RocketMQTemplate template = mock(RocketMQTemplate.class);
        new RocketMQMessagingTemplateAdapter(template).sendOneWay(
            new UnifiedMessage("metadata", "业务内容").withKey(MessageKey.of("order-2"))
                .addHeader("traceId", "trace-2"));
        ArgumentCaptor<Message<?>> sent = ArgumentCaptor.forClass(Message.class);
        verify(template).sendOneWay(eq("metadata"), sent.capture());
        var nativeMessage = RocketMQUtil.convertToRocketMessage(
            new RocketMQMessageConverter().getMessageConverter(), "UTF-8", "metadata", sent.getValue());
        MessageExt received = new MessageExt();
        received.setTopic(nativeMessage.getTopic());
        received.setBody(nativeMessage.getBody());
        MessageAccessor.setProperties(received, nativeMessage.getProperties());
        Business business = new Business(false);
        deliverRocket(adapter(MessagingType.ROCKETMQ, business), received);
        UnifiedMessage message = business.messages.get("业务内容");
        assertThat(message.getPayload()).isInstanceOf(String.class);
        assertThat(message.getMessageKey().getKey()).isEqualTo("order-2");
        assertThat(message.getHeaders()).containsEntry("traceId", "trace-2");
    }

    /** 两条消费交错失败后，再消费无元数据消息，日志仍只能引用各自消息。 */
    @ParameterizedTest
    @EnumSource(value = MessagingType.class, names = {"KAFKA", "ROCKETMQ"})
    void concurrentFailuresAreCorrelatedWithoutLeakingPayload(MessagingType type, CapturedOutput output) throws Exception {
        Business business = new Business(true);
        AbstractMessagingListenerAdapter adapter = adapter(type, business);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> fail(adapter, type, "payload-secret-a", "key-a", "traceId", "trace-a"));
            var second = executor.submit(() -> fail(adapter, type, "payload-secret-b", "key-b", "X-Trace-Id", "trace-b"));
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        fail(adapter, type, "payload-secret-c", null, null, null);
        String logs = output.getAll();
        assertThat(logs).contains("messageKey=key-a, traceId=trace-a", "messageKey=key-b, traceId=trace-b",
            "messageKey=null, traceId=null", "exceptionType=java.lang.IllegalStateException");
        assertThat(logs).doesNotContain("payload-secret", "exception-secret");
        assertThat(business.messages.get("payload-secret-c").getMessageKey()).isNull();
        assertThat(business.messages.get("payload-secret-c").getHeaders()).doesNotContainKeys("traceId", "X-Trace-Id");
    }

    /** 使用真实注册器创建 resolver，避免只验证测试自定义错误回调。 */
    private AbstractMessagingListenerAdapter adapter(MessagingType type, Business business) throws Exception {
        MessagingRegistrationHandler registration = mock(MessagingRegistrationHandler.class);
        MessagingTypeDetector detector = mock(MessagingTypeDetector.class);
        when(detector.resolveType(type)).thenReturn(type);
        AtomicReference<AbstractMessagingListenerAdapter> captured = new AtomicReference<>();
        doAnswer(invocation -> {
            captured.set(invocation.getArgument(0));
            return null;
        }).when(registration).registerAdapter(any(), any());
        Method method = Business.class.getMethod("consume", UnifiedMessage.class);
        MessagingListener annotation = AnnotationUtils.synthesizeAnnotation(
            Map.of("topic", "metadata", "groupId", "metadata-group", "type", type), MessagingListener.class, null);
        new MessagingListenerRegistry(registration, detector).registerMethod(business, method, annotation);
        return captured.get();
    }

    /** 经原生入口触发真实业务异常，同时保证容器收到的仍是该失败。 */
    private void fail(AbstractMessagingListenerAdapter adapter, MessagingType type, String payload,
                      String key, String traceHeader, String traceId) {
        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> {
            if (type == MessagingType.KAFKA) {
                ConsumerRecord<String, String> record = new ConsumerRecord<>("metadata", 0, 0, key, payload);
                if (traceHeader != null) {
                    record.headers().add(traceHeader, bytes(traceId));
                }
                ((KafkaMessagingListenerAdapter) adapter).onMessage(record);
            } else {
                MessageExt message = new MessageExt();
                message.setTopic("metadata");
                message.setBody(bytes(payload));
                if (key != null) {
                    message.setKeys(key);
                }
                if (traceHeader != null) {
                    message.putUserProperty(traceHeader, traceId);
                }
                deliverRocket(adapter, message);
            }
        });
        assertThat(failure).hasMessage("exception-secret:" + payload);
    }

    /** 通过原生接口调用，测试同时约束 RocketMQ 泛型转换和业务 payload 兼容性。 */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private void deliverRocket(AbstractMessagingListenerAdapter adapter, MessageExt message) {
        ((RocketMQListener) adapter).onMessage(message);
    }

    /** Kafka header 与 RocketMQ body 都按明确的 UTF-8 契约编码。 */
    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    /** 同步屏障确保失败日志来自两个并发调用，而非顺序消费的偶然结果。 */
    public static class Business {
        private final Map<String, UnifiedMessage> messages = new ConcurrentHashMap<>();
        private final CyclicBarrier barrier = new CyclicBarrier(2);
        private final boolean failing;

        /** 成功模式用于验证转换，失败模式用于验证生产诊断日志。 */
        Business(boolean failing) {
            this.failing = failing;
        }

        /** 将敏感正文也放入异常，确保日志没有通过打印异常泄漏正文。 */
        public void consume(UnifiedMessage message) throws Exception {
            String payload = (String) message.getPayload();
            messages.put(payload, message);
            if (failing) {
                if (!payload.endsWith("-c")) {
                    barrier.await(5, TimeUnit.SECONDS);
                }
                throw new IllegalStateException("exception-secret:" + payload);
            }
        }
    }
}
