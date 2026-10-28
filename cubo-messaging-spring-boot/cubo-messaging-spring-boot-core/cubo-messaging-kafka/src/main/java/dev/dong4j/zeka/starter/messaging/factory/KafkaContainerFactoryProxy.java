package dev.dong4j.zeka.starter.messaging.factory;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.config.KafkaListenerEndpoint;
import org.springframework.kafka.config.KafkaListenerContainerFactory;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.config.MethodKafkaListenerEndpoint;
import org.springframework.messaging.handler.annotation.support.DefaultMessageHandlerMethodFactory;

import java.util.Objects;
import java.util.function.Supplier;

import dev.dong4j.zeka.starter.messaging.adapter.AbstractMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.adapter.KafkaMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.annotation.MessagingListener;

/**
 * Kafka 容器工厂代理类
 * <p>
 * 该类实现了 MessagingListenerContainerFactory 接口，用于：
 * 1. 创建 Kafka 监听端点
 * 2. 注册 Kafka 监听容器
 * 3. 代理 Kafka 消息监听器的调用
 * <p>
 * 核心功能：
 * 1. 将统一消息监听适配器转换为 Kafka 监听端点
 * 2. 管理 Kafka 监听容器的生命周期
 * 3. 提供方法调用代理
 * <p>
 * 使用场景：
 * 1. Kafka 消息监听器的注册
 * 2. 统一消息框架与 Spring Kafka 的集成
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @date 2025.06.27
 * @since 1.0.0
 */
public class KafkaContainerFactoryProxy implements MessagingListenerContainerFactory {

    /**
     * Kafka 监听端点注册表
     */
    private final KafkaListenerEndpointRegistry registry;
    /** 延迟获取原生工厂，复用业务配置的 broker、ack、重试及反序列化策略。 */
    private final Supplier<KafkaListenerContainerFactory<?>> containerFactory;

    /**
     * 构造方法
     *
     * @param registry Kafka 监听端点注册表
     * @param containerFactory 原生容器工厂的延迟提供者
     */
    public KafkaContainerFactoryProxy(KafkaListenerEndpointRegistry registry,
                                      Supplier<KafkaListenerContainerFactory<?>> containerFactory) {
        this.registry = registry;
        this.containerFactory = Objects.requireNonNull(containerFactory);
    }

    /**
     * 注册 Kafka 监听容器
     *
     * @param adapter    消息监听适配器
     * @param annotation MessagingListener 注解实例
     * @throws IllegalArgumentException 如果适配器类型不匹配
     */
    @Override
    public void registerContainer(AbstractMessagingListenerAdapter adapter, MessagingListener annotation) {
        if (adapter instanceof KafkaMessagingListenerAdapter) {
            KafkaListenerContainerFactory<?> factory = this.containerFactory.get();
            if (factory == null) {
                throw new IllegalStateException("Kafka messaging requires a kafkaListenerContainerFactory bean");
            }
            KafkaListenerEndpoint endpoint = createKafkaListenerEndpoint(adapter, annotation);
            registry.registerListenerContainer(endpoint, factory, true);
        } else {
            throw new IllegalArgumentException("Adapter must be instance of KafkaListenerAdapter");
        }
    }

    /**
     * 创建 Kafka 监听端点
     *
     * @param adapter    消息监听适配器
     * @param annotation MessagingListener 注解实例
     * @return Kafka 监听端点
     */
    private KafkaListenerEndpoint createKafkaListenerEndpoint(AbstractMessagingListenerAdapter adapter, MessagingListener annotation) {
        MethodKafkaListenerEndpoint<String, String> endpoint = new MethodKafkaListenerEndpoint<>();
        endpoint.setId(annotation.groupId());
        endpoint.setGroupId(annotation.groupId());
        endpoint.setTopics(annotation.topic());
        // 端点直接调用适配器；JDK 动态代理不能把具体类当作接口代理。
        endpoint.setBean(adapter);

        // 获取监听器方法
        try {
            endpoint.setMethod(adapter.getClass().getMethod("onMessage", ConsumerRecord.class));
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("Failed to find onMessage method", e);
        }

        DefaultMessageHandlerMethodFactory methodFactory = new DefaultMessageHandlerMethodFactory();
        methodFactory.afterPropertiesSet();
        endpoint.setMessageHandlerMethodFactory(methodFactory);

        return endpoint;
    }
}
