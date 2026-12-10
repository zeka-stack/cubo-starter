// UnifiedMQConfiguration.java

package dev.dong4j.zeka.starter.messaging.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import dev.dong4j.zeka.starter.messaging.factory.KafkaContainerFactoryProxy;
import dev.dong4j.zeka.starter.messaging.factory.MessagingListenerContainerFactory;
import dev.dong4j.zeka.starter.messaging.enums.MessagingType;
import java.util.EnumMap;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.config.KafkaListenerContainerFactory;

import dev.dong4j.zeka.kernel.autoconfigure.condition.ConditionalOnEnabled;
import dev.dong4j.zeka.starter.messaging.factory.DefaultRocketMQContainerRegistry;
import dev.dong4j.zeka.starter.messaging.factory.RocketMQContainerFactoryProxy;
import dev.dong4j.zeka.starter.messaging.registry.MessagingListenerRegistry;
import dev.dong4j.zeka.starter.messaging.registry.MessagingRegistrationHandler;
import dev.dong4j.zeka.starter.messaging.util.MessagingTypeDetector;

/**
 * 消息容器自动配置类
 * <p>
 * 该类负责配置消息监听容器相关的组件，包括：
 * 1. 消息类型检测器
 * 2. Kafka 监听器端点注册表
 * 3. RocketMQ 容器注册器
 * 4. 消息注册处理器
 * 5. 消息监听器注册表
 * <p>
 * 使用场景：
 * 1. 自动配置消息监听容器
 * 2. 集成多种消息中间件(Kafka, RocketMQ)
 * 3. 提供统一的注册管理机制
 * <p>
 * 配置属性前缀：zeka-stack.messaging
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @date 2025.06.27
 * @since 1.0.0
 */
@AutoConfiguration(after = KafkaAutoConfiguration.class)
@ConditionalOnEnabled(value = MessagingProperties.PREFIX)
@EnableConfigurationProperties(MessagingProperties.class)
public class MessagingContainerConfiguration {

    /**
     * 创建消息类型检测器 Bean
     *
     * @param environment Spring 环境对象
     * @return 消息类型检测器实例
     */
    @Bean
    public MessagingTypeDetector messagingTypeDetector(Environment environment) {
        return new MessagingTypeDetector(environment);
    }

    /** 将可选 SDK 的方法签名隔离在对应客户端的条件装配内。 */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(KafkaContainerFactoryProxy.class)
    static class KafkaContainers {
        /**
         * 创建 Kafka 监听器端点注册表 Bean
         * <p>
         * 注意：如果 Spring Kafka 已经自动配置了该 Bean，则不会重复创建
         *
         * @return Kafka 监听器端点注册表实例
         */
        @Bean
        @ConditionalOnMissingBean
        public KafkaListenerEndpointRegistry kafkaListenerEndpointRegistry() {
            return new KafkaListenerEndpointRegistry();
        }

        /** 使用应用中实际登记的原生工厂。 */
        @Bean
        MessagingListenerContainerFactory kafkaMessagingFactory(KafkaListenerEndpointRegistry registry,
                @Qualifier("kafkaListenerContainerFactory") ObjectProvider<KafkaListenerContainerFactory<?>> factory) {
            return new KafkaContainerFactoryProxy(registry, factory::getIfAvailable);
        }
    }

    /** 将可选 SDK 的方法签名隔离在对应客户端的条件装配内。 */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RocketMQContainerFactoryProxy.class)
    static class RocketContainers {
        /**
         * 创建 RocketMQ 容器注册器 Bean
         *
         * @return RocketMQ 容器注册器实例
         */
        @Bean
        public RocketMQContainerFactoryProxy.RocketMQContainerRegistry rocketMQContainerRegistry() {
            return new DefaultRocketMQContainerRegistry();
        }

        /** 在原生消费者启动前应用 RocketMQ 重投上限。 */
        @Bean
        MessagingListenerContainerFactory rocketMessagingFactory(RocketMQContainerFactoryProxy.RocketMQContainerRegistry registry,
                ApplicationContext context, MessagingProperties properties) {
            return new RocketMQContainerFactoryProxy(registry, context, properties.getRocketmq().getMaxReconsumeTimes());
        }
    }

    /**
     * 仅登记本次应用提供的容器工厂。
     * @param kafka Kafka 工厂
     * @param rocket RocketMQ 工厂
     * @return 统一监听注册器
     */
    @Bean
    public MessagingRegistrationHandler messagingRegistrationHandler(
            @Qualifier("kafkaMessagingFactory") ObjectProvider<MessagingListenerContainerFactory> kafka,
            @Qualifier("rocketMessagingFactory") ObjectProvider<MessagingListenerContainerFactory> rocket) {
        var factories = new EnumMap<MessagingType, MessagingListenerContainerFactory>(MessagingType.class);
        kafka.ifAvailable(factory -> factories.put(MessagingType.KAFKA, factory));
        rocket.ifAvailable(factory -> factories.put(MessagingType.ROCKETMQ, factory));
        return new MessagingRegistrationHandler(factories);
    }

    /**
     * 创建消息监听器注册表 Bean
     *
     * @param registrationHandler 消息注册处理器
     * @param typeDetector        消息类型检测器
     * @return 消息监听器注册表实例
     */
    @Bean
    public MessagingListenerRegistry messagingListenerRegistry(MessagingRegistrationHandler registrationHandler,
                                                               MessagingTypeDetector typeDetector) {
        return new MessagingListenerRegistry(registrationHandler, typeDetector);
    }


}
