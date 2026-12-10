package dev.dong4j.zeka.starter.messaging.factory;

import org.apache.rocketmq.spring.core.RocketMQListener;
import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.apache.rocketmq.spring.support.RocketMQMessageConverter;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.util.StringUtils;

import dev.dong4j.zeka.starter.messaging.adapter.AbstractMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.adapter.RocketMQMessagingListenerAdapter;
import dev.dong4j.zeka.starter.messaging.annotation.MessagingListener;

import java.util.HashMap;
import java.util.Map;

/**
 * RocketMQ 容器工厂代理类
 * <p>
 * 该类实现了 MessagingListenerContainerFactory 接口，用于：
 * 1. 创建 RocketMQ 监听容器
 * 2. 注册 RocketMQ 监听器
 * 3. 管理 RocketMQ 监听容器的生命周期
 * <p>
 * 核心功能：
 * 1. 将统一消息监听适配器转换为 RocketMQ 监听容器
 * 2. 配置 RocketMQ 监听容器的基本参数
 * 3. 提供容器注册接口
 * <p>
 * 使用场景：
 * 1. RocketMQ 消息监听器的注册
 * 2. 统一消息框架与 RocketMQ 的集成
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @date 2025.06.27
 * @since 1.0.0
 */
public class RocketMQContainerFactoryProxy implements MessagingListenerContainerFactory {

    /**
     * RocketMQ 容器注册接口
     */
    public interface RocketMQContainerRegistry {
        /**
         * 注册 RocketMQ 监听容器
         *
         * @param container RocketMQ 监听容器
         */
        void registerContainer(DefaultRocketMQListenerContainer container);
    }

    /**
     * RocketMQ 容器注册表
     */
    private final RocketMQContainerRegistry registry;

    /**
     * Spring 上下文，用于补齐 RocketMQ 原生容器的初始化依赖。
     */
    private final ApplicationContext applicationContext;

    /** 只在消费方显式配置时传给原生监听注解。 */
    private final Integer maxReconsumeTimes;

    /**
     * 构造方法
     *
     * @param registry           RocketMQ 容器注册表
     * @param applicationContext Spring 应用上下文
     */
    public RocketMQContainerFactoryProxy(RocketMQContainerRegistry registry,
                                        ApplicationContext applicationContext) {
        this(registry, applicationContext, null);
    }

    /**
     * 在原生容器初始化前传入消费配置。
     * @param registry 容器注册表
     * @param applicationContext 消费应用上下文
     * @param maxReconsumeTimes 首投后的重投上限；null 保留原生默认值，-1 遵循原生策略
     */
    public RocketMQContainerFactoryProxy(RocketMQContainerRegistry registry, ApplicationContext applicationContext,
                                         Integer maxReconsumeTimes) {
        if (maxReconsumeTimes != null && maxReconsumeTimes < -1) {
            throw new IllegalArgumentException("max-reconsume-times must be -1 or greater");
        }
        this.maxReconsumeTimes = maxReconsumeTimes;
        this.registry = registry;
        this.applicationContext = applicationContext;
    }

    /**
     * 注册 RocketMQ 监听容器
     *
     * @param adapter    消息监听适配器
     * @param annotation MessagingListener 注解实例
     * @throws IllegalArgumentException 如果适配器类型不匹配
     */
    @Override
    public void registerContainer(AbstractMessagingListenerAdapter adapter, MessagingListener annotation) {
        if (adapter instanceof RocketMQMessagingListenerAdapter) {
            DefaultRocketMQListenerContainer container = createRocketMQListenerContainer((RocketMQListener) adapter, annotation);
            registry.registerContainer(container);
        } else {
            throw new IllegalArgumentException("Adapter must be instance of RocketMQListenerAdapter");
        }
    }

    /**
     * 创建 RocketMQ 监听容器
     *
     * @param listener   RocketMQ 监听器
     * @param annotation MessagingListener 注解实例
     * @return RocketMQ 监听容器
     */
    private DefaultRocketMQListenerContainer createRocketMQListenerContainer(RocketMQListener listener, MessagingListener annotation) {
        String nameServer = applicationContext.getEnvironment().resolveRequiredPlaceholders("${rocketmq.name-server:}");
        if (!StringUtils.hasText(nameServer)) {
            throw new IllegalStateException("RocketMQ listener requires 'rocketmq.name-server' to be configured");
        }

        DefaultRocketMQListenerContainer container = new DefaultRocketMQListenerContainer();
        // RocketMQ 原生容器从注解读取并发、消费模式和重试等默认值；这里合成注解以保持官方行为。
        Map<String, Object> attributes = new HashMap<>();
        if (maxReconsumeTimes != null) {
            attributes.put("maxReconsumeTimes", maxReconsumeTimes);
        }
        attributes.put("consumerGroup", annotation.groupId());
        attributes.put("topic", annotation.topic());
        // 直接使用已解析地址，避免原生注解的空默认值反过来覆盖容器地址。
        attributes.put("nameServer", nameServer);
        container.setRocketMQMessageListener(AnnotationUtils.synthesizeAnnotation(
            attributes, org.apache.rocketmq.spring.annotation.RocketMQMessageListener.class, null));
        container.setNameServer(nameServer);
        container.setTopic(annotation.topic());
        container.setConsumerGroup(annotation.groupId());
        container.setRocketMQListener(listener);
        container.setMessageConverter(applicationContext.getBeanProvider(RocketMQMessageConverter.class)
            .getIfAvailable(RocketMQMessageConverter::new).getMessageConverter());
        container.setApplicationContext(applicationContext);
        try {
            // 组件自行管理非 Spring Bean 容器，必须显式执行原生初始化回调。
            container.afterPropertiesSet();
        } catch (Exception e) {
            container.destroy();
            throw new IllegalStateException("Failed to initialize RocketMQ listener container", e);
        }
        return container;
    }
}
