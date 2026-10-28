package dev.dong4j.zeka.starter.messaging.factory;

import dev.dong4j.zeka.starter.messaging.adapter.RocketMQMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.annotation.MessagingListener;
import dev.dong4j.zeka.starter.messaging.context.MessagingContext;
import dev.dong4j.zeka.starter.messaging.enums.MessagingType;
import dev.dong4j.zeka.starter.messaging.model.UnifiedMessage;
import dev.dong4j.zeka.starter.messaging.support.MessagingHandlerMethod;
import dev.dong4j.zeka.starter.messaging.support.MessagingHandlerMethod.UnifiedMessageResolver.ArgumentResolverConfig;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.ServiceState;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** 使用本地 RocketMQ broker 验证配置读取、真实消费和容器销毁。 */
@EnabledIfEnvironmentVariable(named = "ZEKA_TEST_ROCKETMQ_NAME_SERVER", matches = ".+")
class RocketMQContainerLifecycleRegressionTest {
    private AnnotationConfigApplicationContext applicationContext;
    private DefaultRocketMQContainerRegistry registry;
    private CapturingRocketRegistry capturingRegistry;

    /** 通过真实 Spring Bean 生命周期托管注册表，关闭上下文即应停止 consumer。 */
    @BeforeEach
    void setUp() {
        applicationContext = new AnnotationConfigApplicationContext();
        applicationContext.getEnvironment().getPropertySources().addFirst(
            new MapPropertySource("rocketmqRegression",
                Map.of("rocketmq.name-server", System.getenv("ZEKA_TEST_ROCKETMQ_NAME_SERVER"))));
        applicationContext.registerBean(DefaultRocketMQContainerRegistry.class);
        applicationContext.refresh();
        registry = applicationContext.getBean(DefaultRocketMQContainerRegistry.class);
        capturingRegistry = new CapturingRocketRegistry(registry);
    }

    /** 断言失败时也关闭上下文，避免真实 broker 测试留下 consumer 线程。 */
    @AfterEach
    void tearDown() {
        if (applicationContext != null) {
            applicationContext.close();
        }
    }

    /** 从原生 rocketmq.name-server 配置创建 consumer，发送真实消息并验证业务方法收到 payload。 */
    @Test
    @Timeout(90)
    void readsNameServerAndConsumesMessage() throws Exception {
        String nameServer = System.getenv("ZEKA_TEST_ROCKETMQ_NAME_SERVER");
        String suffix = UUID.randomUUID().toString();
        String topic = "zeka-rocketmq-lifecycle-" + suffix;
        String group = "zeka-rocketmq-lifecycle-group-" + suffix;
        BusinessListener business = new BusinessListener();
        Method method = BusinessListener.class.getMethod("consume", UnifiedMessage.class);
        MessagingContext context = new MessagingContext(MessagingType.ROCKETMQ);
        context.setTopic(topic);
        context.setGroupId(group);
        // 容器以注解元数据为准；测试必须同步随机 topic，不能只更新 MessagingContext。
        MessagingListener annotation = AnnotationUtils.synthesizeAnnotation(Map.of(
            "topic", topic,
            "groupId", group,
            "type", MessagingType.ROCKETMQ), MessagingListener.class, null);
        RecordingResolver resolver = new RecordingResolver();

        RocketMQContainerFactoryProxy factory =
            new RocketMQContainerFactoryProxy(capturingRegistry, applicationContext);
        factory.registerContainer(new RocketMQMessagingListenerAdapter(
            new MessagingHandlerMethod(business, method, resolver), context, method), annotation);
        assertThat(capturingRegistry.capturedContainer.getNameServer()).isEqualTo(nameServer);
        assertThat(capturingRegistry.capturedContainer.getConsumer().getNamesrvAddr()).isEqualTo(nameServer);
        assertThat(capturingRegistry.capturedContainer.getTopic()).isEqualTo(topic);
        assertThat(capturingRegistry.capturedContainer.getConsumerGroup()).isEqualTo(group);
        assertThat(capturingRegistry.capturedContainer.isRunning()).isTrue();

        sendMessage(topic, "rocket-lifecycle-payload");
        boolean consumed = business.received.await(45, TimeUnit.SECONDS);
        assertThat(resolver.failure).as("RocketMQ listener should not fail").isNull();
        assertThat(consumed).as("RocketMQ message should be consumed").isTrue();
        assertThat(business.payload).isEqualTo("rocket-lifecycle-payload");

        applicationContext.close();
        assertThat(capturingRegistry.capturedContainer.isRunning()).isFalse();
        assertThat(capturingRegistry.capturedContainer.getConsumer()
            .getDefaultMQPushConsumerImpl().getServiceState()).isEqualTo(ServiceState.SHUTDOWN_ALREADY);
    }

    /** 发送使用 RocketMQ 原生 producer，避免消息模板影响本回归的容器生命周期边界。 */
    private void sendMessage(String topic, String payload) throws Exception {
        DefaultMQProducer producer = new DefaultMQProducer("zeka-rocketmq-lifecycle-producer");
        producer.setNamesrvAddr(System.getenv("ZEKA_TEST_ROCKETMQ_NAME_SERVER"));
        producer.start();
        try {
            producer.send(new Message(topic, payload.getBytes(StandardCharsets.UTF_8)));
        } finally {
            producer.shutdown();
        }
    }

    /** 等待真实 broker 投递，避免用固定 sleep 掩盖异步时序。 */
    public static class BusinessListener {
        private final CountDownLatch received = new CountDownLatch(1);
        private volatile String payload;

        /** 公开业务方法允许生产反射调用路径访问，成功后释放等待断言。 */
        @MessagingListener(topic = "placeholder", groupId = "zeka-rocketmq-lifecycle-group",
            type = MessagingType.ROCKETMQ)
        public void consume(UnifiedMessage message) {
            payload = String.valueOf(message.getPayload());
            received.countDown();
        }
    }

    /** 参数解析保持生产配置的 payload SpEL，同时记录消费失败。 */
    private static class RecordingResolver implements MessagingHandlerMethod.UnifiedMessageResolver {
        private volatile Throwable failure;

        /** 与生产解析器保持一致；UnifiedMessage 参数由处理器直接传入。 */
        @Override
        public ArgumentResolverConfig getResolverConfig(Method method, MethodParameter parameter) {
            return new ArgumentResolverConfig("#message.payload");
        }

        /** 记录业务失败，测试线程在异步消费结束后检查。 */
        @Override
        public void onError(Throwable ex, MessagingContext context) {
            failure = ex;
        }
    }

    /** 捕获实际传给注册表的容器，用于在启动前确认原生 consumer 配置没有被覆盖。 */
    private static class CapturingRocketRegistry
        implements RocketMQContainerFactoryProxy.RocketMQContainerRegistry {
        private final DefaultRocketMQContainerRegistry delegate;
        private volatile DefaultRocketMQListenerContainer capturedContainer;

        private CapturingRocketRegistry(DefaultRocketMQContainerRegistry delegate) {
            this.delegate = delegate;
        }

        @Override
        public void registerContainer(DefaultRocketMQListenerContainer container) {
            capturedContainer = container;
            assertThat(container.getNameServer()).isEqualTo(System.getenv("ZEKA_TEST_ROCKETMQ_NAME_SERVER"));
            assertThat(container.getConsumer().getNamesrvAddr())
                .isEqualTo(System.getenv("ZEKA_TEST_ROCKETMQ_NAME_SERVER"));
            delegate.registerContainer(container);
        }
    }

}
